package cn.howxu.mmcr.publicapi.recipe.requirement;

import java.util.List;

/** @author HowXu {@literal <dev@howxu.cn>} */
public interface WeatherRequirementSpec extends RequirementSpec {
    List<WeatherType> weather();
    boolean blacklist();

    interface Builder {
        Builder weather(WeatherType weather);
        Builder blacklist();
    }
}
