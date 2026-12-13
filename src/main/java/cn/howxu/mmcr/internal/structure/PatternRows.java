package cn.howxu.mmcr.internal.structure;

import it.unimi.dsi.fastutil.chars.Char2ObjectLinkedOpenHashMap;
import net.minecraft.core.BlockPos;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.RandomAccess;

/** Immutable rectangular script view; the builders and compiler read the indexed non-padding spans.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class PatternRows extends AbstractList<List<String>> implements RandomAccess {
    private final List<Layer> layers;
    private final Map<Character, Occurrence> symbols;
    private final int width, height;

    private PatternRows(Builder builder) {
        layers = List.copyOf(builder.layers);
        var found = new LinkedHashMap<Character, Occurrence>();
        builder.symbols.forEach((c, counter) -> found.put(c, new Occurrence(counter.count, counter.last.immutable())));
        symbols = Collections.unmodifiableMap(found);
        width = builder.width;
        height = builder.height;
    }

    public static PatternRows copyOf(List<List<String>> layers) {
        if (layers instanceof PatternRows indexed) return indexed;
        Builder builder = new Builder();
        for (var layer : layers) builder.add(layer.toArray(String[]::new));
        return builder.freeze();
    }

    @Override public int size() { return layers.size(); }
    @Override public List<String> get(int slice) { return layers.get(slice); }
    public int width() { return width; }
    public int height() { return height; }

    public boolean hasSymbol(char c) { return symbols.containsKey(c); }

    public BlockPos origin(Character controller) {
        Occurrence found = controller == null ? null : symbols.get(controller);
        return found == null ? new BlockPos(width / 2, height / 2, size() / 2) : found.last;
    }

    public void validateBindings(Map<Character, ?> bindings, char controller) {
        for (char c : symbols.keySet()) {
            if (c != ' ' && !bindings.containsKey(c)) throw new IllegalStateException("Unbound pattern symbol: " + c);
        }
        Occurrence found = symbols.get(controller);
        if (found == null || found.count != 1) throw new IllegalStateException("Pattern must contain exactly one controller symbol");
    }

    /** Receives a bound or skipped interval in the original rectangular coordinate system.
     * @author HowXu {@literal <dev@howxu.cn>}
     */
    @FunctionalInterface
    public interface RunConsumer { void accept(int x, int y, int z, int length, char symbol); }

    public void visit(boolean includeSpaces, RunConsumer consumer) {
        for (int y = 0; y < height; y++) {
            for (int z = 0; z < layers.size(); z++) layers.get(z).rows[y].visit(width, y, z, includeSpaces, consumer);
        }
    }

    private record Occurrence(long count, BlockPos last) {}

    private static final class Counter {
        long count;
        final BlockPos.MutableBlockPos last = new BlockPos.MutableBlockPos();
    }

    /** Append-only slice parser; published snapshots are independent of later appends.
     * @author HowXu {@literal <dev@howxu.cn>}
     */
    public static final class Builder {
        private final List<Layer> layers = new ArrayList<>();
        private final Char2ObjectLinkedOpenHashMap<Counter> symbols = new Char2ObjectLinkedOpenHashMap<>();
        private int width, height;
        private PatternRows snapshot;

        public boolean contains(char c) { return symbols.containsKey(c); }

        public void add(String... rows) {
            if (rows.length == 0) throw new IllegalArgumentException("pattern must contain at least one row");
            int w = rows[0].length();
            if (w == 0) throw new IllegalArgumentException("pattern rows must not be empty");
            for (String row : rows) if (row.length() != w) throw new IllegalArgumentException("All rows must have the same width");
            if (!layers.isEmpty() && w != width) throw new IllegalArgumentException("All pattern slices must have the same width");
            if (!layers.isEmpty() && rows.length != height) throw new IllegalArgumentException("All pattern slices must have the same height");
            width = w;
            height = rows.length;
            Row[] parsed = new Row[height];
            for (int y = 0; y < height; y++) parsed[y] = parse(rows[y], y, layers.size());
            layers.add(new Layer(parsed, width));
            snapshot = null;
        }

        private Row parse(String text, int y, int z) {
            boolean anyPadding = false;
            for (int x = 0; x < width; ) {
                char c = text.charAt(x);
                int end = x + 1;
                while (end < width && text.charAt(end) == c) end++;
                Counter counter = symbols.get(c);
                if (counter == null) { counter = new Counter(); symbols.put(c, counter); }
                counter.count += end - x;
                if (counter.last.getY() <= y) counter.last.set(end - 1, y, z);
                if (c == ' ') {
                    if (x == 0 && end == width) return Row.EMPTY;
                    anyPadding = true;
                }
                x = end;
            }
            if (!anyPadding) return new Row(text, null);

            long[] pad = new long[(width + 63) >>> 6];
            StringBuilder payload = new StringBuilder(width);
            for (int x = 0; x < width; ) {
                char c = text.charAt(x);
                int end = x + 1;
                while (end < width && text.charAt(end) == c) end++;
                if (c == ' ') {
                    for (int i = x; i < end; i++) pad[i >>> 6] |= 1L << (i & 63);
                } else {
                    payload.append(text, x, end);
                }
                x = end;
            }
            return new Row(payload.toString(), pad);
        }

        public PatternRows freeze() { return snapshot == null ? (snapshot = new PatternRows(this)) : snapshot; }
    }

    private static final class Layer extends AbstractList<String> implements RandomAccess {
        final Row[] rows;
        final int width;
        Layer(Row[] rows, int width) { this.rows = rows; this.width = width; }
        @Override public int size() { return rows.length; }
        @Override public String get(int y) { return rows[y].text(width); }
    }

    private record Row(String payload, long[] pad) {
        static final Row EMPTY = new Row("", new long[0]);

        private static boolean isPad(long[] mask, int x) {
            return (mask[x >>> 6] & (1L << (x & 63))) != 0L;
        }

        String text(int width) {
            if (pad == null) return payload;
            char[] out = new char[width];
            Arrays.fill(out, ' ');
            if (pad.length == 0) return new String(out);
            int p = 0;
            for (int x = 0; x < width; x++) {
                if (!isPad(pad, x)) out[x] = payload.charAt(p++);
            }
            return new String(out);
        }

        void visit(int width, int y, int z, boolean spaces, RunConsumer consumer) {
            if (pad == null) {
                emitSubRuns(payload, 0, width, 0, y, z, consumer);
                return;
            }
            if (pad.length == 0) {
                if (spaces) consumer.accept(0, y, z, width, ' ');
                return;
            }
            int p = 0;
            for (int x = 0; x < width; ) {
                if (isPad(pad, x)) {
                    int end = x + 1;
                    while (end < width && isPad(pad, end)) end++;
                    if (spaces) consumer.accept(x, y, z, end - x, ' ');
                    x = end;
                } else {
                    int end = x + 1;
                    while (end < width && !isPad(pad, end)) end++;
                    emitSubRuns(payload, p, end - x, x, y, z, consumer);
                    p += end - x;
                    x = end;
                }
            }
        }

        private static void emitSubRuns(String payload, int from, int length, int x, int y, int z, RunConsumer consumer) {
            int end = from + length;
            int cursor = x;
            for (int p = from; p < end; ) {
                char c = payload.charAt(p);
                int next = p + 1;
                while (next < end && payload.charAt(next) == c) next++;
                consumer.accept(cursor, y, z, next - p, c);
                cursor += next - p;
                p = next;
            }
        }
    }
}
