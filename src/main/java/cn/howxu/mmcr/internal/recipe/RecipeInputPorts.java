package cn.howxu.mmcr.internal.recipe;

import net.neoforged.neoforge.transfer.transaction.Transaction;
import cn.howxu.mmcr.MMCR;

import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.facet.InputRoutingFacet;
import cn.howxu.mmcr.api.capability.plan.CapabilityResult;
import cn.howxu.mmcr.api.capability.plan.PlanningContext;
import cn.howxu.mmcr.api.capability.plan.PlanningReservations;
import cn.howxu.mmcr.api.capability.plan.PlanningResult;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.ExecutionStatus;
import cn.howxu.mmcr.api.capability.status.FailureOccurrence;
import cn.howxu.mmcr.api.capability.status.FailurePhase;
import cn.howxu.mmcr.api.recipe.InputScope;
import cn.howxu.mmcr.api.port.PortFamily;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerRegistry;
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
        submitInputs(controller, inputs, indexes, context, quote, valid, settle, 0);
    }

    /** Queue the transactional tick as one unit if any of its debits can touch a shared store. */
    public boolean queueSharedTick(MachineControllerBlockEntity controller, List<MachineRequirement> rules,
                                   List<Integer> indexes, int duration, PlanningContext context,
                                   BooleanSupplier valid, Consumer<PlanningResult> settle) {
        if (!(controller.getLevel() instanceof ServerLevel level) || rules.isEmpty()
                || StructureClaimRegistry.get(level).sharedPortsOf(controller.getBlockPos()).isEmpty()) return false;
        return submitInputs(controller, rules, indexes, context, null, valid, settle, duration);
    }

    private boolean submitInputs(MachineControllerBlockEntity controller, List<MachineRequirement> inputs,
                                 List<Integer> indexes, PlanningContext context, @Nullable PlanningResult quote,
                                 BooleanSupplier valid, Consumer<PlanningResult> settle, int duration) {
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
            if (!input.io().isInput() || !start && input.batchAmount(duration).orElse(-1) == 0) continue;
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
                if (shared.isEmpty() || !requirement.io().isInput()) return topology.matching(requirement, allowed);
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
            scoped = scope.kind() != InputScope.Kind.LEGACY && requirement.type().capabilityIds().stream().anyMatch(PortFamily::scopesInputs);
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

        private PlanningResult plan(List<MachineCapability> ports) {
            try (var ignored = PlanningReadScope.open()) {
                var context = new PlanningContext(batches, index, false, new PlanningReservations(), Map.of(), routing, scope, null);
                return new RequirementPlanner().planBoundInputs(List.of(requirement), topology, context, List.of(index), ignoredRule -> ports);
            }
        }

        public void submit(BooleanSupplier valid, Consumer<CapabilityResult> receipt) {
            if (shared() && controller.getLevel() instanceof ServerLevel level) {
                if (!current() || !valid.getAsBoolean()) { receipt.accept(CapabilityResult.failure(invalid())); return; }
                SharedIoCoordinator.get(level).enqueueDebit(this, valid, receipt);
            } else receipt.accept(settle(valid));
        }

        /** Server-thread native settlement; a failure from planning never enters a native operation. */
        public CapabilityResult settle(BooleanSupplier valid) {
            if (!current() || !valid.getAsBoolean()) return CapabilityResult.failure(invalid());
            try {
                return commit(plan(), valid);
            } catch (RuntimeException exception) {
                MMCR.LOG.warn("Native recipe debit failed at {}", controller.getBlockPos(), exception);
                var id = requirement.type().id();
                return CapabilityResult.failure(ExecutionStatus.blocked(id, id, FailureOccurrence.at(
                        BuiltinFailureReasons.PER_TICK, id, FailurePhase.CAPABILITY_COMMIT, null, index, Map.of())));
            }
        }

        private CapabilityResult commit(PlanningResult result, BooleanSupplier valid) {
            if (!result.successful()) return CapabilityResult.failure(result.failure());
            var plan = result.plan();
            try (var transaction = Transaction.openRoot()) {
                if (plan.commit(transaction) && current() && valid.getAsBoolean()) {
                    transaction.commit();
                    return CapabilityResult.successful();
                }
            }
            return CapabilityResult.failure(plan.failure() == null ? invalid() : plan.failure());
        }

        private ExecutionStatus invalid() {
            var id = requirement.type().id();
            return ExecutionStatus.blocked(id, id, FailureOccurrence.at(BuiltinFailureReasons.VERSION_INVALIDATED,
                    id, FailurePhase.RUNTIME, null, index, Map.of()));
        }
    }
}
