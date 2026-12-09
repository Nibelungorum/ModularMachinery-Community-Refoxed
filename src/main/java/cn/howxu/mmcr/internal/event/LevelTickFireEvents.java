package cn.howxu.mmcr.internal.event;

import cn.howxu.mmcr.internal.multiblock.ModuleConnectionCoordinator;
import cn.howxu.mmcr.internal.multiblock.ModuleConnectionRefreshQueue;
import cn.howxu.mmcr.internal.multiblock.NetworkInterfaceBindingCoordinator;
import cn.howxu.mmcr.internal.multiblock.SharedIoCoordinator;
import cn.howxu.mmcr.internal.multiblock.StatusBlockCoordinator;
import cn.howxu.mmcr.internal.multiblock.StructureClaimRegistry;
import cn.howxu.mmcr.internal.async.MachineAsyncCoordinator;
import cn.howxu.mmcr.compat.appliedenergistics2.AE2Bridge;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.internal.tile.IOPortBlockEntity;
import cn.howxu.mmcr.internal.tile.StructureCheckSchedule;
import cn.howxu.mmcr.internal.tile.DirectSignalWatch;
import cn.howxu.mmcr.internal.runtime.ControllerRecipeRuntime;
import cn.howxu.mmcr.internal.network.NetworkServerState;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/**
 * Drives shared IO resolution on the server-level lifecycle.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class LevelTickFireEvents {

    private LevelTickFireEvents() {
    }

    public static void onLevelPreTick(LevelTickEvent.Pre event) {
        if (event.getLevel() instanceof ServerLevel level) {
            boolean running = level.tickRateManager().runsNormally();
            StructureCheckSchedule.beginLevelTick(level, running);
        }
    }

    public static void onLevelTick(LevelTickEvent.Post event) {
        if (event.getLevel() instanceof ServerLevel level) {
            StructureCheckSchedule.dispatchLevelTick(level);
            completeLevelTick(level);
        }
    }

    public static void completeLevelTick(ServerLevel level) {
        IOPortBlockEntity.flushStorageChanges(level);
        ModuleConnectionCoordinator.tick(level);
        SharedIoCoordinator sharedIo = SharedIoCoordinator.get(level);
        MachineAsyncCoordinator async = MachineAsyncCoordinator.get(level);
        long gameTime = level.getGameTime();
        async.beginLevelTick(gameTime);
        MachineControllerBlockEntity.runWithBatchedAsyncRuntimeState(level, () -> ControllerRecipeRuntime.settlePost(level, () -> {
            async.completeTick(() -> sharedIo.settle(level));
            sharedIo.settle(level);
            async.completeTick(() -> sharedIo.settle(level));
            StructureCheckSchedule.rethrowScanFailure(level);
            sharedIo.settle(level);
        }));
        IOPortBlockEntity.flushStorageChanges(level);
        AE2Bridge.get().dispatchHostedPatterns(level);
        StatusBlockCoordinator.get(level).tick(level);
        if (level.getServer() != null) NetworkInterfaceBindingCoordinator.heartbeat(level);
    }

    public static void onServerTick(ServerTickEvent.Post event) {
        var server = event.getServer();
        NetworkServerState.get(server).dispatch(server, server.getTickCount());
    }

    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            MachineAsyncCoordinator.discard(level);
            StructureCheckSchedule.discard(level);
            DirectSignalWatch.discard(level);
            ControllerRecipeRuntime.discard(level);
            SharedIoCoordinator.discard(level);
            StatusBlockCoordinator.discard(level);
            ModuleConnectionRefreshQueue.discard(level);
            StructureClaimRegistry.discard(level);
            MachineControllerBlockEntity.clearFormedControllerIndex(level);
        }
    }
}
