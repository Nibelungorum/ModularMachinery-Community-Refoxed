package cn.howxu.mmcr.internal.runtime;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.LevelStub;
import cn.howxu.mmcr.config.ServerConfig;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.capability.plan.CapabilityRequests;
import cn.howxu.mmcr.api.capability.plan.CapabilityResult;
import cn.howxu.mmcr.api.capability.storage.ResourceStorage;
import cn.howxu.mmcr.api.machine.BlockArray;
import cn.howxu.mmcr.api.machine.MachineControllerSpec;
import cn.howxu.mmcr.api.machine.Machine;
import cn.howxu.mmcr.api.machine.definition.RecipeBehavior;
import cn.howxu.mmcr.internal.capability.ItemBusCapability;
import cn.howxu.mmcr.internal.capability.EnergyHatchCapability;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.internal.tile.EnergyInputHatchBlockEntity;
import cn.howxu.mmcr.internal.tile.ExtendedItemBusBlockEntity;
import cn.howxu.mmcr.internal.tile.ItemInputBusBlockEntity;
import cn.howxu.mmcr.internal.runtime.ResourceAvailabilityNotifier.Reason;
import cn.howxu.mmcr.registry.ModBlocks;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.util.IOType;
import cn.howxu.mmcr.test.RecipeTestSupport;
import cn.howxu.mmcr.test.TestBootstrap;
import cn.howxu.mmcr.test.ConfigTestSupport;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.fml.config.IConfigSpec;
import com.electronwill.nightconfig.core.CommentedConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Final factory runtime behavior tests.
 *
 * @author howxu <dev@howxu.cn>
 */
class FactoryRuntimeTest {
    private ServerThreadTestScope serverThreadScope;

    @Test
    void preparingAndReservedExactStartsShareTheRecipeThreadQuotaWithoutReducingStaticSupport() {
        AtomicReference<FactoryRuntime> owner = new AtomicReference<>();
        AtomicInteger hooks = new AtomicInteger();
        var controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"));
        var original = controller.currentStructureSnapshot().configuredMachine();
        var recipe = MachineRecipe.fromCanonical(MMCR.id("exact_preparing_quota"), MMCR.id("test_cube"), 1,
                List.of(), List.of(), List.of(), 0, 1, false, false, false, Set.of());
        RecipeRegistry.registerStatic(recipe);
        controller.setMachine(new Machine() {
            @Override public Identifier registryName() { return original.registryName(); }
            @Override public BlockArray pattern() { return original.pattern(); }
            @Override public MachineControllerSpec controller() { return original.controller(); }
            @Override public RecipeBehavior behavior() {
                return RecipeBehavior.builder().beforeStart(context -> {
                    hooks.incrementAndGet();
                    assertThat(owner.get().reserveExactPatternStart(recipe, 1L, List.of(), null)).isNull();
                }).build();
            }
        });
        var factory = new FactoryRuntime();
        factory.ensureBaseLane(controller);
        factory.setLaneLimit(4);
        owner.set(factory);
        assertThat(factory.supportsPatternRecipe(recipe)).isTrue();
        var first = factory.reserveExactPatternStart(recipe, 1L, List.of(), null);
        assertThat(first).isNotNull();
        assertThat(hooks).hasValue(1);
        assertThat(factory.supportsPatternRecipe(recipe)).isTrue();
        assertThat(factory.reserveExactPatternStart(recipe, 1L, List.of(), null)).isNull();
        factory.releasePatternStart(first);
        assertThat(factory.reserveExactPatternStart(recipe, 1L, List.of(), null)).isNotNull();
        assertThat(hooks).hasValue(2);
    }

    @BeforeAll
    static void bootstrapMinecraft() throws Exception {
        TestBootstrap.bootstrap();
        CommentedConfig config = CommentedConfig.inMemory();
        ServerConfig.SPEC.correct(config);
        var constructor = Class.forName("net.neoforged.fml.config.LoadedConfig").getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        ServerConfig.SPEC.acceptConfig((IConfigSpec.ILoadedConfig) constructor.newInstance(config, null, null));
    }

    @BeforeEach
    void bootstrapCapabilities() throws Exception {
        // Synthetic gameTime tests use synchronous execution; async lifecycle tests opt in explicitly.
        ConfigTestSupport.setMachineWorkMode(MachineWorkMode.SYNC);
        serverThreadScope = ServerThreadTestScope.open();
        TestBootstrap.bootstrapCapabilities();
    }

    @AfterEach
    void cleanup() throws Exception {
        try {
            ConfigTestSupport.setMachineWorkMode(MachineWorkMode.ASYNC);
            RecipeRegistry.clearForTesting();
        } finally {
            if (serverThreadScope != null) serverThreadScope.close();
        }
    }

    // Take out
    // @ParameterizedTest
    // @EnumSource(MachineWorkMode.class)
    // void factory_lane_continues_the_last_recipe_without_an_idle_boundary(MachineWorkMode mode) {
    //     assertFactoryLaneContinuesLastRecipe(mode, false);
    // }

    // @ParameterizedTest
    // @EnumSource(MachineWorkMode.class)
    // void locked_factory_lane_continues_the_last_recipe_without_an_idle_boundary(MachineWorkMode mode) {
    //     assertFactoryLaneContinuesLastRecipe(mode, true);
    // }

    @Test
    void multi_slot_input_notifies_every_resource_available_after_a_committed_insert() {
        BlockPos inputPos = new BlockPos(101, 20, 30);
        ExtendedItemBusBlockEntity input = new ExtendedItemBusBlockEntity(inputPos,
                ModBlocks.BLOCKS.get("extended_item_input_bus_basic").get().defaultBlockState());
        RecordingController controller = new RecordingController(inputPos.offset(-1, 0, 0),
                ModBlocks.controllerFor(MMCR.id("test_cube")).get().defaultBlockState());
        var level = LevelStub.create(
                Map.of(controller.getBlockPos(), controller.getBlockState().getBlock(),
                        input.getBlockPos(), input.getBlockState().getBlock()), List.of(controller, input));
        controller.setLevel(level);
        input.setLevel(level);
        input.linkControllerAppearance(controller.getBlockPos(), null);

        try (Transaction transaction = Transaction.openRoot()) {
            input.itemStorage().insert(0, ItemResource.of(Items.IRON_INGOT), 1L, transaction);
            transaction.commit();
        }
        input.flushStorageChanges();
        controller.notifiedResources.clear();
        controller.notifiedSources.clear();

        try (Transaction transaction = Transaction.openRoot()) {
            input.itemStorage().insert(1, ItemResource.of(Items.GOLD_INGOT), 1L, transaction);
            transaction.commit();
        }
        input.flushStorageChanges();

        assertThat(controller.notifiedResources).containsExactly(ItemResource.of(Items.IRON_INGOT),
                ItemResource.of(Items.GOLD_INGOT));
        assertThat(controller.notifiedSources).containsExactly(inputPos, inputPos);
        assertThat(inputPos).isNotEqualTo(inputPos.subtract(controller.getBlockPos()));
    }

    @Test
    void multi_slot_output_notifies_the_resource_released_from_the_changed_slot() {
        BlockPos outputPos = new BlockPos(101, 20, 30);
        ExtendedItemBusBlockEntity output = new ExtendedItemBusBlockEntity(outputPos,
                ModBlocks.BLOCKS.get("extended_item_output_bus_basic").get().defaultBlockState());
        RecordingController controller = new RecordingController(outputPos.offset(-1, 0, 0),
                ModBlocks.controllerFor(MMCR.id("test_cube")).get().defaultBlockState());
        var level = LevelStub.create(
                Map.of(controller.getBlockPos(), controller.getBlockState().getBlock(),
                        output.getBlockPos(), output.getBlockState().getBlock()), List.of(controller, output));
        controller.setLevel(level);
        output.setLevel(level);
        output.linkControllerAppearance(controller.getBlockPos(), null);
        ItemResource iron = ItemResource.of(Items.IRON_INGOT);
        ItemResource gold = ItemResource.of(Items.GOLD_INGOT);

        try (Transaction transaction = Transaction.openRoot()) {
            output.itemStorage().insert(0, iron, 2L, transaction);
            output.itemStorage().insert(1, gold, 2L, transaction);
            transaction.commit();
        }
        output.flushStorageChanges();
        controller.notifiedOutputResources.clear();
        controller.notifiedOutputSources.clear();

        try (Transaction transaction = Transaction.openRoot()) {
            output.itemStorage().extract(1, gold, 1L, transaction);
            transaction.commit();
        }
        output.flushStorageChanges();

        assertThat(controller.notifiedOutputResources).containsExactly(gold);
        assertThat(controller.notifiedOutputSources).containsExactly(outputPos);
        assertThat(outputPos).isNotEqualTo(outputPos.subtract(controller.getBlockPos()));
    }

    @Test
    void committed_mmcr_capability_operation_notifies_the_linked_controller() {
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        input.linkControllerAppearance(controller.getBlockPos(), null);
        ItemBusCapability capability = (ItemBusCapability) input.capabilitySnapshot().capabilities().getFirst();
        CapabilityRequests.ResourceRequest<ItemResource> request = new CapabilityRequests.ResourceRequest<>(
                capability.type(), IOType.INPUT, 1,
                List.of(new CapabilityRequests.ResourceAction<>(0, ItemResource.of(Items.IRON_INGOT), 1, true)));

        LevelStub.setGameTime(controller.getLevel(), 20L);
        long initial = controller.resourceAvailabilityEpoch();
        try (Transaction transaction = Transaction.openRoot()) {
            CapabilityResult result = capability.prepare(request).commit(transaction);
            assertThat(result.success()).isTrue();
            transaction.commit();
        }
        input.flushStorageChanges();

        assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(initial + 1);
    }

    @Test
    void rolled_back_energy_capability_operation_does_not_notify_the_linked_controller() {
        EnergyInputHatchBlockEntity energy = RuntimeTestFixtures.energyInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), energy);
        energy.linkControllerAppearance(controller.getBlockPos(), null);
        EnergyHatchCapability capability = (EnergyHatchCapability) energy.capabilitySnapshot().capabilities().getFirst();
        CapabilityRequests.ValueRequest request = new CapabilityRequests.ValueRequest(
                capability.type(), IOType.INPUT, 1, 10L, true);

        LevelStub.setGameTime(controller.getLevel(), 20L);
        long initial = controller.resourceAvailabilityEpoch();
        try (Transaction transaction = Transaction.openRoot()) {
            CapabilityResult result = capability.prepare(request).commit(transaction);
            assertThat(result.success()).isTrue();
        }

        assertThat(capability.storage().amount()).isZero();
        assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(initial);
    }

    @Test
    void rolled_back_item_capability_operation_does_not_notify_the_linked_controller() {
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        input.linkControllerAppearance(controller.getBlockPos(), null);
        ItemBusCapability capability = (ItemBusCapability) input.capabilitySnapshot().capabilities().getFirst();
        CapabilityRequests.ResourceRequest<ItemResource> request = new CapabilityRequests.ResourceRequest<>(
                capability.type(), IOType.INPUT, 1,
                List.of(new CapabilityRequests.ResourceAction<>(0, ItemResource.of(Items.IRON_INGOT), 1, true)));

        LevelStub.setGameTime(controller.getLevel(), 20L);
        long initial = controller.resourceAvailabilityEpoch();
        try (Transaction transaction = Transaction.openRoot()) {
            CapabilityResult result = capability.prepare(request).commit(transaction);
            assertThat(result.success()).isTrue();
        }

        assertThat(capability.storage().amount(0)).isZero();
        assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(initial);
    }

    @Test
    void external_item_capability_does_not_notify_before_root_transaction_commit() {
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        input.linkControllerAppearance(controller.getBlockPos(), null);
        ResourceHandler<ItemResource> handler = externalItemHandler(input);
        LevelStub.setGameTime(controller.getLevel(), 20L);
        long initial = controller.resourceAvailabilityEpoch();

        try (Transaction transaction = Transaction.openRoot()) {
            assertThat(handler.insert(0, ItemResource.of(Items.IRON_INGOT), 1, transaction)).isEqualTo(1);
            assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(initial);
        }

        assertThat(input.itemStorage().amount(0)).isZero();
        assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(initial);
    }

    @Test
    void external_item_capability_notifies_once_after_root_transaction_commit() {
        ItemInputBusBlockEntity input = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controller(MMCR.id("test_cube"), input);
        input.linkControllerAppearance(controller.getBlockPos(), null);
        ResourceHandler<ItemResource> handler = externalItemHandler(input);
        LevelStub.setGameTime(controller.getLevel(), 20L);
        long initial = controller.resourceAvailabilityEpoch();

        try (Transaction transaction = Transaction.openRoot()) {
            assertThat(handler.insert(0, ItemResource.of(Items.IRON_INGOT), 1, transaction)).isEqualTo(1);
            assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(initial);
            transaction.commit();
        }
        assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(initial);
        input.flushStorageChanges();
        assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(initial + 1L);
        input.flushStorageChanges();
        assertThat(controller.resourceAvailabilityEpoch()).isEqualTo(initial + 1L);

        assertThat(input.itemStorage().amount(0)).isEqualTo(1L);
    }

    /** Records both availability entry points without duplicating legacy forwarding.
     * @author howxu <dev@howxu.cn>
     */
    private static final class RecordingController extends MachineControllerBlockEntity {
        private final List<Object> notifiedResources = new ArrayList<>();
        private final List<Object> notifiedOutputResources = new ArrayList<>();
        private final List<BlockPos> notifiedSources = new ArrayList<>();
        private final List<BlockPos> notifiedOutputSources = new ArrayList<>();

        private RecordingController(BlockPos pos, BlockState state) {
            super(pos, state);
        }

        @Override
        public void notifyResourceAvailability(Reason reason, Object resource) {
            super.notifyResourceAvailability(reason, resource);
        }

        @Override
        public void notifyResourceAvailability(Reason reason, Object resource, BlockPos sourcePos) {
            if (reason == Reason.INPUT_AVAILABLE) {
                notifiedResources.add(resource);
                notifiedSources.add(sourcePos);
            }
            if (reason == Reason.OUTPUT_CAPACITY) {
                notifiedOutputResources.add(resource);
                notifiedOutputSources.add(sourcePos);
            }
            super.notifyResourceAvailability(reason, resource, sourcePos);
        }
    }

    @SuppressWarnings("unchecked")
    private static ResourceHandler<ItemResource> externalItemHandler(ItemInputBusBlockEntity input) {
        try {
            Class<?> type = Class.forName("cn.howxu.mmcr.internal.event.ModCapabilities$ResourceStorageHandler");
            var constructor = type.getDeclaredConstructor(ResourceStorage.class, boolean.class, boolean.class);
            constructor.setAccessible(true);
            return (ResourceHandler<ItemResource>) constructor.newInstance(input.itemStorage(), true, true);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Unable to create the production item capability adapter", exception);
        }
    }

    private static MachineRecipe recipe(String path, int duration) {
        return RecipeTestSupport.create(MMCR.id(path), MMCR.id("test_cube"),
                duration, List.of(), List.of(), List.of(), 0, 2);
    }
}
