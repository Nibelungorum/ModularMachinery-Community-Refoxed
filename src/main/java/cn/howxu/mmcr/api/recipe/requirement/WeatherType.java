package cn.howxu.mmcr.api.recipe.requirement;

import net.minecraft.util.StringRepresentable;

import java.util.Locale;

/** @author HowXu {@literal <dev@howxu.cn>} */
public enum WeatherType implements StringRepresentable {
    CLEAR, RAIN, THUNDER;

    public static final EnumCodec<WeatherType> CODEC = StringRepresentable.fromEnum(WeatherType::values);

    @Override public String getSerializedName() { return name().toLowerCase(Locale.ROOT); }
}
