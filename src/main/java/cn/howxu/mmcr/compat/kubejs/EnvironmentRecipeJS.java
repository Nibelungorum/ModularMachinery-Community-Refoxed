package cn.howxu.mmcr.compat.kubejs;

import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;

import java.util.Map;

/** Same Rhino entry points for the standalone builder and ServerEvents.recipes.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public interface EnvironmentRecipeJS<T> {
    T addRequirement(MachineRequirement value);

    default T dimensionRequirement(Object values) { return dimensionRequirement(values, false); }
    default T dimensionRequirement(Object values, boolean blacklist) {
        return addRequirement(KubeJSApi.dimension(values, blacklist));
    }
    default T biomeRequirement(Object values) { return biomeRequirement(values, false); }
    default T biomeRequirement(Object values, boolean blacklist) {
        return addRequirement(KubeJSApi.biome(values, blacklist));
    }
    default T positionRequirement(Map<String, String> axes) { return addRequirement(KubeJSApi.position(axes)); }
    default T weatherRequirement(Object values) { return weatherRequirement(values, false); }
    default T weatherRequirement(Object values, boolean blacklist) {
        return addRequirement(KubeJSApi.weather(values, blacklist));
    }
    default T timeRequirement(Object intervals) { return addRequirement(KubeJSApi.time(intervals)); }
}
