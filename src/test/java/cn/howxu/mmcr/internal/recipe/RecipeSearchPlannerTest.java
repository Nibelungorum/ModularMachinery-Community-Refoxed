package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.api.capability.async.AsyncCapabilitySnapshot;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.compat.mekanism.MekanismPortFamilies;
import cn.howxu.mmcr.internal.capability.BuiltinCapabilityDefinitions;
import cn.howxu.mmcr.internal.recipe.RecipeSearchSnapshot.Rule;
import cn.howxu.mmcr.internal.recipe.RecipeSearchSnapshot.Candidate;
import cn.howxu.mmcr.internal.recipe.RecipeSearchSnapshot.Port;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import java.util.List;

import static cn.howxu.mmcr.internal.recipe.RecipeSearchTestSupport.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** @author howxu <dev@howxu.cn> */
class RecipeSearchPlannerTest {
    @Test
    void discovery_returns_a_base_recipe_not_the_available_parallelism() {
        assertThat(ids(new RecipeSearchPlanner(singleResourceSnapshot(8, 256)).advance(1))).containsExactly("test:a");
    }

    private static List<String> ids(RecipeSearchPlanner.Outcome outcome) {
        return ((RecipeSearchPlanner.Batch) outcome).candidates().stream().map(candidate -> candidate.recipeId().toString()).toList();
    }

    @Test
    void missing_inputs_are_a_definite_failure_not_a_proof_request() {
        assertThat(new RecipeSearchPlanner(singleResourceSnapshot(0L, 256L)).advance(1))
                .isInstanceOfSatisfying(RecipeSearchPlanner.NoMatch.class, result ->
                        assertThat(result.failures()).singleElement().satisfies(failure ->
                                assertThat(failure.reasonId()).isEqualTo(BuiltinFailureReasons.MISSING_INPUT.id())));
    }

    @Test
    void shared_requirements_and_alias_views_cannot_double_count_inventory() {
        var shared = sharedPoolSnapshot();
        assertThat(new RecipeSearchPlanner(snapshot(List.of(pool(1)), shared.candidates())).advance(1))
                .isInstanceOf(RecipeSearchPlanner.NoMatch.class);
        assertThat(ids(new RecipeSearchPlanner(snapshot(List.of(pool(2)), shared.candidates())).advance(1))).containsExactly("test:a");
    }

    @Test
    void selects_the_first_feasible_isolated_scope_not_the_largest_parallelism() {
        var snapshot = twoScopeSnapshot(2L, 8L);
        assertThat(new RecipeSearchPlanner(snapshot).advance(1))
                .isInstanceOfSatisfying(RecipeSearchPlanner.Batch.class, batch -> {
                    assertThat(batch.candidates().getFirst().scope()).isEqualTo(snapshot.candidates().getFirst().scopes().getFirst().input());
                });
    }

    @Test
    void insufficient_isolated_sources_are_never_pooled() {
        var source = twoScopeSnapshot(1L, 1L);
        var candidate = source.candidates().getFirst();
        var rule = input(0, 2L, 1F, candidate.rules().getFirst().ports());
        assertThat(new RecipeSearchPlanner(snapshot(source.pools(),
                List.of(candidate("a", 1L, List.of(rule), candidate.scopes())))).advance(1))
                .isInstanceOf(RecipeSearchPlanner.NoMatch.class);
    }

    @Test
    void failed_candidate_reservations_do_not_pollute_the_next_candidate() {
        var port = new Port(0, 0, 0L, Long.MAX_VALUE);
        var first = candidate("a", 1L, List.of(input(0, 3L, 1F, List.of(port)),
                input(1, 3L, 1F, List.of(port))), List.of(LEGACY));
        var second = candidate("b", 1L, List.of(input(0, 4L, 1F, List.of(port))), List.of(LEGACY));
        assertThat(new RecipeSearchPlanner(snapshot(List.of(pool(4L)), List.of(first, second))).advance(1))
                .isInstanceOfSatisfying(RecipeSearchPlanner.Batch.class,
                        batch -> assertThat(ids(batch)).containsExactly("test:b"));
    }

    @Test
    void neither_partial_nor_full_output_policy_rejects_a_material_candidate() {
        Port output = new Port(0, 0, 3L, Long.MAX_VALUE);
        List<AsyncCapabilitySnapshot> pools = List.of(pool(0L));
        assertThat(new RecipeSearchPlanner(snapshot(pools, List.of(candidate("full", 4L,
                List.of(output(0, 5L, false, 1F, List.of(output))), List.of(LEGACY))))).advance(1))
                .isInstanceOf(RecipeSearchPlanner.Batch.class);
        assertThat(new RecipeSearchPlanner(snapshot(pools, List.of(candidate("partial", 4L,
                List.of(output(0, 5L, true, 1F, List.of(output))), List.of(LEGACY))))).advance(1))
                .isInstanceOf(RecipeSearchPlanner.Batch.class);
    }

    @Test
    void catalysts_require_presence_but_do_not_consume_shared_inputs() {
        Port port = new Port(0, 0, 0L, Long.MAX_VALUE);
        var rules = List.of(input(0, 1L, 0F, List.of(port)), input(1, 1L, 1F, List.of(port)));
        assertThat(new RecipeSearchPlanner(snapshot(List.of(pool(8L)),
                List.of(candidate("a", 16L, rules, List.of(LEGACY))))).advance(1))
                .isInstanceOf(RecipeSearchPlanner.Batch.class);
        assertThat(new RecipeSearchPlanner(snapshot(List.of(pool(0L)),
                List.of(candidate("a", 16L, rules, List.of(LEGACY))))).advance(1))
                .isInstanceOf(RecipeSearchPlanner.NoMatch.class);
    }

    @Test
    void one_recipe_quantity_of_catalyst_allows_large_parallelism_for_every_resource_family() {
        long parallelism = (long) Integer.MAX_VALUE + 1L;
        for (var family : List.of(ITEM, BuiltinCapabilityDefinitions.FLUID_TYPE.id(), MekanismPortFamilies.CHEMICAL)) {
            long amount = family.equals(ITEM) ? 2L : 1_000L;
            var template = input(0, amount, 0F, List.of(new Port(0, 0, 0L, Long.MAX_VALUE)));
            Rule catalyst = new Rule(template.index(), family, template.kind(), template.direction(),
                    template.amount(), template.heat(), template.chance(), template.consumeChance(),
                    template.partial(), template.valid(), template.resources(), template.output(), template.ports(),
                    template.failureReason(), template.missingScopeReason(), true);
            var rules = List.of(catalyst, input(1, 1L, 1F, List.of(new Port(1, 1, 0L, Long.MAX_VALUE))),
                    output(2, 1L, false, 1F, List.of(new Port(2, 2, parallelism, Long.MAX_VALUE))));
            var candidate = candidate("catalyst", parallelism + 1L, rules, List.of(LEGACY));
            for (long available : new long[]{0L, amount - 1L, amount}) {
                var catalystPool = new AsyncCapabilitySnapshot.Resource(family,
                        ((AsyncCapabilitySnapshot.Resource) pool(available)).slots());
                var result = new RecipeSearchPlanner(snapshot(List.of(catalystPool, pool(parallelism + 1L), pool(0L)),
                        List.of(candidate))).advance(1);
                if (available < amount) {
                    assertThat(result).isInstanceOf(RecipeSearchPlanner.NoMatch.class);
                } else {
                    assertThat(result).isInstanceOf(RecipeSearchPlanner.Batch.class);
                }
            }
        }
    }

    @Test
    void isolated_catalyst_quantities_are_not_pooled_to_satisfy_one_recipe() {
        var source = twoScopeSnapshot(1L, 1L);
        var original = source.candidates().getFirst();
        var catalyst = input(0, 2L, 0F, original.rules().getFirst().ports());
        assertThat(new RecipeSearchPlanner(snapshot(source.pools(),
                List.of(candidate("catalyst", (long) Integer.MAX_VALUE + 1L,
                        List.of(catalyst), original.scopes())))).advance(1))
                .isInstanceOf(RecipeSearchPlanner.NoMatch.class);
    }

    @Test
    void nominal_probabilistic_inputs_still_require_the_full_single_recipe_quantity() {
        var template = twoScopeSnapshot(0, 1);
        var base = template.candidates().getFirst();
        var rule = input(0, 2, 0.5F, base.rules().getFirst().ports());
        var candidate = candidate("chance", 10, List.of(rule), base.scopes());
        assertThat(new RecipeSearchPlanner(snapshot(template.pools(), List.of(candidate))).advance(1))
                .isInstanceOf(RecipeSearchPlanner.NoMatch.class);
    }

    @Test
    void first_batch_is_bounded_and_cursor_skips_duplicate_base_ids() {
        var a = candidate("a", 10, List.of(), List.of(LEGACY));
        var b = candidate("b", 20, List.of(), List.of(LEGACY));
        var c = candidate("c", 30, List.of(), List.of(LEGACY));
        var d = candidate("d", 40, List.of(), List.of(LEGACY));
        var planner = new RecipeSearchPlanner(snapshot(List.of(), List.of(a, a, b, c, d)));
        var first = (RecipeSearchPlanner.Batch) planner.advance(3);
        assertThat(ids(first)).containsExactly("test:a", "test:b", "test:c");
        assertThat(first.exhausted()).isFalse();
        var last = (RecipeSearchPlanner.Batch) planner.advance(1);
        assertThat(ids(last)).containsExactly("test:d");
        assertThat(last.exhausted()).isTrue();
    }

    @Test
    void static_failure_requires_no_opaque_probe_before_an_eligible_fallback() {
        var valid = candidate("available", 1, List.of(), List.of(LEGACY));
        var invalid = new Candidate(Identifier.parse("test:invalid"), 0, 2, 1,
                BuiltinFailureReasons.LEVEL_INSUFFICIENT.id(), List.of(), List.of(LEGACY), RecipeSearchProof.Reason.OPAQUE_REQUIREMENT, 0);
        assertThat(ids(new RecipeSearchPlanner(snapshot(List.of(), List.of(invalid, valid))).advance(1)))
                .containsExactly("test:available");
    }

    @Test
    void maximum_long_parallelism_never_requires_per_batch_allocation() {
        assertThat(ids(new RecipeSearchPlanner(singleResourceSnapshot(Long.MAX_VALUE, Long.MAX_VALUE)).advance(1)))
                .containsExactly("test:a");
    }

    @Test
    void opaque_candidate_is_proved_before_sampling_and_worker_then_continues_in_order() {
        Candidate nativeCandidate = singleResourceSnapshot(4L, 4L).candidates().getFirst();
        Candidate opaque = new Candidate(nativeCandidate.id(), 0, 1, 4L, null, nativeCandidate.rules(),
                nativeCandidate.scopes(), RecipeSearchProof.Reason.OPAQUE_REQUIREMENT, 0);
        var planner = new RecipeSearchPlanner(snapshot(List.of(pool(4L)), List.of(opaque,
                candidate("b", 4L, nativeCandidate.rules(), nativeCandidate.scopes()))));
        var request = ((RecipeSearchPlanner.NeedsProof) planner.advance(1)).request();
        planner.acceptProof(new RecipeSearchProof.CandidateResult(request.sequence(), 0, false, 0L, null, List.of(
                new RecipeSearchPlanner.Failure(0, 0, BuiltinFailureReasons.MISSING_INPUT.id(), 0, false, LEGACY.input()))));
        assertThat(planner.advance(1)).isInstanceOfSatisfying(RecipeSearchPlanner.Batch.class,
                batch -> assertThat(ids(batch)).containsExactly("test:b"));
        assertThatThrownBy(() -> planner.acceptProof(new RecipeSearchProof.Failure(request.sequence(), new IllegalStateException())))
                .isInstanceOf(IllegalStateException.class);
    }
}
