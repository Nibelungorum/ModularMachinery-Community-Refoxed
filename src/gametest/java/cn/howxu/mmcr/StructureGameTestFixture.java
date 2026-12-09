package cn.howxu.mmcr;

import cn.howxu.mmcr.internal.async.MachineAsyncCoordinator;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.internal.tile.StructureCheckSchedule;
import net.minecraft.server.level.ServerLevel;

import java.util.concurrent.TimeUnit;

/** Set up real single-batch structures without advancing the recipe clock of a GameTest.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class StructureGameTestFixture {
    private StructureGameTestFixture() {}

    public static void dispatch(MachineControllerBlockEntity controller) {
        StructureCheckSchedule.dispatchDue((ServerLevel) controller.getLevel());
        awaitBatch(controller);
    }

    static void awaitBatch(MachineControllerBlockEntity controller) {
        var async = MachineAsyncCoordinator.get((ServerLevel) controller.getLevel());
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        try {
            while (controller.structureScanCursorForTesting() == 0) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0 || !async.awaitPendingMainStepForTesting(remaining, TimeUnit.NANOSECONDS)) {
                    throw new AssertionError("Missing structure receipt at " + controller.getBlockPos());
                }
                async.pumpMainThreadSteps();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }
}
