package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.api.capability.storage.ResourceStorage;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.TagValueOutput;
import cn.howxu.mmcr.internal.storage.LongResourceStorage;
import net.neoforged.neoforge.transfer.item.ItemResource;
import cn.howxu.mmcr.LevelStub;
import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.machine.BlockArray;
import cn.howxu.mmcr.api.machine.BlockPredicate;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.machine.MachineRegistry;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.internal.block.MachineControllerBlock;
import cn.howxu.mmcr.internal.capability.ItemBusCapability;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.runtime.PatternStartReservation;

import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.registry.ModBlocks;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import cn.howxu.mmcr.util.IOType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.howxu.mmcr.test.RuntimeTestFixtures.craftingRuntime;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.runLevelTick;
import static org.assertj.core.api.Assertions.assertThat;

/** Real remembered candidates retain externally paid provenance across save/load.
 * @author howxu <dev@howxu.cn>
 */
class MachineRecipeThreadTest {
    private final List<ServerLevel> levels = new ArrayList<>();
    private Map<Identifier, MachineRecipe> previous;
    private ServerThreadTestScope thread;

    @BeforeAll static void bootstrap() throws Exception {
        TestBootstrap.bootstrap();
        TestBootstrap.bootstrapCapabilities();
    }

    @BeforeEach void setup() throws Exception {
        thread = ServerThreadTestScope.open();
        ConfigTestSupport.ensureServerConfigLoaded();
        previous = RecipeRegistry.dynamicSnapshot();
    }

    @AfterEach void cleanup() throws Exception {
        try {
            for (var level : levels) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
            RecipeRegistry.replaceDynamic(previous);
        } finally { thread.close(); }
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void restored_pattern_memory_is_a_real_candidate_but_never_an_automatic_restart(boolean saveBeforeMemoryUpdate) throws Exception {
        var port = RuntimeTestFixtures.itemInput(BlockPos.ZERO.east());
        var id = MMCR.id("normal_pattern_memory");
        var machine = new DynamicMachine(id, "memory", RuntimeTestFixtures.portPattern(port));
        var original = RuntimeTestFixtures.formedController(machine, port);
        var level = world(original);
        var recipe = recipe(id, 1);
        RecipeRegistry.replaceDynamic(Map.of(recipe.id(), recipe));
        var escrow = new LongResourceStorage<>(ItemResource.class, 1, 64L, ItemResource::isEmpty, null);
        RuntimeTestFixtures.setItem(escrow, 0, new ItemStack(Items.IRON_INGOT), 2);
        try (var start = request(original, port.getBlockPos(), recipe, escrow)) {
            assertThat(start.recipeSelection()).isEqualTo(PatternStartReservation.RecipeSelection.CATALOG);
            assertThat(start.commit()).isTrue();
        }
        assertThat(escrow.amount(0)).isOne();
        assertThat(craftingRuntime(original).requiresPatternRequest()).isTrue();
        var memory = new CompoundTag();
        var memoryOutput = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        attachedThread(original).savePatternMemory(memoryOutput);
        memory.merge(memoryOutput.buildResult());
        assertThat(memory.contains("recipe")).isTrue();
        var saved = new CompoundTag();
        RuntimeTestFixtures.save(craftingRuntime(original), saved, level.registryAccess());
        original.onChunkUnloaded();

        var local = RuntimeTestFixtures.itemInput(port.getBlockPos());
        var restored = RuntimeTestFixtures.formedController(machine, local);
        var fresh = world(restored);
        if (saveBeforeMemoryUpdate) memory.putBoolean("requires_pattern_request", false);
        var slot = attachedThread(restored);
        slot.loadPatternMemory(RuntimeTestFixtures.input(memory, fresh.registryAccess()));
        var lane = craftingRuntime(restored);
        lane.load(RuntimeTestFixtures.input(saved, fresh.registryAccess()), restored.resourceDomain());
        lane.rebindCurrentVersions();
        assertThat(lane.requiresPatternRequest()).isTrue();
        assertThat(slot.cachedPatternRecipe(recipe.id())).isSameAs(recipe);
        // Direct continuation could pay from this local iron, but the external request did not authorize it.
        RuntimeTestFixtures.setItem(local.itemStorage(), 0, new ItemStack(Items.IRON_INGOT), 1);
        runLevelTick(fresh);
        assertThat(lane.tickCount()).isOne();
        runLevelTick(fresh);
        RuntimeTestFixtures.endLevelTick(fresh);
        assertThat(lane.active()).isFalse();
        assertThat(lane.ledger().state().outputPaid()).isTrue();
        assertThat(local.itemStorage().amount(0)).isOne();
        assertThat(escrow.amount(0)).isOne();

        var equivalent = recipe(id, 1);
        RecipeRegistry.replaceDynamic(Map.of(equivalent.id(), equivalent));
        assertThat(slot.cachedPatternRecipe(recipe.id())).isSameAs(RecipeRegistry.catalogForPool(id).recipes().stream()
                .filter(candidate -> candidate.id().equals(recipe.id())).findFirst().orElseThrow());
        var changed = recipe(id, 2);
        RecipeRegistry.replaceDynamic(Map.of(changed.id(), changed));
        assertThat(slot.cachedPatternRecipe(recipe.id())).isNull();
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void cold_controller_preserves_pending_memory_until_real_topology_then_uses_last_recipe(boolean missingPortChunk) throws Exception {
        var id = MMCR.id("test_cube");
        var source = RuntimeTestFixtures.itemInput(new BlockPos(16, 0, 0));
        var machine = new DynamicMachine(id, "machine.mmcr.test_cube", new BlockArray(Map.of(
                new BlockPos(1, 0, 0), new BlockPredicate.OfBlock(source.getBlockState().getBlock()))));
        MachineRegistry.clearForTesting();
        try {
            MachineRegistry.register(machine);
            var original = RuntimeTestFixtures.controllerEntity(id, new BlockPos(15, 0, 0),
                    ModBlocks.controllerFor(id).get().defaultBlockState().setValue(MachineControllerBlock.FACING, Direction.SOUTH));
            RuntimeTestFixtures.formStructureWithComponents(original, machine, source);
            var level = world(original);
            var recipe = recipe(id, 2);
            RecipeRegistry.replaceDynamic(Map.of(recipe.id(), recipe));
            var escrow = new LongResourceStorage<>(ItemResource.class, 1, 64L, ItemResource::isEmpty, null);
            RuntimeTestFixtures.setItem(escrow, 0, new ItemStack(Items.IRON_INGOT), 1L);
            try (var start = request(original, source.getBlockPos(), recipe, escrow)) {
                assertThat(start.recipeSelection()).isEqualTo(PatternStartReservation.RecipeSelection.CATALOG);
                assertThat(start.commit()).isTrue();
            }
            assertThat(escrow.amount(0)).isZero();
            finishTwoTicks(original, level);
            var saved = original.saveWithFullMetadata(level.registryAccess());
            var memory = saved.getCompoundOrEmpty("normal_pattern_memory").copy();
            assertThat(memory.contains("recipe")).isTrue();
            original.onChunkUnloaded();
            original.setRemoved();

            var cold = RuntimeTestFixtures.controllerEntity(id, original.getBlockPos(), original.getBlockState());
            RuntimeTestFixtures.replaceBlockEntity(original, cold);
            // No setMachine: this is the real new-BE order, before block-identity discovery.
            cold.loadWithComponents(RuntimeTestFixtures.input(saved.copy(), level.registryAccess()));
            cold.loadWithComponents(RuntimeTestFixtures.input(saved.copy(), level.registryAccess()));
            assertThat(cold.currentStructureSnapshot().configuredMachine()).isNull();
            assertThat(cold.saveWithFullMetadata(level.registryAccess()).getCompoundOrEmpty("normal_pattern_memory")).isEqualTo(memory);
            var observations = new SoftAssertions();
            if (missingPortChunk) RuntimeTestFixtures.setLoadedChunks(level, Set.of(LevelStub.chunkKey(0, 0)));
            cold.onLoad();
            runLevelTick(level);
            assertThat(cold.currentStructureSnapshot().configuredMachine()).isNotNull();
            for (int query = 0; missingPortChunk && query < 3; query++) {
                assertThat(cold.runtimeRestorationComplete()).isFalse();
                assertThat(cold.runtimeSnapshot().structure().configuredMachine().registryName()).isEqualTo(id);
                assertThat(cold.currentRuntimeSnapshot().structure().configuredMachine().registryName()).isEqualTo(id);
                assertThat(cold.currentRecipePoolId()).isEqualTo(recipe.recipePoolId());
                assertThat(craftingRuntime(cold).active()).isFalse();
                observations.assertThat(cold.saveWithFullMetadata(level.registryAccess()).getCompoundOrEmpty("normal_pattern_memory"))
                        .as("cold memory before the port chunk is available").isEqualTo(memory);
            }
            if (missingPortChunk) {
                RuntimeTestFixtures.setLoadedChunks(level, Set.of(LevelStub.chunkKey(0, 0), LevelStub.chunkKey(1, 0)));
                cold.requestImmediateStructureCheck();
            }
            for (int step = 0; step < 32 && !cold.runtimeRestorationComplete(); step++) runLevelTick(level);
            assertThat(cold.runtimeRestorationComplete()).isTrue();
            observations.assertThat(attachedThread(cold).cachedPatternRecipe(recipe.id())).isSameAs(RecipeRegistry.getRecipe(recipe.id()));
            for (int step = 0; step < 4; step++) runLevelTick(level);
            assertThat(craftingRuntime(cold).active()).isFalse();
            RuntimeTestFixtures.setItem(escrow, 0, new ItemStack(Items.IRON_INGOT), 1L);
            try (var start = request(cold, source.getBlockPos(), recipe, escrow)) {
                observations.assertThat(start.recipeSelection()).as("selection for the actual new request")
                        .isEqualTo(PatternStartReservation.RecipeSelection.LAST_RECIPE);
                assertThat(start.commit()).isTrue();
            }
            assertThat(escrow.amount(0)).isZero();
            finishTwoTicks(cold, level);
            for (int step = 0; step < 4; step++) runLevelTick(level);
            assertThat(craftingRuntime(cold).active()).isFalse();
            assertThat(source.itemStorage().amount(0)).isZero();
            assertThat(escrow.amount(0)).isZero();
            observations.assertAll();
        } finally {
            MachineRegistry.clearForTesting();
            MachineRegistry.restoreStartupForTesting();
        }
    }

    private ServerLevel world(MachineControllerBlockEntity owner) {
        var level = (ServerLevel) owner.getLevel();
        levels.add(level);
        return level;
    }

    private static PatternStartReservation request(MachineControllerBlockEntity owner, BlockPos source, MachineRecipe recipe, ResourceStorage<ItemResource> escrow) {
        return owner.reserveExactPatternStart(source, recipe.id(), List.of(), 1L, List.of(new ItemBusCapability(escrow, IOType.INPUT)));
    }

    private static void finishTwoTicks(MachineControllerBlockEntity owner, ServerLevel level) {
        var lane = craftingRuntime(owner);
        runLevelTick(level);
        runLevelTick(level);
        assertThat(lane.tickCount()).isEqualTo(2);
        assertThat(lane.active()).isTrue();
        runLevelTick(level);
        assertThat(lane.active()).isFalse();
        assertThat(lane.ledger().state().finalTickPaid()).isTrue();
        assertThat(lane.ledger().state().outputPaid()).isTrue();
    }

    private static MachineRecipeThread attachedThread(MachineControllerBlockEntity owner) throws ReflectiveOperationException {
        var field = MachineControllerBlockEntity.class.getDeclaredField("normalRecipeThread");
        field.setAccessible(true);
        return (MachineRecipeThread) field.get(owner);
    }

    private static MachineRecipe recipe(Identifier pool, int duration) {
        return MachineRecipe.fromCanonical(MMCR.id("normal_pattern_cache"), pool, duration,
                List.of(new ItemRequirement(RecipeModifier.IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 1, ItemStack.EMPTY)),
                List.of(), List.of(), 0, 1, false, false, false, Set.of());
    }
}
