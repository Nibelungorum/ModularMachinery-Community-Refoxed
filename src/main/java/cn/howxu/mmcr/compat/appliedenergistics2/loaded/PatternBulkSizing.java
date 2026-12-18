package cn.howxu.mmcr.compat.appliedenergistics2.loaded;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;

import java.util.HashMap;
import java.util.Map;
import java.util.function.LongUnaryOperator;
import java.util.function.ToLongFunction;

/** Private projections for one query; no reference to a mutable CPU or interface inventory.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
record PatternBulkSizing(Map<AEKey, Long> unit, Map<AEKey, Long> hosted, long maxCopies) {
    static PatternBulkSizing from(KeyCounter[] inputs, Map<AEKey, Long> hosted, long max) {
        Map<AEKey, Long> unit = new HashMap<>();
        try {
            for (var slot : inputs) for (var entry : slot) unit.merge(entry.getKey(), entry.getLongValue(), Math::addExact);
        } catch (ArithmeticException overflow) {
            return new PatternBulkSizing(Map.of(), hosted, 0);
        }
        for (var e : unit.entrySet()) max = Math.min(max, (Long.MAX_VALUE - hosted.getOrDefault(e.getKey(), 0L)) / e.getValue());
        return new PatternBulkSizing(unit, hosted, Math.max(0, max));
    }

    KeyCounter[] projected(long copies) {
        var projected = new KeyCounter();
        hosted.forEach(projected::add);
        if (copies > 0) unit.forEach((key, amount) -> projected.add(key, amount * copies));
        return new KeyCounter[]{projected};
    }

    long suggest(long best, boolean laneAvailable, ToLongFunction<KeyCounter[]> preview) {
        long copies = copiesForBest(maxCopies, n -> n == maxCopies ? best : preview.applyAsLong(projected(n)));
        if (copies == 0 || laneAvailable || (unit.size() == 1 && unit.containsValue(1L))) return copies;
        if (fitsRound(copies, best, preview)) return copies;
        // An indivisible final copy can straddle two rounds. Only offer a prefix that is itself payable.
        if (copies == 1) return 0;
        long prefix = preview.applyAsLong(projected(copies - 1));
        return prefix > 0 && fitsRound(copies - 1, prefix, preview) ? copies - 1 : 0;
    }

    private boolean fitsRound(long copies, long payable, ToLongFunction<KeyCounter[]> preview) {
        // A compressed delivery must not hide surplus of one key behind a shortage of another.
        for (var key : unit.keySet()) {
            var smaller = projected(copies);
            smaller[0].remove(key, 1);
            if (preview.applyAsLong(smaller) >= payable) return false;
        }
        return true;
    }

    static long copiesForBest(long cap, LongUnaryOperator payableAt) {
        if (cap <= 0) return 0;
        long best = payableAt.applyAsLong(cap);
        if (best <= 0 || payableAt.applyAsLong(0) >= best) return 0;
        long low = 1, high = cap;
        while (low < high) {
            long mid = low + (high - low) / 2;
            if (payableAt.applyAsLong(mid) >= best) high = mid;
            else low = mid + 1;
        }
        return low;
    }
}
