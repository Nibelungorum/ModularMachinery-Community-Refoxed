package cn.howxu.mmcr.internal.api.facade.recipe;

import cn.howxu.mmcr.api.recipe.MachineRecipeBuilder;
import cn.howxu.mmcr.api.recipe.requirement.SmartInterfaceRequirement;
import cn.howxu.mmcr.publicapi.recipe.*;
import cn.howxu.mmcr.publicapi.recipe.component.ComponentConstraints;
import cn.howxu.mmcr.publicapi.recipe.requirement.RequirementSpec;
import cn.howxu.mmcr.publicapi.recipe.requirement.SmartInterfaceRequirementSpec;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.material.Fluid;

/** One-state builder delegation. @author howxu <dev@howxu.cn> */
final class RecipeDraftFacade implements RecipeDraft {
    private final MachineRecipeBuilder delegate;
    RecipeDraftFacade(MachineRecipeBuilder delegate) { this.delegate = delegate; }
    public RecipeDraft recipePool(Identifier id) { delegate.recipePool(id); return this; }
    public RecipeDraft duration(int ticks) { delegate.duration(ticks); return this; }
    public RecipeDraft priority(int priority) { delegate.priority(priority); return this; }
    public RecipeDraft maxThreads(int threads) { delegate.maxThreads(threads); return this; }
    public RecipeDraft cancelIfPerTickFails(boolean value) { delegate.cancelIfPerTickFails(value); return this; }
    public RecipeDraft parallelized(boolean value) { delegate.parallelized(value); return this; }
    public RecipeDraft allowPartialOutputs(boolean value) { delegate.allowPartialOutputs(value); return this; }
    public RecipeDraft inputItem(Item item, int count) { delegate.inputItem(item, count); return this; }
    public RecipeDraft inputItem(Ingredient item, int count) { delegate.inputItem(item, count); return this; }
    public RecipeDraft inputItem(TagKey<Item> tag, int count) { delegate.inputItem(tag, count); return this; }
    public RecipeDraft inputItemTag(TagKey<Item> tag, int count) { delegate.inputItemTag(tag, count); return this; }
    public RecipeDraft inputItem(Ingredient item, int count, ComponentConstraints components) { delegate.inputItem(item, count, ComponentAdapters.unwrap(components)); return this; }
    public RecipeDraft inputItem(Ingredient item, int count, ComponentConstraints components, float consumeChance) { delegate.inputItem(item, count, ComponentAdapters.unwrap(components), consumeChance); return this; }
    public RecipeDraft inputFluid(Fluid fluid, int amount) { delegate.inputFluid(fluid, amount); return this; }
    public RecipeDraft inputFluid(Fluid fluid, int amount, float consumeChance) { delegate.inputFluid(fluid, amount, consumeChance); return this; }
    public RecipeDraft outputFluid(Fluid fluid, int amount) { delegate.outputFluid(fluid, amount); return this; }
    public RecipeDraft inputEnergy(long rate) { delegate.inputEnergy(rate); return this; }
    public RecipeDraft outputEnergy(long rate) { delegate.outputEnergy(rate); return this; }
    public RecipeDraft iFEt(long rate) { delegate.iFEt(rate); return this; }
    public RecipeDraft oFEt(long rate) { delegate.oFEt(rate); return this; }
    public RecipeDraft lightningInput(LightningTier tier, long amount) { delegate.lightningInput(cn.howxu.mmcr.api.compat.ae2lt.LightningTier.valueOf(tier.name()), amount); return this; }
    public RecipeDraft lightningOutput(LightningTier tier, long amount) { return lightningOutput(tier, amount, 1F); }
    public RecipeDraft lightningOutput(LightningTier tier, long amount, float chance) { delegate.lightningOutput(cn.howxu.mmcr.api.compat.ae2lt.LightningTier.valueOf(tier.name()), amount, chance); return this; }
    public RecipeDraft outputItem(Item item, int count) { delegate.outputItem(item, count); return this; }
    public RecipeDraft outputItem(ItemStack stack) { delegate.outputItem(stack); return this; }
    public RecipeDraft outputItem(ItemStack stack, ComponentConstraints components) { delegate.outputItem(stack, ComponentAdapters.unwrap(components)); return this; }
    public RecipeDraft outputChance(ItemStack stack, float chance) { delegate.outputChance(stack, chance); return this; }
    public RecipeDraft outputChance(ItemStack stack, float chance, ComponentConstraints components) { delegate.outputChance(stack, chance, ComponentAdapters.unwrap(components)); return this; }
    public RecipeDraft levelRequirement(Identifier typeId, Identifier levelId) { delegate.levelRequirement(typeId, levelId); return this; }
    public RecipeDraft stageRequirement(int minStage) { delegate.stageRequirement(minStage); return this; }
    public RecipeDraft requiredHost(Identifier id) { delegate.requiredHost(id); return this; }
    public RecipeDraft modifier(Identifier id) { delegate.modifier(id); return this; }
    public RecipeDraft requirement(RequirementSpec value) { delegate.requirement(RequirementAdapters.unwrap(value)); return this; }
    public RecipeDraft smartInterface(SmartInterfaceRequirementSpec value) { delegate.smartInterface((SmartInterfaceRequirement) RequirementAdapters.unwrap(value)); return this; }
    public RecipeDraft custom(CustomIoSpec value) { delegate.custom(RecipeIoAdapters.unwrap(value)); return this; }
    public RecipeDraft inputChemical(Identifier id, long amount) { delegate.inputChemical(id, amount); return this; }
    public RecipeDraft inputChemical(Identifier id, long amount, float chance) { delegate.inputChemical(id, amount, chance); return this; }
    public RecipeDraft inputChemicalTag(Identifier id, long amount) { delegate.inputChemicalTag(id, amount); return this; }
    public RecipeDraft inputChemicalTag(Identifier id, long amount, float chance) { delegate.inputChemicalTag(id, amount, chance); return this; }
    public RecipeDraft outputChemical(Identifier id, long amount) { delegate.outputChemical(id, amount); return this; }
    public RecipeDraft outputChemical(Identifier id, long amount, float chance) { delegate.outputChemical(id, amount, chance); return this; }
    public RecipeDraft inputHeatTemperature(double temperature) { delegate.inputHeatTemperature(temperature); return this; }
    public RecipeDraft outputHeat(double heat) { delegate.outputHeat(heat); return this; }
    public RecipeSpec build() { return RecipeAdapters.wrap(delegate.build()); }
}
