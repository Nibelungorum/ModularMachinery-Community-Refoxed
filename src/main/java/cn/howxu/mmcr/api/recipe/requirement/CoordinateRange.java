package cn.howxu.mmcr.api.recipe.requirement;

import org.jetbrains.annotations.Nullable;

/** Integer interval retaining the declared finite endpoints for display.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public record CoordinateRange(@Nullable Integer lower, boolean lowerClosed, @Nullable Integer upper, boolean upperClosed) {
    public CoordinateRange {
        lowerClosed &= lower != null;
        upperClosed &= upper != null;
        long first = lower == null ? Integer.MIN_VALUE : (long) lower + (lowerClosed ? 0 : 1);
        long last = upper == null ? Integer.MAX_VALUE : (long) upper - (upperClosed ? 0 : 1);
        if (first > last) throw new IllegalArgumentException("Range contains no integers");
    }

    public static CoordinateRange parse(String text) {
        String value = text.strip();
        int comma = value.indexOf(',');
        if (comma < 1 || comma >= value.length() - 1 || !(value.startsWith("[") || value.startsWith("("))
                || !(value.endsWith("]") || value.endsWith(")"))) {
            throw new IllegalArgumentException("Invalid interval: " + text);
        }
        String left = value.substring(1, comma).strip();
        String right = value.substring(comma + 1, value.length() - 1).strip();
        return new CoordinateRange(left.isEmpty() ? null : Integer.valueOf(left), value.startsWith("["),
                right.isEmpty() ? null : Integer.valueOf(right), value.endsWith("]"));
    }

    public boolean contains(int value) {
        return (lower == null || value > lower || lowerClosed && value == lower)
                && (upper == null || value < upper || upperClosed && value == upper);
    }

    @Override public String toString() {
        return (lowerClosed ? "[" : "(") + (lower == null ? "" : lower) + ","
                + (upper == null ? "" : upper) + (upperClosed ? "]" : ")");
    }
}
