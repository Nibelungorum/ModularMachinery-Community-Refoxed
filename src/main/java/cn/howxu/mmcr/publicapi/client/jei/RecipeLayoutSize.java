package cn.howxu.mmcr.publicapi.client.jei;

import java.util.Locale;

/** Layout of a machine recipe page. BIG follows the current GUI scale.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public enum RecipeLayoutSize {
    SMALL, MEDIUM, BIG;

    public static RecipeLayoutSize parse(String value) {
        if (value == null) throw new IllegalArgumentException("Missing recipe layout size");
        return valueOf(value.toUpperCase(Locale.ROOT));
    }
}
