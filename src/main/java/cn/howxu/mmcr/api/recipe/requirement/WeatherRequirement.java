package cn.howxu.mmcr.api.recipe.requirement;

import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.FailureReason;

import cn.howxu.mmcr.internal.api.facade.recipe.RequirementAdapters;
import cn.howxu.mmcr.publicapi.recipe.requirement.WeatherRequirementSpec;
import java.util.Arrays;
import java.util.List;

/** @author HowXu {@literal <dev@howxu.cn>} */
public final class WeatherRequirement implements EnvironmentCondition {
    public static final RequirementType<WeatherRequirement> TYPE = EnvironmentCondition.type("weather",
            EnvironmentCondition.selection("weather", WeatherType.CODEC, WeatherRequirement::new,
                    WeatherRequirement::weather, WeatherRequirement::blacklist));
    private final List<WeatherType> weather;
    private final boolean blacklist;
    private final List<WeatherType> acceptedWeather;

    public WeatherRequirement(List<WeatherType> weather, boolean blacklist) {
        if (weather.isEmpty()) throw new IllegalArgumentException("Missing weather");
        this.weather = List.copyOf(weather).stream().distinct().toList();
        this.blacklist = blacklist;
        acceptedWeather = Arrays.stream(WeatherType.values()).filter(type -> this.weather.contains(type) != blacklist).toList();
    }

    public List<WeatherType> weather() { return weather; }
    public boolean blacklist() { return blacklist; }
    public List<WeatherType> acceptedWeather() { return acceptedWeather; }
    @Override public WeatherRequirementSpec publicView() { return RequirementAdapters.view(this); }
    @Override public RequirementType<WeatherRequirement> type() { return TYPE; }
    @Override public FailureReason checkEnvironment(EnvironmentSnapshot environment) {
        return !environment.canHaveWeather() || environment.weather() != null && acceptedWeather.contains(environment.weather())
                ? null : BuiltinFailureReasons.WEATHER_MISMATCH;
    }
}
