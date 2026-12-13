package cn.howxu.mmcr.api.recipe.requirement;

import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.FailureReason;
import cn.howxu.mmcr.internal.api.facade.recipe.RequirementAdapters;
import cn.howxu.mmcr.publicapi.recipe.requirement.TimeRequirementSpec;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Closed tick intervals on the overworld day, independent of the controller's dimension.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class TimeRequirement implements EnvironmentCondition {
    public static final int DAY = 24000;
    public static final RequirementType<TimeRequirement> TYPE = EnvironmentCondition.type("time",
            EnvironmentCondition.withoutBlacklist(Codec.STRING.listOf().fieldOf("time")).flatXmap(
                    values -> EnvironmentCondition.decode(() -> new TimeRequirement(values)), value -> DataResult.success(value.time())));
    private final List<String> time;
    private final List<Period> periods;

    public TimeRequirement(List<String> time) {
        this.time = List.copyOf(time);
        if (time.isEmpty()) throw new IllegalArgumentException("Missing time intervals");
        var sorted = this.time.stream().map(Period::parse).sorted(Comparator.comparingInt(Period::start)).toList();
        var merged = new ArrayList<Period>();
        for (Period next : sorted) {
            if (!merged.isEmpty() && next.start <= merged.getLast().end + 1) {
                Period last = merged.removeLast();
                next = new Period(last.start, Math.max(last.end, next.end));
            }
            merged.add(next);
        }
        // 24000 includes tick zero. The last and first intervals may touch across the seam.
        Period first = merged.getFirst();
        Period last = merged.getLast();
        if (last.end + 1 >= DAY + first.start) {
            if (merged.size() == 1) merged.set(0, new Period(0, DAY));
            else {
                merged.removeLast();
                merged.set(0, new Period(last.start, first.end));
            }
        }
        merged.sort(Comparator.comparingInt(period -> (period.start + 6000) % DAY));
        periods = List.copyOf(merged);
    }

    public record Period(int start, int end) {
        private static Period parse(String text) {
            CoordinateRange range = CoordinateRange.parse(text);
            if (!range.lowerClosed() || !range.upperClosed() || range.lower() < 0 || range.lower() >= DAY
                    || range.upper() <= 0 || range.upper() > DAY) {
                throw new IllegalArgumentException("Invalid time interval: " + text);
            }
            return new Period(range.lower(), range.upper());
        }
    }

    public boolean contains(int tick) {
        if (tick < 0 || tick >= DAY) return false;
        for (Period period : periods) {
            if (period.end < period.start) {
                if (tick >= period.start || tick <= period.end) return true;
            } else if (tick >= period.start && tick <= period.end || tick == 0 && period.end == DAY) return true;
        }
        return false;
    }

    public boolean allDay() { return periods.size() == 1 && periods.getFirst().start == 0 && periods.getFirst().end == DAY; }
    public List<String> time() { return time; }
    public List<Period> periods() { return periods; }
    @Override public TimeRequirementSpec publicView() { return RequirementAdapters.view(this); }
    @Override public RequirementType<TimeRequirement> type() { return TYPE; }
    @Override public FailureReason checkEnvironment(EnvironmentSnapshot environment) {
        return contains(environment.time()) ? null : BuiltinFailureReasons.TIME_MISMATCH;
    }
}
