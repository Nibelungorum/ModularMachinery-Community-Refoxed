package cn.howxu.mmcr.compat.jei.recipe.layout;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** @author HowXu {@literal <dev@howxu.cn>} */
class FixedRecipePageTest {
    @Test
    void rowClipFollowsThePageAndStopsBeforeTheTransferButton() {
        for (var layout : FixedRecipeLayout.values()) {
            var pose = new Matrix4f().translation(180, 90, 0).scale(1.5F);
            int y = layout.textY + (layout.textRows() - 1) * 10;
            var clip = FixedRecipePage.rowScissor(pose, y, layout.transfer.x() - 2);

            // The last row must show the glyphs at its translated origin, not clip the screen origin.
            assertThat(clip.containsPoint(180 + 12, 90 + (int) (y * 1.5F))).isTrue();
            assertThat(clip.containsPoint(8, y)).isFalse();
            assertThat(clip.right()).isLessThanOrEqualTo(180 + (int) (layout.transfer.x() * 1.5F));
            assertThat(clip.bottom()).isEqualTo(90 + (int) ((y + 10) * 1.5F));
        }
    }
}
