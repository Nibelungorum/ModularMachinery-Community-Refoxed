package cn.howxu.mmcr.api.recipe.requirement;

import cn.howxu.mmcr.internal.api.facade.recipe.RequirementAdapters;
import cn.howxu.mmcr.publicapi.recipe.requirement.ItemRequirementSpec;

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
import net.minecraft.core.HolderSet;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import org.jetbrains.annotations.Nullable;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.List;
import java.util.OptionalLong;
import java.util.Optional;

/**
 * @author howxu <dev@howxu.cn>
 */
public record ItemRequirement(RecipeModifier.IOType io, @Nullable Ingredient item, int count, ItemStack stack, float chance, List<String> tags,
                              DataComponentPredicateSet components, float consumeChance) implements StartMaterial, RecipeItemInput {
    @Override public ItemRequirementSpec publicView() { return RequirementAdapters.view(this); }
    @Override public @Nullable Item exactIndexItem() {
        if (item == null || item.isCustom() || !components.isEmpty()) return null;
        HolderSet<Item> values;
        try { values = item.getValues(); }
        catch (IllegalStateException | UnsupportedOperationException ignored) { return null; }
        return values.isBound() && values.unwrapKey().isEmpty() && values.size() == 1 ? values.get(0).value() : null;
    }

    @Override public @Nullable ItemRequirement replaceExactCount(Item expectedItem, int expected, int replacement) {
        if (!io.isInput() || item == null || count != expected) return null;
        var items = item.items().limit(2).toList();
        return items.size() == 1 && items.getFirst().value() == expectedItem
                ? new ItemRequirement(io, item, replacement, stack, chance, tags, components, consumeChance) : null;
    }

    @Override public boolean validExecutionValue() { return io.isInput() ? item != null && count >= 0 : !resolvedStack().isEmpty(); }

    @Override
    public ItemRequirement retainedInput() {
        return consumeChance == 0F ? this : new ItemRequirement(io, item, count, stack, chance, tags, components, 0F);
    }

    private static final Identifier TYPE_ID = Identifier.fromNamespaceAndPath("minecraft", "item");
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

    @Override public float ioChance() { return io.isInput() ? consumeChance() : chance; }

    @Override public Object batchIdentity(DynamicOps<?> ops) {
        return io.isInput() ? List.of(type(), io, Ingredient.CODEC.encodeStart(ops, item).getOrThrow(), components, tags)
                : MachineOutput.aggregationKey(new MachineOutput.ItemOutput(stack, 1F, components));
    }

    @Override public OptionalLong ioAmount() {
        return OptionalLong.of(io.isInput() ? count : stack.getCount());
    }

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
