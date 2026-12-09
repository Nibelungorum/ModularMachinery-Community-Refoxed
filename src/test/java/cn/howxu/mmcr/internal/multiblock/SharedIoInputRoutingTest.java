package cn.howxu.mmcr.internal.multiblock;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.plan.CapabilityResult;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.recipe.InputScope;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.recipe.RecipeInputPorts;
import cn.howxu.mmcr.internal.tile.ItemInputBusBlockEntity;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** A queued debit retains its physical input scope, not a worker-side inventory balance.
 * @author howxu <dev@howxu.cn>
 */
class SharedIoInputRoutingTest {
    private ServerThreadTestScope thread;
    private ServerLevel level;
    private MachineControllerBlockEntity first, second;
    private ItemInputBusBlockEntity privateBus, shared;

    @BeforeAll static void bootstrap() throws Exception {
        TestBootstrap.bootstrap();
        TestBootstrap.bootstrapCapabilities();
        ConfigTestSupport.ensureServerConfigLoaded();
    }

    @BeforeEach void form() throws Exception {
        thread = ServerThreadTestScope.open();
        privateBus = RuntimeTestFixtures.itemInput(BlockPos.ZERO.west());
        shared = RuntimeTestFixtures.itemInput(BlockPos.ZERO.east());
        first = RuntimeTestFixtures.formedController(new DynamicMachine(MMCR.id("routed_first"), "routed",
                RuntimeTestFixtures.portPattern(privateBus, shared)), privateBus, shared);
        level = (ServerLevel) first.getLevel();
        second = RuntimeTestFixtures.formNeighbor(first, MMCR.id("routed_second"), BlockPos.ZERO.east(2), shared);
        privateBus.setInputIsolated(true);
        shared.setInputIsolated(true);
        assertThat(StructureClaimRegistry.get(level).sharedPortsOf(first.getBlockPos())).containsExactly(shared.getBlockPos());
        RuntimeTestFixtures.setItem(privateBus.itemStorage(), 0, new ItemStack(Items.IRON_INGOT), 10);
        RuntimeTestFixtures.setItem(shared.itemStorage(), 0, new ItemStack(Items.IRON_INGOT), 2);
    }

    @AfterEach void close() throws Exception {
        try { if (level != null) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level)); }
        finally { thread.close(); }
    }

    private RecipeInputPorts.Debit debit(MachineControllerBlockEntity controller, ItemInputBusBlockEntity source) {
        return controller.componentRuntime().recipeInputPorts().bind(controller,
                new ItemRequirement(IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 2, ItemStack.EMPTY), 7, 1,
                new InputScope(InputScope.Kind.ISOLATED, List.of(source.getBlockPos())));
    }

    @Test void two_owners_spend_one_physical_source_not_two_snapshots_or_the_private_bus() {
        var receipts = new ArrayList<CapabilityResult>();
        for (var owner : List.of(second, first)) {
            var request = debit(owner, shared);
            assertThat(request.canPay()).isTrue();
            request.submit(() -> true, receipts::add);
        }
        assertThat(receipts).isEmpty();
        assertThat(shared.itemStorage().amount(0)).isEqualTo(2);
        assertThat(SharedIoCoordinator.get(level).settle(level)).isEqualTo(2);
        assertThat(receipts).extracting(CapabilityResult::success).containsExactly(true, false);
        assertThat(receipts.getLast().status().reason()).isEqualTo(BuiltinFailureReasons.MISSING_INPUT);
        assertThat(privateBus.itemStorage().amount(0)).isEqualTo(10);
        assertThat(shared.itemStorage().amount(0)).isZero();
    }

    @Test void external_extraction_after_submission_cannot_rebase_onto_the_wrong_scope() {
        var request = debit(first, shared);
        var receipts = new ArrayList<CapabilityResult>();
        request.submit(() -> true, receipts::add);
        assertThat(receipts).isEmpty();
        assertThat(RuntimeTestFixtures.extractItem(shared.itemStorage(), 0, 1, false).getCount()).isOne();
        SharedIoCoordinator.get(level).settle(level);
        assertThat(receipts).extracting(CapabilityResult::success).containsExactly(false);
        assertThat(privateBus.itemStorage().amount(0)).isEqualTo(10);
        assertThat(shared.itemStorage().amount(0)).isOne();
        assertThat(RuntimeTestFixtures.insertItem(shared.itemStorage(), 0, new ItemStack(Items.IRON_INGOT), false).isEmpty()).isTrue();
        request.submit(() -> true, receipts::add);
        SharedIoCoordinator.get(level).settle(level);
        assertThat(receipts).extracting(CapabilityResult::success).containsExactly(false, true);
        assertThat(shared.itemStorage().amount(0)).isZero();
        assertThat(privateBus.itemStorage().amount(0)).isEqualTo(10);
    }

    @Test void private_isolated_group_settles_directly_while_the_shared_debit_is_in_flight() {
        var waiting = new ArrayList<CapabilityResult>();
        var paid = new ArrayList<CapabilityResult>();
        debit(second, shared).submit(() -> true, waiting::add);
        debit(first, privateBus).submit(() -> true, paid::add);
        assertThat(waiting).isEmpty();
        assertThat(paid).extracting(CapabilityResult::success).containsExactly(true);
        assertThat(privateBus.itemStorage().amount(0)).isEqualTo(8);
        assertThat(shared.itemStorage().amount(0)).isEqualTo(2);
        SharedIoCoordinator.get(level).settle(level);
        assertThat(waiting).extracting(CapabilityResult::success).containsExactly(true);
        assertThat(shared.itemStorage().amount(0)).isZero();
    }
}
