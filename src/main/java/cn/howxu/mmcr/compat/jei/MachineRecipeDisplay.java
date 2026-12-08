package cn.howxu.mmcr.compat.jei;

import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;

import cn.howxu.mmcr.api.machine.SmartInterfaceModifier;
import cn.howxu.mmcr.api.recipe.MachineOutput;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.component.DataComponentPredicateSet;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.requirement.FluidRequirement;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.compat.create.client.StressDetails;
import cn.howxu.mmcr.compat.mekanism.loaded.LoadedChemicalRequirement;
import cn.howxu.mmcr.compat.mekanism.client.HeatDetails;
import cn.howxu.mmcr.compat.mekanism.loaded.MekanismTemperatureDisplay;
import cn.howxu.mmcr.compat.pneumaticcraft.client.AirDetails;
import cn.howxu.mmcr.util.ReadableNumber;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import com.mojang.serialization.DynamicOps;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.crafting.FluidIngredient;
import mezz.jei.api.recipe.RecipeIngredientRole;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.OptionalDouble;
import java.util.stream.Collectors;

import java.util.stream.Stream;

/**
 * Immutable JEI-facing view of a machine recipe.
 *
 * @author howxu <dev@howxu.cn>
 */
public record MachineRecipeDisplay(
        MachineRecipe recipe,
        ResourceLocation recipeId,
        ResourceLocation recipePoolId,
        int durationTicks,
        List<ItemInputDisplay> itemInputs,
        List<ItemOutputDisplay> itemOutputs,
        List<FluidInputDisplay> fluidInputs,
        List<ChemicalInputDisplay> chemicalInputs,
        List<FluidOutputDisplay> fluidOutputs,
        List<EnergyIngredient> energyInputs,
        List<EnergyIngredient> energyOutputs,
        List<MachineOutput> outputs,
        List<SmartInterfaceDisplay> smartInterfaceInputs,
        List<SmartInterfaceDisplay> smartInterfaceOutputs,
        List<SmartInterfaceModifierDisplay> smartInterfaceModifiers,
        Set<ResourceLocation> requiredHostIds
) {

    public MachineRecipeDisplay {
        requiredHostIds = sortedHostIds(requiredHostIds);
    }

    public static MachineRecipeDisplay from(MachineRecipe recipe) {
        return from(recipe, null);
    }

    public static MachineRecipeDisplay from(MachineRecipe recipe, RegistryAccess registryAccess) {
        DynamicOps<JsonElement> componentOps = registryAccess == null
                ? JsonOps.INSTANCE
                : RegistryOps.create(JsonOps.INSTANCE, registryAccess);
        var parts = new Parts(componentOps);
        for (var requirement : recipe.runtimeRequirements()) {
            JeiIngredientAdapterRegistry.get(requirement.type().id()).ifPresent(adapter -> adapter.collect(requirement, parts));
            for (var provider : RecipeDetails.providers()) {
                if (provider.handles(requirement)) provider.collect(requirement, parts);
            }
        }
        return new MachineRecipeDisplay(recipe, recipe.id(), recipe.recipePoolId(), recipe.tickTime(),
                List.copyOf(parts.itemInputs), List.copyOf(parts.itemOutputs), List.copyOf(parts.fluidInputs),
                List.copyOf(parts.chemicalInputs), List.copyOf(parts.fluidOutputs), List.copyOf(parts.energyInputs),
                List.copyOf(parts.energyOutputs), List.copyOf(parts.outputs), List.copyOf(parts.smartInputs),
                List.copyOf(parts.smartOutputs), List.of(), recipe.requiredHostIds());
    }

    /** Native widgets only. Other adapters supply their slots via entries() or rows via RecipeDetails.
     * @author HowXu {@literal <dev@howxu.cn>} */
    public static final class Parts {
        final DynamicOps<JsonElement> componentOps;
        final List<ItemInputDisplay> itemInputs = new ArrayList<>();
        final List<ItemOutputDisplay> itemOutputs = new ArrayList<>();
        final List<FluidInputDisplay> fluidInputs = new ArrayList<>();
        final List<FluidOutputDisplay> fluidOutputs = new ArrayList<>();
        final List<ChemicalInputDisplay> chemicalInputs = new ArrayList<>();
        final List<EnergyIngredient> energyInputs = new ArrayList<>(), energyOutputs = new ArrayList<>();
        final List<SmartInterfaceDisplay> smartInputs = new ArrayList<>(), smartOutputs = new ArrayList<>();
        final List<MachineOutput> outputs = new ArrayList<>();

        private Parts(DynamicOps<JsonElement> componentOps) { this.componentOps = componentOps; }
        public void chemicalInput(ChemicalInputDisplay input) { chemicalInputs.add(input); }
    }

    private static Set<ResourceLocation> sortedHostIds(Set<ResourceLocation> ids) {
        if (ids == null || ids.isEmpty()) return Set.of();
        return ids.stream()
                .sorted(Comparator.comparing(ResourceLocation::toString))
                .collect(Collectors.collectingAndThen(Collectors.toCollection(LinkedHashSet::new), Collections::unmodifiableSet));
    }

    public List<Component> tooltips() {
        Stream<Component> interfaceTooltips = Stream.concat(
                        Stream.concat(smartInterfaceInputs.stream(), smartInterfaceOutputs.stream())
                                .map(SmartInterfaceDisplay::tooltip),
                        smartInterfaceModifiers.stream().map(SmartInterfaceModifierDisplay::tooltip));
        return Stream.concat(minimumTemperature().stream().mapToObj(MachineRecipeDisplay::minimumTemperatureLabel), interfaceTooltips)
                .toList();
    }

    public OptionalDouble minimumTemperature() { return HeatDetails.minimumTemperature(recipe); }
    public OptionalDouble outputHeat() { return HeatDetails.outputHeat(recipe); }
    public List<StressDisplay> stressInputs() { return StressDetails.values(recipe, IOType.INPUT); }
    public List<StressDisplay> stressOutputs() { return StressDetails.values(recipe, IOType.OUTPUT); }

    /** Stress metadata uses minimum input RPM or specified output RPM; no ingredient slots are allocated.
     * @author howxu <dev@howxu.cn>
     */
    public record StressDisplay(double baseStress, double minRpm, double rpm, List<String> tags) {
        public StressDisplay { tags = List.copyOf(tags); }

        private String stressText(boolean input) {
            return BigDecimal.valueOf(input ? minRpm : Math.abs(rpm))
                    .multiply(BigDecimal.valueOf(baseStress)).stripTrailingZeros().toPlainString();
        }

        public Component label(boolean input) {
            return Component.translatable(input ? "jei.mmcr.machine_recipe.stress_in"
                    : "jei.mmcr.machine_recipe.stress_out", stressText(input));
        }

        public List<Component> tooltip(boolean input) {
            Component formula = Component.translatable("jei.mmcr.machine_recipe.stress_formula",
                    BigDecimal.valueOf(input ? minRpm : rpm).stripTrailingZeros().toPlainString(),
                    BigDecimal.valueOf(baseStress).stripTrailingZeros().toPlainString(), stressText(input));
            return input ? List.of(formula, Component.translatable("jei.mmcr.machine_recipe.stress_minimum_note"))
                    : List.of(formula);
        }
    }

    public List<AirDisplay> airInputs() { return AirDetails.values(recipe, IOType.INPUT); }
    public List<AirDisplay> airOutputs() { return AirDetails.values(recipe, IOType.OUTPUT); }

    /** Air is the resource; minimum pressure is an input condition, including zero-rate inputs.
     * @author howxu <dev@howxu.cn>
     */
    public record AirDisplay(long airPerTick, float minPressure, List<String> tags, float chance) {
        public AirDisplay { tags = List.copyOf(tags); }

        public AirDisplay(long airPerTick, float minPressure, List<String> tags) {
            this(airPerTick, minPressure, tags, 1F);
        }

        private String pressureText() {
            return new BigDecimal(Float.toString(minPressure)).stripTrailingZeros().toPlainString();
        }

        public Component label(boolean input) {
            if (!input) return withChanceLabel(Component.translatable("jei.mmcr.machine_recipe.air_out",
                    ReadableNumber.format(airPerTick)), chance, false);
            if (airPerTick == 0) return Component.translatable("jei.mmcr.machine_recipe.air_condition", pressureText());
            return withChanceLabel(Component.translatable("jei.mmcr.machine_recipe.air_in",
                    ReadableNumber.format(airPerTick), pressureText()), chance, true);
        }

        public List<Component> tooltip(boolean input) {
            List<Component> tooltip = new ArrayList<>();
            if (!input) tooltip.add(Component.translatable("jei.mmcr.machine_recipe.air_out.tooltip", airPerTick));
            else if (airPerTick == 0) return List.of(Component.translatable("jei.mmcr.machine_recipe.air_condition.tooltip", pressureText()));
            else tooltip.add(Component.translatable("jei.mmcr.machine_recipe.air_in.tooltip", airPerTick, pressureText()));
            if (chance < 1F) {
                tooltip.add(chanceComponent(chance, input));
                tooltip.add(Component.translatable("jei.mmcr.machine_recipe.air_chance_per_tick"));
            }
            return List.copyOf(tooltip);
        }
    }

    public static Component withChanceLabel(Component label, float chance, boolean input) {
        return chance >= 1F ? label : Component.translatable("jei.mmcr.machine_recipe.chanced_resource",
                label, chanceComponent(chance, input));
    }

    private static Component chanceComponent(float chance, boolean input) {
        if (input && chance == 0F) return Component.translatable("jei.mmcr.machine_recipe.keep");
        return Component.translatable(input ? "jei.mmcr.machine_recipe.consume_chance"
                : "jei.mmcr.machine_recipe.output_chance", Math.round(chance * 100F) + "%");
    }

    public static Component minimumTemperatureLabel(double kelvin) {
        var unit = MekanismTemperatureDisplay.configuredUnit();
        return Component.translatable("jei.mmcr.machine_recipe.mekanism_temperature",
                MekanismTemperatureDisplay.fromKelvin(kelvin, unit), MekanismTemperatureDisplay.symbol(unit));
    }

    public static Component outputHeatLabel(double heat) {
        var unit = MekanismTemperatureDisplay.configuredUnit();
        return Component.translatable("jei.mmcr.machine_recipe.heat_output",
                MekanismTemperatureDisplay.fromHeat(heat, unit), MekanismTemperatureDisplay.symbol(unit));
    }

    /**
     * Converts effective recipe requirements through the registered JEI type adapters.
     * Unknown types remain visible as text entries so a newly registered requirement
     * cannot prevent its machine category from loading.
     */
    public List<JeiDisplayEntry> entries() {
        return recipe.runtimeRequirements().stream()
                .filter(requirement -> requirement.displaysIngredientSlot()
                        && RecipeDetails.providers().stream().noneMatch(provider -> provider.handles(requirement)))
                .map(requirement -> new RecipeIoEntry(
                        requirement.io() == RecipeModifier.IOType.INPUT
                                ? RecipeIngredientRole.INPUT : RecipeIngredientRole.OUTPUT,
                        requirement))
                .flatMap(entry -> JeiIngredientAdapterRegistry.display(entry)
                        .map(Stream::of)
                        .orElseGet(() -> Stream.of(JeiIngredientAdapterRegistry.textEntry(entry))))
                .toList();
    }

    public record SmartInterfaceDisplay(Component type, String value, boolean input, Component tooltip) {
        public Component label() {
            return Component.translatable("mmcr.smart_interface.value", type, value);
        }
    }

    public record SmartInterfaceModifierDisplay(String type, String target, String scope, boolean chance,
            RecipeModifier.Operation operation) {
        static SmartInterfaceModifierDisplay from(SmartInterfaceModifier modifier) {
            return new SmartInterfaceModifierDisplay(modifier.interfaceType(), modifier.target(), modifier.scope(),
                    modifier.affectsChance(), modifier.operation());
        }

        public String label() {
            return type + " -> " + target;
        }

        public Component tooltip() {
            return Component.translatable("jei.mmcr.smart_interface.modifier.function",
                    Component.translatable("mmcr.smart_interface.type." + type), target, scope,
                    Component.translatable(chance ? "jei.mmcr.smart_interface.modifier.chance"
                            : "jei.mmcr.smart_interface.modifier.amount"), operation.name());
        }
    }

    /**
     * Recipe data for one fluid input. The {@code ingredient} field is intentionally left
     * nullable to mirror {@link FluidRequirement#fluid()} so empty / unbound tag ingredients
     * remain representable; the JEI renderer skips slots whose ingredient is null or empty.
     */
    public record FluidInputDisplay(
            @Nullable FluidIngredient ingredient,
            int amount,
            float consumeChance
    ) {
        public FluidInputDisplay {
            if (amount < 0) throw new IllegalArgumentException("amount must be non-negative");
            if (!Float.isFinite(consumeChance) || consumeChance < 0F || consumeChance > 1F) {
                throw new IllegalArgumentException("consumeChance must be in [0, 1]");
            }
        }
    }

    /**
     * Recipe data for one chemical input. Used by the JEI overlay/tooltip code path
     * so the consume-chance semantics from {@link LoadedChemicalRequirement} survive the
     * conversion from internal {@link MachineRequirement} to {@link JeiDisplayEntry}.
     */
    public record ChemicalInputDisplay(
            cn.howxu.mmcr.api.compat.mekanism.ChemicalIngredient ingredient,
            long amount,
            float consumeChance
    ) {
        public ChemicalInputDisplay {
            Objects.requireNonNull(ingredient, "ingredient");
            if (amount <= 0L) throw new IllegalArgumentException("amount must be positive");
            if (!Float.isFinite(consumeChance) || consumeChance < 0F || consumeChance > 1F) {
                throw new IllegalArgumentException("consumeChance must be in [0, 1]");
            }
        }
    }


    /**
     * Recipe data for one item input. Mirrors the vanilla anvil recipe layout: the slot
     * builder takes pre-built {@link ItemStack}s, while the recipe's data constraints live
     * here as a {@link DataComponentPredicateSet}. {@link #stacks()} is what gets handed to
     * JEI; it copies every {@code baseStack} and writes the constraints onto the copy via
     * {@link DataComponentPredicateSet#applyTo(ItemStack)}, the same {@code stack.set(...)}
     * path the anvil plugin uses.
     */
    public record ItemInputDisplay(
            Ingredient ingredient,
            List<ItemStack> baseStacks,
            int count,
            float consumeChance,
            DataComponentPredicateSet components,
            DynamicOps<?> componentOps
    ) {
        public ItemInputDisplay {
            baseStacks = baseStacks.stream().map(ItemStack::copy).toList();
            components = components == null ? DataComponentPredicateSet.EMPTY : components;
            componentOps = componentOps == null ? JsonOps.INSTANCE : componentOps;
        }

        public ItemInputDisplay(List<ItemStack> baseStacks, int count, float consumeChance) {
            this(null, baseStacks, count, consumeChance, DataComponentPredicateSet.EMPTY, JsonOps.INSTANCE);
        }

        public List<ItemStack> stacks() {
            return baseStacks.stream()
                    .map(stack -> {
                        ItemStack copy = stack.copy();
                        components.applyTo(copy, componentOps);
                        return copy;
                    })
                    .toList();
        }

        public boolean hasUnexportedComponentConstraints() {
            return !components.isEmpty() && components.exactPatch().isEmpty();
        }
    }

    /**
     * Recipe data for one item output. Unlike the input side, the output stack already
     * carries its full component patch (custom name, enchantments, etc.) straight from the
     * recipe definition. The wrapper exists to keep the JEI data path symmetric with
     * {@link ItemInputDisplay} and to keep the chance for chanced outputs alongside the
     * stack.
     * <p>
     * Hand the stack to JEI via {@code IRecipeSlotBuilder#add(ItemStack)} rather than
     * {@code addItemStacks}. On this version of JEI, routing an item with an empty
     * component patch through the list path leaves the output slot blank; the direct
     * {@code add} call renders correctly regardless of whether the stack carries data.
     */
    public record ItemOutputDisplay(ItemStack stack, float chance) {
        public ItemOutputDisplay {
            stack = stack == null ? ItemStack.EMPTY : stack.copy();
            chance = MachineOutput.clampChance(chance);
        }
    }

    /**
     * Recipe data for one fluid output, retaining the chance required by JEI overlays and tooltips.
     */
    public record FluidOutputDisplay(FluidStack stack, float chance) {
        public FluidOutputDisplay {
            stack = stack == null ? FluidStack.EMPTY : stack.copy();
            chance = MachineOutput.clampChance(chance);
        }
    }

    static String describeStack(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return "<empty>";
        String name = stack.getItem().builtInRegistryHolder().getRegisteredName();
        String components = stack.getComponentsPatch().entrySet().stream()
                .map(e -> e.getKey() + "=" + e.getValue())
                .collect(Collectors.joining(", ", "[", "]"));
        return name + " x" + stack.getCount() + (components.length() > 2 ? " patch=" + components : "");
    }
}
