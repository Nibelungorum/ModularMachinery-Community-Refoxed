package cn.howxu.mmcr.publicapi.recipe.requirement;

import java.util.List;

/** Closed intervals as declared, before merging across the day boundary.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public interface TimeRequirementSpec extends RequirementSpec {
    List<String> time();
}
