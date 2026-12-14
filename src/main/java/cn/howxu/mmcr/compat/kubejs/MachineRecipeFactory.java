package cn.howxu.mmcr.compat.kubejs;

import cn.howxu.mmcr.MMCR;
import com.google.gson.JsonObject;
import dev.latvian.mods.kubejs.recipe.KubeRecipe;
import dev.latvian.mods.kubejs.recipe.schema.KubeRecipeFactory;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;

import net.minecraft.resources.ResourceLocation;

public final class MachineRecipeFactory {
    public static final ResourceLocation TYPE = MMCR.id("machine_recipe");
    public static final KubeRecipeFactory INSTANCE = new KubeRecipeFactory(TYPE, ScriptRecipe.class, ScriptRecipe::new);

    /** Script-authored recipes (including event.custom) use one lane.
     * @author HowXu {@literal <dev@howxu.cn>}
     */
    public static final class ScriptRecipe extends KubeRecipe implements EnvironmentRecipeJS<ScriptRecipe> {
        @Override public ScriptRecipe addRequirement(MachineRequirement requirement) {
            MachineRecipeSchema.appendRequirement(this, requirement);
            return this;
        }

        @Override
        public void deserialize(boolean merge) {
            clampScriptQuota();
            super.deserialize(merge);
        }

        @Override
        public void serialize() {
            super.serialize();
            clampScriptQuota();
        }

        private void clampScriptQuota() {
            if (newRecipe && json != null && json.has("max_threads")) json.addProperty("max_threads", 1);
        }
    }

    private MachineRecipeFactory() {
    }

    public static boolean allowPartialOutputs(KubeRecipe recipe) {
        JsonObject json = recipe.json;
        return json != null && json.has("allow_partial_outputs") && json.get("allow_partial_outputs").getAsBoolean();
    }

    public static MachineRequirement smartInterfaceInput(String type, float value) {
        return KubeJSInterfaceHelpers.smartInterfaceInput(type, value);
    }

    public static MachineRequirement smartInterfaceInput(String type, float min, float max) {
        return KubeJSInterfaceHelpers.smartInterfaceInput(type, min, max);
    }

    public static MachineRequirement smartInterfaceOutput(String type, float value) {
        return KubeJSInterfaceHelpers.smartInterfaceOutput(type, value);
    }
}
