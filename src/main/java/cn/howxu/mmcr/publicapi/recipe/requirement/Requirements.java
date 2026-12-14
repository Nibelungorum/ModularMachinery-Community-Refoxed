package cn.howxu.mmcr.publicapi.recipe.requirement;

import cn.howxu.mmcr.internal.api.facade.recipe.RequirementFactories;
import cn.howxu.mmcr.internal.api.facade.recipe.RequirementExtensionAdapter;
import cn.howxu.mmcr.publicapi.recipe.*;
import cn.howxu.mmcr.publicapi.recipe.component.ComponentConstraints;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.crafting.FluidIngredient;

/** Requirement factories preserving strict and canonical constructor semantics.
 * @author howxu <dev@howxu.cn> */
public final class Requirements {
    private Requirements() {}
    public static DimensionRequirementSpec dimension(ResourceLocation id) { return dimension(b -> b.dimension(id)); }
    public static DimensionRequirementSpec dimension(ResourceKey<Level> key) { return dimension(key.location()); }
    public static DimensionRequirementSpec dimension(Consumer<DimensionRequirementSpec.Builder> configure) { return RequirementFactories.dimension(configure); }
    public static BiomeRequirementSpec biome(ResourceLocation id) { return biome(b -> b.biome(id)); }
    public static BiomeRequirementSpec biome(ResourceKey<Biome> key) { return biome(key.location()); }
    public static BiomeRequirementSpec biome(TagKey<Biome> tag) { return biome(b -> b.tag(tag)); }
    public static BiomeRequirementSpec biome(Consumer<BiomeRequirementSpec.Builder> configure) { return RequirementFactories.biome(configure); }
    public static PositionRequirementSpec position(String x, String y, String z) { return position(b -> b.x(x).y(y).z(z)); }
    public static PositionRequirementSpec position(Consumer<PositionRequirementSpec.Builder> configure) { return RequirementFactories.position(configure); }
    public static WeatherRequirementSpec weather(WeatherType... values) { return weather(b -> List.of(values).forEach(b::weather)); }
    public static WeatherRequirementSpec weather(Consumer<WeatherRequirementSpec.Builder> configure) { return RequirementFactories.weather(configure); }
    public static TimeRequirementSpec time(String... intervals) { return RequirementFactories.time(intervals); }
    public static SourceRequirementSpec sourceInput(long amount) { return sourceInput(amount, List.of()); }
    public static SourceRequirementSpec sourceInput(long amount, List<String> tags) { return RequirementFactories.source(IoDirection.INPUT, amount, tags); }
    public static SourceRequirementSpec sourceOutput(long amount) { return sourceOutput(amount, List.of()); }
    public static SourceRequirementSpec sourceOutput(long amount, List<String> tags) { return RequirementFactories.source(IoDirection.OUTPUT, amount, tags); }
    public static ManaRequirementSpec manaInput(long amount) { return manaInput(amount, List.of()); }
    public static ManaRequirementSpec manaInput(long amount, List<String> tags) { return RequirementFactories.mana(IoDirection.INPUT, amount, tags); }
    public static ManaRequirementSpec manaOutput(long amount) { return manaOutput(amount, List.of()); }
    public static ManaRequirementSpec manaOutput(long amount, List<String> tags) { return RequirementFactories.mana(IoDirection.OUTPUT, amount, tags); }
    public static SourceRequirementSpec sourceInput(long amount, float consumeChance) { return sourceInput(amount, consumeChance, List.of()); }
    public static SourceRequirementSpec sourceInput(long amount, float consumeChance, List<String> tags) { return RequirementFactories.source(IoDirection.INPUT, amount, 1F, consumeChance, tags); }
    public static SourceRequirementSpec sourceOutput(long amount, float chance) { return sourceOutput(amount, chance, List.of()); }
    public static SourceRequirementSpec sourceOutput(long amount, float chance, List<String> tags) { return RequirementFactories.source(IoDirection.OUTPUT, amount, chance, 1F, tags); }
    public static ManaRequirementSpec manaInput(long amount, float consumeChance) { return manaInput(amount, consumeChance, List.of()); }
    public static ManaRequirementSpec manaInput(long amount, float consumeChance, List<String> tags) { return RequirementFactories.mana(IoDirection.INPUT, amount, 1F, consumeChance, tags); }
    public static ManaRequirementSpec manaOutput(long amount, float chance) { return manaOutput(amount, chance, List.of()); }
    public static ManaRequirementSpec manaOutput(long amount, float chance, List<String> tags) { return RequirementFactories.mana(IoDirection.OUTPUT, amount, chance, 1F, tags); }
    public static AirRequirementSpec airInput(long airPerTick, float minPressure) { return airInput(airPerTick, minPressure, List.of()); }
    public static AirRequirementSpec airInput(long airPerTick, float minPressure, List<String> tags) { return RequirementFactories.airInput(airPerTick, minPressure, tags); }
    public static AirRequirementSpec airOutput(long airPerTick) { return airOutput(airPerTick, List.of()); }
    public static AirRequirementSpec airOutput(long airPerTick, List<String> tags) { return RequirementFactories.airOutput(airPerTick, tags); }
    public static AirRequirementSpec airInput(long airPerTick, float minPressure, float consumeChance) { return airInput(airPerTick, minPressure, consumeChance, List.of()); }
    public static AirRequirementSpec airInput(long airPerTick, float minPressure, float consumeChance, List<String> tags) { return RequirementFactories.airInput(airPerTick, minPressure, consumeChance, tags); }
    public static AirRequirementSpec airOutput(long airPerTick, float chance) { return airOutput(airPerTick, chance, List.of()); }
    public static AirRequirementSpec airOutput(long airPerTick, float chance, List<String> tags) { return RequirementFactories.airOutput(airPerTick, chance, tags); }
    public static StressRequirementSpec stressInput(double stress, double minRpm) { return stressInput(stress, minRpm, List.of()); }
    public static StressRequirementSpec stressInput(double stress, double minRpm, List<String> tags) { return RequirementFactories.stressInput(stress, minRpm, tags); }
    public static StressRequirementSpec stressOutput(double stress, double rpm) { return stressOutput(stress, rpm, List.of()); }
    public static StressRequirementSpec stressOutput(double stress, double rpm, List<String> tags) { return RequirementFactories.stressOutput(stress, rpm, tags); }
    public static <R> RequirementSpec extension(RequirementKind<R> kind, R payload) { return RequirementExtensionAdapter.requirement(kind, payload); }
    public static ItemRequirementSpec item(IoDirection io, Ingredient item, int count, ItemStack stack) { return RequirementFactories.item(io, item, count, stack); }
    public static ItemRequirementSpec item(IoDirection io, Ingredient item, int count, ItemStack stack, List<String> tags) { return RequirementFactories.item(io, item, count, stack, tags); }
    public static ItemRequirementSpec item(IoDirection io, Ingredient item, int count, ItemStack stack, float chance, List<String> tags) { return RequirementFactories.item(io, item, count, stack, chance, tags); }
    public static ItemRequirementSpec item(IoDirection io, Ingredient item, int count, ItemStack stack, float chance, List<String> tags, ComponentConstraints components, float consumeChance) { return RequirementFactories.item(io, item, count, stack, chance, tags, components, consumeChance); }
    public static ItemRequirementSpec item(IoDirection io, Ingredient item, int count, ItemStack stack, float chance, ComponentConstraints components, float consumeChance) { return RequirementFactories.item(io, item, count, stack, chance, components, consumeChance); }
    public static ItemRequirementSpec itemInput(ItemInputSpec input) { return RequirementFactories.itemInput(input); }
    public static ItemRequirementSpec itemOutput(ItemOutputSpec output) { return RequirementFactories.itemOutput(output); }
    public static ItemRequirementSpec itemInput(Item item, int count) { return itemInput(IoValues.itemInput(item, count)); }
    public static ItemRequirementSpec itemInput(Ingredient item, int count) { return itemInput(IoValues.itemInput(item, count)); }
    public static ItemRequirementSpec itemOutput(ItemStack stack) { return itemOutput(IoValues.itemOutput(stack)); }
    public static ItemRequirementSpec itemOutput(ItemStack stack, float chance) { return itemOutput(IoValues.itemOutput(stack, chance)); }
    public static FluidRequirementSpec fluid(IoDirection io, FluidIngredient fluid, int amount, FluidStack stack) { return RequirementFactories.fluid(io, fluid, amount, stack); }
    public static FluidRequirementSpec fluid(IoDirection io, FluidIngredient fluid, int amount, FluidStack stack, List<String> tags) { return RequirementFactories.fluid(io, fluid, amount, stack, tags); }
    public static FluidRequirementSpec fluid(IoDirection io, FluidIngredient fluid, int amount, FluidStack stack, float chance, List<String> tags) { return RequirementFactories.fluid(io, fluid, amount, stack, chance, tags); }
    public static FluidRequirementSpec fluid(IoDirection io, FluidIngredient fluid, int amount, FluidStack stack, float chance, List<String> tags, float consumeChance) { return RequirementFactories.fluid(io, fluid, amount, stack, chance, tags, consumeChance); }
    public static FluidRequirementSpec fluid(IoDirection io, FluidIngredient fluid, int amount, FluidStack stack, float chance, float consumeChance) { return RequirementFactories.fluid(io, fluid, amount, stack, chance, consumeChance); }
    public static FluidRequirementSpec fluidInput(FluidInputSpec input) { return RequirementFactories.fluidInput(input); }
    public static FluidRequirementSpec fluidOutput(FluidOutputSpec output) { return RequirementFactories.fluidOutput(output); }
    public static FluidRequirementSpec fluidInput(Fluid fluid, int amount) { return fluidInput(IoValues.fluidInput(fluid, amount)); }
    public static FluidRequirementSpec fluidOutput(FluidStack stack) { return fluidOutput(IoValues.fluidOutput(stack)); }
    public static FluidRequirementSpec fluidOutput(FluidStack stack, float chance) { return fluidOutput(IoValues.fluidOutput(stack, chance)); }
    public static EnergyRequirementSpec energy(long rate) { return RequirementFactories.energy(rate); }
    public static EnergyRequirementSpec energy(long rate, List<String> tags) { return RequirementFactories.energy(rate, tags); }
    public static EnergyRequirementSpec energy(IoDirection io, long rate) { return RequirementFactories.energy(io, rate); }
    public static EnergyRequirementSpec energy(IoDirection io, long rate, List<String> tags) { return RequirementFactories.energy(io, rate, tags); }
    public static LevelRequirementSpec level(ResourceLocation typeId, ResourceLocation levelId) { return RequirementFactories.level(typeId, levelId); }
    public static LevelRequirementSpec level(IoDirection io, ResourceLocation typeId, ResourceLocation levelId) { return RequirementFactories.level(io, typeId, levelId); }
    public static StageRequirementSpec stage(int minStage) { return RequirementFactories.stage(minStage); }
    public static StageRequirementSpec stage(IoDirection io, int minStage) { return RequirementFactories.stage(io, minStage); }
    public static SmartInterfaceRequirementSpec smartInterface(IoDirection io, String type, float min, float max) { return RequirementFactories.smartInterface(io, type, min, max); }
    public static SmartInterfaceRequirementSpec smartInput(String type, float value) { return RequirementFactories.smartInput(type, value); }
    public static SmartInterfaceRequirementSpec smartInput(String type, float min, float max) { return RequirementFactories.smartInput(type, min, max); }
    public static SmartInterfaceRequirementSpec smartOutput(String type, float value) { return RequirementFactories.smartOutput(type, value); }
}
