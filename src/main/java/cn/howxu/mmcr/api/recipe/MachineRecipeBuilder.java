package cn.howxu.mmcr.api.recipe;

import cn.howxu.mmcr.api.compat.ae2lt.LightningTier;
import cn.howxu.mmcr.api.compat.mekanism.ChemicalIngredient;
import cn.howxu.mmcr.api.compat.mekanism.ChemicalOutput;
import cn.howxu.mmcr.api.compat.mekanism.HeatRequirement;
import cn.howxu.mmcr.api.compat.mekanism.MekanismPortFamilies;
import cn.howxu.mmcr.compat.ars_nouveau.ArsSourceIds;
import cn.howxu.mmcr.compat.ae2lt.LightningRequirement;
import cn.howxu.mmcr.compat.ars_nouveau.SourceRecipeDeclarations;
import cn.howxu.mmcr.compat.ars_nouveau.SourceRequirement;
import cn.howxu.mmcr.compat.botania.BotaniaManaIds;
import cn.howxu.mmcr.compat.botania.ManaRecipeDeclarations;
import cn.howxu.mmcr.api.recipe.component.DataComponentPredicateSet;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.api.recipe.requirement.FluidRequirement;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.LevelRequirement;
import cn.howxu.mmcr.api.recipe.requirement.StageRequirement;
import cn.howxu.mmcr.api.recipe.requirement.DimensionRequirement;
import cn.howxu.mmcr.api.recipe.requirement.BiomeRequirement;
import cn.howxu.mmcr.api.recipe.requirement.PositionRequirement;
import cn.howxu.mmcr.api.recipe.requirement.WeatherRequirement;
import cn.howxu.mmcr.api.recipe.requirement.WeatherType;
import cn.howxu.mmcr.api.recipe.requirement.TimeRequirement;
import cn.howxu.mmcr.api.recipe.requirement.SmartInterfaceRequirement;
import cn.howxu.mmcr.api.recipe.OutputRegistry;
import cn.howxu.mmcr.compat.create.StressRequirement;
import cn.howxu.mmcr.compat.pneumaticcraft.AirRequirement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.neoforge.fluids.crafting.FluidIngredient;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Fluent public machine recipe declaration builder.
 * @author howxu <dev@howxu.cn>
 */
public final class MachineRecipeBuilder {
    private final ResourceLocation id;
    private ResourceLocation recipePoolId;
    private int tickTime = 1;
    private int priority;
    private boolean cancelRecipeOnPerTickFailure;
    private boolean parallelized;
    private boolean allowPartialOutputs;
    private final List<MachineRequirement> requirements = new ArrayList<>();
    private final List<CustomRecipeIo> customOutputs = new ArrayList<>();
    private final List<ResourceLocation> modifierIds = new ArrayList<>();
    private final List<RequiredHost> requiredHosts = new ArrayList<>();

    private MachineRecipeBuilder(ResourceLocation id) {
        this.id = id;
    }

    public static MachineRecipeBuilder recipe(ResourceLocation id) {
        if (id == null) throw new IllegalArgumentException("Recipe id must not be null");
        return new MachineRecipeBuilder(id);
    }

    public MachineRecipeBuilder recipePool(ResourceLocation recipePoolId) {
        this.recipePoolId = recipePoolId;
        return this;
    }

    public MachineRecipeBuilder duration(int duration) { if (duration < 1) throw new IllegalArgumentException("duration must be positive"); tickTime = duration; return this; }
    public MachineRecipeBuilder priority(int priority) { if (priority < 0) throw new IllegalArgumentException("priority must be non-negative"); this.priority = priority; return this; }
    /** Compatibility setter: API recipes use one factory lane per recipe ID. */
    public MachineRecipeBuilder maxThreads(int ignored) { return this; }
    public MachineRecipeBuilder cancelIfPerTickFails(boolean value) { cancelRecipeOnPerTickFailure = value; return this; }
    public MachineRecipeBuilder parallelized(boolean value) { parallelized = value; return this; }
    public MachineRecipeBuilder allowPartialOutputs(boolean value) { allowPartialOutputs = value; return this; }

    public MachineRecipeBuilder inputItem(Item item, int count) { return requirement(ItemRequirement.input(new ItemInput(item, count))); }
    public MachineRecipeBuilder inputItem(Ingredient item, int count) { return requirement(ItemRequirement.input(new ItemInput(item, count))); }
    public MachineRecipeBuilder inputItem(TagKey<Item> tag, int count) {
        if (tag == null) throw new IllegalArgumentException("tag null");
        return requirement(ItemRequirement.input(new ItemInput(Ingredient.of(tag), count)));
    }
    public MachineRecipeBuilder inputItemTag(TagKey<Item> tag, int count) { return inputItem(tag, count); }
    public MachineRecipeBuilder inputItem(Ingredient item, int count, DataComponentPredicateSet components) {
        return inputItem(item, count, components, 1F);
    }
    public MachineRecipeBuilder inputItem(Ingredient item, int count, DataComponentPredicateSet components, float consumeChance) {
        return requirement(ItemRequirement.input(new ItemInput(item, count, components, consumeChance)));
    }
    public MachineRecipeBuilder inputFluid(Fluid fluid, int amount) { return requirement(FluidRequirement.input(new FluidInput(fluid, amount))); }
    public MachineRecipeBuilder inputFluid(Fluid fluid, int amount, float consumeChance) {
        return requirement(FluidRequirement.input(new FluidInput(FluidIngredient.of(fluid), amount, consumeChance)));
    }
    public MachineRecipeBuilder outputFluid(Fluid fluid, int amount) { return requirement(FluidRequirement.output(new FluidOutput(fluid, amount))); }
    public MachineRecipeBuilder inputChemical(ResourceLocation id, long amount) {
        return custom(new CustomRecipeIo(MekanismPortFamilies.CHEMICAL, IOType.INPUT,
                chemicalInputPayload(ChemicalIngredient.chemical(id, amount))));
    }
    public MachineRecipeBuilder inputChemical(ResourceLocation id, long amount, float consumeChance) {
        return custom(new CustomRecipeIo(MekanismPortFamilies.CHEMICAL, IOType.INPUT,
                chemicalInputPayload(ChemicalIngredient.chemical(id, amount), consumeChance)));
    }
    public MachineRecipeBuilder inputChemicalTag(ResourceLocation id, long amount) {
        return custom(new CustomRecipeIo(MekanismPortFamilies.CHEMICAL, IOType.INPUT,
                chemicalInputPayload(ChemicalIngredient.tag(id, amount))));
    }
    public MachineRecipeBuilder inputChemicalTag(ResourceLocation id, long amount, float consumeChance) {
        return custom(new CustomRecipeIo(MekanismPortFamilies.CHEMICAL, IOType.INPUT,
                chemicalInputPayload(ChemicalIngredient.tag(id, amount), consumeChance)));
    }
    public MachineRecipeBuilder outputChemical(ResourceLocation id, long amount) { return outputChemical(id, amount, 1F); }
    public MachineRecipeBuilder outputChemical(ResourceLocation id, long amount, float chance) {
        return custom(new CustomRecipeIo(MekanismPortFamilies.CHEMICAL, IOType.OUTPUT,
                chemicalOutputPayload(ChemicalOutput.of(id, amount, chance))));
    }
    public MachineRecipeBuilder inputHeatTemperature(double temperature) {
        return custom(new CustomRecipeIo(MekanismPortFamilies.HEAT_TEMPERATURE, IOType.INPUT,
                heatInputPayload(temperature)));
    }
    public MachineRecipeBuilder outputHeat(double heat) {
        return custom(new CustomRecipeIo(MekanismPortFamilies.HEAT, IOType.OUTPUT,
                heatOutputPayload(heat)));
    }
    public MachineRecipeBuilder inputAir(long airPerTick, float minPressure) { return inputAir(airPerTick, minPressure, List.of()); }
    public MachineRecipeBuilder inputAir(long airPerTick, float minPressure, List<String> tags) {
        return requirement(AirRequirement.input(airPerTick, minPressure, tags));
    }
    public MachineRecipeBuilder inputAir(long airPerTick, float minPressure, float consumeChance) { return inputAir(airPerTick, minPressure, consumeChance, List.of()); }
    public MachineRecipeBuilder inputAir(long airPerTick, float minPressure, float consumeChance, List<String> tags) {
        return requirement(AirRequirement.input(airPerTick, minPressure, consumeChance, tags));
    }
    public MachineRecipeBuilder outputAir(long airPerTick) { return outputAir(airPerTick, List.of()); }
    public MachineRecipeBuilder outputAir(long airPerTick, List<String> tags) {
        return requirement(AirRequirement.output(airPerTick, tags));
    }
    public MachineRecipeBuilder outputAir(long airPerTick, float chance) { return outputAir(airPerTick, chance, List.of()); }
    public MachineRecipeBuilder outputAir(long airPerTick, float chance, List<String> tags) {
        return requirement(AirRequirement.output(airPerTick, chance, tags));
    }

    public static JsonObject airInputPayload(long airPerTick, float minPressure, List<String> tags) {
        return AirRequirement.CODEC.codec().encodeStart(JsonOps.INSTANCE,
                AirRequirement.input(airPerTick, minPressure, tags)).getOrThrow().getAsJsonObject();
    }

    public static JsonObject airInputPayload(long airPerTick, float minPressure, float consumeChance, List<String> tags) {
        return AirRequirement.CODEC.codec().encodeStart(JsonOps.INSTANCE,
                AirRequirement.input(airPerTick, minPressure, consumeChance, tags)).getOrThrow().getAsJsonObject();
    }

    public static JsonObject airOutputPayload(long airPerTick, List<String> tags) {
        return AirRequirement.CODEC.codec().encodeStart(JsonOps.INSTANCE,
                AirRequirement.output(airPerTick, tags)).getOrThrow().getAsJsonObject();
    }

    public static JsonObject airOutputPayload(long airPerTick, float chance, List<String> tags) {
        return AirRequirement.CODEC.codec().encodeStart(JsonOps.INSTANCE,
                AirRequirement.output(airPerTick, chance, tags)).getOrThrow().getAsJsonObject();
    }

    public MachineRecipeBuilder inputStress(double stress, double minRpm) { return inputStress(stress, minRpm, List.of()); }
    public MachineRecipeBuilder inputStress(double stress, double minRpm, List<String> tags) {
        return requirement(StressRequirement.input(stress, minRpm, tags));
    }
    public MachineRecipeBuilder outputStress(double stress, double rpm) { return outputStress(stress, rpm, List.of()); }
    public MachineRecipeBuilder outputStress(double stress, double rpm, List<String> tags) {
        return requirement(StressRequirement.output(stress, rpm, tags));
    }

    /** Canonical codec payload shared by script stress helpers.
     * @author howxu <dev@howxu.cn>
     */
    public static JsonObject stressInputPayload(double stress, double minRpm, List<String> tags) {
        return StressRequirement.CODEC.codec().encodeStart(JsonOps.INSTANCE,
                StressRequirement.input(stress, minRpm, tags)).getOrThrow().getAsJsonObject();
    }

    /** Canonical codec payload retaining output direction and signed RPM.
     * @author howxu <dev@howxu.cn>
     */
    public static JsonObject stressOutputPayload(double stress, double rpm, List<String> tags) {
        return StressRequirement.CODEC.codec().encodeStart(JsonOps.INSTANCE,
                StressRequirement.output(stress, rpm, tags)).getOrThrow().getAsJsonObject();
    }
    public MachineRecipeBuilder inputEnergy(long fePerTick) { return requirement(new EnergyRequirement(IOType.INPUT, new EnergyInput(fePerTick).fePerTick())); }
    public MachineRecipeBuilder inputSource(long amount) { return requirement(SourceRequirement.input(amount)); }
    public MachineRecipeBuilder inputSource(long amount, float consumeChance) { return requirement(SourceRequirement.input(amount, consumeChance)); }
    public MachineRecipeBuilder inputMana(long amount) {
        return custom(new CustomRecipeIo(BotaniaManaIds.MANA, IOType.INPUT,
                ManaRecipeDeclarations.inputPayload(amount)));
    }
    public MachineRecipeBuilder inputMana(long amount, float consumeChance) {
        return custom(new CustomRecipeIo(BotaniaManaIds.MANA, IOType.INPUT,
                ManaRecipeDeclarations.inputPayload(amount, consumeChance)));
    }
    public MachineRecipeBuilder outputMana(long amount) {
        return custom(new CustomRecipeIo(BotaniaManaIds.MANA, IOType.OUTPUT,
                ManaRecipeDeclarations.outputPayload(amount)));
    }
    public MachineRecipeBuilder outputMana(long amount, float chance) {
        return custom(new CustomRecipeIo(BotaniaManaIds.MANA, IOType.OUTPUT,
                ManaRecipeDeclarations.outputPayload(amount, chance)));
    }
    public MachineRecipeBuilder outputSource(long amount) {
        return custom(new CustomRecipeIo(ArsSourceIds.SOURCE, IOType.OUTPUT,
                SourceRecipeDeclarations.outputPayload(amount)));
    }
    public MachineRecipeBuilder outputSource(long amount, float chance) {
        return custom(new CustomRecipeIo(ArsSourceIds.SOURCE, IOType.OUTPUT,
                SourceRecipeDeclarations.outputPayload(amount, chance)));
    }
    public MachineRecipeBuilder outputEnergy(long fePerTick) { return requirement(new EnergyRequirement(IOType.OUTPUT, new EnergyInput(fePerTick).fePerTick())); }
    public MachineRecipeBuilder lightningInput(LightningTier tier, long amount) { return requirement(LightningRequirement.input(tier, amount)); }
    public MachineRecipeBuilder lightningOutput(LightningTier tier, long amount) { return lightningOutput(tier, amount, 1F); }
    public MachineRecipeBuilder lightningOutput(LightningTier tier, long amount, float chance) { return requirement(LightningRequirement.output(tier, amount, chance)); }

    /**
     * Alias for {@link #inputEnergy(long)} measured in FE per tick.
     *
     * @param fePerTick required energy rate in FE/t
     * @return this builder
     * @author howxu <dev@howxu.cn>
     */
    public MachineRecipeBuilder iFEt(long fePerTick) { return inputEnergy(fePerTick); }

    /**
     * Alias for {@link #outputEnergy(long)} measured in FE per tick.
     *
     * @param fePerTick produced energy rate in FE/t
     * @return this builder
     * @author howxu <dev@howxu.cn>
     */
    public MachineRecipeBuilder oFEt(long fePerTick) { return outputEnergy(fePerTick); }
    public MachineRecipeBuilder outputItem(Item item, int count) { return requirement(ItemRequirement.output(new ItemOutput(item, count))); }
    public MachineRecipeBuilder outputItem(ItemStack stack) { return requirement(ItemRequirement.output(new ItemOutput(stack))); }
    public MachineRecipeBuilder outputItem(ItemStack stack, DataComponentPredicateSet components) { return requirement(ItemRequirement.output(new ItemOutput(stack, components))); }
    public MachineRecipeBuilder outputChance(ItemStack stack, float chance) { return requirement(ItemRequirement.output(new ItemOutput(stack, chance))); }
    public MachineRecipeBuilder outputChance(ItemStack stack, float chance, DataComponentPredicateSet components) { return requirement(ItemRequirement.output(new ItemOutput(stack, chance, components))); }
    public MachineRecipeBuilder levelRequirement(ResourceLocation typeId, ResourceLocation levelId) { return requirement(new LevelRequirement(typeId, levelId)); }
    public MachineRecipeBuilder stageRequirement(int minStage) { return requirement(new StageRequirement(minStage)); }
    public MachineRecipeBuilder dimensionRequirement(ResourceLocation id) { return requirement(new DimensionRequirement(List.of(id), false)); }
    public MachineRecipeBuilder biomeRequirement(ResourceLocation id) { return requirement(new BiomeRequirement(List.of(id), List.of(), false)); }
    public MachineRecipeBuilder positionRequirement(String x, String y, String z) { return requirement(PositionRequirement.of(x, y, z)); }
    public MachineRecipeBuilder weatherRequirement(WeatherType... weather) { return requirement(new WeatherRequirement(List.of(weather), false)); }
    public MachineRecipeBuilder timeRequirement(String... intervals) { return requirement(new TimeRequirement(List.of(intervals))); }
    public MachineRecipeBuilder requiredHost(ResourceLocation hostId) { requiredHosts.add(new RequiredHost(hostId)); return this; }
    public MachineRecipeBuilder requirement(MachineRequirement requirement) { if (requirement == null) throw new IllegalArgumentException("requirement null"); requirements.add(MachineRequirement.copyOf(requirement)); return this; }
    public MachineRecipeBuilder custom(CustomRecipeIo io) {
        CustomRecipeIo validated = RecipeIoValidation.custom(io.typeId(), io.ioType(), io.payload());
        if (validated.ioType().isInput() || OutputRegistry.typeFor(validated.typeId()) == null) {
            return requirement(RecipeIoValidation.decodeRequirement(validated));
        }
        customOutputs.add(validated);
        return this;
    }
    public MachineRecipeBuilder smartInterface(SmartInterfaceRequirement requirement) {
        if (requirement == null) throw new IllegalArgumentException("smart interface requirement null");
        return requirement(requirement);
    }
    public MachineRecipeBuilder modifier(ResourceLocation modifierId) { if (modifierId == null) throw new IllegalArgumentException("modifier id null"); modifierIds.add(modifierId); return this; }

    public MachineRecipeDefinition build() {
        if (recipePoolId == null) {
            throw new IllegalStateException("Recipe " + id + " must specify a recipe pool");
        }
        return new MachineRecipeDefinition(id, recipePoolId, tickTime, priority, 1,
                cancelRecipeOnPerTickFailure, parallelized, allowPartialOutputs, requirements, customOutputs, modifierIds,
                Set.copyOf(requiredHosts));
    }

    /**
     * Builds the canonical chemical input payload from a public {@link ChemicalIngredient}.
     *
     * @param ingredient validated chemical ingredient
     * @return immutable JSON payload for {@code RecipeIoValidation.custom}
     * @author howxu <dev@howxu.cn>
     */
    public static JsonObject chemicalInputPayload(ChemicalIngredient ingredient) {
        if (ingredient == null) throw new IllegalArgumentException("ingredient must not be null");
        JsonObject payload = new JsonObject();
        payload.addProperty("type", MekanismPortFamilies.CHEMICAL.toString());
        payload.addProperty("kind", ingredient.kind().name().toLowerCase(Locale.ROOT));
        payload.addProperty("id", ingredient.id().toString());
        payload.addProperty("amount", ingredient.amount());
        payload.addProperty("io", IOType.INPUT.name().toLowerCase(Locale.ROOT));
        return payload;
    }

    /**
     * Builds the canonical chemical input payload from a public {@link ChemicalIngredient} with a consume chance override.
     *
     * @param ingredient validated chemical ingredient
     * @param consumeChance consume chance value; emits {@code consume_chance} only when not 1F
     * @return immutable JSON payload for {@code RecipeIoValidation.custom}
     * @author howxu <dev@howxu.cn>
     */
    public static JsonObject chemicalInputPayload(ChemicalIngredient ingredient, float consumeChance) {
        if (!Float.isFinite(consumeChance) || consumeChance < 0F || consumeChance > 1F) {
            throw new IllegalArgumentException("consumeChance must be in [0, 1]");
        }
        JsonObject payload = chemicalInputPayload(ingredient);
        if (consumeChance != 1F) payload.addProperty("consume_chance", consumeChance);
        return payload;
    }

    /**
     * Builds the canonical chemical output payload from a public {@link ChemicalOutput}.
     *
     * @param output validated chemical output
     * @return immutable JSON payload for {@code RecipeIoValidation.custom}
     * @author howxu <dev@howxu.cn>
     */
    public static JsonObject chemicalOutputPayload(ChemicalOutput output) {
        if (output == null) throw new IllegalArgumentException("output must not be null");
        JsonObject payload = new JsonObject();
        payload.addProperty("type", MekanismPortFamilies.CHEMICAL.toString());
        payload.addProperty("id", output.id().toString());
        payload.addProperty("amount", output.amount());
        payload.addProperty("chance", output.chance());
        return payload;
    }

    /**
     * Builds the canonical minimum temperature payload for {@code mmcr:mekanism_heat_temperature}.
     *
     * @param temperature minimum required temperature
     * @return immutable JSON payload for {@code RecipeIoValidation.custom}
     * @author howxu <dev@howxu.cn>
     */
    public static JsonObject heatInputPayload(double temperature) {
        return heatPayload(HeatRequirement.minimumTemperature(temperature),
                MekanismPortFamilies.HEAT_TEMPERATURE, IOType.INPUT);
    }

    /**
     * Builds the canonical heat output payload for {@code mmcr:mekanism_heat}.
     *
     * @param heat produced heat value
     * @return immutable JSON payload for {@code RecipeIoValidation.custom}
     * @author howxu <dev@howxu.cn>
     */
    public static JsonObject heatOutputPayload(double heat) {
        return heatPayload(HeatRequirement.outputHeat(heat),
                MekanismPortFamilies.HEAT, IOType.OUTPUT);
    }

    /**
     * Builds the canonical heat payload for a typed {@link HeatRequirement} targeting a port family.
     *
     * @param requirement validated heat requirement
     * @param typeId target port family identifier
     * @param io recipe IO direction
     * @return immutable JSON payload for {@code RecipeIoValidation.custom}
     * @author howxu <dev@howxu.cn>
     */
    public static JsonObject heatPayload(HeatRequirement requirement, ResourceLocation typeId, IOType io) {
        if (requirement == null) throw new IllegalArgumentException("requirement must not be null");
        if (typeId == null) throw new IllegalArgumentException("typeId must not be null");
        if (io == null) throw new IllegalArgumentException("io must not be null");
        JsonObject payload = new JsonObject();
        payload.addProperty("type", typeId.toString());
        payload.addProperty("io", io.name().toLowerCase(Locale.ROOT));
        payload.addProperty("value", requirement.value());
        return payload;
    }

}
