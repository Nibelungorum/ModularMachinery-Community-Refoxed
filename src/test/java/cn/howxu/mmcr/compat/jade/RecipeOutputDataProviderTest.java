package cn.howxu.mmcr.compat.jade;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.machine.definition.RecipeBehavior;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RecipeTestMachine;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import net.neoforged.neoforge.event.level.LevelEvent;
import java.util.ArrayList;
import java.util.Set;
import cn.howxu.mmcr.LevelStub;
import cn.howxu.mmcr.api.recipe.MachineOutput;
import cn.howxu.mmcr.api.recipe.MachineOutputAmount;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.test.TestBootstrap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import snownee.jade.api.BlockAccessor;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies {@link RecipeOutputDataProvider} routes the controller's recipe outputs through
 * {@link RecipeOutputCodec} when the target is a controller and writes nothing otherwise.
 *
 * @author howxu <dev@howxu.cn>
 */
class RecipeOutputDataProviderTest {

    @BeforeAll
    static void bootstrap() throws Exception {
        TestBootstrap.bootstrapCapabilities();
        ConfigTestSupport.ensureServerConfigLoaded();
    }

    @Test
    void roundTripsControllerOutputsThroughCodec() throws Exception {
        try (var thread = ServerThreadTestScope.open()) {
            var machine = RecipeTestMachine.form("jade_paid_output", 1, RecipeBehavior.defaults());
            try {
                var controller = machine.owner();
                machine.stock(Items.IRON_INGOT, 1);
                var recipe = MachineRecipe.fromCanonical(MMCR.id("jade_four_stone"), controller.currentRecipePoolId(), 20,
                        List.of(RecipeTestMachine.item(Items.IRON_INGOT), MachineRequirement.itemOutput(new ItemStack(Items.STONE, 4))),
                        List.of(), List.of(), 0, 1, false, false, false, Set.of());
                var receipts = new ArrayList<Boolean>();
                controller.submitRecipeCandidate(RuntimeTestFixtures.materialMatch(controller, recipe), receipts::add);
                assertThat(receipts).containsExactly(true);
                var lane = machine.active().getFirst();
                var paid = lane.ledger().state();
                var data = new CompoundTag();
                RecipeOutputDataProvider.INSTANCE.appendServerData(data, accessorFor(controller));
                assertThat(data.contains(RecipeOutputCodec.OUTPUT_KEY)).isTrue();
                assertThat(RecipeOutputCodec.read(data)).singleElement().satisfies(row -> {
                    var stack = ((MachineOutput.ItemOutput) row.output()).stack();
                    assertThat(stack.getItem()).isEqualTo(Items.STONE);
                    assertThat(stack.getCount()).isOne();
                    assertThat(row.amount()).isEqualTo(4L);
                    assertThat(row.output().chance()).isEqualTo(1F);
                });
                assertThat(machine.input().itemStorage().amount(0)).isZero();
                assertThat(lane.ledger().state()).isEqualTo(paid);
                assertThat(lane.tickCount()).isZero();
                assertThat(machine.output().itemStorage().amount(0)).isZero();
            } finally { LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(machine.level())); }
        }
    }

    @Test
    void emptyOutputsDoNotWriteTheKey() {
        MachineControllerBlockEntity controller = TestBootstrap.newController();

        CompoundTag data = new CompoundTag();
        RecipeOutputDataProvider.INSTANCE.appendServerData(data, accessorFor(controller));

        assertThat(data.contains(RecipeOutputCodec.OUTPUT_KEY)).isFalse();
        assertThat(RecipeOutputCodec.read(data)).isEmpty();
    }

    @Test
    void nonControllerTargetWritesNothing() {
        CompoundTag data = new CompoundTag();
        RecipeOutputDataProvider.INSTANCE.appendServerData(data, accessorFor(new Object()));

        assertThat(data.contains(RecipeOutputCodec.OUTPUT_KEY)).isFalse();
    }

    @Test
    void codecPreservesLongAggregatedAmounts() {
        CompoundTag data = new CompoundTag();
        RecipeOutputCodec.write(data, List.of(new MachineOutputAmount(
                new MachineOutput.ItemOutput(new ItemStack(Items.STONE, Integer.MAX_VALUE), 1F),
                Long.MAX_VALUE)));

        List<MachineOutputAmount> decoded = RecipeOutputCodec.read(data);
        assertThat(decoded).hasSize(1);
        assertThat(decoded.getFirst()).satisfies(output -> {
            assertThat(output.amount()).isEqualTo(Long.MAX_VALUE);
            assertThat(((MachineOutput.ItemOutput) output.output()).stack().getCount())
                    .isEqualTo(1);
        });
    }

    private static BlockAccessor accessorFor(Object target) {
        return (BlockAccessor) Proxy.newProxyInstance(
                BlockAccessor.class.getClassLoader(), new Class<?>[]{BlockAccessor.class},
                (proxy, method, args) -> {
                    if ("getTarget".equals(method.getName())) return target;
                    if ("getLevel".equals(method.getName())) return LevelStub.create(Map.of());
                    throw new UnsupportedOperationException(method.getName());
                });
    }
}
