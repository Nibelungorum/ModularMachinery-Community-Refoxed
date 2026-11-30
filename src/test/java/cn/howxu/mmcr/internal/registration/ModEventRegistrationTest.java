package cn.howxu.mmcr.internal.registration;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.internal.async.AsyncContinuation;
import cn.howxu.mmcr.internal.async.MachineAsyncCoordinator;
import cn.howxu.mmcr.api.machine.BlockArray;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.internal.multiblock.SharedIoCoordinator;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.api.controller.ui.UiProtocolRegistration;
import cn.howxu.mmcr.internal.api.facade.ui.UiProtocolAdapters;
import cn.howxu.mmcr.internal.network.ui.PktControllerUiSnapshotPayload;
import cn.howxu.mmcr.internal.network.ui.PktControllerUiProgressPayload;
import cn.howxu.mmcr.internal.network.ui.PktControllerUiRequestPayload;
import cn.howxu.mmcr.internal.network.ui.PktControllerUiResponsePayload;
import cn.howxu.mmcr.internal.network.ui.PktControllerUiCustomStatePayload;
import cn.howxu.mmcr.publicapi.event.RegisterControllerUiProtocolsEvent;
import cn.howxu.mmcr.client.model.DynamicOverlayBakedModel;
import cn.howxu.mmcr.client.model.DynamicOverlayItemModel;
import cn.howxu.mmcr.internal.block.IOPortBlock;
import cn.howxu.mmcr.internal.block.UpgradeBusBlock;
import cn.howxu.mmcr.internal.event.ModCapabilities;
import cn.howxu.mmcr.api.capability.external.ExternalCapabilityRegistry;
import cn.howxu.mmcr.internal.network.PktAutoIOConfigPayload;
import cn.howxu.mmcr.internal.network.PktBlueprintStageUpdatePayload;
import cn.howxu.mmcr.internal.network.PktControllerScreenTextPayload;
import cn.howxu.mmcr.internal.network.PktControllerSpecsPayload;
import cn.howxu.mmcr.internal.network.PktControllerStructureCheckPayload;
import cn.howxu.mmcr.internal.network.PktEjectPortContentsPayload;
import cn.howxu.mmcr.internal.network.PktFactoryControllerStatePayload;
import cn.howxu.mmcr.internal.network.PktMachineAppearancePayload;
import cn.howxu.mmcr.internal.network.PktMachineStatePayload;
import cn.howxu.mmcr.internal.network.PktMachineProgressPayload;
import cn.howxu.mmcr.internal.network.PktMultiblockDetectorExportPayload;
import cn.howxu.mmcr.internal.network.PktMultiblockDetectorPickPayload;
import cn.howxu.mmcr.internal.network.PktMultiblockDetectorUpdatePayload;
import cn.howxu.mmcr.internal.network.PktMultiblockMismatchHighlightPayload;
import cn.howxu.mmcr.internal.network.PktMultiblockPreviewPayload;
import cn.howxu.mmcr.internal.network.PktPortStorageSyncPayload;
import cn.howxu.mmcr.internal.network.PktPortContainerTransferPayload;
import cn.howxu.mmcr.internal.network.PktRecipePoolSelectPayload;
import cn.howxu.mmcr.internal.network.PktRuntimeContentPayload;
import cn.howxu.mmcr.internal.network.PktStructureChunkPayload;
import cn.howxu.mmcr.internal.network.PktSmartInterfaceUpdatePayload;
import cn.howxu.mmcr.internal.network.PktTerminalActionPayload;
import cn.howxu.mmcr.internal.network.PktTerminalStatePayload;
import cn.howxu.mmcr.internal.port.IOPortKind;
import cn.howxu.mmcr.internal.tile.IOPortBlockEntity;
import cn.howxu.mmcr.internal.tile.UpgradeBusBlockEntity;
import cn.howxu.mmcr.registry.ModBlockEntities;
import cn.howxu.mmcr.registry.ModBlocks;
import cn.howxu.mmcr.registry.ModItems;
import cn.howxu.mmcr.registry.PortKinds;
import cn.howxu.mmcr.test.TestBootstrap;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.neoforged.bus.api.Event;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import net.neoforged.neoforge.event.ModifyDefaultComponentsEvent;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.ChunkWatchEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadHandler;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Verifies the mod event wiring through injectable listener and payload registrars.
 * @author howxu <dev@howxu.cn>
 */
class ModEventRegistrationTest {
    private static final List<String> GENERATED_PORT_IDS = List.of(
            "extended_item_input_bus_basic", "extended_item_input_bus_advanced",
            "extended_item_input_bus_reinforced", "extended_item_input_bus_ultimate",
            "extended_item_output_bus_basic", "extended_item_output_bus_advanced",
            "extended_item_output_bus_reinforced", "extended_item_output_bus_ultimate",
            "extended_fluid_input_hatch_basic", "extended_fluid_input_hatch_advanced",
            "extended_fluid_input_hatch_reinforced", "extended_fluid_input_hatch_ultimate",
            "extended_fluid_output_hatch_basic", "extended_fluid_output_hatch_advanced",
            "extended_fluid_output_hatch_reinforced", "extended_fluid_output_hatch_ultimate",
            "extended_energy_input_hatch_reinforced", "extended_energy_input_hatch_ultimate",
            "extended_energy_output_hatch_reinforced", "extended_energy_output_hatch_ultimate",
            "combined_input_basic", "combined_input_advanced", "combined_input_reinforced", "combined_input_ultimate",
            "combined_output_basic", "combined_output_advanced", "combined_output_reinforced", "combined_output_ultimate",
            "extended_combined_input_advanced", "extended_combined_input_reinforced", "extended_combined_input_ultimate",
            "extended_combined_output_advanced", "extended_combined_output_reinforced", "extended_combined_output_ultimate");

    @BeforeAll
    static void bootstrapMinecraft() throws Exception {
        TestBootstrap.bootstrap();
    }

    @Test
    void workers_survive_level_unload_but_exit_on_server_stop_and_restart_for_the_next_save() throws Exception {
        var unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        var unsafe = (sun.misc.Unsafe) unsafeField.get(null);
        var serverField = ServerLevel.class.getDeclaredField("server");
        serverField.setAccessible(true);
        var handlers = ModEventRegistration.EventHandlers.production();
        for (int session = 0; session < 2; session++) {
            var server = (MinecraftServer) unsafe.allocateInstance(DedicatedServer.class);
            var overworld = (ServerLevel) unsafe.allocateInstance(ServerLevel.class);
            var nether = (ServerLevel) unsafe.allocateInstance(ServerLevel.class);
            serverField.set(overworld, server);
            serverField.set(nether, server);
            var old = MachineAsyncCoordinator.get(overworld);
            var other = MachineAsyncCoordinator.get(nether);
            Thread first;
            Thread second;
            try {
                first = runWorker(old);
                MachineAsyncCoordinator.discard(overworld);
                assertThat(first.isAlive()).isTrue();
                second = runWorker(other);
            } finally {
                handlers.serverStopped().accept(new ServerStoppedEvent(server));
            }
            first.join(2000);
            second.join(2000);
            assertThat(first.isAlive() || second.isAlive()).isFalse();
            assertThat(other.submit(new MachineAsyncCoordinator.TaskKey(BlockPos.ZERO, 2L),
                    ignored -> AsyncContinuation.Yield.complete())).isFalse();
            assertThatThrownBy(() -> MachineAsyncCoordinator.get(nether)).isInstanceOf(IllegalStateException.class);
        }
    }

    private static Thread runWorker(MachineAsyncCoordinator coordinator) throws Exception {
        var worker = new CompletableFuture<Thread>();
        assertThat(coordinator.submit(new MachineAsyncCoordinator.TaskKey(BlockPos.ZERO, 1L), ignored -> {
            worker.complete(Thread.currentThread());
            return AsyncContinuation.Yield.complete();
        })).isTrue();
        return worker.get(5, TimeUnit.SECONDS);
    }

    @Test
    void registers_all_mod_and_game_listeners_with_the_expected_event_types() {
        RecordingBus modBus = new RecordingBus();
        RecordingBus gameBus = new RecordingBus();
        List<Class<?>> invoked = new ArrayList<>();

        ModEventRegistration.registerListeners(modBus, gameBus, handlers(invoked));

        assertThat(modBus.types()).containsExactly(
                RegisterCapabilitiesEvent.class, RegisterPayloadHandlersEvent.class, RegisterGameTestsEvent.class,
                ModifyDefaultComponentsEvent.class);
        assertThat(gameBus.types()).containsExactly(
                BlockEvent.EntityPlaceEvent.class, BlockEvent.EntityMultiPlaceEvent.class,
                BlockEvent.FluidPlaceBlockEvent.class, BlockEvent.BreakEvent.class, EntityJoinLevelEvent.class,
                ChunkEvent.Unload.class,
                ChunkEvent.Load.class, ChunkWatchEvent.Sent.class, ChunkWatchEvent.UnWatch.class,
                LevelTickEvent.Pre.class, LevelTickEvent.Post.class, ServerTickEvent.Post.class, LevelEvent.Unload.class,
                ServerAboutToStartEvent.class, ServerStoppedEvent.class,
                AddReloadListenerEvent.class, OnDatapackSyncEvent.class,
                PlayerEvent.PlayerChangedDimensionEvent.class, PlayerContainerEvent.Open.class,
                PlayerContainerEvent.Close.class, PlayerEvent.PlayerLoggedOutEvent.class, RegisterCommandsEvent.class);

        modBus.fireAll();
        gameBus.fireAll();
        assertThat(invoked).containsExactlyElementsOf(
                List.of(RegisterCapabilitiesEvent.class, RegisterPayloadHandlersEvent.class,
                        RegisterGameTestsEvent.class, ModifyDefaultComponentsEvent.class,
                        BlockEvent.EntityPlaceEvent.class,
                        BlockEvent.EntityMultiPlaceEvent.class, BlockEvent.FluidPlaceBlockEvent.class,
                        BlockEvent.BreakEvent.class, EntityJoinLevelEvent.class, ChunkEvent.Unload.class, ChunkEvent.Load.class,
                        ChunkWatchEvent.Sent.class, ChunkWatchEvent.UnWatch.class,
                        LevelTickEvent.Pre.class, LevelTickEvent.Post.class, ServerTickEvent.Post.class, LevelEvent.Unload.class, ServerAboutToStartEvent.class,
                        ServerStoppedEvent.class,
                        AddReloadListenerEvent.class, OnDatapackSyncEvent.class,
                        PlayerEvent.PlayerChangedDimensionEvent.class, PlayerContainerEvent.Open.class,
                        PlayerContainerEvent.Close.class, PlayerEvent.PlayerLoggedOutEvent.class, RegisterCommandsEvent.class));
    }

    @Test
    void production_pre_listener_uses_tick_rate_manager_and_advances_frozen_rounds() {
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controllerEntity(MMCR.id("test_cube"), BlockPos.ZERO);
        RuntimeTestFixtures.formStructure(controller, new DynamicMachine(MMCR.id("test_cube"), "pre listener",
                new BlockArray(Map.of())));
        ServerLevel level = (ServerLevel) controller.getLevel();
        try {
            RecordingBus gameBus = new RecordingBus();
            ModEventRegistration.registerListeners(new RecordingBus(), gameBus, ModEventRegistration.EventHandlers.production());
            SharedIoCoordinator coordinator = SharedIoCoordinator.get(level);
            gameBus.fire(LevelTickEvent.Pre.class, new LevelTickEvent.Pre(() -> true, level));
            long first = coordinator.executionRoundId();
            coordinator.markControllerEligible(controller.getBlockPos(), level.getGameTime());
            var permit = coordinator.controllerPermit(controller.getBlockPos());
            assertThat(permit.eligible(first, level.getGameTime(), true)).isTrue();

            level.tickRateManager().setFrozen(true);
            level.tickRateManager().tick();
            gameBus.fire(LevelTickEvent.Pre.class, new LevelTickEvent.Pre(() -> true, level));
            long frozen = coordinator.executionRoundId();
            coordinator.markControllerEligible(controller.getBlockPos(), level.getGameTime());

            assertThat(frozen).isGreaterThan(first);
            assertThat(permit.eligible(frozen, level.getGameTime(), true)).isFalse();
        } finally {
            ModEventRegistration.EventHandlers.production().levelUnload().accept(new LevelEvent.Unload(level));
        }
    }

    @Test
    void registers_all_payloads_with_play_protocol_directions_and_handlers() {
        RecordingPayloadRegistrar registrar = new RecordingPayloadRegistrar();

        ModEventRegistration.registerPayloads(registrar);

        assertThat(registrar.version).isEqualTo("4");
        assertThat(registrar.flows).containsExactly(
                 PacketFlow.CLIENTBOUND, PacketFlow.CLIENTBOUND, PacketFlow.CLIENTBOUND,
                 PacketFlow.CLIENTBOUND, PacketFlow.CLIENTBOUND, PacketFlow.CLIENTBOUND,
                 PacketFlow.CLIENTBOUND, PacketFlow.CLIENTBOUND, PacketFlow.CLIENTBOUND, PacketFlow.CLIENTBOUND,
                  PacketFlow.CLIENTBOUND, PacketFlow.CLIENTBOUND, PacketFlow.SERVERBOUND,
                  PacketFlow.SERVERBOUND, PacketFlow.SERVERBOUND, PacketFlow.SERVERBOUND, PacketFlow.SERVERBOUND,
                   PacketFlow.SERVERBOUND, PacketFlow.SERVERBOUND, PacketFlow.SERVERBOUND, PacketFlow.SERVERBOUND, PacketFlow.SERVERBOUND,
                   PacketFlow.SERVERBOUND,
                   PacketFlow.CLIENTBOUND, PacketFlow.CLIENTBOUND, PacketFlow.CLIENTBOUND, PacketFlow.CLIENTBOUND,
                   PacketFlow.SERVERBOUND);
        assertThat(registrar.types).containsExactly(
                PktMachineStatePayload.TYPE,
                PktMachineProgressPayload.TYPE,
                PktFactoryControllerStatePayload.TYPE,
                PktControllerSpecsPayload.TYPE,
                PktControllerScreenTextPayload.TYPE,
                PktMachineAppearancePayload.TYPE,
                PktRuntimeContentPayload.TYPE,
                PktStructureChunkPayload.TYPE,
                PktPortStorageSyncPayload.TYPE,
                 PktMultiblockMismatchHighlightPayload.TYPE,
                 PktMultiblockPreviewPayload.TYPE,
                 PktTerminalStatePayload.TYPE,
                 PktMultiblockDetectorPickPayload.TYPE,
                PktMultiblockDetectorUpdatePayload.TYPE,
                PktMultiblockDetectorExportPayload.TYPE,
                PktSmartInterfaceUpdatePayload.TYPE,
                 PktAutoIOConfigPayload.TYPE,
                 PktEjectPortContentsPayload.TYPE,
                 PktPortContainerTransferPayload.TYPE,
                   PktBlueprintStageUpdatePayload.TYPE,
                   PktRecipePoolSelectPayload.TYPE,
                   PktControllerStructureCheckPayload.TYPE,
                   PktTerminalActionPayload.TYPE,
                   PktControllerUiSnapshotPayload.TYPE, PktControllerUiProgressPayload.TYPE,
                   PktControllerUiResponsePayload.TYPE, PktControllerUiCustomStatePayload.TYPE,
                   PktControllerUiRequestPayload.TYPE);
        assertThat(registrar.handlers).containsOnly(true);
    }

    @Test
    void production_payload_protocol_version_tracks_the_current_packet_layout() {
        assertThat(ModEventRegistration.PAYLOAD_PROTOCOL_VERSION).isEqualTo("15");
    }

    @Test
    void protocol_event_collection_returns_the_same_authoritative_core_and_closes_registration_window() {
        ResourceLocation machine = ResourceLocation.parse("test:ui_machine"), message = ResourceLocation.parse("test:ui_message");
        StreamCodec<RegistryFriendlyByteBuf, Integer> codec = StreamCodec.of(
                (buffer, value) -> buffer.writeVarInt(value), RegistryFriendlyByteBuf::readVarInt);
        var type = new UiProtocolRegistration.RequestType<>(message, 1, codec, codec);
        AtomicReference<RegisterControllerUiProtocolsEvent> observed = new AtomicReference<>();
        var protocols = ModEventRegistration.collectUiProtocols(List.of(machine), event -> {
            observed.set(event);
            event.registrar().request(machine, UiProtocolAdapters.wrap(type),
                    (context, value) -> UiProtocolAdapters.wrap(UiProtocolRegistration.Result.success(value + 1)));
        });
        assertThat(protocols).isSameAs(UiProtocolAdapters.core(observed.get()));
        assertThat(protocols.request(machine, message)).isPresent();
        assertThat(protocols.capabilities(machine)).containsExactly(new UiProtocolRegistration.Capability(message, 1, false));
        assertThatThrownBy(() -> protocols.request(machine, type, (context, value) -> UiProtocolRegistration.Result.success(value)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void protocol_event_failure_still_freezes_the_retained_registrar() {
        ResourceLocation machine = ResourceLocation.parse("test:ui_machine"), message = ResourceLocation.parse("test:ui_message");
        StreamCodec<RegistryFriendlyByteBuf, Integer> codec = StreamCodec.of(
                (buffer, value) -> buffer.writeVarInt(value), RegistryFriendlyByteBuf::readVarInt);
        var type = new UiProtocolRegistration.RequestType<>(message, 1, codec, codec);
        AtomicReference<RegisterControllerUiProtocolsEvent> observed = new AtomicReference<>();
        assertThatThrownBy(() -> ModEventRegistration.collectUiProtocols(List.of(machine), event -> {
            observed.set(event);
            throw new IllegalStateException("listener failure");
        })).isInstanceOf(IllegalStateException.class).hasMessage("listener failure");
        assertThatThrownBy(() -> UiProtocolAdapters.core(observed.get()).request(machine, type,
                (context, value) -> UiProtocolRegistration.Result.success(value))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void registers_all_mmcr_commands_on_the_commands_event() {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();

        ModEventRegistration.registerCommands(new RegisterCommandsEvent(
                dispatcher, Commands.CommandSelection.ALL, (CommandBuildContext) null));

        assertThat(dispatcher.getRoot().getChild("mmcr")).isNotNull();
        assertThat(dispatcher.getRoot().getChild("mmcr").getChildren())
                .extracting(command -> command.getName())
                .contains("reload", "build", "export");
    }

    @Test
    void production_handlers_are_wired_and_execute_the_real_command_handler() {
        RecordingBus modBus = new RecordingBus();
        RecordingBus gameBus = new RecordingBus();
        ModEventRegistration.registerListeners(modBus, gameBus, ModEventRegistration.EventHandlers.production());
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();

        gameBus.fire(RegisterCommandsEvent.class, new RegisterCommandsEvent(
                dispatcher, Commands.CommandSelection.ALL, (CommandBuildContext) null));

        assertThat(dispatcher.getRoot().getChild("mmcr").getChildren())
                .extracting(command -> command.getName())
                .contains("reload", "build", "export");
    }

    @Test
    void production_capability_handler_freezes_external_registry_and_registers_providers() {
        RegisterCapabilitiesEvent event = capabilityEvent();

        ModEventRegistration.EventHandlers.production().capabilities().accept(event);

        assertThat(ExternalCapabilityRegistry.global().isFrozen()).isTrue();
        assertThat(event.isBlockRegistered(Capabilities.ItemHandler.BLOCK,
                ModBlocks.BLOCKS.get("item_input_bus").get())).isTrue();
    }

    @Test
    void every_generated_port_kind_has_registered_content_and_dynamic_model_description() {
        assertThat(PortKinds.all().stream().map(IOPortKind::id).filter(GENERATED_PORT_IDS::contains).toList())
                .containsExactlyElementsOf(GENERATED_PORT_IDS);

        for (String id : GENERATED_PORT_IDS) {
            IOPortKind kind = PortKinds.all().stream()
                    .filter(candidate -> candidate.id().equals(id))
                    .findFirst().orElseThrow();
            Block block = ModBlocks.BLOCKS.get(id).get();
            assertThat(block).isInstanceOf(IOPortBlock.class);
            assertThat(((IOPortBlock) block).kind().id()).isEqualTo(id);

            IOPortBlockEntity entity = (IOPortBlockEntity) kind.entityFactory().create(BlockPos.ZERO, block.defaultBlockState());
            assertThat(entity.kind().id()).isEqualTo(id);
            assertThat(ModBlockEntities.BES.get(id).get().create(BlockPos.ZERO, block.defaultBlockState()))
                    .isInstanceOf(IOPortBlockEntity.class);

            DynamicOverlayItemModel.Description description = DynamicOverlayItemModel.describeItem(
                    ModItems.ITEMS.get(id).get());
            assertThat(description.kind()).isEqualTo(DynamicOverlayBakedModel.Kind.PORT);
            assertThat(description.portKind().id()).isEqualTo(id);
        }
    }

    @Test
    void generated_exact_ids_are_not_reused_as_family_aliases() {
        for (String id : GENERATED_PORT_IDS) {
            IOPortKind kind = PortKinds.all().stream()
                    .filter(candidate -> candidate.id().equals(id))
                    .findFirst().orElseThrow();
            assertThat(kind.families()).isNotEmpty().allSatisfy(family ->
                    assertThat(family.countAliases()).doesNotContain(id));
        }
    }

    @Test
    void registers_standalone_upgrade_buses_without_port_kinds() {
        List<String> ids = List.of(
                "upgrade_bus_normal", "upgrade_bus_reinforced", "upgrade_bus_elite",
                "upgrade_bus_super", "upgrade_bus_ultimate");

        assertThat(ModBlocks.BLOCKS.keySet()).containsAll(ids);
        assertThat(ModBlockEntities.BES.keySet()).containsAll(ids);
        assertThat(ModItems.ITEMS.keySet()).containsAll(ids);
        assertThat(PortKinds.all().stream().map(IOPortKind::id).toList()).doesNotContainAnyElementsOf(ids);

        for (String id : ids) {
            Block block = ModBlocks.BLOCKS.get(id).get();
            assertThat(block).isInstanceOf(UpgradeBusBlock.class);
            assertThat(ModBlockEntities.BES.get(id).get().create(BlockPos.ZERO, block.defaultBlockState()))
                    .isInstanceOf(UpgradeBusBlockEntity.class);
        }
    }

    @Test
    void network_interface_has_registered_block_entity_item_and_dynamic_model_entry() {
        assertThat(ModBlocks.NETWORK_INTERFACE.get()).isNotNull();
        assertThat(ModBlockEntities.BES).containsKey("network_interface");
        assertThat(ModItems.ITEMS).containsKey("network_interface");

        DynamicOverlayItemModel.Description description = DynamicOverlayItemModel.describeItem(
                ModItems.ITEMS.get("network_interface").get());
        assertThat(description.kind()).isEqualTo(DynamicOverlayBakedModel.Kind.PORT);
        assertThat(description.baseModel()).isEqualTo(MMCR.id("block/dynamic_io_port"));
        assertThat(description.overlayTextures()).containsExactly(MMCR.id("block/overlay_network_interface"));
    }

    private static ModEventRegistration.EventHandlers handlers(List<Class<?>> invoked) {
        return new ModEventRegistration.EventHandlers(
                recording(invoked, RegisterCapabilitiesEvent.class),
                recording(invoked, RegisterPayloadHandlersEvent.class),
                recording(invoked, RegisterGameTestsEvent.class),
                recording(invoked, BlockEvent.EntityPlaceEvent.class),
                 recording(invoked, BlockEvent.EntityMultiPlaceEvent.class),
                 recording(invoked, BlockEvent.FluidPlaceBlockEvent.class),
                 recording(invoked, BlockEvent.BreakEvent.class), recording(invoked, EntityJoinLevelEvent.class),
                 recording(invoked, ChunkEvent.Unload.class),
                 recording(invoked, ChunkEvent.Load.class), recording(invoked, ChunkWatchEvent.Sent.class),
                 recording(invoked, ChunkWatchEvent.UnWatch.class), recording(invoked, LevelTickEvent.Pre.class),
                 recording(invoked, LevelTickEvent.Post.class),
                recording(invoked, ServerTickEvent.Post.class),
                recording(invoked, LevelEvent.Unload.class), recording(invoked, ServerAboutToStartEvent.class),
                recording(invoked, ServerStoppedEvent.class),
                 recording(invoked, ModifyDefaultComponentsEvent.class),
                 recording(invoked, AddReloadListenerEvent.class),
                recording(invoked, OnDatapackSyncEvent.class),
                recording(invoked, PlayerEvent.PlayerChangedDimensionEvent.class),
                recording(invoked, PlayerContainerEvent.Open.class),
                recording(invoked, PlayerContainerEvent.Close.class),
                recording(invoked, PlayerEvent.PlayerLoggedOutEvent.class),
                recording(invoked, RegisterCommandsEvent.class));
    }

    private static <T> Consumer<T> recording(List<Class<?>> invoked, Class<?> eventType) {
        return ignored -> invoked.add(eventType);
    }

    private static RegisterCapabilitiesEvent capabilityEvent() {
        try {
            var constructor = RegisterCapabilitiesEvent.class.getDeclaredConstructor();
            constructor.setAccessible(true);
            return constructor.newInstance();
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Unable to create capability registration event", exception);
        }
    }

    private static final class RecordingBus implements ModEventRegistration.ListenerRegistrar {
        private final Map<Class<?>, Consumer<?>> listeners = new LinkedHashMap<>();

        @Override
        public <T extends Event> void add(Class<T> eventType, Consumer<T> listener) {
            assertThat(listeners).doesNotContainKey(eventType);
            listeners.put(eventType, listener);
        }

        List<Class<?>> types() {
            return new ArrayList<>(listeners.keySet());
        }

        @SuppressWarnings("unchecked")
        <T extends Event> void fire(Class<T> eventType, T event) {
            ((Consumer<T>) listeners.get(eventType)).accept(event);
        }

        @SuppressWarnings("unchecked")
        void fireAll() {
            listeners.forEach((type, listener) -> ((Consumer<Event>) listener).accept(null));
        }
    }

    private static final class RecordingPayloadRegistrar extends PayloadRegistrar {
        private final String version = "4";
        private final List<PacketFlow> flows = new ArrayList<>();
        private final List<CustomPacketPayload.Type<?>> types = new ArrayList<>();
        private final List<Boolean> handlers = new ArrayList<>();

        private RecordingPayloadRegistrar() {
            super("4");
        }

        @Override
        public <T extends CustomPacketPayload> PayloadRegistrar playToClient(
                CustomPacketPayload.Type<T> type, StreamCodec<? super RegistryFriendlyByteBuf, T> codec,
                IPayloadHandler<T> handler) {
            record(type, PacketFlow.CLIENTBOUND, handler);
            return this;
        }

        @Override
        public <T extends CustomPacketPayload> PayloadRegistrar playToServer(
                CustomPacketPayload.Type<T> type, StreamCodec<? super RegistryFriendlyByteBuf, T> codec,
                IPayloadHandler<T> handler) {
            record(type, PacketFlow.SERVERBOUND, handler);
            return this;
        }

        private void record(CustomPacketPayload.Type<?> type, PacketFlow flow, Object handler) {
            types.add(type);
            flows.add(flow);
            handlers.add(handler != null);
        }
    }
}
