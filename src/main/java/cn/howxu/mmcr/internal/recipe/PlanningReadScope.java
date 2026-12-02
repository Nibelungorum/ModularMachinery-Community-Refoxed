package cn.howxu.mmcr.internal.recipe;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.ToLongFunction;

/** Short-lived reads of inventory-owned facts, never reservation balances or permission to commit.
 * Only stores that invalidate on mutation may participate. @author HowXu {@literal <dev@howxu.cn>}
 */
public final class PlanningReadScope implements AutoCloseable {
    private static final ThreadLocal<PlanningReadScope> CURRENT = new ThreadLocal<>();
    private final PlanningReadScope parent;
    private Map<Object, Map<Object, Long>> reads;
    private int loads;

    public int loadsForTesting() { return loads; }

    private PlanningReadScope() {
        parent = CURRENT.get();
        CURRENT.set(this);
    }

    public static PlanningReadScope open() { return new PlanningReadScope(); }

    /** Borrow an outer planning window when an inventory operation is itself a multi-slot probe. */
    public static PlanningReadScope openIfAbsent() { return CURRENT.get() == null ? open() : null; }

    public static <K> long read(Object owner, K key, ToLongFunction<K> read) {
        var scope = CURRENT.get();
        if (scope == null) return read.applyAsLong(key);
        if (scope.reads == null) scope.reads = new IdentityHashMap<>();
        var byKey = scope.reads.computeIfAbsent(owner, ignored -> new HashMap<>());
        Long found = byKey.get(key);
        if (found != null) return found;
        scope.loads++;
        long value = read.applyAsLong(key);
        byKey.put(key, value);
        return value;
    }

    public static void invalidate(Object owner) {
        for (var scope = CURRENT.get(); scope != null; scope = scope.parent) {
            if (scope.reads != null) scope.reads.remove(owner);
        }
    }

    @Override public void close() {
        if (parent == null) CURRENT.remove();
        else CURRENT.set(parent);
    }
}
