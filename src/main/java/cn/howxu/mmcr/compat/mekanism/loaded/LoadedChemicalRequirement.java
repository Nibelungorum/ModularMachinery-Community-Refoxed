package cn.howxu.mmcr.compat.mekanism.loaded;

import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;

import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.plan.PlanningContext;
import cn.howxu.mmcr.api.capability.plan.RequirementPlan;
import cn.howxu.mmcr.api.compat.mekanism.ChemicalIngredient;
import cn.howxu.mmcr.api.compat.mekanism.MekanismFailureReasons;
import cn.howxu.mmcr.compat.mekanism.MekanismRecipeModifiers;
import cn.howxu.mmcr.api.recipe.RecipeSyncCodec;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.requirement.StartMaterial;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandler;
import cn.howxu.mmcr.api.recipe.requirement.SearchDemand;
import cn.howxu.mmcr.api.recipe.requirement.SearchOverlap;
import cn.howxu.mmcr.api.recipe.requirement.TickCapture;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandler.ResourceWakeup;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerSupport;
import cn.howxu.mmcr.api.recipe.requirement.RequirementType;
import cn.howxu.mmcr.compat.mekanism.MekanismRecipeTypes;
import cn.howxu.mmcr.internal.api.facade.recipe.RequirementAdapters;
import cn.howxu.mmcr.publicapi.recipe.requirement.ChemicalRequirementSpec;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;

import java.util.List;
import java.util.OptionalLong;
import java.util.Locale;
import java.util.Objects;

/**
 * Internal chemical requirement payload shared by the optional bridge handlers.
 *
 * @author howxu <dev@howxu.cn>
 */
public record LoadedChemicalRequirement(RecipeModifier.IOType io, ChemicalIngredient ingredient,
                                         float chance, List<String> tags, float consumeChance) implements StartMaterial {
    @Override
    public LoadedChemicalRequirement retainedInput() {
        return consumeChance == 0F ? this : new LoadedChemicalRequirement(io, ingredient, chance, tags, 0F);
    }

    private static final RequirementHandler<LoadedChemicalRequirement> UNAVAILABLE =
            (requirement, capabilities, context) -> unavailable(requirement, context);
    private static volatile RequirementHandler<LoadedChemicalRequirement> delegate = UNAVAILABLE;
    private static final RequirementHandler<LoadedChemicalRequirement> DELEGATING_HANDLER = new RequirementHandler<>() {
        @Override
        public List<SearchOverlap> captureOverlap(LoadedChemicalRequirement requirement) {
            return delegate.captureOverlap(requirement);
        }

        @Override
        public SearchDemand captureSearch(LoadedChemicalRequirement requirement) {
            return delegate.captureSearch(requirement);
        }

        @Override
        public TickCapture.Demand captureTick(LoadedChemicalRequirement requirement, long parallelism, TickCapture capture) {
            return delegate.captureTick(requirement, parallelism, capture);
        }

        @Override
        public boolean hasFinishReceiver(LoadedChemicalRequirement rule, List<MachineCapability> ports, PlanningContext context) {
            return delegate.hasFinishReceiver(rule, ports, context);
        }

        @Override
        public Object derivationToken() { return delegate.derivationToken(); }

        @Override
        public RequirementPlan plan(LoadedChemicalRequirement requirement, List<MachineCapability> capabilities,
                                    PlanningContext context) {
            return delegate.plan(requirement, capabilities, context);
        }

        @Override
        public List<ResourceWakeup> resourceWakeups(LoadedChemicalRequirement requirement) {
            return delegate.resourceWakeups(requirement);
        }

        @Override
        public LoadedChemicalRequirement applyModifiers(LoadedChemicalRequirement requirement,
                                                         List<RecipeModifier> modifiers) {
            return delegate.applyModifiers(requirement, modifiers);
        }
    };

    public static final MapCodec<LoadedChemicalRequirement> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            Codec.STRING.fieldOf("type").forGetter(ignored -> MekanismRecipeTypes.CHEMICAL.toString()),
            RecipeModifier.IO_TYPE_CODEC.optionalFieldOf("io", RecipeModifier.IOType.INPUT)
                    .forGetter(LoadedChemicalRequirement::io),
            Codec.STRING.optionalFieldOf("kind", "chemical")
                    .forGetter(value -> value.ingredient().kind().name().toLowerCase(Locale.ROOT)),
            Identifier.CODEC.fieldOf("id").forGetter(value -> value.ingredient().id()),
            Codec.LONG.fieldOf("amount").forGetter(value -> value.ingredient().amount()),
            Codec.FLOAT.optionalFieldOf("chance", 1F).forGetter(LoadedChemicalRequirement::chance),
             Codec.STRING.listOf().optionalFieldOf("tags", List.of()).forGetter(LoadedChemicalRequirement::tags),
             Codec.FLOAT.optionalFieldOf("consume_chance", 1F).forGetter(LoadedChemicalRequirement::consumeChance)
     ).apply(instance, (ignored, io, kind, id, amount, chance, tags, consumeChance) ->
             new LoadedChemicalRequirement(io, new ChemicalIngredient(parseKind(kind), id, amount), chance, tags, consumeChance)));

    public static final RequirementType<LoadedChemicalRequirement> TYPE = new RequirementType.Definition<>(
            MekanismRecipeTypes.CHEMICAL, CODEC, DELEGATING_HANDLER,
            LoadedChemicalRequirement::copy, RecipeSyncCodec.json(CODEC.codec(), LoadedChemicalRequirement::validateSync));

    public LoadedChemicalRequirement {
        Objects.requireNonNull(io, "io");
        Objects.requireNonNull(ingredient, "ingredient");
        if (!Float.isFinite(chance) || chance < 0F || chance > 1F) {
            throw new IllegalArgumentException("chance must be between 0 and 1");
        }
        if (!Float.isFinite(consumeChance) || consumeChance < 0F || consumeChance > 1F) {
            throw new IllegalArgumentException("consumeChance must be between 0 and 1");
        }
        if (io == RecipeModifier.IOType.OUTPUT && ingredient.kind() != ChemicalIngredient.Kind.CHEMICAL) {
            throw new IllegalArgumentException("chemical outputs must name a chemical");
        }
        tags = tags == null ? List.of() : List.copyOf(tags);
    }

    public static LoadedChemicalRequirement input(ChemicalIngredient ingredient) {
        return new LoadedChemicalRequirement(RecipeModifier.IOType.INPUT, ingredient, 1F, List.of(), 1F);
    }

    public static LoadedChemicalRequirement output(Identifier id, long amount, float chance) {
        return new LoadedChemicalRequirement(RecipeModifier.IOType.OUTPUT,
                ChemicalIngredient.chemical(id, amount), chance, List.of(), 1F);
    }

    @Override public float ioChance() { return io.isInput() ? consumeChance() : chance; }

    @Override public OptionalLong ioAmount() { return OptionalLong.of(ingredient.amount()); }

    @Override
    public ChemicalRequirementSpec publicView() {
        return RequirementAdapters.view(this, ingredient, chance, consumeChance);
    }

    @Override
    public RequirementType<LoadedChemicalRequirement> type() {
        return TYPE;
    }

    public static void installHandler(RequirementHandler<LoadedChemicalRequirement> handler) {
        delegate = Objects.requireNonNull(handler, "handler");
    }

    /** True only for the built-in handler whose resource rules can be captured by value. */
    public static boolean supportsSearchSnapshot() {
        return delegate != UNAVAILABLE && LoadedMekanismBridge.isNativeChemicalHandler(delegate);
    }

    public static void installUnavailableHandler() {
        delegate = UNAVAILABLE;
    }

    private static LoadedChemicalRequirement copy(LoadedChemicalRequirement requirement) {
        return new LoadedChemicalRequirement(requirement.io(), requirement.ingredient(), requirement.chance(),
                requirement.tags(), requirement.consumeChance());
    }

    public static LoadedChemicalRequirement applyModifiers(LoadedChemicalRequirement requirement,
                                                           List<RecipeModifier> modifiers) {
        long amount = MekanismRecipeModifiers.applyChemical(modifiers, requirement.ingredient().amount(), requirement.io());
        ChemicalIngredient ingredient = new ChemicalIngredient(requirement.ingredient().kind(),
                requirement.ingredient().id(), amount);
        float consumeChance = requirement.io() == RecipeModifier.IOType.INPUT
                ? MekanismRecipeModifiers.applyChemicalInputChance(modifiers, requirement.consumeChance())
                : requirement.consumeChance();
        float chance = requirement.io() == RecipeModifier.IOType.OUTPUT
                ? MekanismRecipeModifiers.applyChemicalOutputChance(modifiers, requirement.chance())
                : requirement.chance();
        return new LoadedChemicalRequirement(requirement.io(), ingredient, chance, requirement.tags(), consumeChance);
    }
    private static void validateSync(LoadedChemicalRequirement requirement) {
        if (requirement.tags().size() > 1024) throw new IllegalArgumentException("Invalid tag count");
    }

    private static ChemicalIngredient.Kind parseKind(String kind) {
        try {
            return ChemicalIngredient.Kind.valueOf(kind.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Unknown chemical ingredient kind: " + kind, exception);
        }
    }

    private static RequirementPlan unavailable(LoadedChemicalRequirement requirement, PlanningContext context) {
        return RequirementHandlerSupport.blockedPlan(requirement, context,
                MekanismFailureReasons.MEKANISM_UNAVAILABLE);
    }
}
