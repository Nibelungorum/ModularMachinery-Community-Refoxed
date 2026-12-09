package cn.howxu.mmcr.api.recipe;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.CapabilitySnapshot;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.FailurePhase;
import cn.howxu.mmcr.api.capability.status.FailureReason;
import cn.howxu.mmcr.api.machine.definition.MachineIoPlan;
import cn.howxu.mmcr.api.machine.definition.RecipeStartContext;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RecipeEnergyRate;
import cn.howxu.mmcr.api.recipe.requirement.RecipeItemInput;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerRegistry;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerSupport;
import cn.howxu.mmcr.api.recipe.requirement.RequirementType;
import cn.howxu.mmcr.api.recipe.requirement.StructureCondition;
import cn.howxu.mmcr.compat.jei.EnergyIngredient;
import cn.howxu.mmcr.compat.jei.MachineRecipeDisplay;
import cn.howxu.mmcr.internal.runtime.ControllerRuntimeSnapshot;
import cn.howxu.mmcr.test.TestBootstrap;
import com.mojang.serialization.Codec;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Addon declarations take the same paths as built-ins without inheriting their payload classes.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
class RecipeExtensionContractTest {
    @BeforeAll static void bootstrap() throws Exception { TestBootstrap.bootstrap(); }

    @Test void exact_addon_material_is_indexed_and_edited_without_mutating_the_recipe() {
        try (var scope = RequirementHandlerRegistry.openTestScope()) {
            RequirementHandlerRegistry.register(Metal.TYPE);
            RequirementHandlerRegistry.register(Gate.TYPE);
            var recipe = recipe(new Metal(2), new Gate(true));
            var index = RecipeCandidateIndex.build(recipe.recipePoolId(), List.of(recipe));
            assertThat(index.candidates(List.of(Items.GOLD_INGOT))).isEmpty();
            assertThat(index.candidates(List.of(Items.IRON_INGOT))).containsExactly(recipe);
            assertThat(recipe.inputRequirementCount()).isOne();

            var start = new RecipeStartContext(recipe, 1, 1);
            assertThat(start.replaceExactItemInputCount(Items.GOLD_INGOT, 2, 4)).isFalse();
            assertThat(start.replaceExactItemInputCount(Items.IRON_INGOT, 2, 4)).isTrue();
            assertThat(start.requirements()).containsExactly(new Metal(4), new Gate(true));
            assertThat(recipe.requirements()).containsExactly(new Metal(2), new Gate(true));
        }
    }

    @Test void addon_structure_predicate_checks_declarations_and_reports_its_own_phase_without_an_ingredient_slot() {
        try (var scope = RequirementHandlerRegistry.openTestScope()) {
            RequirementHandlerRegistry.register(Gate.TYPE);
            assertThatThrownBy(() -> recipe(new Gate(false), new Gate(true))).hasMessageContaining("duplicate gate");
            var requirements = recipe(new Gate(false)).requirements();
            assertThat(StructureCondition.firstFailure(null, requirements, true))
                    .isEqualTo(new StructureCondition.Rejection(BuiltinFailureReasons.STAGE_INSUFFICIENT, FailurePhase.LEVEL_CHECK));
            assertThat(MachineRecipeDisplay.entry(requirements.getFirst())).isEmpty();
        }
    }

    @Test void addon_energy_shortage_is_not_a_missing_material_or_a_jei_item_slot() {
        try (var scope = RequirementHandlerRegistry.openTestScope()) {
            RequirementHandlerRegistry.register(Rate.TYPE);
            var rate = new Rate(30);
            var failed = new MachineIoPlan(new CapabilitySnapshot(List.of())).addInput(rate).simulate();
            assertThat(failed.energySatisfied()).isFalse();
            assertThat(failed.inputsSatisfied()).isTrue();
            var display = MachineRecipeDisplay.from(recipe(rate));
            assertThat(display.energyInputs()).containsExactly(new EnergyIngredient(30, true));
            assertThat(display.entries()).isEmpty();
        }
    }

    private static MachineRecipe recipe(MachineRequirement... requirements) {
        return MachineRecipe.fromCanonical(MMCR.id("contract_recipe"), MMCR.id("contract_pool"), 10,
                List.of(requirements), List.of(), List.of(), 0, 1, false, false, false, Set.of());
    }

    private record Metal(int count) implements RecipeItemInput {
        static final RequirementType<Metal> TYPE = new RequirementType.Definition<>(MMCR.id("addon_metal"),
                Codec.INT.fieldOf("count").xmap(Metal::new, Metal::count), (r, p, c) -> RequirementHandlerSupport.blockedPlan(r, c, BuiltinFailureReasons.MISSING_INPUT));
        @Override public RequirementType<Metal> type() { return TYPE; }
        @Override public IOType io() { return IOType.INPUT; }
        @Override public Item exactIndexItem() { return Items.IRON_INGOT; }
        @Override public @Nullable Metal replaceExactCount(Item item, int expected, int replacement) {
            return item == exactIndexItem() && expected == count ? new Metal(replacement) : null;
        }
    }

    private record Gate(boolean open) implements StructureCondition {
        static final RequirementType<Gate> TYPE = new RequirementType.Definition<>(MMCR.id("addon_gate"),
                Codec.BOOL.fieldOf("open").xmap(Gate::new, Gate::open), (r, p, c) -> RequirementHandlerSupport.blockedPlan(r, c, BuiltinFailureReasons.STAGE_INSUFFICIENT)) {
            @Override public void validateDeclarations(List<MachineRequirement> requirements) {
                if (requirements.stream().filter(Gate.class::isInstance).count() > 1) throw new IllegalArgumentException("duplicate gate");
            }
        };
        @Override public RequirementType<Gate> type() { return TYPE; }
        @Override public IOType io() { return IOType.INPUT; }
        @Override public FailurePhase preflightPhase() { return FailurePhase.LEVEL_CHECK; }
        @Override public @Nullable FailureReason checkStructure(ControllerRuntimeSnapshot snapshot) { return open ? null : BuiltinFailureReasons.STAGE_INSUFFICIENT; }
    }

    private record Rate(long fePerTick) implements RecipeEnergyRate {
        static final RequirementType<Rate> TYPE = new RequirementType.Definition<>(MMCR.id("addon_rate"),
                Codec.LONG.fieldOf("rate").xmap(Rate::new, Rate::fePerTick), (r, p, c) -> RequirementHandlerSupport.blockedPlan(r, c, BuiltinFailureReasons.MISSING_ENERGY));
        @Override public RequirementType<Rate> type() { return TYPE; }
        @Override public IOType io() { return IOType.INPUT; }
    }
}
