package cn.howxu.mmcr.publicapi.recipe;

import cn.howxu.mmcr.publicapi.recipe.component.ComponentConstraints;
import cn.howxu.mmcr.publicapi.recipe.requirement.RequirementSpec;
import cn.howxu.mmcr.publicapi.recipe.requirement.SmartInterfaceRequirementSpec;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.material.Fluid;
import org.jetbrains.annotations.ApiStatus;

/** Library-produced mutable draft backed by one recipe builder. @author howxu <dev@howxu.cn> */
@ApiStatus.NonExtendable
public interface RecipeDraft {
    RecipeDraft recipePool(Identifier id);
    RecipeDraft duration(int ticks); RecipeDraft priority(int priority);
    /** Compatibility setter; the declared factory lane quota is always one, independent of batch parallelism. */
    RecipeDraft maxThreads(int threads);
    RecipeDraft cancelIfPerTickFails(boolean value); RecipeDraft parallelized(boolean value); RecipeDraft allowPartialOutputs(boolean value);
    RecipeDraft inputItem(Item item, int count); RecipeDraft inputItem(Ingredient item, int count);
    RecipeDraft inputItem(TagKey<Item> tag, int count); RecipeDraft inputItemTag(TagKey<Item> tag, int count);
    RecipeDraft inputItem(Ingredient item, int count, ComponentConstraints components, float consumeChance);
    RecipeDraft inputFluid(Fluid fluid, int amount); RecipeDraft inputFluid(Fluid fluid, int amount, float consumeChance);
    RecipeDraft outputFluid(Fluid fluid, int amount);
    RecipeDraft inputEnergy(long fePerTick); RecipeDraft outputEnergy(long fePerTick); RecipeDraft iFEt(long fePerTick); RecipeDraft oFEt(long fePerTick);
    /** Consumes lightning once per parallel recipe; positive amounts are capped at Integer.MAX_VALUE. */
    RecipeDraft lightningInput(LightningTier tier, long amount);
    /** Produces lightning once per parallel recipe with guaranteed output. */
    RecipeDraft lightningOutput(LightningTier tier, long amount);
    /** Produces lightning with the canonical output chance; positive amounts are capped at Integer.MAX_VALUE. */
    RecipeDraft lightningOutput(LightningTier tier, long amount, float chance);
    RecipeDraft outputItem(Item item, int count); RecipeDraft outputItem(ItemStack stack); RecipeDraft outputItem(ItemStack stack, ComponentConstraints components);
    RecipeDraft outputChance(ItemStack stack, float chance); RecipeDraft outputChance(ItemStack stack, float chance, ComponentConstraints components);
    RecipeDraft levelRequirement(Identifier typeId, Identifier levelId); RecipeDraft stageRequirement(int minStage);
    RecipeDraft requiredHost(Identifier id); RecipeDraft modifier(Identifier id);
    RecipeDraft requirement(RequirementSpec value); RecipeDraft smartInterface(SmartInterfaceRequirementSpec value); RecipeDraft custom(CustomIoSpec value);
    RecipeDraft inputChemical(Identifier id, long amount); RecipeDraft inputChemical(Identifier id, long amount, float consumeChance);
    RecipeDraft inputChemicalTag(Identifier id, long amount); RecipeDraft inputChemicalTag(Identifier id, long amount, float consumeChance);
    RecipeDraft outputChemical(Identifier id, long amount, float chance); RecipeDraft inputHeatTemperature(double temperature); RecipeDraft outputHeat(double heat);
    RecipeSpec build();
}
