package cn.howxu.mmcr.compat.kubejs;

import cn.howxu.mmcr.registry.PortKinds;

import cn.howxu.mmcr.api.machine.BlockPredicate;
import cn.howxu.mmcr.api.machine.PortRequirementSpec;
import cn.howxu.mmcr.api.machine.PortTierRequirementSpec;
import cn.howxu.mmcr.api.machine.level.LevelSlot;
import cn.howxu.mmcr.api.machine.modifier.MachineModifier;
import cn.howxu.mmcr.api.compat.mekanism.ChemicalIngredient;
import cn.howxu.mmcr.api.compat.mekanism.ChemicalOutput;
import cn.howxu.mmcr.api.compat.mekanism.MekanismPortFamilies;
import cn.howxu.mmcr.compat.ars_nouveau.ArsSourceIds;
import cn.howxu.mmcr.compat.ars_nouveau.SourceRecipeDeclarations;
import cn.howxu.mmcr.compat.ars_nouveau.SourceRequirement;
import cn.howxu.mmcr.compat.botania.BotaniaManaIds;
import cn.howxu.mmcr.compat.botania.ManaRecipeDeclarations;
import cn.howxu.mmcr.compat.botania.ManaRequirement;
import cn.howxu.mmcr.api.controller.ControllerScreenTextScope;
import cn.howxu.mmcr.api.recipe.MachineIngredient;
import cn.howxu.mmcr.api.recipe.MachineOutput;
import cn.howxu.mmcr.api.recipe.component.DataComponentPredicateSet;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.SmartInterfaceRequirement;
import cn.howxu.mmcr.api.recipe.requirement.LevelRequirement;
import cn.howxu.mmcr.api.recipe.MachineRecipeBuilder;
import cn.howxu.mmcr.api.recipe.requirement.StageRequirement;
import cn.howxu.mmcr.api.recipe.requirement.DimensionRequirement;
import cn.howxu.mmcr.api.recipe.requirement.BiomeRequirement;
import cn.howxu.mmcr.api.recipe.requirement.PositionRequirement;
import cn.howxu.mmcr.api.recipe.requirement.WeatherRequirement;
import cn.howxu.mmcr.api.recipe.requirement.WeatherType;
import cn.howxu.mmcr.api.recipe.requirement.TimeRequirement;
import cn.howxu.mmcr.api.capability.plan.OutputPolicy;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;
import cn.howxu.mmcr.api.recipe.CustomRecipeIo;
import cn.howxu.mmcr.api.recipe.RecipeIoValidation;
import cn.howxu.mmcr.compat.pneumaticcraft.AirRequirement;
import cn.howxu.mmcr.compat.create.StressRequirement;
import cn.howxu.mmcr.compat.pneumaticcraft.PneumaticIds;
import cn.howxu.mmcr.api.machine.definition.ModifierDefinition;
import cn.howxu.mmcr.api.machine.definition.ModifierUse;
import cn.howxu.mmcr.api.machine.definition.MachineBehaviorContext;
import cn.howxu.mmcr.api.data.view.DataValue;
import cn.howxu.mmcr.api.network.view.MachineReference;
import cn.howxu.mmcr.api.network.view.NetworkApi;
import cn.howxu.mmcr.api.network.view.NetworkInterfaceReference;
import cn.howxu.mmcr.api.network.view.RequestBody;

import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.api.presentation.ReadableNumber;
import dev.latvian.mods.kubejs.util.RegistryAccessContainer;
import dev.latvian.mods.rhino.util.HideFromJS;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.neoforged.neoforge.fluids.crafting.FluidIngredient;
import net.neoforged.neoforge.fluids.FluidStack;

import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.math.BigInteger;

/**
 * Public declaration helpers exposed to KubeJS through {@code MMCR.getAPI()} and MMCR event objects.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class KubeJSApi {
    private final ScreenScopeValues screenScope = new ScreenScopeValues();
    private final RecipeIoValues recipeIO = new RecipeIoValues();
    private final OutputPolicyValues outputPolicy = new OutputPolicyValues();
    private final ModifierOperationValues modifierOperation = new ModifierOperationValues();

    public ScreenScopeValues screenScope() {
        return screenScope;
    }

    public RecipeIoValues recipeIO() {
        return recipeIO;
    }

    public OutputPolicyValues outputPolicy() {
        return outputPolicy;
    }

    public ModifierOperationValues modifierOperation() {
        return modifierOperation;
    }

    /**
     * KubeJS-visible controller screen text scope constants.
     *
     * @author howxu <dev@howxu.cn>
     */
    public static final class ScreenScopeValues {
        public final ControllerScreenTextScope CONTROLLER = ControllerScreenTextScope.CONTROLLER;
        public final ControllerScreenTextScope OPERATION = ControllerScreenTextScope.OPERATION;
    }

    /** KubeJS-visible recipe input/output direction constants.
     * @author howxu <dev@howxu.cn>
     */
    public static final class RecipeIoValues {
        public final IOType INPUT = IOType.INPUT;
        public final IOType OUTPUT = IOType.OUTPUT;
    }

    /** KubeJS-visible machine output policy constants.
     * @author howxu <dev@howxu.cn>
     */
    public static final class OutputPolicyValues {
        public final OutputPolicy REQUIRE_FULL = OutputPolicy.REQUIRE_FULL;
        public final OutputPolicy ALLOW_PARTIAL = OutputPolicy.ALLOW_PARTIAL;
    }

    /** KubeJS-visible recipe modifier operation constants.
     * @author howxu <dev@howxu.cn>
     */
    public static final class ModifierOperationValues {
        public final RecipeModifier.Operation ADD = RecipeModifier.Operation.ADD;
        public final RecipeModifier.Operation ADD_RATIO = RecipeModifier.Operation.ADD_RATIO;
        public final RecipeModifier.Operation MULTIPLY = RecipeModifier.Operation.MULTIPLY;
        public final RecipeModifier.Operation SUBTRACT = RecipeModifier.Operation.SUBTRACT;
        public final RecipeModifier.Operation DIVIDE = RecipeModifier.Operation.DIVIDE;
    }

    public String readableNumber(long value) {
        return ReadableNumber.formatCompact(value);
    }

    public String readableNumberBigInt(BigInteger value) {
        return ReadableNumber.formatCompact(value);
    }

    public String readableNumberBigDecimal(BigDecimal value) {
        return ReadableNumber.formatCompact(value);
    }

    public String readableNumberExact(long value) {
        return ReadableNumber.formatExact(value);
    }

    public String readableNumberFull(long value) {
        return ReadableNumber.format(value);
    }

    public String readableNumberFullBigInt(BigInteger value) {
        return ReadableNumber.format(value);
    }

    public String readableNumberFullBigDecimal(BigDecimal value) {
        return ReadableNumber.format(value);
    }

    public String readableNumberForSlot(long value, int scale, String unit) {
        return ReadableNumber.formatForSlot(value, scale, unit);
    }

    public ResourceLocation id(String id) {
        return ResourceLocation.parse(id);
    }

    public List<NetworkInterfaceReference> networkInterfaces(MachineBehaviorContext context) {
        return NetworkApi.interfaces(context);
    }

    public void sendRequest(NetworkInterfaceReference source, MachineReference target, String requestId, Object body) {
        sendRequest(source, target, ResourceLocation.parse(requestId), body);
    }

    public void sendRequest(NetworkInterfaceReference source, MachineReference target, ResourceLocation requestId, Object body) {
        DataValue value = dataValue(body);
        Map<String, DataValue> values = value.asMap().orElseThrow(() ->
                new IllegalArgumentException("Network request body must be a map"));
        NetworkApi.sendRequest(source, target, requestId, RequestBody.of(values));
    }

    public DataValue dataValue(Object value) {
        return toDataValue(value);
    }

    public BlockPredicate air() { return new BlockPredicate.Air(); }
    public BlockPredicate any() { return new BlockPredicate.Any(); }
    public BlockPredicate coupler() { return BlockPredicate.machineCoupler(); }
    public BlockPredicate anyOfItemInput() { return KubeJSInterfaceHelpers.anyOfItemInput(); }
    public BlockPredicate anyOfItemOutput() { return KubeJSInterfaceHelpers.anyOfItemOutput(); }
    public BlockPredicate anyOfFluidInput() { return KubeJSInterfaceHelpers.anyOfFluidInput(); }
    public BlockPredicate anyOfFluidOutput() { return KubeJSInterfaceHelpers.anyOfFluidOutput(); }
    public BlockPredicate anyOfEnergyInput() { return KubeJSInterfaceHelpers.anyOfEnergyInput(); }
    public BlockPredicate anyOfEnergyOutput() { return KubeJSInterfaceHelpers.anyOfEnergyOutput(); }
    public BlockPredicate anyOfSourceInput() { return KubeJSInterfaceHelpers.anyOfSourceInput(); }
    public BlockPredicate anyOfSourceOutput() { return KubeJSInterfaceHelpers.anyOfSourceOutput(); }
    public BlockPredicate anyOfSourcePorts() { return KubeJSInterfaceHelpers.anyOfSourcePorts(); }
    public BlockPredicate anySourceInput() { return anyOfSourceInput(); }
    public BlockPredicate anySourceOutput() { return anyOfSourceOutput(); }
    public BlockPredicate anySourcePorts() { return anyOfSourcePorts(); }
    public BlockPredicate anyOfManaInput() { return KubeJSInterfaceHelpers.anyOfManaInput(); }
    public BlockPredicate anyOfManaOutput() { return KubeJSInterfaceHelpers.anyOfManaOutput(); }
    public BlockPredicate anyOfManaPorts() { return KubeJSInterfaceHelpers.anyOfManaPorts(); }
    public BlockPredicate anyManaInput() { return anyOfManaInput(); }
    public BlockPredicate anyManaOutput() { return anyOfManaOutput(); }
    public BlockPredicate anyManaPorts() { return anyOfManaPorts(); }
    public BlockPredicate anyOfItemPorts() { return KubeJSInterfaceHelpers.anyOfItemPorts(); }
    public BlockPredicate anyOfFluidPorts() { return KubeJSInterfaceHelpers.anyOfFluidPorts(); }
    public BlockPredicate anyOfEnergyPorts() { return KubeJSInterfaceHelpers.anyOfEnergyPorts(); }
    public BlockPredicate anyOfChemicalPorts() { return KubeJSInterfaceHelpers.anyOfChemicalPorts(); }
    public BlockPredicate anyOfRadioactiveChemicalPorts() {
        return KubeJSInterfaceHelpers.anyOfRadioactiveChemicalPorts();
    }
    public BlockPredicate anyOfHeatPorts() { return KubeJSInterfaceHelpers.anyOfHeatPorts(); }
    public BlockPredicate anyOfStressInput() { return KubeJSInterfaceHelpers.anyOfStressInput(); }
    public BlockPredicate anyOfStressOutput() { return KubeJSInterfaceHelpers.anyOfStressOutput(); }
    public BlockPredicate anyOfStressPorts() { return KubeJSInterfaceHelpers.anyOfStressPorts(); }
    public BlockPredicate anyStressInput() { return anyOfStressInput(); }
    public BlockPredicate anyStressOutput() { return anyOfStressOutput(); }
    public BlockPredicate anyStressPorts() { return anyOfStressPorts(); }
    public BlockPredicate anyOfAirInput() { return KubeJSInterfaceHelpers.anyOfAirInput(); }
    public BlockPredicate anyOfAirOutput() { return KubeJSInterfaceHelpers.anyOfAirOutput(); }
    public BlockPredicate anyOfAirPorts() { return KubeJSInterfaceHelpers.anyOfAirPorts(); }
    public BlockPredicate anyAirInput() { return anyOfAirInput(); }
    public BlockPredicate anyAirOutput() { return anyOfAirOutput(); }
    public BlockPredicate anyAirPorts() { return anyOfAirPorts(); }
    public BlockPredicate anyOfUpgradeBus() { return KubeJSInterfaceHelpers.anyOfUpgradeBus(); }
    public BlockPredicate parallelControllers() { return KubeJSInterfaceHelpers.parallelControllers(); }
    public BlockPredicate smartInterface() { return KubeJSInterfaceHelpers.smartInterface(); }
    public BlockPredicate dataStorage() { return KubeJSInterfaceHelpers.dataStorage(); }
    public BlockPredicate factoryController() { return KubeJSInterfaceHelpers.factoryController(); }
    public BlockPredicate networkInterface() { return KubeJSInterfaceHelpers.networkInterface(); }

    public PortTierRequirementSpec sourceInputTier(String id) { return KubeJSInterfaceHelpers.sourceInputTier(id); }
    public PortTierRequirementSpec sourceOutputTier(String id) { return KubeJSInterfaceHelpers.sourceOutputTier(id); }
    public PortTierRequirementSpec manaInputTier(String id) { return KubeJSInterfaceHelpers.manaInputTier(id); }
    public PortTierRequirementSpec manaOutputTier(String id) { return KubeJSInterfaceHelpers.manaOutputTier(id); }

    public BlockPredicate ports() { return KubeJSInterfaceHelpers.ports(); }

    public BlockPredicate block(String blockId) {
        return block(ResourceLocation.parse(blockId));
    }

    public BlockPredicate block(ResourceLocation blockId) {
        return new BlockPredicate.OfBlock(requireBlock(blockId));
    }

    public BlockPredicate state(String blockStateId) {
        int propertiesStart = blockStateId.indexOf('[');
        if (propertiesStart < 0) return new BlockPredicate.OfBlockState(requireBlock(blockStateId).defaultBlockState());
        if (!blockStateId.endsWith("]")) throw new IllegalArgumentException("Invalid block state: " + blockStateId);
        BlockState state = requireBlock(blockStateId.substring(0, propertiesStart)).defaultBlockState();
        String properties = blockStateId.substring(propertiesStart + 1, blockStateId.length() - 1);
        if (properties.isEmpty()) throw new IllegalArgumentException("Invalid block state: " + blockStateId);
        for (String assignment : properties.split(",", -1)) {
            String[] pair = assignment.split("=", -1);
            if (pair.length != 2 || pair[0].isEmpty() || pair[1].isEmpty()) {
                throw new IllegalArgumentException("Invalid block state property: " + assignment);
            }
            Property<?> property = state.getBlock().getStateDefinition().getProperty(pair[0]);
            if (property == null) throw new IllegalArgumentException("Unknown block state property: " + pair[0]);
            state = setProperty(state, property, pair[1]);
        }
        return new BlockPredicate.OfBlockState(state);
    }

    public BlockPredicate tag(String tagId) {
        return tag(ResourceLocation.parse(tagId));
    }

    // Keep property expressions on the String path before KubeJS's eager ID converter runs.
    @HideFromJS
    public BlockPredicate state(ResourceLocation blockId) {
        return state(blockId.toString());
    }

    public BlockPredicate tag(ResourceLocation tagId) {
        var tag = TagKey.create(Registries.BLOCK, tagId);
        return new BlockPredicate.OfTag(tag);
    }

    public BlockPredicate anyOf(BlockPredicate... children) {
        if (children == null || children.length == 0) throw new IllegalArgumentException("anyOf requires children");
        return new BlockPredicate.AnyOf(List.of(children));
    }

    public PortRequirementSpec portRequirements(Map<String, Object> ranges) {
        var builder = PortRequirementSpec.builder();
        for (var entry : ranges.entrySet()) {
            Object range = entry.getValue();
            if (range instanceof Number min) builder.min(entry.getKey(), wholeNumber(min));
            else if (range instanceof List<?> values && values.size() == 2
                    && values.getFirst() instanceof Number min && values.get(1) instanceof Number max) {
                builder.range(entry.getKey(), wholeNumber(min), wholeNumber(max));
            } else throw new IllegalArgumentException("Invalid port range for " + entry.getKey());
        }
        return builder.build();
    }

    public PortTierRequirementSpec portTierRequirements(List<String> minimums) {
        List<PortTierRequirementSpec.Requirement> requirements = new ArrayList<>();
        for (String minimum : minimums) requirements.addAll(parseTierRequirement(minimum).requirements());
        return requirements.isEmpty() ? PortTierRequirementSpec.none() : new PortTierRequirementSpec(requirements);
    }

    public PortTierRequirementSpec chemicalInputTier(String id) { return KubeJSInterfaceHelpers.chemicalInputTier(id); }
    public PortTierRequirementSpec chemicalOutputTier(String id) { return KubeJSInterfaceHelpers.chemicalOutputTier(id); }
    public PortTierRequirementSpec radioactiveChemicalInputTier() { return KubeJSInterfaceHelpers.radioactiveChemicalInputTier(); }
    public PortTierRequirementSpec radioactiveChemicalOutputTier() { return KubeJSInterfaceHelpers.radioactiveChemicalOutputTier(); }
    public PortTierRequirementSpec heatInputTier() { return KubeJSInterfaceHelpers.heatInputTier(); }
    public PortTierRequirementSpec heatOutputTier() { return KubeJSInterfaceHelpers.heatOutputTier(); }
    public PortTierRequirementSpec stressInputTier() { return KubeJSInterfaceHelpers.stressInputTier(); }
    public PortTierRequirementSpec stressOutputTier() { return KubeJSInterfaceHelpers.stressOutputTier(); }
    public PortTierRequirementSpec airInputTier() { return KubeJSInterfaceHelpers.airInputTier(); }
    public PortTierRequirementSpec airOutputTier() { return KubeJSInterfaceHelpers.airOutputTier(); }

    public MachineIngredient itemInput(String itemId, long count) {
        return itemInput(ResourceLocation.parse(itemId), count);
    }

    public MachineIngredient itemInput(ResourceLocation itemId, long count) {
        return itemInput(itemId, count, 1F);
    }

    public MachineIngredient itemInput(String itemId, int count) {
        return itemInput(itemId, (long) count);
    }

    public MachineIngredient itemInput(ResourceLocation itemId, int count) {
        return itemInput(itemId, (long) count);
    }

    public MachineIngredient itemInput(String itemId, long count, float consumeChance) {
        return itemInput(ResourceLocation.parse(itemId), count, consumeChance);
    }

    public MachineIngredient itemInput(ResourceLocation itemId, long count, float consumeChance) {
        return new MachineIngredient.ItemIngredient(Ingredient.of(requireItem(itemId)), MachineOutput.recipeStackAmount(count), null, consumeChance);
    }

    public MachineIngredient itemInput(String itemId, int count, float consumeChance) {
        return itemInput(itemId, (long) count, consumeChance);
    }

    public MachineIngredient tagInput(String tagId, long count) {
        return tagInput(ResourceLocation.parse(tagId), count);
    }

    public MachineIngredient tagInput(ResourceLocation tagId, long count) {
        return tagInput(tagId, count, 1F);
    }

    public MachineIngredient tagInput(String tagId, int count) {
        return tagInput(tagId, (long) count);
    }

    public MachineIngredient tagInput(ResourceLocation tagId, int count) {
        return tagInput(tagId, (long) count);
    }

    public MachineIngredient tagInput(String tagId, long count, float consumeChance) {
        return tagInput(ResourceLocation.parse(tagId), count, consumeChance);
    }

    public MachineIngredient itemInput(ResourceLocation itemId, int count, float consumeChance) {
        return itemInput(itemId, (long) count, consumeChance);
    }

    public MachineIngredient tagInput(ResourceLocation tagId, long count, float consumeChance) {
        var tag = TagKey.create(Registries.ITEM, tagId);
        return new MachineIngredient.ItemIngredient(Ingredient.of(tag), MachineOutput.recipeStackAmount(count), null, consumeChance);
    }

    public MachineIngredient tagInput(String tagId, int count, float consumeChance) {
        return tagInput(tagId, (long) count, consumeChance);
    }

    public MachineIngredient fluidInput(String fluidId, long amount) {
        return fluidInput(ResourceLocation.parse(fluidId), amount);
    }

    public MachineIngredient tagInput(ResourceLocation tagId, int count, float consumeChance) {
        return tagInput(tagId, (long) count, consumeChance);
    }

    public MachineIngredient fluidInput(ResourceLocation fluidId, long amount) {
        if (!BuiltInRegistries.FLUID.containsKey(fluidId)) throw new IllegalArgumentException("Unknown fluid: " + fluidId);
        return new MachineIngredient.FluidIngredient(FluidIngredient.of(BuiltInRegistries.FLUID.get(fluidId)), MachineOutput.recipeStackAmount(amount));
    }

    public MachineIngredient fluidInput(String fluidId, int amount) {
        return fluidInput(fluidId, (long) amount);
    }

    public FluidStack fluidStack(String fluidId, long amount) {
        return fluidStack(ResourceLocation.parse(fluidId), amount);
    }

    public MachineIngredient fluidInput(ResourceLocation fluidId, int amount) {
        return fluidInput(fluidId, (long) amount);
    }

    public FluidStack fluidStack(ResourceLocation fluidId, long amount) {
        if (!BuiltInRegistries.FLUID.containsKey(fluidId)) throw new IllegalArgumentException("Unknown fluid: " + fluidId);
        return new FluidStack(BuiltInRegistries.FLUID.get(fluidId), MachineOutput.recipeStackAmount(amount));
    }

    public FluidStack fluidStack(String fluidId, int amount) {
        return fluidStack(fluidId, (long) amount);
    }

    public MachineIngredient energyInput(long fePerTick) { return new MachineIngredient.EnergyIngredient(fePerTick); }
    public FluidStack fluidStack(ResourceLocation fluidId, int amount) {
        return fluidStack(fluidId, (long) amount);
    }

    public MachineIngredient energyOutput(long fePerTick) {
        return new MachineIngredient.EnergyIngredient(RecipeModifier.IOType.OUTPUT, fePerTick);
    }

    public CustomRecipeIo chemicalInput(String chemicalId, long amount) {
        return chemicalInput(requireChemicalId(chemicalId, "chemicalId"), amount);
    }

    public CustomRecipeIo chemicalInput(ResourceLocation chemicalId, long amount) {
        return customRecipeIo(MekanismPortFamilies.CHEMICAL.toString(), IOType.INPUT,
                MachineRecipeBuilder.chemicalInputPayload(
                        ChemicalIngredient.chemical(chemicalId, amount)));
    }

    public CustomRecipeIo chemicalInput(String chemicalId, long amount, double consumeChance) {
        return chemicalInput(requireChemicalId(chemicalId, "chemicalId"), amount, consumeChance);
    }

    public CustomRecipeIo chemicalInput(ResourceLocation chemicalId, long amount, double consumeChance) {
        return customRecipeIo(MekanismPortFamilies.CHEMICAL.toString(), IOType.INPUT,
                MachineRecipeBuilder.chemicalInputPayload(
                        ChemicalIngredient.chemical(chemicalId, amount),
                        (float) consumeChance));
    }

    public CustomRecipeIo chemicalTagInput(String tagId, long amount) {
        return chemicalTagInput(requireChemicalId(tagId, "tagId"), amount);
    }

    public CustomRecipeIo chemicalTagInput(ResourceLocation tagId, long amount) {
        return customRecipeIo(MekanismPortFamilies.CHEMICAL.toString(), IOType.INPUT,
                MachineRecipeBuilder.chemicalInputPayload(
                        ChemicalIngredient.tag(tagId, amount)));
    }

    public CustomRecipeIo chemicalTagInput(String tagId, long amount, double consumeChance) {
        return chemicalTagInput(requireChemicalId(tagId, "tagId"), amount, consumeChance);
    }

    public CustomRecipeIo chemicalTagInput(ResourceLocation tagId, long amount, double consumeChance) {
        return customRecipeIo(MekanismPortFamilies.CHEMICAL.toString(), IOType.INPUT,
                MachineRecipeBuilder.chemicalInputPayload(
                        ChemicalIngredient.tag(tagId, amount),
                        (float) consumeChance));
    }

    public CustomRecipeIo chemicalOutput(String chemicalId, long amount) {
        return chemicalOutput(requireChemicalId(chemicalId, "chemicalId"), amount);
    }

    public CustomRecipeIo chemicalOutput(ResourceLocation chemicalId, long amount) {
        return chemicalOutput(chemicalId, amount, 1D);
    }

    public CustomRecipeIo chemicalOutput(String chemicalId, long amount, double chance) {
        return chemicalOutput(requireChemicalId(chemicalId, "chemicalId"), amount, chance);
    }

    public CustomRecipeIo chemicalOutput(ResourceLocation chemicalId, long amount, double chance) {
        return customRecipeIo(MekanismPortFamilies.CHEMICAL.toString(), IOType.OUTPUT,
                MachineRecipeBuilder.chemicalOutputPayload(ChemicalOutput.of(
                        chemicalId, amount, (float) chance)));
    }

    public CustomRecipeIo heatTemperatureInput(double temperature) {
        return customRecipeIo(MekanismPortFamilies.HEAT_TEMPERATURE.toString(), IOType.INPUT,
                MachineRecipeBuilder.heatInputPayload(temperature));
    }

    public CustomRecipeIo heatOutput(double heat) {
        return customRecipeIo(MekanismPortFamilies.HEAT.toString(), IOType.OUTPUT,
                MachineRecipeBuilder.heatOutputPayload(heat));
    }

    public CustomRecipeIo sourceInput(long amount) {
        return customRecipeIo(ArsSourceIds.SOURCE.toString(), IOType.INPUT, SourceRecipeDeclarations.inputPayload(amount));
    }

    public CustomRecipeIo manaInput(long amount) {
        return customRecipeIo(BotaniaManaIds.MANA.toString(), IOType.INPUT, ManaRecipeDeclarations.inputPayload(amount));
    }

    public CustomRecipeIo manaOutput(long amount) {
        return customRecipeIo(BotaniaManaIds.MANA.toString(), IOType.OUTPUT, ManaRecipeDeclarations.outputPayload(amount));
    }

    public CustomRecipeIo sourceOutput(long amount) {
        return customRecipeIo(ArsSourceIds.SOURCE.toString(), IOType.OUTPUT, SourceRecipeDeclarations.outputPayload(amount));
    }

    public CustomRecipeIo sourceInput(long amount, float consumeChance) {
        return customRecipeIo(ArsSourceIds.SOURCE.toString(), IOType.INPUT, SourceRecipeDeclarations.inputPayload(amount, consumeChance));
    }

    public CustomRecipeIo sourceOutput(long amount, float chance) {
        return customRecipeIo(ArsSourceIds.SOURCE.toString(), IOType.OUTPUT, SourceRecipeDeclarations.outputPayload(amount, chance));
    }

    public CustomRecipeIo manaInput(long amount, float consumeChance) {
        return customRecipeIo(BotaniaManaIds.MANA.toString(), IOType.INPUT, ManaRecipeDeclarations.inputPayload(amount, consumeChance));
    }

    public CustomRecipeIo manaOutput(long amount, float chance) {
        return customRecipeIo(BotaniaManaIds.MANA.toString(), IOType.OUTPUT, ManaRecipeDeclarations.outputPayload(amount, chance));
    }

    public SourceRequirement sourceInputRequirement(long amount) { return sourceInputRequirement(amount, List.of()); }
    @HideFromJS
    public SourceRequirement sourceInputRequirement(long amount, List<String> tags) { return new SourceRequirement(IOType.INPUT, amount, tags); }
    public SourceRequirement sourceOutputRequirement(long amount) { return sourceOutputRequirement(amount, List.of()); }
    @HideFromJS
    public SourceRequirement sourceOutputRequirement(long amount, List<String> tags) { return new SourceRequirement(IOType.OUTPUT, amount, tags); }
    public ManaRequirement manaInputRequirement(long amount) { return manaInputRequirement(amount, List.of()); }
    @HideFromJS
    public ManaRequirement manaInputRequirement(long amount, List<String> tags) { return new ManaRequirement(IOType.INPUT, amount, tags); }
    public ManaRequirement manaOutputRequirement(long amount) { return manaOutputRequirement(amount, List.of()); }
    @HideFromJS
    public ManaRequirement manaOutputRequirement(long amount, List<String> tags) { return new ManaRequirement(IOType.OUTPUT, amount, tags); }
    @HideFromJS
    public SourceRequirement sourceInputRequirement(long amount, float consumeChance) { return sourceInputRequirement(amount, consumeChance, List.of()); }
    public SourceRequirement sourceInputRequirement(long amount, float consumeChance, List<String> tags) { return new SourceRequirement(IOType.INPUT, amount, 1F, consumeChance, tags); }
    @HideFromJS
    public SourceRequirement sourceOutputRequirement(long amount, float chance) { return sourceOutputRequirement(amount, chance, List.of()); }
    public SourceRequirement sourceOutputRequirement(long amount, float chance, List<String> tags) { return new SourceRequirement(IOType.OUTPUT, amount, chance, 1F, tags); }
    @HideFromJS
    public ManaRequirement manaInputRequirement(long amount, float consumeChance) { return manaInputRequirement(amount, consumeChance, List.of()); }
    public ManaRequirement manaInputRequirement(long amount, float consumeChance, List<String> tags) { return new ManaRequirement(IOType.INPUT, amount, 1F, consumeChance, tags); }
    @HideFromJS
    public ManaRequirement manaOutputRequirement(long amount, float chance) { return manaOutputRequirement(amount, chance, List.of()); }
    public ManaRequirement manaOutputRequirement(long amount, float chance, List<String> tags) { return new ManaRequirement(IOType.OUTPUT, amount, chance, 1F, tags); }
    public AirRequirement airInputRequirement(Object airPerTick, Object minPressure) { return airInputRequirement(airPerTick, minPressure, List.of()); }
    @HideFromJS
    public AirRequirement airInputRequirement(Object airPerTick, Object minPressure, List<String> tags) { return AirRequirement.input(airRate(airPerTick), airPressure(minPressure), tags); }
    @HideFromJS
    public AirRequirement airInputRequirement(Object airPerTick, Object minPressure, float consumeChance) { return airInputRequirement(airPerTick, minPressure, consumeChance, List.of()); }
    public AirRequirement airInputRequirement(Object airPerTick, Object minPressure, float consumeChance, List<String> tags) { return AirRequirement.input(airRate(airPerTick), airPressure(minPressure), consumeChance, tags); }
    public AirRequirement airOutputRequirement(Object airPerTick) { return airOutputRequirement(airPerTick, List.of()); }
    @HideFromJS
    public AirRequirement airOutputRequirement(Object airPerTick, List<String> tags) { return AirRequirement.output(airRate(airPerTick), tags); }
    @HideFromJS
    public AirRequirement airOutputRequirement(Object airPerTick, float chance) { return airOutputRequirement(airPerTick, chance, List.of()); }
    public AirRequirement airOutputRequirement(Object airPerTick, float chance, List<String> tags) { return AirRequirement.output(airRate(airPerTick), chance, tags); }

    // A single script-visible signature prevents Rhino from coercing a numeric chance into a tag list.
    public SourceRequirement sourceInputRequirement(long amount, Object chanceOrTags) {
        return chanceOrTags instanceof Number number ? sourceInputRequirement(amount, number.floatValue())
                : sourceInputRequirement(amount, ioTags(chanceOrTags));
    }

    public SourceRequirement sourceOutputRequirement(long amount, Object chanceOrTags) {
        return chanceOrTags instanceof Number number ? sourceOutputRequirement(amount, number.floatValue())
                : sourceOutputRequirement(amount, ioTags(chanceOrTags));
    }

    public ManaRequirement manaInputRequirement(long amount, Object chanceOrTags) {
        return chanceOrTags instanceof Number number ? manaInputRequirement(amount, number.floatValue())
                : manaInputRequirement(amount, ioTags(chanceOrTags));
    }

    public ManaRequirement manaOutputRequirement(long amount, Object chanceOrTags) {
        return chanceOrTags instanceof Number number ? manaOutputRequirement(amount, number.floatValue())
                : manaOutputRequirement(amount, ioTags(chanceOrTags));
    }

    public AirRequirement airInputRequirement(Object airPerTick, Object minPressure, Object chanceOrTags) {
        return chanceOrTags instanceof Number number ? airInputRequirement(airPerTick, minPressure, number.floatValue())
                : airInputRequirement(airPerTick, minPressure, ioTags(chanceOrTags));
    }

    public AirRequirement airOutputRequirement(Object airPerTick, Object chanceOrTags) {
        return chanceOrTags instanceof Number number ? airOutputRequirement(airPerTick, number.floatValue())
                : airOutputRequirement(airPerTick, ioTags(chanceOrTags));
    }

    private static List<String> ioTags(Object value) {
        if (!(value instanceof List<?> tags)) throw new IllegalArgumentException("IO tags must be a list");
        return tags.stream().map(String::valueOf).toList();
    }

    public EnergyRequirement energyRequirement(IOType io, long fePerTick) {
        return new EnergyRequirement(io, fePerTick);
    }

    @HideFromJS
    public CustomRecipeIo airInput(long airPerTick, float minPressure) {
        return airInput(airPerTick, minPressure, List.of());
    }

    @HideFromJS
    public CustomRecipeIo airInput(long airPerTick, float minPressure, List<String> tags) {
        return customRecipeIo(PneumaticIds.AIR.toString(), IOType.INPUT,
                MachineRecipeBuilder.airInputPayload(airPerTick, minPressure, tags));
    }

    @HideFromJS
    public CustomRecipeIo airOutput(long airPerTick) { return airOutput(airPerTick, List.of()); }

    @HideFromJS
    public CustomRecipeIo airOutput(long airPerTick, List<String> tags) {
        return customRecipeIo(PneumaticIds.AIR.toString(), IOType.OUTPUT,
                MachineRecipeBuilder.airOutputPayload(airPerTick, tags));
    }

    @HideFromJS
    public CustomRecipeIo airInput(long airPerTick, float minPressure, float consumeChance) {
        return airInput(airPerTick, minPressure, consumeChance, List.of());
    }

    @HideFromJS
    public CustomRecipeIo airInput(long airPerTick, float minPressure, float consumeChance, List<String> tags) {
        return customRecipeIo(PneumaticIds.AIR.toString(), IOType.INPUT,
                MachineRecipeBuilder.airInputPayload(airPerTick, minPressure, consumeChance, tags));
    }

    @HideFromJS
    public CustomRecipeIo airOutput(long airPerTick, float chance) { return airOutput(airPerTick, chance, List.of()); }

    @HideFromJS
    public CustomRecipeIo airOutput(long airPerTick, float chance, List<String> tags) {
        return customRecipeIo(PneumaticIds.AIR.toString(), IOType.OUTPUT,
                MachineRecipeBuilder.airOutputPayload(airPerTick, chance, tags));
    }

    public CustomRecipeIo airInput(Object airPerTick, Object minPressure) {
        return airInput(airPerTick, minPressure, List.of());
    }

    @HideFromJS
    public CustomRecipeIo airInput(Object airPerTick, Object minPressure, List<String> tags) {
        return airInput(airRate(airPerTick), airPressure(minPressure), tags);
    }

    public CustomRecipeIo airOutput(Object airPerTick) { return airOutput(airPerTick, List.of()); }

    @HideFromJS
    public CustomRecipeIo airOutput(Object airPerTick, List<String> tags) {
        return airOutput(airRate(airPerTick), tags);
    }

    @HideFromJS
    public CustomRecipeIo airInput(Object airPerTick, Object minPressure, double consumeChance) {
        return airInput(airPerTick, minPressure, consumeChance, List.of());
    }

    public CustomRecipeIo airInput(Object airPerTick, Object minPressure, double consumeChance, List<String> tags) {
        return airInput(airRate(airPerTick), airPressure(minPressure), (float) consumeChance, tags);
    }

    @HideFromJS
    public CustomRecipeIo airOutput(Object airPerTick, double chance) { return airOutput(airPerTick, chance, List.of()); }

    public CustomRecipeIo airOutput(Object airPerTick, double chance, List<String> tags) {
        return airOutput(airRate(airPerTick), (float) chance, tags);
    }

    public CustomRecipeIo airInput(Object airPerTick, Object minPressure, Object chanceOrTags) {
        return chanceOrTags instanceof Number number ? airInput(airRate(airPerTick), airPressure(minPressure), number.floatValue())
                : airInput(airPerTick, minPressure, ioTags(chanceOrTags));
    }

    public CustomRecipeIo airOutput(Object airPerTick, Object chanceOrTags) {
        return chanceOrTags instanceof Number number ? airOutput(airRate(airPerTick), number.floatValue())
                : airOutput(airPerTick, ioTags(chanceOrTags));
    }

    private static long airRate(Object value) {
        if (!(value instanceof Number number)) throw new IllegalArgumentException("Air rate must be a number");
        long rate;
        try {
            if (number instanceof BigInteger integer) rate = integer.longValueExact();
            else if (number instanceof BigDecimal decimal) rate = decimal.longValueExact();
            else if (number instanceof Byte || number instanceof Short || number instanceof Integer || number instanceof Long) {
                rate = number.longValue();
            } else if (number instanceof Float || number instanceof Double) {
                double numeric = number.doubleValue();
                // 2^63 is the first out-of-range double; (double) Long.MAX_VALUE rounds up to it.
                if (!Double.isFinite(numeric) || numeric < 0D || numeric >= 0x1p63 || numeric != Math.rint(numeric)) {
                    throw new IllegalArgumentException("Air rate must be a non-negative long integer");
                }
                rate = (long) numeric;
            } else rate = new BigDecimal(number.toString()).longValueExact();
        } catch (ArithmeticException | NumberFormatException exception) {
            throw new IllegalArgumentException("Air rate must be a non-negative long integer", exception);
        }
        if (rate < 0L) throw new IllegalArgumentException("Air rate must be a non-negative long integer");
        return rate;
    }

    private static float airPressure(Object value) {
        if (!(value instanceof Number number)) throw new IllegalArgumentException("Air pressure must be a number");
        double pressure = number.doubleValue();
        float converted = (float) pressure;
        if (!Double.isFinite(pressure) || pressure < 0D || !Float.isFinite(converted)) {
            throw new IllegalArgumentException("Air pressure must be finite and non-negative");
        }
        return converted;
    }

    // Java keeps typed overloads; scripts validate original values before Rhino can coerce strings.
    @HideFromJS
    public CustomRecipeIo stressInput(double stress, double minRpm) {
        return stressInput(stress, minRpm, List.of());
    }

    @HideFromJS
    public CustomRecipeIo stressInput(double stress, double minRpm, List<String> tags) {
        return customRecipeIo(StressRequirement.TYPE.id().toString(), IOType.INPUT,
                MachineRecipeBuilder.stressInputPayload(stress, minRpm, tags));
    }

    @HideFromJS
    public CustomRecipeIo stressOutput(double stress, double rpm) {
        return stressOutput(stress, rpm, List.of());
    }

    @HideFromJS
    public CustomRecipeIo stressOutput(double stress, double rpm, List<String> tags) {
        return customRecipeIo(StressRequirement.TYPE.id().toString(), IOType.OUTPUT,
                MachineRecipeBuilder.stressOutputPayload(stress, rpm, tags));
    }

    public CustomRecipeIo stressInput(Object stress, Object minRpm) {
        return stressInput(stress, minRpm, List.of());
    }

    public CustomRecipeIo stressInput(Object stress, Object minRpm, List<String> tags) {
        return stressInput(stressNumber(stress), stressNumber(minRpm), tags);
    }

    public CustomRecipeIo stressOutput(Object stress, Object rpm) {
        return stressOutput(stress, rpm, List.of());
    }

    public CustomRecipeIo stressOutput(Object stress, Object rpm, List<String> tags) {
        return stressOutput(stressNumber(stress), stressNumber(rpm), tags);
    }

    private static double stressNumber(Object value) {
        if (!(value instanceof Number number)) throw new IllegalArgumentException("Stress parameters must be numbers");
        return number.doubleValue();
    }

    /**
     * Creates a validated custom recipe IO declaration for KubeJS.
     *
     * @param typeId registered type identifier
     * @param io recipe IO direction
     * @param payload registered codec payload
     * @return validated custom recipe IO
     */
    public CustomRecipeIo customRecipeIo(String typeId, IOType io, JsonElement payload) {
        return customRecipeIo(ResourceLocation.parse(typeId), io, payload);
    }

    public CustomRecipeIo customRecipeIo(ResourceLocation typeId, IOType io, JsonElement payload) {
        return RecipeIoValidation.custom(typeId, io, payload);
    }

    public MachineModifier.Numeric modifier(String target, String scope, double value, String operation, boolean chance) {
        return MachineModifier.numeric(target, scope, value, operation, chance);
    }

    public MachineModifier.Parallelized modifier(String target, String scope, boolean value) {
        if (!"parallelized".equalsIgnoreCase(target) || !"recipe".equalsIgnoreCase(scope)) {
            throw new IllegalArgumentException("Boolean machine modifiers require target 'parallelized' and scope 'recipe'");
        }
        return MachineModifier.parallelized(value);
    }

    public ModifierDefinition modifierDefinition(List<MachineModifier> modifiers) {
        return new ModifierDefinition(modifiers);
    }

    public ModifierUse modifierUse(String modifierId, BlockPredicate replacement) {
        return modifierUse(ControllerScreenTextEventJS.parseResourceLocation(modifierId, "modifierId"), replacement);
    }

    public ModifierUse modifierUse(ResourceLocation modifierId, BlockPredicate replacement) {
        return new ModifierUse(modifierId, toPublicBlockPredicate(replacement));
    }

    public LevelRequirement levelRequirement(String typeId, String levelId) {
        return levelRequirement(ResourceLocation.parse(typeId), ResourceLocation.parse(levelId));
    }

    public LevelRequirement levelRequirement(ResourceLocation typeId, ResourceLocation levelId) {
        return new LevelRequirement(typeId, levelId);
    }

    public DimensionRequirement dimensionRequirement(Object values) { return dimension(values, false); }
    public DimensionRequirement dimensionRequirement(Object values, boolean blacklist) { return dimension(values, blacklist); }
    public BiomeRequirement biomeRequirement(Object values) { return biome(values, false); }
    public BiomeRequirement biomeRequirement(Object values, boolean blacklist) { return biome(values, blacklist); }
    public PositionRequirement positionRequirement(Map<String, String> axes) { return position(axes); }
    public WeatherRequirement weatherRequirement(Object values) { return weather(values, false); }
    public WeatherRequirement weatherRequirement(Object values, boolean blacklist) { return weather(values, blacklist); }
    public TimeRequirement timeRequirement(Object intervals) { return time(intervals); }

    private static List<String> selectors(Object values) {
        if (values instanceof CharSequence text) return List.of(text.toString());
        if (values instanceof Collection<?> list) return list.stream().map(value -> {
            if (value instanceof CharSequence text) return text.toString();
            throw new IllegalArgumentException("Expected a string selector");
        }).toList();
        throw new IllegalArgumentException("Expected a string or an array of strings");
    }

    static DimensionRequirement dimension(Object values, boolean blacklist) {
        return new DimensionRequirement(selectors(values).stream().map(ResourceLocation::parse).toList(), blacklist);
    }
    static BiomeRequirement biome(Object values, boolean blacklist) {
        return BiomeRequirement.of(selectors(values), blacklist);
    }
    static PositionRequirement position(Map<String, String> axes) {
        if (!List.of("x", "y", "z").containsAll(axes.keySet())) throw new IllegalArgumentException("Expected only x, y, z");
        return PositionRequirement.of(axes.get("x"), axes.get("y"), axes.get("z"));
    }
    static WeatherRequirement weather(Object values, boolean blacklist) {
        return new WeatherRequirement(selectors(values).stream().map(name -> {
            WeatherType type = WeatherType.CODEC.byName(name);
            if (type == null) throw new IllegalArgumentException("Unknown weather: " + name);
            return type;
        }).toList(), blacklist);
    }
    static TimeRequirement time(Object intervals) { return new TimeRequirement(selectors(intervals)); }

    public StageRequirement stageRequirement(int minStage) {
        return new StageRequirement(minStage);
    }

    public LevelSlot levelSlot(String typeId) {
        return levelSlot(ResourceLocation.parse(typeId));
    }

    public LevelSlot levelSlot(ResourceLocation typeId) {
        return new LevelSlot(typeId);
    }

    public SmartInterfaceRequirement smartInterfaceInput(String type, float min, float max) {
        return SmartInterfaceRequirement.input(type, min, max);
    }

    public SmartInterfaceRequirement smartInterfaceOutput(String type, float value) {
        return SmartInterfaceRequirement.output(type, value);
    }

    public MachineRequirement itemOutputRequirement(String itemId, long count) {
        return itemOutputRequirement(ResourceLocation.parse(itemId), count);
    }

    public MachineRequirement itemOutputRequirement(ResourceLocation itemId, long count) {
        return itemOutputRequirement(itemId, count, 1F);
    }

    public MachineRequirement itemOutputRequirement(String itemId, int count) {
        return itemOutputRequirement(itemId, (long) count);
    }

    public MachineRequirement itemOutputRequirement(ResourceLocation itemId, int count) {
        return itemOutputRequirement(itemId, (long) count);
    }

    public MachineRequirement itemOutputRequirement(String itemId, long count, float chance) {
        return itemOutputRequirement(ResourceLocation.parse(itemId), count, chance);
    }

    public MachineRequirement itemOutputRequirement(ResourceLocation itemId, long count, float chance) {
        return MachineRequirement.itemOutput(new ItemStack(requireItem(itemId), MachineOutput.recipeStackAmount(count)), chance);
    }

    public MachineRequirement itemOutputRequirement(String itemId, int count, float chance) {
        return itemOutputRequirement(itemId, (long) count, chance);
    }

    public MachineRequirement itemOutputRequirementWithComponents(String itemId, long count, JsonElement components) {
        return itemOutputRequirementWithComponents(ResourceLocation.parse(itemId), count, components);
    }

    public MachineRequirement itemOutputRequirementWithComponents(ResourceLocation itemId, long count, JsonElement components) {
        return itemOutputRequirementWithComponents(itemId, count, components, 1F);
    }

    public MachineRequirement itemOutputRequirementWithComponents(String itemId, int count, JsonElement components) {
        return itemOutputRequirementWithComponents(itemId, (long) count, components);
    }

    public MachineRequirement itemOutputRequirementWithComponents(ResourceLocation itemId, int count, JsonElement components) {
        return itemOutputRequirementWithComponents(itemId, (long) count, components);
    }

    public MachineRequirement itemOutputRequirementWithComponents(String itemId, long count, JsonElement components, float chance) {
        return itemOutputRequirementWithComponents(ResourceLocation.parse(itemId), count, components, chance);
    }

    public MachineRequirement itemOutputRequirement(ResourceLocation itemId, int count, float chance) {
        return itemOutputRequirement(itemId, (long) count, chance);
    }

    public MachineRequirement itemOutputRequirementWithComponents(ResourceLocation itemId, long count, JsonElement components, float chance) {
        return new ItemRequirement(RecipeModifier.IOType.OUTPUT, null, 0,
                new ItemStack(requireItem(itemId), MachineOutput.recipeStackAmount(count)), chance, List.of(),
                DataComponentPredicateSet.CODEC.parse(JsonOps.INSTANCE, components).getOrThrow(), 1F);
    }

    public MachineRequirement itemOutputRequirementWithComponents(String itemId, int count, JsonElement components,
                                                                    float chance) {
        return itemOutputRequirementWithComponents(itemId, (long) count, components, chance);
    }

    public MachineRequirement itemInputRequirement(String itemId, long count) {
        return itemInputRequirement(ResourceLocation.parse(itemId), count);
    }

    public MachineRequirement itemOutputRequirementWithComponents(ResourceLocation itemId, int count, JsonElement components,
                                                                    float chance) {
        return itemOutputRequirementWithComponents(itemId, (long) count, components, chance);
    }

    public MachineRequirement itemInputRequirement(ResourceLocation itemId, long count) {
        return MachineRequirement.fromInput(new MachineIngredient.ItemIngredient(Ingredient.of(requireItem(itemId)), MachineOutput.recipeStackAmount(count)));
    }

    public MachineRequirement itemInputRequirement(String itemId, int count) {
        return itemInputRequirement(itemId, (long) count);
    }

    public MachineRequirement fluidInputRequirement(String fluidId, long amount) {
        return fluidInputRequirement(ResourceLocation.parse(fluidId), amount);
    }

    public MachineRequirement itemInputRequirement(ResourceLocation itemId, int count) {
        return itemInputRequirement(itemId, (long) count);
    }

    public MachineRequirement fluidInputRequirement(ResourceLocation fluidId, long amount) {
        return MachineRequirement.fromInput(fluidInput(fluidId, amount));
    }

    public MachineRequirement fluidInputRequirement(String fluidId, int amount) {
        return fluidInputRequirement(fluidId, (long) amount);
    }

    public MachineRequirement fluidOutputRequirement(String fluidId, long amount) {
        return fluidOutputRequirement(ResourceLocation.parse(fluidId), amount);
    }

    public MachineRequirement fluidOutputRequirement(ResourceLocation fluidId, long amount) {
        return fluidOutputRequirement(fluidId, amount, 1F);
    }

    public MachineRequirement fluidOutputRequirement(String fluidId, int amount) {
        return fluidOutputRequirement(fluidId, (long) amount);
    }

    public MachineRequirement fluidOutputRequirement(ResourceLocation fluidId, int amount) {
        return fluidOutputRequirement(fluidId, (long) amount);
    }

    public MachineRequirement fluidOutputRequirement(String fluidId, long amount, float chance) {
        return fluidOutputRequirement(ResourceLocation.parse(fluidId), amount, chance);
    }

    public MachineRequirement fluidInputRequirement(ResourceLocation fluidId, int amount) {
        return fluidInputRequirement(fluidId, (long) amount);
    }

    public MachineRequirement fluidOutputRequirement(ResourceLocation fluidId, long amount, float chance) {
        return MachineRequirement.fluidOutput(fluidStack(fluidId, amount), chance);
    }

    public MachineRequirement fluidOutputRequirement(String fluidId, int amount, float chance) {
        return fluidOutputRequirement(fluidId, (long) amount, chance);
    }

    private static Block requireBlock(String id) {
        return requireBlock(ResourceLocation.parse(id));
    }

    public MachineRequirement fluidOutputRequirement(ResourceLocation fluidId, int amount, float chance) {
        return fluidOutputRequirement(fluidId, (long) amount, chance);
    }

    private static Block requireBlock(ResourceLocation id) {
        if (!BuiltInRegistries.BLOCK.containsKey(id)) throw new IllegalArgumentException("Unknown block: " + id);
        return BuiltInRegistries.BLOCK.get(id);
    }

    private static Item requireItem(ResourceLocation id) {
        if (!BuiltInRegistries.ITEM.containsKey(id)) throw new IllegalArgumentException("Unknown item: " + id);
        return BuiltInRegistries.ITEM.get(id);
    }

    private static ResourceLocation requireChemicalId(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be null or blank");
        }
        try {
            return ResourceLocation.parse(value);
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("Invalid " + name + ": " + value, exception);
        }
    }

    private static RecipeModifier.IOType ioType(String io) {
        return switch (io) {
            case "input" -> RecipeModifier.IOType.INPUT;
            case "output" -> RecipeModifier.IOType.OUTPUT;
            default -> throw new IllegalArgumentException("Unknown modifier IO: " + io);
        };
    }

    private static int wholeNumber(Number value) {
        double number = value.doubleValue();
        if (!Double.isFinite(number) || number != Math.rint(number) || number < Integer.MIN_VALUE || number > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Port count must be an integer: " + value);
        }
        return (int) number;
    }

    private static DataValue toDataValue(Object value) {
        if (value == null) throw new IllegalArgumentException("Network value must not be null");
        if (value instanceof DataValue dataValue) return dataValue;
        if (value instanceof Map<?, ?> map) {
            Map<String, DataValue> converted = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key) || key.isBlank()) {
                    throw new IllegalArgumentException("Network map keys must be non-blank strings");
                }
                converted.put(key, toDataValue(entry.getValue()));
            }
            return DataValue.map(converted);
        }
        if (value instanceof Collection<?> collection) {
            List<DataValue> converted = new ArrayList<>(collection.size());
            for (Object element : collection) converted.add(toDataValue(element));
            return DataValue.list(converted);
        }
        if (value.getClass().isArray()) {
            int length = Array.getLength(value);
            List<DataValue> converted = new ArrayList<>(length);
            for (int index = 0; index < length; index++) converted.add(toDataValue(Array.get(value, index)));
            return DataValue.list(converted);
        }
        if (value instanceof Boolean booleanValue) return DataValue.of(booleanValue);
        if (value instanceof String stringValue) return DataValue.of(stringValue);
        if (value instanceof BigInteger bigInteger) return DataValue.of(bigInteger);
        if (value instanceof BigDecimal bigDecimal) return DataValue.of(bigDecimal);
        if (value instanceof Byte byteValue) return DataValue.of(byteValue);
        if (value instanceof Short shortValue) return DataValue.of(shortValue);
        if (value instanceof Integer integerValue) return DataValue.of(integerValue);
        if (value instanceof Long longValue) return DataValue.of(longValue);
        if (value instanceof Float floatValue) return DataValue.of(floatValue);
        if (value instanceof Double doubleValue) return DataValue.of(doubleValue);
        throw new IllegalArgumentException("Unsupported network value: " + value.getClass().getName());
    }

    private static <T extends Comparable<T>> BlockState setProperty(BlockState state, Property<T> property, String value) {
        T parsed = property.getValue(value).orElseThrow(() -> new IllegalArgumentException(
                "Invalid value " + value + " for block state property " + property.getName()));
        return state.setValue(property, parsed);
    }

    private static RecipeModifier.Operation operation(String operation) {
        return switch (operation) {
            case "add" -> RecipeModifier.Operation.ADD;
            case "add_ratio" -> RecipeModifier.Operation.ADD_RATIO;
            case "multiply" -> RecipeModifier.Operation.MULTIPLY;
            case "subtract" -> RecipeModifier.Operation.SUBTRACT;
            case "divide" -> RecipeModifier.Operation.DIVIDE;
            default -> throw new IllegalArgumentException("Unknown modifier operation: " + operation);
        };
    }

    private static cn.howxu.mmcr.api.machine.definition.BlockPredicate toPublicBlockPredicate(
            BlockPredicate predicate) {
        Objects.requireNonNull(predicate, "replacement");
        return switch (predicate) {
            case BlockPredicate.Air ignored -> cn.howxu.mmcr.api.machine.definition.BlockPredicate.block(Blocks.AIR);
            case BlockPredicate.Any ignored -> throw new IllegalArgumentException(
                    "Any is not supported as a modifier replacement predicate");
            case BlockPredicate.MachineCoupler ignored ->
                    cn.howxu.mmcr.api.machine.definition.BlockPredicate.machineCoupler();
            case BlockPredicate.OfBlock ofBlock ->
                    cn.howxu.mmcr.api.machine.definition.BlockPredicate.block(ofBlock.block());
            case BlockPredicate.DeferredBlock deferredBlock ->
                    cn.howxu.mmcr.api.machine.definition.BlockPredicate.deferredBlock(deferredBlock.supplier());
            case BlockPredicate.OfBlockState ofBlockState ->
                    cn.howxu.mmcr.api.machine.definition.BlockPredicate.blockState(ofBlockState.state());
            case BlockPredicate.OfTag ofTag -> cn.howxu.mmcr.api.machine.definition.BlockPredicate.tag(ofTag.tag());
            case BlockPredicate.AnyOf anyOf -> cn.howxu.mmcr.api.machine.definition.BlockPredicate.anyOf(
                    anyOf.children().stream().map(KubeJSApi::toPublicBlockPredicate).toList());
        };
    }

    private static PortTierRequirementSpec registeredTierAlias(String alias, String minimum) {
        var family = PortKinds.requireFamilyAlias(alias);
        int tier = minimum == null ? family.detectionTier() : Integer.parseInt(minimum);
        PortKinds.requireFamilyTier(family.familyId(), family.ioType(), tier);
        return new PortTierRequirementSpec(List.of(new PortTierRequirementSpec.Requirement(
                PortTierRequirementSpec.PortCategory.REGISTERED, family.ioType(), tier, Integer.toString(tier), family.familyId())));
    }

    private static PortTierRequirementSpec parseTierRequirement(String minimum) {
        String[] parts = minimum.split(">=", -1);
        if (parts.length == 1) {
            return switch (minimum) {
                case "radioactive_chemical_input_hatch" -> KubeJSInterfaceHelpers.radioactiveChemicalInputTier();
                case "radioactive_chemical_output_hatch" -> KubeJSInterfaceHelpers.radioactiveChemicalOutputTier();
                case "heat_input_hatch" -> KubeJSInterfaceHelpers.heatInputTier();
                case "heat_output_hatch" -> KubeJSInterfaceHelpers.heatOutputTier();
                case "create_stress_input_interface" -> KubeJSInterfaceHelpers.stressInputTier();
                case "create_stress_output_interface" -> KubeJSInterfaceHelpers.stressOutputTier();
                case "pneumaticcraft_air_input_interface" -> KubeJSInterfaceHelpers.airInputTier();
                case "pneumaticcraft_air_output_interface" -> KubeJSInterfaceHelpers.airOutputTier();
                default -> registeredTierAlias(minimum, null);
            };
        }
        if (parts.length != 2) throw new IllegalArgumentException("Invalid port tier requirement: " + minimum);
        if (parts[0].contains(":")) {
            int split = parts[0].lastIndexOf('/');
            if (split < 0) throw new IllegalArgumentException("Expected family/input or family/output: " + minimum);
            var family = ResourceLocation.parse(parts[0].substring(0, split));
            var io = cn.howxu.mmcr.util.IOType.valueOf(parts[0].substring(split + 1).toUpperCase(java.util.Locale.ROOT));
            int tier = Integer.parseInt(parts[1]);
            PortKinds.requireFamilyTier(family, io, tier);
            return new PortTierRequirementSpec(List.of(new PortTierRequirementSpec.Requirement(
                    PortTierRequirementSpec.PortCategory.REGISTERED, io, tier, Integer.toString(tier), family)));
        }
        PortTierRequirementSpec spec = switch (parts[0]) {
            case "item_input_bus" -> KubeJSInterfaceHelpers.itemInputTier(parts[1]);
            case "item_output_bus" -> KubeJSInterfaceHelpers.itemOutputTier(parts[1]);
            case "fluid_input_hatch" -> KubeJSInterfaceHelpers.fluidInputTier(parts[1]);
            case "fluid_output_hatch" -> KubeJSInterfaceHelpers.fluidOutputTier(parts[1]);
            case "energy_input_hatch" -> KubeJSInterfaceHelpers.energyInputTier(parts[1]);
            case "energy_output_hatch" -> KubeJSInterfaceHelpers.energyOutputTier(parts[1]);
            case "source_input_interface" -> KubeJSInterfaceHelpers.sourceInputTier(parts[1]);
            case "source_output_interface" -> KubeJSInterfaceHelpers.sourceOutputTier(parts[1]);
            case "mana_input_pool" -> KubeJSInterfaceHelpers.manaInputTier(parts[1]);
            case "mana_output_pool" -> KubeJSInterfaceHelpers.manaOutputTier(parts[1]);
            case "chemical_input_hatch" -> KubeJSInterfaceHelpers.chemicalInputTier(parts[1]);
            case "chemical_output_hatch" -> KubeJSInterfaceHelpers.chemicalOutputTier(parts[1]);
            default -> registeredTierAlias(parts[0], parts[1]);
        };
        if (spec.requirements().stream().anyMatch(requirement -> !requirement.minTierId().equals(parts[1]))) {
            throw new IllegalArgumentException("Unknown port tier: " + parts[1]);
        }
        return spec;
    }
}
