package cn.howxu.mmcr.api.recipe.requirement;

import com.google.gson.JsonElement;

import cn.howxu.mmcr.api.capability.async.AsyncResourceValue;
import cn.howxu.mmcr.internal.api.facade.recipe.RequirementAdapters;
import cn.howxu.mmcr.publicapi.recipe.requirement.ItemRequirementSpec;
import cn.howxu.mmcr.internal.capability.NativeAsyncResourceValues;
import cn.howxu.mmcr.internal.recipe.RecipeSearchInput;
import cn.howxu.mmcr.internal.recipe.RecipeSearchResources;
import net.minecraft.world.item.Item;
import net.minecraft.core.registries.BuiltInRegistries;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import cn.howxu.mmcr.api.recipe.component.DataComponentPredicateSet;
import cn.howxu.mmcr.api.recipe.MachineOutput;
import cn.howxu.mmcr.api.recipe.RecipeSyncCodec;
import cn.howxu.mmcr.api.recipe.ItemInput;
import cn.howxu.mmcr.api.recipe.ItemOutput;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import org.jetbrains.annotations.Nullable;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.List;
import java.util.Optional;

/**
 * @author howxu <dev@howxu.cn>
 */
public record ItemRequirement(RecipeModifier.IOType io, @Nullable Ingredient item, int count, ItemStack stack, float chance, List<String> tags,
                              DataComponentPredicateSet components, float consumeChance) implements RecipeSearchInput.Resource, RecipeItemInput {
    @Override public ItemRequirementSpec publicView() { return RequirementAdapters.view(this); }
    @Override public Object portKey() { return TYPE; }

    @Override public @Nullable ItemRequirement replaceExactCount(Item expectedItem, int expected, int replacement) {
        if (!io.isInput() || item == null || count != expected) return null;
        var stacks = item.getItems();
        return stacks.length == 1 && stacks[0].getItem() == expectedItem
                ? new ItemRequirement(io, item, replacement, stack, chance, tags, components, consumeChance) : null;
    }
    @Override public long searchAmount() { return io.isInput() ? count : stack.getCount(); }
    @Override public Object predicateKey() { return item == null ? components : List.of(item, components); }
    @Override public boolean validResource() { return item != null; }
    @Override public Set<AsyncResourceValue> matchingResources(RecipeSearchResources resources) {
        if (item == null) return Set.of();
        // Vanilla Ingredient.test uses getItems(), including tag invalidation and empty-tag behavior.
        boolean indexed = item.getClass() == Ingredient.class && !item.isCustom();
        var candidates = indexed ? resources.selected(type().id(), item, () -> Arrays.stream(item.getItems())
                .map(ItemStack::getItem).map(BuiltInRegistries.ITEM::getKey).toList()) : resources.all(type().id());
        if (indexed && components.isEmpty()) return Set.copyOf(candidates);
        Set<AsyncResourceValue> accepted = new HashSet<>();
        for (var value : candidates) {
            var candidate = resources.decode(ItemStack.class, value, NativeAsyncResourceValues::item);
            if ((indexed || item.test(candidate)) && components.matches(candidate)) accepted.add(value);
        }
        return Set.copyOf(accepted);
    }
    @Override public boolean acceptsCommitInput(AsyncResourceValue value) {
        if (item == null) return false;
        ItemStack candidate;
        try { candidate = NativeAsyncResourceValues.item(value); }
        catch (IllegalArgumentException ignored) { return false; }
        return item.test(candidate) && components.matches(candidate);
    }
    @Override public AsyncResourceValue commitOutput() { return stack.isEmpty() ? null : NativeAsyncResourceValues.item(resolvedStack()); }
    @Override public boolean validExecutionValue() { return io.isInput() ? item != null && count >= 0 : !resolvedStack().isEmpty(); }
    @Override public @Nullable Item exactIndexItem() {
        if (item == null || item.isCustom() || !components.isEmpty()) return null;
        Ingredient.Value[] values;
        try { values = item.getValues(); }
        catch (IllegalStateException | UnsupportedOperationException ignored) { return null; }
        return values.length == 1 && values[0] instanceof Ingredient.ItemValue value ? value.item().getItem() : null;
    }

    private static final ResourceLocation TYPE_ID = ResourceLocation.fromNamespaceAndPath("minecraft", "item");
    public static final MapCodec<ItemRequirement> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            Codec.STRING.fieldOf("type").forGetter(value -> TYPE_ID.toString()),
            RecipeModifier.IO_TYPE_CODEC.optionalFieldOf("io", RecipeModifier.IOType.INPUT)
                    .forGetter(ItemRequirement::io),
            Ingredient.CODEC.optionalFieldOf("item").forGetter(value -> Optional.ofNullable(value.item())),
            Codec.LONG.optionalFieldOf("count", 0L).xmap(MachineOutput::optionalRecipeStackAmount,
                    Integer::longValue).forGetter(ItemRequirement::count),
            MachineOutput.RECIPE_ITEM_STACK_CODEC.optionalFieldOf("stack", ItemStack.EMPTY).forGetter(ItemRequirement::stack),
            Codec.FLOAT.optionalFieldOf("chance", 1F).forGetter(ItemRequirement::chance),
            Codec.STRING.listOf().optionalFieldOf("tags", List.of()).forGetter(ItemRequirement::tags),
            DataComponentPredicateSet.CODEC.optionalFieldOf("components", DataComponentPredicateSet.EMPTY)
                    .forGetter(ItemRequirement::components),
            Codec.FLOAT.optionalFieldOf("consume_chance", 1F)
                    .forGetter(ItemRequirement::consumeChance)
    ).apply(instance, (ignored, io, item, count, stack, chance, tags, components, consumeChance) ->
            new ItemRequirement(io, item.orElse(null), count, stack, chance, tags, components, consumeChance)));
    private static final RequirementHandler<ItemRequirement> HANDLER = new ItemRequirementHandler();
    public static final RequirementType<ItemRequirement> TYPE =
            new RequirementType.Definition<>(TYPE_ID, CODEC, HANDLER, ItemRequirement::copy,
                    RecipeSyncCodec.json(CODEC.codec(), ItemRequirement::validateSync));

    public ItemRequirement(RecipeModifier.IOType io, @Nullable Ingredient item, int count, ItemStack stack) {
        this(io, item, count, stack, 1F, List.of(), DataComponentPredicateSet.EMPTY, 1F);
    }

    public ItemRequirement(RecipeModifier.IOType io, @Nullable Ingredient item, int count, ItemStack stack, List<String> tags) {
        this(io, item, count, stack, 1F, tags, DataComponentPredicateSet.EMPTY, 1F);
    }

    public ItemRequirement(RecipeModifier.IOType io, @Nullable Ingredient item, int count, ItemStack stack, float chance, List<String> tags) {
        this(io, item, count, stack, chance, tags, DataComponentPredicateSet.EMPTY, 1F);
    }

    public ItemRequirement {
        stack = stack == null ? ItemStack.EMPTY : stack.copy();
        chance = MachineOutput.clampChance(chance);
        tags = tags == null ? List.of() : List.copyOf(tags);
        components = components == null ? DataComponentPredicateSet.EMPTY : components;
        consumeChance = MachineOutput.clampChance(consumeChance);
    }

    public ItemRequirement(RecipeModifier.IOType io, Ingredient item, int count, ItemStack stack, float chance,
                           DataComponentPredicateSet components, float consumeChance) {
        this(io, item, count, stack, chance, List.of(), components, consumeChance);
        if (io == null) throw new IllegalArgumentException("io null");
        if (io.isInput() && (item == null || count < 1)) throw new IllegalArgumentException("Invalid item input");
        if (!io.isInput() && this.stack.isEmpty()) throw new IllegalArgumentException("Item output must not be empty");
        if (!Float.isFinite(chance) || chance < 0F || chance > 1F
                || !Float.isFinite(consumeChance) || consumeChance < 0F || consumeChance > 1F) {
            throw new IllegalArgumentException("chance must be in [0, 1]");
        }
    }

    public static ItemRequirement input(ItemInput input) {
        return new ItemRequirement(RecipeModifier.IOType.INPUT, input.ingredient(), input.count(), ItemStack.EMPTY,
                1F, input.components(), input.consumeChance());
    }

    public static ItemRequirement output(ItemOutput output) {
        return new ItemRequirement(RecipeModifier.IOType.OUTPUT, null, 0, output.stack(), output.chance(),
                output.components(), 1F);
    }

    @Override
    public ItemStack stack() {
        return stack.copy();
    }

    @Override
    public RequirementExecutionPolicy execution() { return io.isInput() ? RequirementExecutionPolicy.START_MATERIAL : RequirementExecutionPolicy.LEGACY; }

    @Override
    public long batchAmount(int duration) { return io.isInput() ? count : stack.getCount(); }

    @Override
    public Object batchIdentity(DynamicOps<JsonElement> ops) {
        return io.isInput() ? List.of(Ingredient.CODEC.encodeStart(ops, item).getOrThrow(), components)
                : MachineOutput.aggregationKey(new MachineOutput.ItemOutput(stack, 1F, components));
    }

    @Override
    public float consumptionProbability() { return consumeChance; }

    @Override
    public ItemRequirement asRetainedInput() {
        return consumeChance == 0F ? this : new ItemRequirement(io, item, count, stack, chance, tags, components, 0F);
    }

    @Override
    public Object derivationVersion() { return type().handler(); }

    @Override
    public RequirementType<ItemRequirement> type() {
        return TYPE;
    }

    public ItemStack stack(DynamicOps<?> ops) {
        ItemStack copy = stack.copy();
        if (!components.isEmpty()) {
            var server = ServerLifecycleHooks.getCurrentServer();
            if (ops == null && server != null) ops = server.registryAccess().createSerializationContext(JsonOps.INSTANCE);
            if (ops == null) components.applyTo(copy);
            else components.applyTo(copy, ops);
        }
        return copy;
    }

    public ItemStack resolvedStack() {
        return stack(null);
    }

    /** Script-compatible name for the input ingredient. */
    public Ingredient ingredient() {
        return item;
    }

    private static ItemRequirement copy(ItemRequirement requirement) {
        return new ItemRequirement(requirement.io(), requirement.item(), requirement.count(), requirement.stack(),
                requirement.chance(), requirement.tags(), requirement.components(), requirement.consumeChance());
    }

    private static void validateSync(ItemRequirement requirement) {
        int count = requirement.io() == RecipeModifier.IOType.INPUT ? requirement.count() : requirement.stack().getCount();
        int maximum = Integer.MAX_VALUE;
        if (count < 1 || count > maximum) {
            throw new IllegalArgumentException(requirement.io() == RecipeModifier.IOType.INPUT
                    ? "Invalid item count: " + count : "Invalid item stack count: " + count);
        }
        if (requirement.tags().size() > 1024) {
            throw new IllegalArgumentException("Invalid tag count: " + requirement.tags().size());
        }
    }

}
