package cn.howxu.mmcr.compat.kubejs;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.jei.RecipeLayoutRegistration;
import cn.howxu.mmcr.api.recipe.RecipeInformation;
import dev.latvian.mods.kubejs.event.KubeEvent;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * KubeJS client event for localized JEI recipe information.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class RecipeInformationEventJS implements KubeEvent {
    private final boolean jeiAvailable;
    private final Consumer<String> warning;
    private final List<RecipeInformation> entries = new ArrayList<>();
    private final RecipeLayoutRegistration layouts = new RecipeLayoutRegistration();
    private boolean warnedUnavailable;

    RecipeInformationEventJS(boolean jeiAvailable) {
        this(jeiAvailable, message -> MMCR.LOG.warn(message));
    }

    RecipeInformationEventJS(boolean jeiAvailable, Consumer<String> warning) {
        this.jeiAvailable = jeiAvailable;
        this.warning = warning;
    }

    public void addRecipePoolInfo(String poolId, String translationKey, Object... arguments) {
        if (!available()) return;
        addRecipePoolInfo(parseIdentifier(poolId, "poolId"), translationKey, arguments);
    }

    public void addRecipePoolInfo(Identifier poolId, String translationKey, Object... arguments) {
        if (!available()) return;
        entries.add(RecipeInformation.pool(poolId, translationKey, arguments));
    }

    public void addRecipeInfo(String recipeId, String translationKey, Object... arguments) {
        if (!available()) return;
        addRecipeInfo(parseIdentifier(recipeId, "recipeId"), translationKey, arguments);
    }

    public void addRecipeInfo(Identifier recipeId, String translationKey, Object... arguments) {
        if (!available()) return;
        entries.add(RecipeInformation.recipe(recipeId, translationKey, arguments));
    }

    public void setCategoryForRecipePool(String poolId, String size) {
        if (available()) setCategoryForRecipePool(parseIdentifier(poolId, "poolId"), size);
    }

    public void setCategoryForRecipePool(Identifier poolId, String size) {
        if (available()) layouts.setCategoryForRecipePool(poolId, size);
    }

    RecipeLayoutRegistration layouts() {
        return layouts;
    }

    List<RecipeInformation> entries() {
        return List.copyOf(entries);
    }

    private boolean available() {
        if (jeiAvailable) return true;
        if (!warnedUnavailable) {
            warning.accept("JEI is not loaded; MMCR client recipe information registrations are ignored");
            warnedUnavailable = true;
        }
        return false;
    }

    private static Identifier parseIdentifier(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be null or blank");
        }
        Identifier identifier = Identifier.tryParse(value);
        if (identifier == null) throw new IllegalArgumentException("Invalid " + name + ": " + value);
        return identifier;
    }
}
