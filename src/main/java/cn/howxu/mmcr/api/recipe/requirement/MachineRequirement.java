package cn.howxu.mmcr.api.recipe.requirement;

import com.google.gson.JsonElement;

import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.FailureReason;
import cn.howxu.mmcr.internal.recipe.RecipeSearchInput;
import cn.howxu.mmcr.internal.api.facade.recipe.RequirementAdapters;
import cn.howxu.mmcr.publicapi.recipe.requirement.RequirementSpec;
import org.jetbrains.annotations.Nullable;
import cn.howxu.mmcr.api.recipe.MachineIngredient;
import cn.howxu.mmcr.api.recipe.RecipeIoDeclaration;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.datafixers.util.Pair;
import cn.howxu.mmcr.api.recipe.component.DataComponentPredicateSet;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;

import java.util.List;
import java.util.Objects;

/**
 * @author howxu <dev@howxu.cn>
 */
public interface MachineRequirement extends RecipeIoDeclaration {

    Codec<List<String>> TAGS_CODEC = Codec.STRING.listOf();
    Codec<MachineRequirement> CODEC = Codec.of(MachineRequirement::encode, MachineRequirement::decode);

    RequirementType<? extends MachineRequirement> type();

    RecipeModifier.IOType io();

    default RequirementExecutionPolicy execution() {
        return RequirementHandlerRegistry.executionOf(this);
    }

    default MachineRequirement asRetainedInput() {
        return RequirementHandlerRegistry.retainedInputOf(this);
    }

    /** Equivalent search-only shape. The original handler still owns all native operations. */
    default MachineRequirement searchProjection() { return this; }

    default boolean participatesInSearch() { return io().isInput(); }
    default @Nullable RecipeSearchInput searchInput() { return scalarRule(); }
    default RequirementSpec publicView() { return RequirementAdapters.view(this); }
    default boolean validExecutionValue() { return io() != null; }
    default FailureReason shortageReason() {
        return io().isInput() ? BuiltinFailureReasons.MISSING_INPUT : BuiltinFailureReasons.MISSING_OUTPUT;
    }

    /** Optional description for value-only search/async planning. Never passed to a worker as a live callback. */
    default ScalarRecipeRule scalarRule() { return null; }

    default boolean acceptsScalarPort(cn.howxu.mmcr.api.capability.MachineCapability port) { return true; }

    /** Identity token for stable modifier semantics; null means always derive a fresh view. */
    default Object derivationVersion() { return null; }

    default boolean countsForSpecificity() { return io().isInput(); }

    /** False when the recipe has a dedicated widget for this declaration instead of an ingredient slot. */
    default boolean displaysIngredientSlot() { return true; }

    /** Per-craft bound; negative means batching is unproven and zero means a condition. */
    default long batchAmount(int duration) { return -1L; }

    /** Key within this requirement family for checked scaled-total arithmetic. */
    default Object batchIdentity(DynamicOps<JsonElement> ops) { return type().id(); }

    /** Exact input-consumption probability, or NaN for opaque input semantics. */
    default float consumptionProbability() { return Float.NaN; }

    default List<String> tags() {
        return List.of();
    }

    static MachineRequirement copyOf(MachineRequirement requirement) {
        Objects.requireNonNull(requirement, "requirement");
        RequirementType<?> canonical = RequirementHandlerRegistry.canonicalType(requirement.type());
        if (canonical == null || canonical != requirement.type()) {
            throw new IllegalArgumentException("Requirement type is not registered canonically: " + requirement.type().id());
        }
        return copyThroughCanonicalType(canonical, requirement);
    }

    static List<MachineRequirement> copyList(List<MachineRequirement> requirements) {
        Objects.requireNonNull(requirements, "requirements");
        return requirements.stream().map(MachineRequirement::copyOf).toList();
    }

    static MachineRequirement fromInput(MachineIngredient ingredient) {
        if (ingredient == null) throw new IllegalArgumentException("Unknown machine ingredient: null");
        return ingredient.toRequirement();
    }

    static MachineRequirement itemOutput(ItemStack stack) {
        return itemOutput(stack, 1F);
    }

    static MachineRequirement itemOutput(ItemStack stack, float chance) {
        return new ItemRequirement(RecipeModifier.IOType.OUTPUT, null, 0, stack, chance, List.of(), DataComponentPredicateSet.EMPTY, 1F);
    }

    static MachineRequirement fluidOutput(FluidStack stack) {
        return new FluidRequirement(RecipeModifier.IOType.OUTPUT, null, 0, stack.copy());
    }

    static MachineRequirement fluidOutput(FluidStack stack, float chance) {
        return new FluidRequirement(RecipeModifier.IOType.OUTPUT, null, 0, stack.copy(), chance, List.of());
    }

    private static <T> DataResult<T> encode(MachineRequirement requirement, DynamicOps<T> ops, T prefix) {
        if (requirement == null || requirement.type() == null) {
            return DataResult.error(() -> "Requirement type must not be null");
        }
        RequirementType<?> type = RequirementHandlerRegistry.canonicalType(requirement.type());
        if (type == null) {
            return DataResult.error(() -> "Unknown requirement type: " + requirement.type().id());
        }
        if (type != requirement.type()) {
            return DataResult.error(() -> "Requirement type is not registered canonically: " + requirement.type().id());
        }
        return encodeByType(type, requirement, ops, prefix);
    }

    private static <T> DataResult<Pair<MachineRequirement, T>> decode(DynamicOps<T> ops, T input) {
        return ops.get(input, "type")
                .flatMap(ops::getStringValue)
                .flatMap(type -> decodeByType(type, ops, input))
                .map(requirement -> Pair.of(requirement, input));
    }

    private static <T> DataResult<MachineRequirement> decodeByType(String serializedType, DynamicOps<T> ops, T input) {
        ResourceLocation typeId;
        try {
            typeId = serializedType.contains(":") ? ResourceLocation.parse(serializedType) : MMCR.id(serializedType);
        } catch (IllegalArgumentException e) {
            return DataResult.error(() -> "Invalid requirement type: " + serializedType);
        }
        RequirementType<?> type = RequirementHandlerRegistry.typeFor(typeId);
        if (type == null || RequirementHandlerRegistry.handlerFor(type) == null) {
            return DataResult.error(() -> "Unknown requirement type: " + serializedType);
        }
        return decodeByType(type, ops, input);
    }

    @SuppressWarnings("unchecked")
    private static <T> DataResult<T> encodeByType(RequirementType<?> type, MachineRequirement requirement,
                                                   DynamicOps<T> ops, T prefix) {
        Codec<MachineRequirement> codec = (Codec<MachineRequirement>) type.codec().codec();
        return codec.encode(requirement, ops, prefix);
    }

    @SuppressWarnings("unchecked")
    private static <T> DataResult<MachineRequirement> decodeByType(RequirementType<?> type, DynamicOps<T> ops,
                                                                    T input) {
        Codec<? extends MachineRequirement> codec = type.codec().codec();
        return codec.parse(ops, input).flatMap(requirement -> {
            if (requirement == null || type != requirement.type() || requirement.io() == null) {
                return DataResult.error(() -> "Decoded requirement does not match registered type: " + type.id());
            }
            return DataResult.success(requirement);
        });
    }

    @SuppressWarnings("unchecked")
    private static MachineRequirement copyThroughCanonicalType(RequirementType<?> type,
                                                               MachineRequirement requirement) {
        return ((RequirementType<MachineRequirement>) type).copy(requirement);
    }
}
