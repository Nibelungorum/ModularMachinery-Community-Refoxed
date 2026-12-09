package cn.howxu.mmcr.internal.tile;

import cn.howxu.mmcr.internal.storage.LongResourceStorage;
import cn.howxu.mmcr.api.capability.storage.ResourceStorage;
import net.neoforged.neoforge.transfer.item.ItemResource;
import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.machine.BlockArray;
import cn.howxu.mmcr.api.machine.BlockPredicate;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.machine.MachineControllerSpec;
import cn.howxu.mmcr.api.recipe.MachineComponent;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.helper.ProcessingComponent;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.config.ServerConfig;
import cn.howxu.mmcr.internal.async.MachineAsyncCoordinator;
import cn.howxu.mmcr.internal.block.MachineControllerBlock;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.event.StructureDirtyEvents;
import cn.howxu.mmcr.internal.multiblock.SharedIoCoordinator;

import cn.howxu.mmcr.registry.ModBlocks;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RecipeTestSupport;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.event.level.block.BreakBlockEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static cn.howxu.mmcr.test.RuntimeTestFixtures.craftingRuntime;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Level settlement boundaries, late structure events and faulty presentation sources.
 * @author howxu <dev@howxu.cn>
 */
class ControllerExecutionBoundaryTest {
    private static final long TICK_ENERGY = 7L;
    private ServerLevel level;
    private ServerThreadTestScope serverThreadScope;
    private int previousBudget;

    @BeforeAll static void bootstrap() throws Exception {
        TestBootstrap.bootstrap();
        TestBootstrap.bootstrapCapabilities();
    }

    @BeforeEach void setup() throws Exception {
        serverThreadScope = ServerThreadTestScope.open();
        ConfigTestSupport.ensureServerConfigLoaded();
        previousBudget = ServerConfig.asyncSharedIoRequestsPerLevelTick();
        setBudget(16);
    }

    @AfterEach void cleanup() throws Exception {
        try {
            if (level != null) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
            setBudget(previousBudget);
        } finally { serverThreadScope.close(); }
    }

    @ParameterizedTest @ValueSource(ints = {1, 2})
    void fixed_be_order_never_pays_and_repeated_post_cannot_spend_the_shared_budget_again(int budget) {
        var input = RuntimeTestFixtures.energyInput(BlockPos.ZERO.east());
        var first = firstController(input);
        var second = RuntimeTestFixtures.formNeighbor(first, MMCR.id("boundary_second"), BlockPos.ZERO.east(2), input);
        assertThat(first.resourceDomain()).isEqualTo(second.resourceDomain());
        var receipts = new ArrayList<Boolean>();
        for (var owner : List.of(first, second)) owner.submitRecipeCandidate(RuntimeTestFixtures.materialMatch(owner, energyRecipe(owner)), receipts::add);
        SharedIoCoordinator.get(level).settle(level);
        assertThat(receipts).containsExactly(true, true);
        setBudget(budget);
        for (int tick = 1; tick <= 6; tick++) {
            RuntimeTestFixtures.beginLevelTick(level, true);
            StructureCheckSchedule.dispatchLevelTick(level);
            long before = input.energyStorage().getAmountAsLong();
            for (int repeat = 0; repeat < 2; repeat++) { first.serverTick(); second.serverTick(); }
            assertThat(input.energyStorage().getAmountAsLong()).isEqualTo(before);
            RuntimeTestFixtures.endLevelTick(level);
            RuntimeTestFixtures.endLevelTick(level);
            assertThat(input.energyStorage().getAmountAsLong()).isEqualTo(1_000L - (long) tick * budget * TICK_ENERGY);
            assertThat(craftingRuntime(first).tickCount()).isEqualTo(budget == 2 ? tick : (tick + 1) / 2);
            assertThat(craftingRuntime(second).tickCount()).isEqualTo(budget == 2 ? tick : tick / 2);
        }
    }

    @Test void one_budget_preserves_actual_fifo_across_independent_physical_groups() {
        var a = RuntimeTestFixtures.energyInput(BlockPos.ZERO.east());
        var b = RuntimeTestFixtures.energyInput(BlockPos.ZERO.east(11));
        var first = firstController(a);
        var next = RuntimeTestFixtures.formNeighbor(first, MMCR.id("boundary_a2"), BlockPos.ZERO.east(2), a);
        var third = RuntimeTestFixtures.formNeighbor(first, MMCR.id("boundary_b1"), BlockPos.ZERO.east(10), b);
        var last = RuntimeTestFixtures.formNeighbor(first, MMCR.id("boundary_b2"), BlockPos.ZERO.east(12), b);
        assertThat(first.resourceDomain()).isNotEqualTo(third.resourceDomain());
        b.energyStorage().setAmount(1_000L);
        var order = List.of(third, first, last, next);
        var receipts = new ArrayList<Boolean>();
        for (var owner : order) owner.submitRecipeCandidate(RuntimeTestFixtures.materialMatch(owner, energyRecipe(owner)), receipts::add);
        SharedIoCoordinator.get(level).settle(level);
        assertThat(receipts).containsExactly(true, true, true, true);
        setBudget(1);
        for (int n = 0; n < 8; n++) {
            RuntimeTestFixtures.beginLevelTick(level, true);
            for (var owner : order.reversed()) owner.serverTick();
            RuntimeTestFixtures.endLevelTick(level);
            RuntimeTestFixtures.endLevelTick(level);
            for (int i = 0; i < order.size(); i++) {
                assertThat(craftingRuntime(order.get(i)).tickCount()).isEqualTo((n + 4 - i) / 4);
            }
            assertThat(a.energyStorage().getAmountAsLong()).isEqualTo(1_000L - ((n + 1) / 2) * TICK_ENERGY);
            assertThat(b.energyStorage().getAmountAsLong()).isEqualTo(1_000L - ((n + 2) / 2) * TICK_ENERGY);
        }
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void rotating_a_formed_controller_cannot_charge_the_previous_topology_while_waiting_for_a_worker(boolean late) throws Exception {
        var input = RuntimeTestFixtures.energyInput(BlockPos.ZERO.east());
        var owner = firstController(input);
        var receipts = new ArrayList<Boolean>();
        owner.submitRecipeCandidate(RuntimeTestFixtures.materialMatch(owner, energyRecipe(owner)), receipts::add);
        assertThat(receipts).containsExactly(true);
        installAsync(level, MachineAsyncCoordinator.forTesting(new ArrayDeque<Runnable>()::addLast));
        RuntimeTestFixtures.beginLevelTick(level, true);
        if (late) StructureCheckSchedule.dispatchLevelTick(level);
        var state = owner.getBlockState();
        owner.setBlockState(state.setValue(MachineControllerBlock.FACING, state.getValue(MachineControllerBlock.FACING).getOpposite()));
        RuntimeTestFixtures.endLevelTick(level);
        assertThat(input.energyStorage().getAmountAsLong()).isEqualTo(1_000L);
        assertThat(owner.currentStructureSnapshot().formed()).isFalse();
    }

    @Test void a_paid_start_in_post_does_not_charge_the_first_fe_tick_until_the_next_game_time() {
        var input = RuntimeTestFixtures.energyInput(BlockPos.ZERO.east());
        var first = firstController(input);
        var second = RuntimeTestFixtures.formNeighbor(first, MMCR.id("boundary_start"), BlockPos.ZERO.east(2), input);
        var receipts = new ArrayList<Boolean>();
        for (var owner : List.of(first, second)) owner.submitRecipeCandidate(RuntimeTestFixtures.materialMatch(owner, energyRecipe(owner)), receipts::add);
        assertThat(receipts).isEmpty();
        RuntimeTestFixtures.beginLevelTick(level, true);
        first.serverTick();
        second.serverTick();
        assertThat(receipts).isEmpty();
        RuntimeTestFixtures.endLevelTick(level);
        RuntimeTestFixtures.endLevelTick(level);
        assertThat(receipts).containsExactly(true, true);
        assertThat(craftingRuntime(first).tickCount()).isZero();
        assertThat(craftingRuntime(second).tickCount()).isZero();
        assertThat(input.energyStorage().getAmountAsLong()).isEqualTo(1_000L);
        RuntimeTestFixtures.beginLevelTick(level, true);
        RuntimeTestFixtures.endLevelTick(level);
        assertThat(craftingRuntime(first).tickCount()).isOne();
        assertThat(craftingRuntime(second).tickCount()).isOne();
        assertThat(input.energyStorage().getAmountAsLong()).isEqualTo(986L);
    }

    @Test void an_unsettled_start_survives_frozen_posts_without_a_fallback_driver() {
        var input = RuntimeTestFixtures.energyInput(BlockPos.ZERO.east());
        var first = firstController(input);
        RuntimeTestFixtures.formNeighbor(first, MMCR.id("boundary_frozen"), BlockPos.ZERO.east(2), input);
        var receipts = new ArrayList<Boolean>();
        first.submitRecipeCandidate(RuntimeTestFixtures.materialMatch(first, energyRecipe(first)), receipts::add);
        RuntimeTestFixtures.beginLevelTick(level, false);
        long frozen = level.getGameTime();
        for (int i = 0; i < 3; i++) { first.serverTick(); RuntimeTestFixtures.endLevelTick(level); }
        assertThat(receipts).isEmpty();
        assertThat(level.getGameTime()).isEqualTo(frozen);
        assertThat(craftingRuntime(first).active()).isFalse();
        assertThat(input.energyStorage().getAmountAsLong()).isEqualTo(1_000L);
        RuntimeTestFixtures.beginLevelTick(level, true);
        RuntimeTestFixtures.endLevelTick(level);
        assertThat(receipts).containsExactly(true);
        assertThat(craftingRuntime(first).tickCount()).isZero();
        RuntimeTestFixtures.beginLevelTick(level, true);
        RuntimeTestFixtures.endLevelTick(level);
        assertThat(craftingRuntime(first).tickCount()).isOne();
        assertThat(input.energyStorage().getAmountAsLong()).isEqualTo(993L);
    }

    @ParameterizedTest @CsvSource({"unrelated,false,false", "destroyed,false,false", "unrelated,true,false", "cancelled,true,false",
            "still-matches,true,false", "destroyed,true,false", "unrelated,true,true", "cancelled,true,true", "still-matches,true,true", "destroyed,true,true"})
    void a_block_event_and_its_actual_write_may_follow_structure_dispatch(String change, boolean late, boolean atDelivery) throws Exception {
        var id = MMCR.id("shell_before_output");
        var input = RuntimeTestFixtures.energyInput(BlockPos.ZERO.east());
        var output = RuntimeTestFixtures.itemOutput(BlockPos.ZERO.west());
        var shell = BlockPos.ZERO.above();
        var machine = new DynamicMachine(id, "shell before output", new BlockArray(Map.of(input.getBlockPos(),
                new BlockPredicate.OfBlock(input.getBlockState().getBlock()), output.getBlockPos(), new BlockPredicate.OfBlock(output.getBlockState().getBlock()),
                shell, new BlockPredicate.AnyOf(List.of(new BlockPredicate.OfBlock(Blocks.SAND), new BlockPredicate.OfBlock(Blocks.RED_SAND))))));
        var controller = RuntimeTestFixtures.formedController(machine, input, output);
        level = (ServerLevel) controller.getLevel();
        var unrelated = shell.above(10);
        level.setBlock(unrelated, Blocks.STONE.defaultBlockState(), 3);
        var workers = new ArrayDeque<Runnable>();
        installAsync(level, MachineAsyncCoordinator.forTesting(workers::addLast));
        long due = controller.structureWorkSnapshotForTesting().nextCheckTick();
        // No process exists yet. Align admission with the tick just before the periodic safety sample.
        while (level.getGameTime() + 1 < due) RuntimeTestFixtures.advanceGameTime(level);
        input.energyStorage().setAmount(100L);
        var recipe = RecipeTestSupport.create(MMCR.id("last_tick_output"), id, 2,
                List.of(new EnergyRequirement(TICK_ENERGY)), List.of(new ItemStack(Items.GOLD_INGOT)));
        var receipts = new ArrayList<Boolean>();
        controller.submitRecipeCandidate(RuntimeTestFixtures.materialMatch(controller, recipe), receipts::add);
        assertThat(receipts).containsExactly(true);
        var lane = craftingRuntime(controller);
        var paid = lane.activeRecipe();
        RuntimeTestFixtures.beginLevelTick(level, true);
        StructureCheckSchedule.dispatchLevelTick(level);
        assertThat(controller.structureScanCursorForTesting()).isZero();
        assertThat(workers).as("periodic structure sample has not returned").isNotEmpty();
        RuntimeTestFixtures.endLevelTick(level);
        assertThat(lane.tickCount()).isOne();
        assertThat(input.energyStorage().getAmountAsLong()).isEqualTo(93);
        if (atDelivery) {
            RuntimeTestFixtures.beginLevelTick(level, true);
            RuntimeTestFixtures.endLevelTick(level);
            assertThat(lane.finishPending()).isTrue();
            assertThat(input.energyStorage().getAmountAsLong()).isEqualTo(86);
        }
        assertThat(output.itemStorage().amount(0)).isZero();
        RuntimeTestFixtures.beginLevelTick(level, true);
        if (late) StructureCheckSchedule.dispatchLevelTick(level);
        var target = change.equals("unrelated") ? unrelated : shell;
        var old = level.getBlockState(target);
        var event = new BreakBlockEvent(level, target, old, null);
        StructureDirtyEvents.onBlockBroken(event); // Miner publishes before changing the world; another listener may cancel.
        if (change.equals("cancelled")) event.setCanceled(true);
        if (!event.isCanceled()) level.setBlock(target, change.equals("still-matches")
                ? (old.is(Blocks.SAND) ? Blocks.RED_SAND : Blocks.SAND).defaultBlockState() : Blocks.AIR.defaultBlockState(), 3);
        if (!late) StructureCheckSchedule.dispatchLevelTick(level);
        controller.serverTick();
        RuntimeTestFixtures.endLevelTick(level);
        RuntimeTestFixtures.endLevelTick(level);
        boolean destroyed = change.equals("destroyed");
        assertThat(input.energyStorage().getAmountAsLong()).as("balance after event and actual write").isEqualTo(destroyed && !atDelivery ? 93 : 86);
        assertThat(output.itemStorage().amount(0)).as("delivery after event and actual write").isEqualTo(!destroyed && atDelivery ? 1 : 0);
        if (!destroyed && !atDelivery) assertThat(lane.activeRecipe()).isSameAs(paid);
        // Publish the previously held sample too: it must neither revive a broken shell nor drop an intact batch.
        while (!workers.isEmpty()) workers.removeFirst().run();
        RuntimeTestFixtures.beginLevelTick(level, true);
        RuntimeTestFixtures.endLevelTick(level);
        assertThat(output.itemStorage().amount(0)).isEqualTo(destroyed ? 0 : 1);
        assertThat(controller.currentStructureSnapshot().formed()).isEqualTo(!destroyed);
        assertThat(lane.active()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"clear-machine", "replace-machine", "unform"})
    void setters_mutate_structure_without_reading_a_permanently_faulty_storage(String operation) throws Exception {
        Identifier machineId = MMCR.id("faulty_setter_" + operation.replace('-', '_'));
        RuntimeTestFixtures.registerRecipePool(machineId);
        TestBootstrap.bindControllerForTesting(machineId);
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controllerEntity(machineId, BlockPos.ZERO,
                ModBlocks.controllerFor(machineId).get().defaultBlockState().setValue(MachineControllerBlock.FACING, Direction.SOUTH));
        FaultyStorageInputBus input = new FaultyStorageInputBus(new BlockPos(1, 0, 0));
        DynamicMachine machine = new DynamicMachine(machineId, "faulty setter",
                new BlockArray(Map.of(input.getBlockPos(), new BlockPredicate.OfBlock(input.getBlockState().getBlock()))),
                MachineControllerSpec.defaultsFor(machineId));
        RuntimeTestFixtures.formStructureWithComponents(controller, machine, input);
        level = (ServerLevel) controller.getLevel();
        controller.componentRuntime().replaceComponents(List.of(new ProcessingComponent(new MachineComponent(input.kind(), input.ioType()), input,
                input.getBlockPos(), input.getBlockPos(), (String) null)));
        controller.componentRuntime().replaceModifiers(Map.of("old-modifier", List.of()));
        RuntimeTestFixtures.republish(controller);
        var before = controller.runtimeSnapshot();
        assertThat(before.capabilityPresentations()).isNotEmpty();
        assertThat(before.linkedPortPositions()).contains(input.getBlockPos());
        assertThat(input.linkedControllerPositions()).contains(controller.getBlockPos());
        assertThat(controller.currentRecipePoolId()).isEqualTo(machineId);
        long lifecycle = controller.lifecycleEpoch();
        Identifier replacementId = MMCR.id("faulty_setter_replacement");
        RuntimeTestFixtures.registerRecipePool(replacementId);
        DynamicMachine replacement = new DynamicMachine(replacementId, "replacement", machine.pattern(),
                MachineControllerSpec.defaultsFor(replacementId));
        input.broken = true;
        controller.componentRuntime().markCapabilitySourceChanged(input.getBlockPos());
        assertThatThrownBy(controller::runtimeSnapshot).isInstanceOf(IllegalStateException.class)
                .hasMessage("broken setter storage");
        int reads = input.failedReads;

        assertThatCode(() -> {
            switch (operation) {
                case "clear-machine" -> controller.setMachine(null);
                case "replace-machine" -> controller.setMachine(replacement);
                case "unform" -> controller.setFormed(false);
                default -> throw new AssertionError(operation);
            }
        }).doesNotThrowAnyException();

        assertThat(input.failedReads).isEqualTo(reads);
        assertThat(input.broken).isTrue();
        var structure = controller.currentStructureSnapshot();
        assertThat(structure.configuredMachine()).isSameAs(operation.equals("clear-machine") ? null
                : operation.equals("replace-machine") ? replacement : machine);
        assertThat(structure.formed()).isEqualTo(!operation.equals("unform"));
        assertThat(structure.version()).isGreaterThan(before.structure().version());
        assertThat(controller.lifecycleEpoch()).isEqualTo(lifecycle + (operation.equals("unform") ? 0L : 1L));
        assertThat(controller.componentRuntime().linkedPortPositions()).isEqualTo(before.linkedPortPositions());
        assertThat(input.linkedControllerPositions()).contains(controller.getBlockPos());
        assertThat(controller.componentRuntime().components()).singleElement()
                .satisfies(component -> assertThat(component.getContainer()).isSameAs(input));
        if (!operation.equals("unform")) {
            assertThat(controller.componentRuntime().foundModifiers()).isEmpty();
            assertThat(controller.componentRuntime().modifierVersion()).isGreaterThan(before.modifierVersion());
            assertThat(controller.componentRuntime().foundLevels()).isEmpty();
        }
        assertThat(controller.currentRecipePoolId()).isEqualTo(machineId);
        assertThat(input.failedReads).isEqualTo(reads);
        assertThatThrownBy(controller::runtimeSnapshot).isInstanceOf(IllegalStateException.class);
        input.broken = false;
        var recovered = controller.runtimeSnapshot();
        assertThat(recovered.structure()).isEqualTo(structure);
        assertThat(recovered.crafting().structureVersion()).isEqualTo(structure.version());
        assertThat(before.structure().formed()).isTrue();
        assertThat(before.structure().configuredMachine()).isSameAs(machine);
    }

    private MachineControllerBlockEntity firstController(EnergyInputHatchBlockEntity input) {
        var first = RuntimeTestFixtures.formedController(new DynamicMachine(MMCR.id("boundary_first"), "boundary",
                RuntimeTestFixtures.portPattern(input)), input);
        level = (ServerLevel) first.getLevel();
        input.energyStorage().setAmount(1_000L);
        return first;
    }

    private MachineRecipe energyRecipe(MachineControllerBlockEntity owner) {
        return RecipeTestSupport.create(owner.currentRecipePoolId().withSuffix("_fe"), owner.currentRecipePoolId(), 40,
                List.of(new EnergyRequirement(TICK_ENERGY)), List.of());
    }

    private static void setBudget(int budget) {
        ServerConfig.ASYNC_SHARED_IO_REQUESTS_PER_LEVEL_TICK.clearCache();
        ServerConfig.ASYNC_SHARED_IO_REQUESTS_PER_LEVEL_TICK.set(budget);
    }

    @SuppressWarnings("unchecked")
    private static void installAsync(ServerLevel level, MachineAsyncCoordinator coordinator) throws ReflectiveOperationException {
        Field field = MachineAsyncCoordinator.class.getDeclaredField("COORDINATORS");
        field.setAccessible(true);
        ((Map<ServerLevel, MachineAsyncCoordinator>) field.get(null)).put(level, coordinator);
    }

    /** Storage remains broken throughout configuration mutation. @author howxu <dev@howxu.cn> */
    private static final class FaultyStorageInputBus extends ItemInputBusBlockEntity {
        private boolean broken;
        private int failedReads;
        private final ResourceStorage<ItemResource> storage = new LongResourceStorage<>(ItemResource.class, 1, 64L, ItemResource::isEmpty, null) {
            @Override public ItemResource resource(int slot) {
                if (broken) {
                    failedReads++;
                    throw new IllegalStateException("broken setter storage");
                }
                return super.resource(slot);
            }
        };

        private FaultyStorageInputBus(BlockPos pos) {
            super(pos, ModBlocks.BLOCKS.get("item_input_bus").get().defaultBlockState());
            RuntimeTestFixtures.setItem(storage, 0, new ItemStack(Items.IRON_INGOT), 1L);
        }

        @Override public ResourceStorage<ItemResource> itemStorage() { return storage; }
    }
}
