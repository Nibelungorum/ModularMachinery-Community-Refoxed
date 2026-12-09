package cn.howxu.mmcr.api.recipe.requirement;

import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.FailureReason;
import cn.howxu.mmcr.api.recipe.MachineIngredient;
import cn.howxu.mmcr.internal.api.facade.recipe.RequirementAdapters;
import cn.howxu.mmcr.publicapi.recipe.requirement.RequirementSpec;
import cn.howxu.mmcr.api.recipe.RecipeIoDeclaration;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.datafixers.util.Pair;
import cn.howxu.mmcr.api.recipe.component.DataComponentPredicateSet;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.port.PortFamily;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;

import java.util.List;
import java.util.Objects;
import java.util.OptionalLong;

/**
 * @author howxu <dev@howxu.cn>
 */
public interface MachineRequirement extends RecipeIoDeclaration {

    Codec<List<String>> TAGS_CODEC = Codec.STRING.listOf();
    Codec<MachineRequirement> CODEC = Codec.of(MachineRequirement::encode, MachineRequirement::decode);

    RequirementType<? extends MachineRequirement> type();

    RecipeModifier.IOType io();

    default RequirementSpec publicView() { return RequirementAdapters.view(this); }
    default boolean validExecutionValue() { return io() != null; }
    default boolean countsForSpecificity() { return io().isInput(); }
    default boolean displaysIngredientSlot() { return true; }

    /** Whether an input must come from the selected physical port group. Independent of payment timing. */
    default boolean usesInputScope(Identifier capabilityId) {
        return io().isInput() && PortFamily.scopesInputs(capabilityId);
    }

    default boolean usesInputScope() {
        return type().capabilityIds().stream().anyMatch(this::usesInputScope);
    }

    /** Whether admission settles this input once and persists its result by requirement index. */
    default boolean paysAtStart() { return false; }

    /** Nominal, unscaled integral units, if this declaration is quantified in integral units. */
    default OptionalLong ioAmount() { return OptionalLong.empty(); }

    /** NaN means no probability was declared; display consumers must not infer certainty. */
    default float ioChance() { return paysAtStart() ? consumeChance() : Float.NaN; }

    /** Declarations sharing this identity must fit one signed long when scaled together. */
    default Object batchIdentity(DynamicOps<?> ops) { return List.of(type(), io()); }

    default OptionalLong batchAmount(int duration) { return ioAmount(); }

    /** For paid inputs, 0 retains the input and 1 consumes every admitted batch. */
    default float consumeChance() { return 1F; }

    default boolean isCatalyst() { return false; }

    /** Non-consuming presence check for a material retained at admission. */
    default MachineRequirement retainedInput() { return this; }

    /** Present (including zero) when ordinary per-tick energy can be reserved up front. */
    default OptionalLong prefetchEnergyPerTick() {
        return RequirementHandlerRegistry.prefetchEnergyPerTick(this);
    }

    /** True for output that is committed per tick rather than at completion. */
    default boolean perTickOutput() { return false; }

    default FailureReason shortageReason() {
        return io().isInput() ? BuiltinFailureReasons.MISSING_INPUT : BuiltinFailureReasons.MISSING_OUTPUT;
    }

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
        Identifier typeId;
        try {
            typeId = serializedType.contains(":") ? Identifier.parse(serializedType) : MMCR.id(serializedType);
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

    /** True when worker discovery needs this value, rather than only live admission or ticking. */
    default boolean participatesInSearch() { return io().isInput() && prefetchEnergyPerTick().isEmpty(); }

    /** Check this debit at admission, but charge it only on recipe ticks. */
    default boolean preflightInput() { return prefetchEnergyPerTick().isPresent(); }
}
