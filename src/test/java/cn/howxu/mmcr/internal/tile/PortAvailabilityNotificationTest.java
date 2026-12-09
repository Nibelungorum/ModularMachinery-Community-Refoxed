package cn.howxu.mmcr.internal.tile;

import cn.howxu.mmcr.LevelStub;
import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.machine.definition.RecipeBehavior;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.internal.async.MachineAsyncCoordinator;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.runtime.ResourceAvailabilityNotifier.Reason;
import cn.howxu.mmcr.registry.ModBlocks;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RecipeTestMachine;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.transfer.item.ItemResource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** @author HowXu {@literal <dev@howxu.cn>} */
class PortAvailabilityNotificationTest {
    @BeforeAll static void bootstrap() throws Exception {
        TestBootstrap.bootstrapCapabilities();
        ConfigTestSupport.ensureServerConfigLoaded();
    }

    @Test void replacing_an_input_with_the_same_count_wakes_the_idle_factory() throws Exception {
        var previous = RecipeRegistry.dynamicSnapshot();
        try (var thread = ServerThreadTestScope.open()) {
            var cell = RecipeTestMachine.form("replacement_wake", 1, RecipeBehavior.defaults());
            try {
                var workers = new ArrayDeque<Runnable>();
                cell.installWorkers(MachineAsyncCoordinator.forTesting(workers::addLast));
                var recipe = cell.recipe("replacement_needs_gold", 3, RecipeTestMachine.item(Items.GOLD_INGOT));
                RecipeRegistry.replaceDynamic(Map.of(recipe.id(), recipe));
                cell.stock(Items.IRON_INGOT, 1);
                RuntimeTestFixtures.endLevelTick(cell.level()); // Flush the input before its first discovery round.
                RuntimeTestFixtures.runLevelTick(cell.level());
                cell.drain(workers);
                assertThat(cell.active()).isEmpty();
                assertThat(cell.input().itemStorage().amount(0)).isOne();

                cell.stock(Items.GOLD_INGOT, 1);
                RuntimeTestFixtures.endLevelTick(cell.level());
                RuntimeTestFixtures.runLevelTick(cell.level());
                cell.drain(workers);
                assertThat(cell.active()).singleElement().satisfies(lane -> assertThat(lane.recipe().id()).isEqualTo(recipe.id()));
                assertThat(cell.input().itemStorage().amount(0)).isZero();
            } finally { LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(cell.level())); }
        } finally { RecipeRegistry.replaceDynamic(previous); }
    }

    @Test void releasing_the_second_output_slot_reports_its_item_and_world_position() {
        var pos = new BlockPos(101, 20, 30);
        var output = new ExtendedItemBusBlockEntity(pos, ModBlocks.BLOCKS.get("extended_item_output_bus_basic").get().defaultBlockState());
        var resources = new ArrayList<Object>();
        var sources = new ArrayList<BlockPos>();
        var controller = new MachineControllerBlockEntity(pos.west(), ModBlocks.controllerFor(MMCR.id("test_cube")).get().defaultBlockState()) {
            @Override public void notifyResourceAvailability(Reason reason, Object resource, BlockPos source) {
                if (reason == Reason.OUTPUT_CAPACITY) {
                    resources.add(resource);
                    sources.add(source);
                }
            }
        };
        var level = LevelStub.createWithBlockEntities(List.of(controller, output));
        controller.setLevel(level);
        output.setLevel(level);
        output.linkControllerAppearance(controller.getBlockPos(), null);
        RuntimeTestFixtures.forceInsert(output.itemStorage(), 0, new ItemStack(Items.IRON_INGOT), 2, false);
        RuntimeTestFixtures.forceInsert(output.itemStorage(), 1, new ItemStack(Items.GOLD_INGOT), 2, false);
        output.flushStorageChanges();
        assertThat(resources).isEmpty();
        RuntimeTestFixtures.forceExtract(output.itemStorage(), 1, 1, false);
        output.flushStorageChanges();
        assertThat(resources).containsExactly(ItemResource.of(Items.GOLD_INGOT));
        assertThat(sources).containsExactly(pos);
    }
}
