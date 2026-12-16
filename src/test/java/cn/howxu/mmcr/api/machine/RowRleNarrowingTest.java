package cn.howxu.mmcr.api.machine;

import cn.howxu.mmcr.test.TestBootstrap;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * RowRlePositions stores run starts as short[] and palette indexes as byte[] when they fit,
 * and must transparently keep the int[] layout otherwise. These tests pin both branches of the
 * narrowed fields and the lookup order they rely on.
 *
 * @author LEN1433223
 * @author HowXu {@literal <dev@howxu.cn>}
 */
class RowRleNarrowingTest {
    @BeforeAll
    static void bootstrapMinecraft() throws Exception { TestBootstrap.bootstrap(); }

    @Test
    void smallCoordinates_and_small_palettes_round_trip_through_narrow_arrays() {
        Map<BlockPos, BlockPredicate> cells = new LinkedHashMap<>();
        List<BlockPos> expected = new ArrayList<>();
        for (int x = -40; x < 40; x += 2) {
            BlockPos pos = new BlockPos(x, 3, -7);
            cells.put(pos, new BlockPredicate.Any());
            expected.add(pos);
        }
        BlockArray array = new BlockArray(cells);

        assertThat(array.pattern().size()).isEqualTo(expected.size());
        for (BlockPos pos : expected) {
            assertThat(array.get(pos)).isSameAs(cells.get(pos));
        }
        assertThat(array.get(new BlockPos(-39, 3, -7))).isNull();
        assertThat(array.get(new BlockPos(0, 4, -7))).isNull();
        List<BlockPos> visited = new ArrayList<>();
        array.positions().visitPoints((pos, value) -> visited.add(pos.immutable()));
        assertThat(visited).containsExactlyElementsOf(expected);
    }

    @Test
    void run_starts_beyond_short_range_fall_back_to_int_arrays() {
        BlockPos far = new BlockPos(40000, 0, 0);
        Map<BlockPos, BlockPredicate> cells = new LinkedHashMap<>();
        cells.put(new BlockPos(0, 0, 0), new BlockPredicate.Any());
        cells.put(far, new BlockPredicate.Any());
        BlockArray array = new BlockArray(cells);

        assertThat(array.get(BlockPos.ZERO)).isSameAs(cells.get(BlockPos.ZERO));
        assertThat(array.get(far)).isSameAs(cells.get(far));
        assertThat(array.get(new BlockPos(20000, 0, 0))).isNull();
        List<Integer> lengths = new ArrayList<>();
        array.forRuns((start, step, length, value) -> lengths.add(length));
        assertThat(lengths).containsExactly(1, 1);
    }

    @ParameterizedTest
    @ValueSource(ints = {256, 257})
    void palette_lookup_and_traversal_preserve_identity_across_unsigned_byte_limit(int count) {
        Map<BlockPos, BlockPredicate> cells = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            // Distinct instances keep distinct palette slots (predicates are indexed by identity).
            cells.put(new BlockPos(i, 0, 0), new BlockPredicate.Any());
        }
        BlockArray array = new BlockArray(cells);

        assertThat(array.get(new BlockPos(count, 0, 0))).isNull();
        cells.forEach((pos, expected) -> assertThat(array.get(pos)).as("lookup at %s", pos).isSameAs(expected));
        List<BlockPos> visited = new ArrayList<>();
        array.positions().visitPoints((pos, value) -> {
            assertThat(value).as("visit at %s", pos).isSameAs(cells.get(pos));
            visited.add(pos.immutable());
        });
        assertThat(visited).containsExactlyElementsOf(cells.keySet());
    }
}
