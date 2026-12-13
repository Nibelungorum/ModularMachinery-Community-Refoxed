package cn.howxu.mmcr.api.machine.definition;

import cn.howxu.mmcr.internal.structure.PatternRows;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable layered structure pattern.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class PatternDefinition {
    private final Map<Character, BlockPredicate> predicates;
    private final char controllerSymbol;
    private final int width, height, depth;
    private volatile List<List<String>> layers;
    private volatile cn.howxu.mmcr.api.machine.BlockArray compiled;

    public PatternDefinition(List<List<String>> layers, Map<Character, BlockPredicate> predicates,
                             char controllerSymbol, int width, int height, int depth) {
        this(layers, predicates, controllerSymbol, width, height, depth, false);
    }

    private PatternDefinition(List<List<String>> layers, Map<Character, BlockPredicate> predicates,
                              char controllerSymbol, int width, int height, int depth, boolean released) {
        Objects.requireNonNull(layers, "layers");
        Objects.requireNonNull(predicates, "predicates");
        if (layers.isEmpty()) {
            throw new IllegalArgumentException("At least one pattern layer is required");
        }
        if (width <= 0 || height <= 0 || depth <= 0) {
            throw new IllegalArgumentException("Pattern dimensions must be positive");
        }
        if (layers.size() != depth) {
            throw new IllegalArgumentException("Pattern depth must match layer count");
        }
        if (controllerSymbol == ' ') {
            throw new IllegalArgumentException("Controller symbol must not be empty space");
        }
        Map<Character, BlockPredicate> bound = Map.copyOf(predicates);
        if (!released) {
            PatternRows rows = PatternRows.copyOf(layers);
            if (rows.height() != height || rows.width() != width) {
                throw new IllegalArgumentException("Pattern dimensions must match layer rows");
            }
            rows.validateBindings(bound, controllerSymbol);
            this.layers = rows;
        } else {
            this.layers = layers;
        }
        this.predicates = bound;
        this.controllerSymbol = controllerSymbol;
        this.width = width;
        this.height = height;
        this.depth = depth;
    }

    public List<List<String>> layers() { return layers; }

    public Map<Character, BlockPredicate> predicates() { return predicates; }

    public char controllerSymbol() { return controllerSymbol; }

    public int width() { return width; }

    public int height() { return height; }

    public int depth() { return depth; }

    public cn.howxu.mmcr.api.machine.BlockArray compiled() { return compiled; }

    public cn.howxu.mmcr.api.machine.BlockArray storeCompiled(cn.howxu.mmcr.api.machine.BlockArray value) {
        compiled = value;
        return value;
    }

    public boolean rowsReleased() { return layers instanceof ReleasedRows; }

    public void releaseRows() {
        if (rowsReleased()) return;
        if (!Boolean.parseBoolean(System.getProperty("mmcr.releasePatternRows", "true"))) return;
        layers = new ReleasedRows(depth);
    }

    PatternDefinition bindController(BlockPredicate controller) {
        Map<Character, BlockPredicate> boundPredicates = new LinkedHashMap<>(predicates);
        if (predicates.get(controllerSymbol).isAutomaticController()) {
            boundPredicates.put(controllerSymbol, controller);
        }
        return new PatternDefinition(rowsReleased() ? new ReleasedRows(depth) : layers, boundPredicates,
                controllerSymbol, width, height, depth, rowsReleased());
    }

    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof PatternDefinition other)) return false;
        return controllerSymbol == other.controllerSymbol
                && width == other.width && height == other.height && depth == other.depth
                && predicates.equals(other.predicates)
                && (rowsReleased() || other.rowsReleased()
                        ? rowsReleased() == other.rowsReleased()
                        : layers.equals(other.layers));
    }

    @Override public int hashCode() {
        int result = predicates.hashCode();
        result = 31 * result + controllerSymbol;
        result = 31 * result + width;
        result = 31 * result + height;
        result = 31 * result + depth;
        return result;
    }

    @Override public String toString() {
        return "PatternDefinition[" + width + "x" + height + "x" + depth + "]";
    }

    private static final class ReleasedRows extends java.util.AbstractList<List<String>> {
        private final int depth;

        ReleasedRows(int depth) { this.depth = depth; }

        @Override public int size() { return depth; }

        @Override public List<String> get(int index) {
            throw new IllegalStateException("Structure pattern rows were released after registration; "
                    + "read the compiled BlockArray instead (set -Dmmcr.releasePatternRows=false to keep them)");
        }

        @Override public boolean equals(Object o) { return this == o; }

        @Override public int hashCode() { return System.identityHashCode(this); }
    }
}
