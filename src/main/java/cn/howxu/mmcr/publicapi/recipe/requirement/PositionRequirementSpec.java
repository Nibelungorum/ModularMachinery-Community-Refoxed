package cn.howxu.mmcr.publicapi.recipe.requirement;

import java.util.Optional;

/** @author HowXu {@literal <dev@howxu.cn>} */
public interface PositionRequirementSpec extends RequirementSpec {
    Optional<String> x();
    Optional<String> y();
    Optional<String> z();

    interface Builder {
        Builder x(String range);
        Builder y(String range);
        Builder z(String range);
    }
}
