package cn.howxu.mmcr.internal.tile;

import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.machine.MachineDefinitions;
import cn.howxu.mmcr.api.machine.MachineRegistration;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.event.level.LevelEvent;
import java.util.ArrayList;
import java.util.Set;
import cn.howxu.mmcr.LevelStub;
import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.plan.CapabilityRequests;
import cn.howxu.mmcr.api.machine.SmartInterfaceType;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.registry.ModBlockEntities;
import cn.howxu.mmcr.registry.ModBlocks;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.TestBootstrap;
import cn.howxu.mmcr.util.IOType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import java.util.stream.Stream;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class SmartInterfaceBlockEntityTest {

    @BeforeAll
    static void bootstrapMinecraft() throws Exception {
        TestBootstrap.bootstrap();
    }

    @Test
    void parameter_values_round_trip_and_reject_invalid_updates() {
        var owner = createSmartInterface();
        assertThat(owner.claimController(BlockPos.ZERO, MMCR.id("test"), Map.of(
                "mode", new SmartInterfaceType("mode", 4F, 0),
                "temperature", new SmartInterfaceType("temperature", 20F, 1)
        ), false)).isTrue();
        assertThat(owner.setValue("mode", 7F)).isTrue();

        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING,
                HolderLookup.Provider.create(Stream.empty()));
        owner.saveAdditional(output);
        var restored = createSmartInterface();
        restored.loadAdditional(TagValueInput.create(ProblemReporter.DISCARDING,
                HolderLookup.Provider.create(Stream.empty()), output.buildResult()));

        assertThat(restored.machineId()).contains(MMCR.id("test"));
        assertThat(restored.controllerPositions()).containsExactly(BlockPos.ZERO);
        assertThat(restored.value("mode")).contains(7F);
        assertThat(restored.value("temperature")).contains(20F);
        assertThat(restored.setValue("mode", Float.NaN)).isFalse();

        MachineCapability capability = restored.capabilitySnapshot().capabilities().stream()
                .filter(candidate -> candidate.directions().supports(IOType.OUTPUT))
                .findFirst().orElseThrow();
        try (Transaction transaction = Transaction.openRoot()) {
            assertThat(capability.prepare(new CapabilityRequests.SmartValueRequest(
                    capability.type(), IOType.OUTPUT, 1, "mode", 9F)).commit(transaction).success()).isTrue();
            transaction.commit();
        }
        assertThat(restored.value("mode")).contains(9F);
    }

    @Test
    void legacy_bindings_load_as_interface_owned_values() {
        var legacy = createSmartInterface();
        assertThat(legacy.bind(BlockPos.ZERO, MMCR.id("test"), "mode", 4F)).isTrue();

        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING,
                HolderLookup.Provider.create(Stream.empty()));
        legacy.saveAdditional(output);
        var restored = createSmartInterface();
        restored.loadAdditional(TagValueInput.create(ProblemReporter.DISCARDING,
                HolderLookup.Provider.create(Stream.empty()), output.buildResult()));

        assertThat(restored.machineId()).contains(MMCR.id("test"));
        assertThat(restored.value("mode")).contains(4F);
        assertThat(restored.hasController(BlockPos.ZERO)).isTrue();
    }

    @Test
    void sync_types_uses_registered_minimum_value() {
        var owner = createSmartInterface();

        assertThat(owner.claimController(BlockPos.ZERO, MMCR.id("test"), Map.of(
                "temperature", new SmartInterfaceType("temperature", 400F, 6800F, 0,
                        SmartInterfaceType.ValueType.INTEGER)
        ), false)).isTrue();

        assertThat(owner.value("temperature")).contains(400F);
    }

    @Test
    void capability_root_commit_publishes_the_value_to_the_interface_owner() {
        var owner = createSmartInterface();
        assertThat(owner.claimController(BlockPos.ZERO, MMCR.id("test"), Map.of(
                "temperature", new SmartInterfaceType("temperature", 20F, 0)
        ), false)).isTrue();
        MachineCapability output = owner.capabilitySnapshot().capabilities().stream()
                .filter(capability -> capability.directions().supports(IOType.OUTPUT))
                .findFirst().orElseThrow();
        var request = new CapabilityRequests.SmartValueRequest(
                output.type(), IOType.OUTPUT, 1, "temperature", 80F);

        try (Transaction transaction = Transaction.openRoot()) {
            assertThat(output.prepare(request).commit(transaction).success()).isTrue();
            transaction.commit();
        }

        assertThat(owner.value("temperature")).contains(80F);
    }

    @Test
    void direct_value_change_keeps_a_bound_active_runtime_on_its_effective_snapshot() throws Exception {
        TestBootstrap.bootstrapCapabilities();
        ConfigTestSupport.ensureServerConfigLoaded();
        var id = MMCR.id("smart_change_controller_runtime");
        if (MachineDefinitions.getRegistration(id) == null) {
            MachineDefinitions.beginRegistryPhase();
            MachineDefinitions.register(MachineRegistration.builder(id).smartInterfaceType(new SmartInterfaceType("mode", 1F, 0)).build());
        }
        var port = new SmartInterfaceBlockEntity(BlockPos.ZERO.east(), ModBlocks.SMART_INTERFACE.get().defaultBlockState());
        var energy = RuntimeTestFixtures.energyInput(BlockPos.ZERO.west());
        energy.energyStorage().setAmount(14);
        try (var ignored = ServerThreadTestScope.open()) {
            var controller = RuntimeTestFixtures.formedController(new DynamicMachine(id, id.getPath(),
                    RuntimeTestFixtures.portPattern(port, energy)), port, energy);
            var level = (ServerLevel) controller.getLevel();
            try {
                assertThat(port.hasController(controller.getBlockPos())).isTrue();
                var recipe = MachineRecipe.fromCanonical(id.withSuffix("_recipe"), id, 2, List.of(new EnergyRequirement(7)),
                        List.of(), List.of(), 0, 1, false, false, false, Set.of());
                var receipts = new ArrayList<Boolean>();
                controller.submitRecipeCandidate(RuntimeTestFixtures.materialMatch(controller, recipe), receipts::add);
                assertThat(receipts).containsExactly(true);
                var lane = RuntimeTestFixtures.craftingRuntime(controller);
                var paid = lane.activeRecipe();
                RuntimeTestFixtures.runLevelTick(level);
                assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(7);
                assertThat(port.setValue("mode", 2F)).isTrue();
                RuntimeTestFixtures.runLevelTick(level);
                RuntimeTestFixtures.endLevelTick(level);
                assertThat(lane.activeRecipe()).isSameAs(paid);
                assertThat(lane.finishPending()).isTrue();
                assertThat(lane.failure()).isNull();
                assertThat(energy.energyStorage().getAmountAsLong()).isZero();
            } finally { LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level)); }
        }
    }

    @Test
    void bind_with_server_level_stub_does_not_post_without_kubejs_listeners() {
        var smartInterface = createSmartInterface();
        smartInterface.setLevel(LevelStub.createWithBlockEntities(List.of(smartInterface)));

        assertThatCode(() -> smartInterface.bind(BlockPos.ZERO, MMCR.id("test"), "mode", 4F))
                .doesNotThrowAnyException();
    }

    private static SmartInterfaceBlockEntity createSmartInterface() {
        return (SmartInterfaceBlockEntity) ModBlockEntities.SMART_INTERFACE.get().create(
                BlockPos.ZERO, ModBlocks.SMART_INTERFACE.get().defaultBlockState());
    }
}
