package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.api.capability.async.AsyncCapabilitySnapshot;
import cn.howxu.mmcr.api.capability.async.AsyncResourceValue;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.recipe.InputScope;

import cn.howxu.mmcr.internal.recipe.RecipeSearchSnapshot.Candidate;
import cn.howxu.mmcr.api.recipe.requirement.SearchDemand.Kind;
import cn.howxu.mmcr.internal.recipe.RecipeSearchSnapshot.Port;
import cn.howxu.mmcr.internal.recipe.RecipeSearchSnapshot.Rule;
import cn.howxu.mmcr.internal.recipe.RecipeSearchSnapshot.Scope;
import cn.howxu.mmcr.util.IOType;

import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.List;


/**
 * Resumable search over captured values. Advancing is worker-only in the production continuation.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class RecipeSearchPlanner {
    private final RecipeSearchSnapshot snapshot;
    private final Set<Identifier> issued = new HashSet<>();
    private final List<BaseCandidate> batch = new ArrayList<>();
    private final State initial;
    private final State working;
    private final List<Failure> failures = new ArrayList<>();
    private int cursor;
    private long sequence;
    private @Nullable RecipeSearchProof.Request waiting;
    private @Nullable BaseCandidate selected;
    private @Nullable Outcome complete;

    public RecipeSearchPlanner(RecipeSearchSnapshot snapshot) {
        this.snapshot = snapshot;
        initial = new State(snapshot.pools());
        working = new State(snapshot.pools());
    }

    public sealed interface Outcome permits Batch, NoMatch, NeedsProof, Failed {}
    public record BaseCandidate(Identifier recipeId, InputScope scope) {}
    public record Batch(List<BaseCandidate> candidates, boolean exhausted) implements Outcome {
        public Batch { candidates = List.copyOf(candidates); }
    }
    public record NoMatch(List<Failure> failures) implements Outcome {
        public NoMatch { failures = List.copyOf(failures); }
    }
    public record NeedsProof(RecipeSearchProof.Request request) implements Outcome {}
    public record Failed(Throwable cause) implements Outcome {}
    public record Failure(int candidateIndex, int requirementIndex, Identifier reasonId, int completedRequirements,
                          boolean inputInsufficientWithFeasibleOutputs, InputScope scope) {}

    public Outcome advance(int freeSlots) {
        if (freeSlots < 1) throw new IllegalArgumentException("search needs an empty slot");
        if (complete != null) return complete;
        if (waiting != null) return new NeedsProof(waiting);
        try {
            while (batch.size() < freeSlots) {
                while (selected == null && cursor < snapshot.candidates().size()) {
                    Candidate candidate = snapshot.candidates().get(cursor);
                    if (issued.contains(candidate.id())) { cursor++; continue; }
                    if (candidate.staticFailure() != null) {
                        failures.add(new Failure(cursor, -1, candidate.staticFailure(), 0, false,
                                candidate.scopes().getFirst().input()));
                        cursor++;
                        continue;
                    }
                    // An opaque rule owns the entire attempt, including its ordered input scopes.
                    if (candidate.proofReason() != null) {
                        waiting = new RecipeSearchProof.Request(++sequence, candidate.proofReason(), cursor,
                                candidate.proofRequirementIndex(), candidate.scopes().stream().map(Scope::input).toList());
                        return new NeedsProof(waiting);
                    }
                    Failure best = null;
                    for (Scope scope : candidate.scopes()) {
                        Attempt result = solve(cursor, scope);
                        if (result.parallelism() > 0L) {
                            if (candidate.staticFailure() == null) selected = new BaseCandidate(candidate.id(), scope.input());
                            else best = new Failure(cursor, -1, candidate.staticFailure(), 0, false, scope.input());
                            break;
                        }
                        Failure failure = failure(cursor, scope, result, false);
                        if (best == null || failure.completedRequirements() > best.completedRequirements()) best = failure;
                    }
                    if (selected == null) {
                        if (best != null) failures.add(candidate.staticFailure() == null ? best
                                : new Failure(cursor, -1, candidate.staticFailure(), 0, false, best.scope()));
                        cursor++;
                    }
                }
                if (selected == null) break;
                issued.add(selected.recipeId());
                batch.add(selected);
                selected = null;
                cursor++;
            }
            if (batch.isEmpty()) return complete = new NoMatch(failures);
            Batch result = new Batch(batch, cursor == snapshot.candidates().size());
            batch.clear();
            return result;
        } catch (RuntimeException exception) {
            return complete = new Failed(exception);
        }
    }

    public void acceptProof(RecipeSearchProof.Result result) {
        RecipeSearchProof.Request request = waiting;
        if (request == null || request.sequence() != result.sequence()) {
            throw new IllegalStateException("Unexpected search proof sequence");
        }
        if (result instanceof RecipeSearchProof.Failure failed) {
            waiting = null;
            complete = new Failed(failed.cause());
            return;
        }
        if (result instanceof RecipeSearchProof.CandidateResult candidate
                && candidate.candidateIndex() == request.candidateIndex()) {
            if (candidate.feasible()) {
                if (!request.scopes().contains(candidate.scope()) || candidate.parallelism() <= 0L
                        || candidate.parallelism() != 1L) {
                    throw new IllegalStateException("Candidate proof exceeded its scope");
                }
                selected = new BaseCandidate(snapshot.candidates().get(cursor).id(), candidate.scope());
            } else {
                if (candidate.failures().isEmpty() || candidate.failures().stream().anyMatch(failure ->
                        failure.candidateIndex() != request.candidateIndex() || !request.scopes().contains(failure.scope()))) {
                    throw new IllegalStateException("Candidate proof omitted its failure evidence");
                }
                Failure best = candidate.failures().getFirst();
                for (Failure failure : candidate.failures()) {
                    if (failure.completedRequirements() > best.completedRequirements()) best = failure;
                }
                Candidate source = snapshot.candidates().get(cursor);
                failures.add(source.staticFailure() == null ? best
                        : new Failure(cursor, -1, source.staticFailure(), 0, false, best.scope()));
                cursor++;
            }
        } else throw new IllegalStateException("Search proof does not match the suspended operation");
        waiting = null;
    }

    private Failure failure(int index, Scope scope, Attempt attempt, boolean inputWaiting) {
        Candidate candidate = snapshot.candidates().get(index);
        Rule rule = attempt.failedRule() < 0 ? null : candidate.rules().get(attempt.failedRule());
        Identifier reason = attempt.reason() != null ? attempt.reason()
                : rule == null ? BuiltinFailureReasons.RECIPE_SEARCH.id() : rule.failureReason().id();
        if (rule != null && rule.scopedInput() && rule.ports().stream().noneMatch(port -> scope.allows(port.sourceIndex()))) {
            reason = rule.missingScopeReason().id();
        }
        return new Failure(index, rule == null ? -1 : rule.index(), reason,
                Math.max(0, attempt.failedRule()), inputWaiting, scope.input());
    }

    private Attempt solve(int index, Scope scope) {
        working.reset(initial);
        List<Rule> rules = snapshot.candidates().get(index).rules();
        for (int i = 0; i < rules.size(); i++) {
            Rule rule = rules.get(i);
            if (rule.direction() != IOType.INPUT) continue;
            if (!rule.valid()) return new Attempt(0, i);
            if (rule.kind() == Kind.NOOP) continue;
            if (rule.kind() == Kind.TEMPERATURE) {
                if (rule.ports().stream().noneMatch(port ->
                        ((AsyncCapabilitySnapshot.Heat) snapshot.pools().get(port.pool())).temperature() >= rule.heat())) return new Attempt(0, i);
                continue;
            }
            if (rule.kind() == Kind.HEAT) {
                if (rule.ports().isEmpty()) return new Attempt(0, i);
                continue;
            }
            long remaining = rule.amount();
            boolean retained = rule.consumeChance() == 0F;
            // Aliases use the same physical pool. A retained input must be present, but
            // must not advance the trial budget used by a subsequent material.
            Set<Integer> checked = retained ? new HashSet<>() : null;
            for (Port port : rule.ports()) {
                if (rule.scopedInput() && !scope.allows(port.sourceIndex())) continue;
                int pool = port.pool();
                if (rule.kind() == Kind.RESOURCE && (initial.resources[pool] == null || !rule.resources().contains(initial.resources[pool]))) continue;
                if (retained && !checked.add(pool)) continue;
                long available = retained ? initial.amounts[pool] : working.amounts[pool];
                long used = Math.min(remaining, Math.min(available, port.transferLimit()));
                if (!retained) working.amounts[pool] -= used;
                remaining -= used;
                if (remaining == 0) break;
            }
            if (remaining > 0) return new Attempt(0, i);
        }
        return new Attempt(1, -1);
    }


    private record Attempt(long parallelism, int failedRule, @Nullable Identifier reason) {
        Attempt(long parallelism, int failedRule) { this(parallelism, failedRule, null); }
    }

    private static final class State {
        private final long[] amounts;
        private final AsyncResourceValue[] resources;

        void reset(State initial) {
            System.arraycopy(initial.amounts, 0, amounts, 0, amounts.length);
            System.arraycopy(initial.resources, 0, resources, 0, resources.length);
        }

        State(List<AsyncCapabilitySnapshot> pools) {
            amounts = new long[pools.size()];
            resources = new AsyncResourceValue[pools.size()];
            for (int index = 0; index < pools.size(); index++) {
                switch (pools.get(index)) {
                    case AsyncCapabilitySnapshot.Resource resource -> {
                        var slot = resource.slots().getFirst();
                        amounts[index] = slot.amount();
                        resources[index] = slot.resource().orElse(null);
                    }
                    case AsyncCapabilitySnapshot.Scalar scalar -> amounts[index] = scalar.amount();
                    case AsyncCapabilitySnapshot.Heat ignored -> { }
                }
            }
        }
    }
}
