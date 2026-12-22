package cn.howxu.mmcr.publicapi.recipe.requirement;

import org.jetbrains.annotations.ApiStatus;

/** Library-produced Mekanism minimum temperature input or heat output. */
@ApiStatus.NonExtendable
public interface HeatRequirementSpec extends RequirementSpec {
    /** The temperature threshold or heat output per tick, before parallel scaling. */
    double value();

    /** True for a temperature check, which does not consume heat. */
    boolean minimumTemperature();
}
