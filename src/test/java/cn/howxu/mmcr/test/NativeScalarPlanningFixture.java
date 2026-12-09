package cn.howxu.mmcr.test;

import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerRegistry;
import cn.howxu.mmcr.compat.ars_nouveau.SourceRequirement;
import cn.howxu.mmcr.compat.ars_nouveau.SourceRequirementHandler;
import cn.howxu.mmcr.compat.botania.ManaRequirement;
import cn.howxu.mmcr.compat.botania.ManaRequirementHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

/** Installs the registered native semantics that authorize worker-side Mana and Source descriptors.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public abstract class NativeScalarPlanningFixture {
    private RequirementHandlerRegistry.TestScope types;
    private boolean sourceNative, manaNative;

    @BeforeEach protected void installScalarPlanning() {
        types = RequirementHandlerRegistry.openTestScope();
        RequirementHandlerRegistry.register(SourceRequirement.TYPE);
        RequirementHandlerRegistry.register(ManaRequirement.TYPE);
        sourceNative = SourceRequirement.supportsSearchSnapshot();
        manaNative = ManaRequirement.supportsSearchSnapshot();
        if (!sourceNative) SourceRequirement.installHandler(new SourceRequirementHandler());
        if (!manaNative) ManaRequirement.installHandler(new ManaRequirementHandler());
    }

    @AfterEach protected void restoreScalarPlanning() {
        if (!sourceNative) SourceRequirement.installUnavailableHandler();
        if (!manaNative) ManaRequirement.installUnavailableHandler();
        types.close();
    }
}
