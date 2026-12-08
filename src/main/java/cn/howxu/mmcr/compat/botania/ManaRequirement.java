package cn.howxu.mmcr.compat.botania;

import cn.howxu.mmcr.internal.api.facade.recipe.RequirementAdapters;
import cn.howxu.mmcr.publicapi.recipe.requirement.ManaRequirementSpec;

import cn.howxu.mmcr.api.recipe.RecipeSemantics;

import cn.howxu.mmcr.api.recipe.requirement.ScalarRecipeRule;

import cn.howxu.mmcr.api.recipe.requirement.RequirementExecutionPolicy;

import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.plan.PlanningContext;
import cn.howxu.mmcr.api.capability.plan.RequirementPlan;
import cn.howxu.mmcr.api.recipe.RecipeSyncCodec;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandler;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerSupport;
import cn.howxu.mmcr.api.recipe.requirement.RequirementType;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.List;
import java.util.Objects;

/**
 * Neutral mana requirement with a canonical type independent of the loaded bridge.
 *
 * @author howxu <dev@howxu.cn>
 */
public record ManaRequirement(RecipeModifier.IOType io, long amount, float chance, float consumeChance,
                              List<String> tags) implements MachineRequirement {
    @Override public ManaRequirementSpec publicView() { return RequirementAdapters.view(this); }
    public static final MapCodec<ManaRequirement> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            Codec.STRING.fieldOf("type").forGetter(ignored -> BotaniaManaIds.MANA.toString()),
            RecipeModifier.IO_TYPE_CODEC.optionalFieldOf("io", RecipeModifier.IOType.INPUT)
                    .forGetter(ManaRequirement::io),
            Codec.LONG.fieldOf("amount").forGetter(ManaRequirement::amount),
            Codec.floatRange(0F, 1F).optionalFieldOf("chance", 1F).forGetter(ManaRequirement::chance),
            Codec.floatRange(0F, 1F).optionalFieldOf("consume_chance", 1F).forGetter(ManaRequirement::consumeChance),
            Codec.STRING.listOf().optionalFieldOf("tags", List.of()).forGetter(ManaRequirement::tags)
    ).apply(instance, (ignored, io, amount, chance, consumeChance, tags) ->
            new ManaRequirement(io, amount, chance, consumeChance, tags)));
    public static final RecipeSyncCodec<ManaRequirement> SYNC_CODEC = RecipeSyncCodec.json(CODEC.codec());

    private static final RequirementHandler<ManaRequirement> UNAVAILABLE = (requirement, capabilities, context) ->
            RequirementHandlerSupport.blockedPlan(requirement, context, ManaFailureReasons.BOTANIA_UNAVAILABLE);
    private static volatile Object version = new Object();
    private static volatile RequirementHandler<ManaRequirement> delegate = UNAVAILABLE;
    private static final RequirementHandler<ManaRequirement> HANDLER = new RequirementHandler<>() {
        @Override
        public RequirementPlan plan(ManaRequirement value, List<MachineCapability> capabilities,
                                    PlanningContext context) {
            return delegate.plan(value, capabilities, context);
        }

        @Override
        public boolean hasFinishReceiver(ManaRequirement value, List<MachineCapability> ports, PlanningContext context) {
            return delegate.hasFinishReceiver(value, ports, context);
        }

        @Override
        public List<ResourceWakeup> resourceWakeups(ManaRequirement value) {
            return delegate.resourceWakeups(value);
        }

        @Override
        public ManaRequirement applyModifiers(ManaRequirement value, List<RecipeModifier> modifiers) {
            return new ManaRequirement(value.io(),
                    ManaRecipeDeclarations.applyAmount(value.amount(), value.io(), modifiers),
                    value.io() == RecipeModifier.IOType.OUTPUT
                            ? ManaRecipeDeclarations.applyChance(value.chance(), value.io(), modifiers) : value.chance(),
                    value.io() == RecipeModifier.IOType.INPUT
                            ? ManaRecipeDeclarations.applyChance(value.consumeChance(), value.io(), modifiers)
                            : value.consumeChance(), value.tags());
        }

        @Override
        public ManaRequirement applyLevelModifiers(ManaRequirement value, double energy, double output) {
            return value.io() == RecipeModifier.IOType.OUTPUT
                    ? new ManaRequirement(value.io(), ManaRecipeDeclarations.applyOutputMultiplier(value.amount(), output),
                            value.chance(), value.consumeChance(), value.tags()) : value;
        }

        @Override
        public boolean overlaps(ManaRequirement value, MachineRequirement other) {
            return other instanceof ManaRequirement mana && mana.io() == value.io();
        }
    };

    public static final RequirementType<ManaRequirement> TYPE = new RequirementType.Definition<>(
            BotaniaManaIds.MANA, CODEC, HANDLER,
            value -> new ManaRequirement(value.io(), value.amount(), value.chance(), value.consumeChance(), value.tags()),
            SYNC_CODEC);

    public ManaRequirement(RecipeModifier.IOType io, long amount, List<String> tags) {
        this(io, amount, 1F, 1F, tags);
    }

    public ManaRequirement {
        Objects.requireNonNull(io, "io");
        if (amount <= 0L) throw new IllegalArgumentException("amount must be positive");
        if (!Float.isFinite(chance) || chance < 0F || chance > 1F
                || !Float.isFinite(consumeChance) || consumeChance < 0F || consumeChance > 1F) {
            throw new IllegalArgumentException("chance and consume_chance must be between 0 and 1");
        }
        tags = List.copyOf(Objects.requireNonNull(tags, "tags"));
        if (tags.size() > 1024) throw new IllegalArgumentException("Invalid tag count");
    }

    public static ManaRequirement input(long amount) {
        return input(amount, 1F);
    }

    public static ManaRequirement input(long amount, float consumeChance) {
        return new ManaRequirement(RecipeModifier.IOType.INPUT, amount, 1F, consumeChance, List.of());
    }

    public static ManaRequirement output(long amount) {
        return output(amount, 1F);
    }

    public static ManaRequirement output(long amount, float chance) {
        return new ManaRequirement(RecipeModifier.IOType.OUTPUT, amount, chance, 1F, List.of());
    }

    @Override
    public RequirementExecutionPolicy execution() { return io.isInput() ? RequirementExecutionPolicy.START_MATERIAL : RequirementExecutionPolicy.LEGACY; }

    @Override
    public long batchAmount(int duration) { return amount; }

    @Override
    public float consumptionProbability() { return consumeChance; }

    @Override
    public ManaRequirement asRetainedInput() {
        return consumeChance == 0F ? this : new ManaRequirement(io, amount, chance, 0F, tags);
    }

    @Override
    public ScalarRecipeRule scalarRule() {
        return new ScalarRecipeRule(type().id(), amount, chance, consumeChance, false,
                (io.isInput() ? ManaFailureReasons.INPUT_MISSING : ManaFailureReasons.OUTPUT_BLOCKED).id(), true);
    }

    @Override
    public boolean acceptsScalarPort(MachineCapability port) { return port instanceof ManaPortCapability; }

    @Override
    public Object derivationVersion() { return supportsSearchSnapshot() ? version : null; }

    @Override
    public RequirementType<ManaRequirement> type() {
        return TYPE;
    }

    public static void installHandler(RequirementHandler<ManaRequirement> handler) {
        delegate = Objects.requireNonNull(handler, "handler");
        version = new Object();
        RecipeSemantics.changed();
    }

    /** Whether the loaded delegate has the native, snapshot-safe planning semantics. */
    public static boolean supportsSearchSnapshot() {
        return delegate instanceof ManaRequirementHandler;
    }

    public static void installUnavailableHandler() {
        delegate = UNAVAILABLE;
        version = new Object();
        RecipeSemantics.changed();
    }
}
