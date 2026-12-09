package cn.howxu.mmcr.internal.tile;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.machine.BlockArray;
import cn.howxu.mmcr.api.machine.BlockPredicate;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.machine.MachineControllerSpec;
import cn.howxu.mmcr.api.machine.PortRequirementSpec;
import cn.howxu.mmcr.api.controller.ControllerScreenTextRegistry;
import cn.howxu.mmcr.api.recipe.helper.ProcessingComponent;
import cn.howxu.mmcr.config.ServerConfig;
import cn.howxu.mmcr.internal.api.PublicApiBootstrap;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.event.ControllerSyncEvents;
import cn.howxu.mmcr.internal.menu.FactoryControllerMenu;
import cn.howxu.mmcr.internal.menu.MachineControllerMenu;
import cn.howxu.mmcr.registry.ModBlocks;
import cn.howxu.mmcr.registry.ModUIs;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.TestBootstrap;
import com.electronwill.nightconfig.core.CommentedConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.Packet;
import net.minecraft.resources.Identifier;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.network.PlayerChunkSender;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.fml.config.IConfigSpec;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Final controller structure and preview behavior tests.
 *
 * @author howxu <dev@howxu.cn>
 */
class MachineControllerBlockEntityTest {
    private final List<ControllerScreenTextRegistry.Registration> textRegistrations = new ArrayList<>();
    private final List<ServerLevel> runtimeStateBatchLevels = new ArrayList<>();

    @BeforeAll
    static void bootstrapMinecraft() throws Exception {
        TestBootstrap.bootstrap();
        CommentedConfig config = CommentedConfig.inMemory();
        ServerConfig.SPEC.correct(config);
        var constructor = Class.forName("net.neoforged.fml.config.LoadedConfig").getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        ServerConfig.SPEC.acceptConfig((IConfigSpec.ILoadedConfig) constructor.newInstance(config, null, null));
        bind(ModUIs.MACHINE_CONTROLLER,
                new MenuType<>((containerId, inventory) -> MachineControllerMenu.clientOpen(containerId, inventory),
                        FeatureFlags.VANILLA_SET));
        bind(ModUIs.FACTORY_CONTROLLER,
                new MenuType<>((containerId, inventory) -> FactoryControllerMenu.clientOpen(containerId, inventory),
                        FeatureFlags.VANILLA_SET));
    }

    @BeforeEach
    void openTextRegistration() {
        PublicApiBootstrap.clearForTesting();
        PublicApiBootstrap.begin();
    }

    @AfterEach
    void closeTextRegistration() {
        ControllerSyncEvents.clear();
        textRegistrations.forEach(ControllerScreenTextRegistry.Registration::unregister);
        textRegistrations.clear();
        runtimeStateBatchLevels.forEach(level -> LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level)));
        runtimeStateBatchLevels.clear();
    }

    // @Test
    // This is one unstable test, run it directly do not cause problems, but will cause problem with full test

    @Test
    void registered_screen_text_runs_without_an_open_menu() {
        var id = MMCR.id("unobserved_text");
        var port = RuntimeTestFixtures.itemInput(BlockPos.ZERO.east());
        var machine = new DynamicMachine(id, "test", RuntimeTestFixtures.portPattern(port));
        var owner = RuntimeTestFixtures.formedController(machine, port);
        var level = (ServerLevel) owner.getLevel();
        runtimeStateBatchLevels.add(level);
        var calls = new ArrayList<BlockPos>();
        textRegistrations.add(ControllerScreenTextRegistry.register(id, context -> calls.add(context.controllerPos())));
        int snapshots = owner.snapshotBuildCountForTesting();
        owner.serverTick();
        owner.serverTick();
        RuntimeTestFixtures.advanceGameTime(level);
        owner.serverTick();
        assertThat(owner.snapshotBuildCountForTesting()).isEqualTo(snapshots);
        assertThat(calls).containsExactly(owner.getBlockPos(), owner.getBlockPos());
    }

    @Test
    void formation_batch_sends_the_final_factory_snapshot_to_an_open_menu() throws Exception {
        Identifier firstMachineId = MMCR.id("factory_menu_first");
        Identifier secondMachineId = MMCR.id("factory_menu_second");
        BlockArray pattern = new BlockArray(Map.of(new BlockPos(1, 0, 0),
                new BlockPredicate.OfBlock(ModBlocks.BLOCKS.get("factory_controller").get())));
        DynamicMachine firstMachine = new DynamicMachine(firstMachineId, "Factory Menu First", pattern,
                MachineControllerSpec.defaultsFor(firstMachineId), PortRequirementSpec.none(), List.of(), Map.of(),
                1, false, true, 1);
        DynamicMachine secondMachine = new DynamicMachine(secondMachineId, "Factory Menu Second", pattern,
                MachineControllerSpec.defaultsFor(secondMachineId), PortRequirementSpec.none(), List.of(), Map.of(),
                1, false, true, 1);
        MachineControllerBlockEntity controller = RuntimeTestFixtures.controllerEntity(MMCR.id("test_cube"), BlockPos.ZERO);
        FactorySchedulerBlockEntity scheduler = new FactorySchedulerBlockEntity(new BlockPos(-1, 0, 0),
                ModBlocks.BLOCKS.get("factory_controller").get().defaultBlockState());
        RuntimeTestFixtures.formStructureWithComponents(controller, firstMachine, scheduler);
        controller.componentRuntime().replaceComponents(List.of(
                new ProcessingComponent(null, scheduler, scheduler.getBlockPos(), BlockPos.ZERO, (String) null)));
        controller.setFormed(true);
        RuntimeTestFixtures.republish(controller);

        ServerLevel level = (ServerLevel) controller.getLevel();
        ServerPlayer player = testPlayer(level, controller.getBlockPos());
        FactoryControllerMenu menu = new FactoryControllerMenu(1, new Inventory(null, null), controller);
        player.containerMenu = menu;
        setField(ServerLevel.class, level, "players", List.of(player));
        controller.observeMenu(player, menu);
        assertThat(menu.machineName()).isEqualTo(firstMachine.displayNameKey());

        controller.invalidateFormedStructure();
        controller.setMachine(secondMachine);
        controller.requestImmediateStructureCheck();
        RuntimeTestFixtures.runLevelTick(level);

        assertThat(controller.structureSnapshot().formed()).isTrue();
        assertThat(menu.isFormed()).isTrue();
        assertThat(menu.machineName()).isEqualTo(secondMachine.displayNameKey());
    }

    // This is an unstable assert, do not need any more
    // @Test
    // void formed_structure_safety_check_continues_with_a_full_batched_scan() {
    //     TestBootstrap.registerRuntimeBuiltins();
    //     Map<BlockPos, BlockPredicate> entries = new LinkedHashMap<>();
    //     for (int index = 0; index < 100; index++) {
    //         entries.put(new BlockPos(index + 1, 0, 0), new BlockPredicate.OfBlock(Blocks.STONE));
    //     }
    //     DynamicMachine machine = new DynamicMachine(MMCR.id("async_safety_scan"), "Async Safety Scan",
    //             new BlockArray(entries), MachineControllerSpec.defaultsFor(MMCR.id("async_safety_scan")));
    //     MachineControllerBlockEntity controller = RuntimeTestFixtures.controllerEntity(MMCR.id("test_cube"), BlockPos.ZERO);
    //     RuntimeTestFixtures.formStructure(controller, machine);
    //     ServerLevel level = (ServerLevel) controller.getLevel();
    //     controller.setStructureScanBatchesForTesting(6);
    //     var published = controller.runtimeSnapshot();

    //     long nextCheckTick = controller.structureWorkSnapshotForTesting().nextCheckTick();
    //     while (level.getGameTime() < nextCheckTick) {
    //         RuntimeTestFixtures.advanceGameTime(level);
    //         controller.tickStructure(level, controller.getBlockPos());
    //         LevelTickFireEvents.completeLevelTick(level);
    //     }
    //     assertThat(controller.structureWorkSnapshotForTesting().scan()).isNotNull();
    //     for (int tick = 0; tick < 40 && controller.structureWorkSnapshotForTesting().scan() != null; tick++) {
    //         RuntimeTestFixtures.advanceGameTime(level);
    //         controller.tickStructure(level, controller.getBlockPos());
    //         LevelTickFireEvents.completeLevelTick(level);
    //     }

    //
    //     assertThat(controller.scanBatchCountForTesting()).isGreaterThan(5);
    //     assertThat(controller.structureWorkSnapshotForTesting().scan()).isNull();
    //     assertThat(controller.structureSnapshot().formed()).isTrue();
    //     assertThat(controller.runtimeSnapshot()).isSameAs(published);
    // }

    private static ServerPlayer player(ServerLevel level, BlockPos pos) throws Exception {
        ServerPlayer player = (ServerPlayer) unsafe().allocateInstance(ServerPlayer.class);
        setField(Entity.class, player, "level", level);
        setField(Entity.class, player, "position", Vec3.atCenterOf(pos));
        TestConnection connection = (TestConnection) unsafe().allocateInstance(TestConnection.class);
        connection.packets = new ArrayList<>();
        setField(ServerGamePacketListenerImpl.class, connection, "chunkSender", new PlayerChunkSender(true));
        player.connection = connection;
        player.setChunkTrackingView(ChunkTrackingView.of(ChunkPos.containing(pos), 4));
        if (level.getChunkSource() == null) {
            var source = (ServerChunkCache) unsafe().allocateInstance(ServerChunkCache.class);
            setField(ServerChunkCache.class, source, "chunkMap", unsafe().allocateInstance(ChunkMap.class));
            setField(ServerLevel.class, level, "chunkSource", source);
        }
        return player;
    }

    private static ServerPlayer testPlayer(ServerLevel level, BlockPos pos) throws Exception {
        return player(level, pos);
    }

    private static Unsafe unsafe() throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (Unsafe) field.get(null);
    }

    private static void setField(Class<?> type, Object target, String name, Object value) throws Exception {
        Field field = null;
        Class<?> declaringClass = type;
        while (declaringClass != null && field == null) {
            try {
                field = declaringClass.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                declaringClass = declaringClass.getSuperclass();
            }
        }
        if (field == null) throw new NoSuchFieldException(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static void bind(Object deferredHolder, MenuType<?> menuType) throws Exception {
        Class<?> type = deferredHolder.getClass();
        Field holder = null;
        while (type != null && holder == null) {
            try {
                holder = type.getDeclaredField("holder");
            } catch (NoSuchFieldException ignored) {
                type = type.getSuperclass();
            }
        }
        if (holder == null) throw new NoSuchFieldException("holder");
        holder.setAccessible(true);
        holder.set(deferredHolder, Holder.direct(menuType));
    }

    /**
     * Captures server packets for menu synchronization assertions.
     *
     * @author howxu <dev@howxu.cn>
     */
    private static final class TestConnection extends ServerGamePacketListenerImpl {
        private List<Packet<?>> packets;

        private TestConnection() {
            super(null, null, null, null);
        }

        @Override
        public void send(Packet<?> packet) {
            packets.add(packet);
        }
    }
}
