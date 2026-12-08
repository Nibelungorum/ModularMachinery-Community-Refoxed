package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.api.recipe.InputScope;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * Explicit, candidate-bounded compatibility proofs; never a request to search a pool.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class RecipeSearchProof {
    private RecipeSearchProof() {}

    public enum Reason { OPAQUE_REQUIREMENT, LIVE_CAPABILITY, INCOMPLETE_ROUTING }

    public record Request(long sequence, Reason reason, int candidateIndex, int requirementIndex, List<InputScope> scopes) {
        public Request {
            Objects.requireNonNull(reason);
            scopes = List.copyOf(scopes);
            if (sequence < 1 || candidateIndex < 0 || scopes.isEmpty()) throw new IllegalArgumentException("Invalid material proof");
        }
    }

    public sealed interface Result permits CandidateResult, Failure { long sequence(); }

    public record CandidateResult(long sequence, int candidateIndex, boolean feasible, long parallelism,
                                  @Nullable InputScope scope,
                                  List<RecipeSearchPlanner.Failure> failures) implements Result {
        public CandidateResult {
            failures = List.copyOf(failures);
            if (candidateIndex < 0 || feasible && (parallelism < 1L || scope == null)) {
                throw new IllegalArgumentException("Invalid candidate proof result");
            }
        }
    }

    public record Failure(long sequence, Throwable cause) implements Result {
        public Failure { Objects.requireNonNull(cause, "cause"); }
    }
}
