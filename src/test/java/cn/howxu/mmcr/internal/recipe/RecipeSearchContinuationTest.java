package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.internal.async.AsyncContinuation;
import cn.howxu.mmcr.internal.async.AsyncExecutionContext;
import cn.howxu.mmcr.internal.async.MachineAsyncCoordinator;
import cn.howxu.mmcr.internal.async.MainThreadStep;
import cn.howxu.mmcr.internal.recipe.RecipeSearchSnapshot.Candidate;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import static cn.howxu.mmcr.internal.recipe.RecipeSearchTestSupport.*;
import static org.assertj.core.api.Assertions.assertThat;

/** @author howxu <dev@howxu.cn> */
class RecipeSearchContinuationTest {
    private static final AsyncExecutionContext CONTEXT = new AsyncExecutionContext(
            new MachineAsyncCoordinator.TaskKey(BlockPos.ZERO, 0L, "search", 1L));

    @Test
    void native_search_publishes_a_result_without_yielding_compatibility_work() {
        var continuation = new RecipeSearchContinuation(new RecipeSearchPlanner(singleResourceSnapshot(2L, 8L)), 1,
                "search", 3L, 7L);
        assertThat(continuation.canAdvanceOnMainThread()).isFalse();
        var yielded = (AsyncContinuation.Yield.MainThread) continuation.advance(CONTEXT);
        assertThat(yielded.step()).isEqualTo(new MainThreadStep.FactorySearch("search", 3L, 7L));
        assertThat(continuation.outcome()).isInstanceOf(RecipeSearchPlanner.Batch.class);
    }

    @Test
    void proof_resume_installs_evidence_without_advancing_the_search_on_the_server_thread() {
        var nativeCandidate = singleResourceSnapshot(4L, 4L).candidates().getFirst();
        var opaque = new Candidate(nativeCandidate.id(), 0, 1, 4L, null, nativeCandidate.rules(),
                nativeCandidate.scopes(), RecipeSearchProof.Reason.OPAQUE_REQUIREMENT, 3);
        var continuation = new RecipeSearchContinuation(new RecipeSearchPlanner(snapshot(List.of(pool(4L)),
                List.of(opaque))), 1, "search", 3L, 7L);
        var yielded = (AsyncContinuation.Yield.MainThread) continuation.advance(CONTEXT);
        var proof = (MainThreadStep.RecipeSearchProofStep) yielded.step();
        assertThat(proof.request().candidateIndex()).isZero();
        assertThat(proof.request().requirementIndex()).isEqualTo(3);
        assertThat(proof.request().scopes()).containsExactly(LEGACY.input());
        assertThat(continuation.outcome()).isNull();
        AsyncContinuation resumed = yielded.resume().apply(MainThreadStep.Result.value(
                new RecipeSearchProof.CandidateResult(proof.request().sequence(), 0, true, 1L, LEGACY.input(), List.of())));
        assertThat(resumed).isSameAs(continuation);
        assertThat(continuation.outcome()).isNull();
        assertThat(resumed.canAdvanceOnMainThread()).isFalse();
        resumed.advance(CONTEXT);
        assertThat(continuation.outcome()).isInstanceOfSatisfying(RecipeSearchPlanner.Batch.class,
                batch -> assertThat(batch.candidates()).singleElement().satisfies(candidate -> assertThat(candidate.recipeId()).isEqualTo(opaque.id())));
    }

    @Test
    void a_search_returned_from_a_main_step_still_prices_only_on_its_worker_and_returns_the_same_request_identity() {
        var workers = new ArrayDeque<Runnable>();
        var coordinator = MachineAsyncCoordinator.forTesting(workers::add);
        var key = new MachineAsyncCoordinator.TaskKey(BlockPos.ZERO, 7, "discovery", 19);
        var search = new RecipeSearchContinuation(new RecipeSearchPlanner(singleResourceSnapshot(4, 1)), 1,
                key.laneId(), 11, 23);
        var results = new ArrayList<MainThreadStep.FactorySearch>();
        assertThat(coordinator.submit(key, ignored -> AsyncContinuation.Yield.mainThread(MainThreadStep.Result::success,
                result -> search), (submitted, step) -> {
            assertThat(submitted).isEqualTo(key);
            if (step instanceof MainThreadStep.FactorySearch batch) results.add(batch);
            return step.execute();
        })).isTrue();
        workers.remove().run();
        coordinator.beginLevelTick(7);
        coordinator.completeTick();
        assertThat(results).isEmpty();
        assertThat(search.outcome()).isNull();
        assertThat(workers).hasSize(1);
        workers.remove().run();
        assertThat(search.outcome()).isInstanceOfSatisfying(RecipeSearchPlanner.Batch.class,
                batch -> assertThat(batch.candidates()).hasSize(1));
        assertThat(results).isEmpty();
        coordinator.completeTick();
        assertThat(results).containsExactly(new MainThreadStep.FactorySearch("discovery", 11, 23));
        while (!workers.isEmpty()) workers.remove().run();
        coordinator.completeTick();
        assertThat(results).hasSize(1);
    }

    @Test
    void proof_failure_is_terminal_instead_of_reentering_synchronous_search() {
        var nativeCandidate = singleResourceSnapshot(4L, 4L).candidates().getFirst();
        var opaque = new Candidate(nativeCandidate.id(), 0, 1, 4L, null, nativeCandidate.rules(),
                nativeCandidate.scopes(), RecipeSearchProof.Reason.LIVE_CAPABILITY, 0);
        var continuation = new RecipeSearchContinuation(new RecipeSearchPlanner(snapshot(List.of(pool(4L)),
                List.of(opaque))), 1, "search", 3L, 7L);
        var yielded = (AsyncContinuation.Yield.MainThread) continuation.advance(CONTEXT);
        IllegalStateException failure = new IllegalStateException("proof failed");
        yielded.resume().apply(MainThreadStep.Result.failure(failure)).advance(CONTEXT);
        assertThat(continuation.outcome()).isInstanceOfSatisfying(RecipeSearchPlanner.Failed.class,
                result -> assertThat(result.cause()).isSameAs(failure));
    }
}
