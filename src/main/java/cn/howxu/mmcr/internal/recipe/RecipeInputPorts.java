package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.MMCR;

import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.facet.InputRoutingFacet;
import cn.howxu.mmcr.api.capability.plan.CapabilityResult;
import cn.howxu.mmcr.api.capability.plan.CraftingPlan;
import cn.howxu.mmcr.api.capability.plan.PlanningContext;
import cn.howxu.mmcr.api.capability.plan.PlanningReservations;
import cn.howxu.mmcr.api.capability.plan.PlanningResult;
import cn.howxu.mmcr.api.capability.plan.RequirementPlan;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.ExecutionStatus;
import cn.howxu.mmcr.api.capability.status.FailureOccurrence;
import cn.howxu.mmcr.api.capability.status.FailurePhase;
import cn.howxu.mmcr.api.recipe.InputScope;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.InputScopeFamilies;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandler;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerRegistry;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerSupport.Sampling;
import cn.howxu.mmcr.internal.multiblock.SharedIoCoordinator;
import cn.howxu.mmcr.internal.multiblock.StructureClaimRegistry;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntPredicate;

/** Formed input occurrences. The index contains no inventory values or recipe decisions.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class RecipeInputPorts {
    private final PlanningTopology topology;
    private final List<BlockPos> positions;

    public RecipeInputPorts(List<MachineCapability> capabilities, List<BlockPos> positions) {
        if (capabilities.size() != positions.size()) throw new IllegalArgumentException("missing port position");
        this.positions = List.copyOf(positions);
        topology = new PlanningTopology(capabilities, true);
    }

    public static boolean accepts(MachineRequirement requirement) {
        return RequirementHandlerRegistry.supportsInputDebit(requirement);
    }

    public Debit bind(MachineControllerBlockEntity controller, MachineRequirement concrete, int index, long batches,
                      InputScope scope) {
        if (!accepts(concrete) || batches < 1) throw new IllegalArgumentException("expected a concrete input debit");
        return new Debit(controller, concrete, index, batches, Objects.requireNonNull(scope));
    }

    /** Settle one whole start against current balances; never pay one ingredient while another waits in the FIFO. */
    public void submitStart(MachineControllerBlockEntity controller, List<MachineRequirement> inputs,
                            List<Integer> indexes, PlanningContext context, PlanningResult quote, BooleanSupplier valid,
                            Consumer<PlanningResult> settle) {
        submitInputs(controller, inputs, indexes, context, quote, valid, settle);
    }

    /** A handler without a fixed-debit fast path still waits for the same physical inputs. */
    public boolean queueSharedTick(MachineControllerBlockEntity controller, MachineRequirement input, int index,
                                   long batches, int duration, @Nullable InputScope scope, Object owner,
                                   BooleanSupplier valid, Consumer<PlanningResult> settle) {
        if (!(controller.getLevel() instanceof ServerLevel level)
                || StructureClaimRegistry.get(level).sharedPortsOf(controller.getBlockPos()).isEmpty()
                || input.batchAmount(duration) == 0) return false; // A read-only condition does not spend stock.
        var context = new PlanningContext(batches, index, false, new PlanningReservations(), Map.of(),
                controller.componentRuntime().inputRouting(), scope, new Sampling(), owner);
        return submitInputs(controller, List.of(input), List.of(index), context, null, valid, settle);
    }

    private boolean submitInputs(MachineControllerBlockEntity controller, List<MachineRequirement> inputs,
                                 List<Integer> indexes, PlanningContext context, @Nullable PlanningResult quote,
                                 BooleanSupplier valid, Consumer<PlanningResult> settle) {
        ServerLevel level = controller.getLevel() instanceof ServerLevel server ? server : null;
        var claims = level == null ? null : StructureClaimRegistry.get(level);
        var shared = claims == null ? Set.<BlockPos>of() : claims.sharedPortsOf(controller.getBlockPos());
        var routing = context.inputRouting();
        var scope = context.inputScope();
        IntPredicate allowed = scope == null || scope.kind() == InputScope.Kind.LEGACY ? ignored -> true
                : topology.routing(routing).allowed(scope);
        BooleanSupplier current = () -> valid.getAsBoolean() && controller.componentRuntime().recipeInputPorts() == this
                && (claims == null || !claims.isDiscarded()) && routing.equals(controller.componentRuntime().inputRouting());
        boolean start = quote != null;
        var phase = start ? FailurePhase.RECIPE_START : FailurePhase.PER_TICK;
        var reason = start ? BuiltinFailureReasons.RECIPE_START : BuiltinFailureReasons.PER_TICK;
        var source = start ? reason.id() : inputs.getFirst().type().id();
        var rejected = new PlanningResult(null, ExecutionStatus.blocked(source, source, FailureOccurrence.at(
                BuiltinFailureReasons.VERSION_INVALIDATED, source, phase, null, start ? null : indexes.getFirst(), Map.of())));
        if (!current.getAsBoolean()) { settle.accept(rejected); return true; }
        boolean[] contested = {false};
        if (!shared.isEmpty()) for (var input : inputs) {
            topology.visitMatching(input, allowed, i -> contested[0] |= shared.contains(positions.get(i)));
            if (contested[0]) break;
        }
        if (!contested[0]) {
            if (!start) return false;
            settle.accept(current.getAsBoolean() ? quote : rejected);
            return true;
        }
        SharedIoCoordinator.get(level).enqueueDebit(() -> {
            if (!current.getAsBoolean()) { settle.accept(rejected); return; }
            PlanningResult result;
            try {
                result = planInputs(inputs, indexes, context, allowed, claims.sharedPortsOf(controller.getBlockPos()));
            } catch (RuntimeException exception) {
                MMCR.LOG.warn("Queued recipe pricing failed at {}", controller.getBlockPos(), exception);
                result = new PlanningResult(null, ExecutionStatus.blocked(source, source, FailureOccurrence.at(
                        reason, source, phase, null, start ? null : indexes.getFirst(), Map.of())));
            }
            settle.accept(current.getAsBoolean() ? result : rejected);
        });
        return true;
    }

    private PlanningResult planInputs(List<MachineRequirement> inputs, List<Integer> indexes, PlanningContext context,
                                     IntPredicate allowed, Set<BlockPos> shared) {
        try (var ignored = PlanningReadScope.open()) {
            return new RequirementPlanner().planBoundInputs(inputs, topology, context, indexes, requirement -> {
                if (shared.isEmpty()) return topology.matching(requirement, allowed);
                var owned = new ArrayList<MachineCapability>();
                var others = new ArrayList<MachineCapability>();
                topology.visitMatching(requirement, allowed, index -> {
                    var port = topology.capabilities.get(index);
                    if (!shared.contains(positions.get(index))) owned.add(port);
                    else others.add(port);
                });
                owned.addAll(others);
                return List.copyOf(owned);
            });
        }
    }

    /** Ordered occurrences only. Aliases keep their original capability and physical handler. */
    private record Group(List<MachineCapability> ports, int ownedCount) {
        boolean shared() { return ownedCount < ports.size(); }
    }

    /** A priced request; submitter supplies its own completion handler, never a slot for IO to manage.
     * @author HowXu {@literal <dev@howxu.cn>}
     */
    public final class Debit {
        private final MachineControllerBlockEntity controller;
        private final long lifecycle;
        private final MachineRequirement requirement;
        private final int index;
        private final long batches;
        private final InputScope scope;
        private final InputRoutingFacet routing;
        private final IntPredicate allowed;
        private final boolean scoped;
        private final @Nullable StructureClaimRegistry claims;
        private @Nullable Set<BlockPos> cachedSharedPositions;
        private @Nullable Group fixedGroup;

        private Debit(MachineControllerBlockEntity controller, MachineRequirement requirement, int index,
                      long batches, InputScope scope) {
            this.controller = controller;
            this.lifecycle = controller.lifecycleEpoch();
            this.requirement = requirement;
            this.index = index;
            this.batches = batches;
            this.scope = scope;
            scoped = scope.kind() != InputScope.Kind.LEGACY && requirement.type().capabilityIds().stream().anyMatch(InputScopeFamilies::isIsolated);
            routing = controller.componentRuntime().inputRouting();
            allowed = scope.kind() == InputScope.Kind.LEGACY ? ignored -> true : topology.routing(routing).allowed(scope);
            claims = controller.getLevel() instanceof ServerLevel level ? StructureClaimRegistry.get(level) : null;
        }

        private boolean current() {
            return !controller.isRemoved() && controller.lifecycleEpoch() == lifecycle
                    && controller.componentRuntime().recipeInputPorts() == RecipeInputPorts.this
                    && (!scoped || routing.equals(controller.componentRuntime().inputRouting())) && (claims == null || !claims.isDiscarded());
        }

        private Group group() {
            Set<BlockPos> contested = claims == null ? Set.of() : claims.sharedPortsOf(controller.getBlockPos());
            if (cachedSharedPositions == contested && fixedGroup != null) return fixedGroup;
            var owned = new ArrayList<MachineCapability>();
            var shared = new ArrayList<MachineCapability>();
            topology.visitMatching(requirement, allowed, i ->
                    (contested.contains(positions.get(i)) ? shared : owned).add(topology.capabilities.get(i)));
            int ownedCount = owned.size();
            owned.addAll(shared);
            var group = new Group(List.copyOf(owned), ownedCount);
            // FixedPlanningRoute promises stable type and direction, not stable tags or balances.
            if (requirement.tags().isEmpty() && topology.fixedRoutes()) {
                cachedSharedPositions = contested;
                fixedGroup = group;
            }
            return group;
        }

        public boolean shared() { return claims != null && !claims.sharedPortsOf(controller.getBlockPos()).isEmpty() && group().shared(); }

        public boolean canPay() { return current() && plan().successful(); }

        private PlanningResult plan() { return plan(group().ports()); }

        @SuppressWarnings("unchecked")
        private PlanningResult plan(List<MachineCapability> ports) {
            try (var ignored = PlanningReadScope.open()) {
                var handler = (RequirementHandler<MachineRequirement>) RequirementHandlerRegistry.handlerFor(requirement.type());
                var reservations = new PlanningReservations();
                var context = new PlanningContext(batches, index, false, reservations, Map.of(), routing, scope, null);
                var operations = handler.planFixed(requirement, ports, context);
                if (operations == null) throw new IllegalStateException("No exact debit for " + requirement.type().id());
                if (operations.failure() != null) return new PlanningResult(null, operations.failure(), List.of(), index);
                var line = new RequirementPlan(index, batches, operations.operations(), null);
                return new PlanningResult(new CraftingPlan(List.of(line), batches, Map.of(index, RecipeModifier.IOType.INPUT),
                        scope, routing.revision(), reservations.debitsEntrustedInput()), null);
            }
        }

        public void submit(BooleanSupplier valid, Runnable beforeWrite, Consumer<CapabilityResult> receipt) {
            if (shared() && controller.getLevel() instanceof ServerLevel level) {
                if (!current() || !valid.getAsBoolean()) { receipt.accept(CapabilityResult.failure(invalid())); return; }
                SharedIoCoordinator.get(level).enqueueDebit(this, valid, beforeWrite, receipt);
            } else receipt.accept(settle(valid, beforeWrite));
        }

        /** Server-thread native settlement; a failure from planning never enters a native operation. */
        public CapabilityResult settle(BooleanSupplier valid, Runnable beforeWrite) {
            if (!current() || !valid.getAsBoolean()) return CapabilityResult.failure(invalid());
            try {
                return commit(plan(), valid, beforeWrite);
            } catch (RuntimeException exception) {
                MMCR.LOG.warn("Native recipe debit failed at {}", controller.getBlockPos(), exception);
                var id = requirement.type().id();
                return CapabilityResult.failure(ExecutionStatus.blocked(id, id, FailureOccurrence.at(
                        BuiltinFailureReasons.PER_TICK, id, FailurePhase.CAPABILITY_COMMIT, null, index, Map.of())));
            }
        }

        private CapabilityResult commit(PlanningResult result, BooleanSupplier valid, Runnable beforeWrite) {
            if (!result.successful()) return CapabilityResult.failure(result.failure());
            var plan = result.plan();
            if (plan.commitRuntime(beforeWrite, () -> current() && valid.getAsBoolean())) return CapabilityResult.successful();
            return CapabilityResult.failure(plan.failure() == null ? invalid() : plan.failure());
        }

        private ExecutionStatus invalid() {
            var id = requirement.type().id();
            return ExecutionStatus.blocked(id, id, FailureOccurrence.at(BuiltinFailureReasons.VERSION_INVALIDATED,
                    id, FailurePhase.RUNTIME, null, index, Map.of()));
        }
    }
}
