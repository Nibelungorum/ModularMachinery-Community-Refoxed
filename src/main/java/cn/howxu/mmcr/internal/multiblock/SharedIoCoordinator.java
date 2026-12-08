package cn.howxu.mmcr.internal.multiblock;

import cn.howxu.mmcr.api.capability.plan.CapabilityResult;
import cn.howxu.mmcr.config.ServerConfig;
import cn.howxu.mmcr.internal.recipe.RecipeInputPorts;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** FIFO settlement for actual contested debits. It never owns a recipe or grants progress.
 * @author howxu <dev@howxu.cn>
 */
public final class SharedIoCoordinator {
    private static final Map<ServerLevel, SharedIoCoordinator> COORDINATORS = new WeakHashMap<>();
    private final ArrayDeque<Runnable> debits = new ArrayDeque<>();
    private boolean settling;
    private long budgetTick = Long.MIN_VALUE;
    private int remaining;

    public static synchronized SharedIoCoordinator get(ServerLevel level) {
        return COORDINATORS.computeIfAbsent(level, ignored -> new SharedIoCoordinator());
    }

    public static synchronized void discard(ServerLevel level) {
        var coordinator = COORDINATORS.remove(level);
        if (coordinator != null) coordinator.debits.clear();
    }

    public void enqueueDebit(RecipeInputPorts.Debit debit, BooleanSupplier valid, Runnable beforeWrite,
                             Consumer<CapabilityResult> receipt) {
        debits.addLast(() -> receipt.accept(debit.settle(valid, beforeWrite)));
    }

    public void enqueueStartDebit(Runnable settleStart) { debits.addLast(settleStart); }

    public int settle(ServerLevel level) {
        if (settling || debits.isEmpty() || !level.tickRateManager().runsNormally()) return 0;
        if (budgetTick != level.getGameTime()) {
            budgetTick = level.getGameTime();
            remaining = ServerConfig.asyncSharedIoRequestsPerLevelTick();
        }
        int spent = 0;
        settling = true;
        try {
            while (remaining > 0 && !debits.isEmpty()) {
                remaining--;
                spent++;
                debits.removeFirst().run();
            }
        } finally { settling = false; }
        return spent;
    }
}
