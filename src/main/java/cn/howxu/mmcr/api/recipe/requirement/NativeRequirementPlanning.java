package cn.howxu.mmcr.api.recipe.requirement;

import cn.howxu.mmcr.internal.recipe.FinishOutputAmount;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.facet.EnergyOutputAdmissionFacet;
import cn.howxu.mmcr.api.capability.facet.EnergyStorageFacet;
import cn.howxu.mmcr.api.capability.facet.FluidHandlerFacet;
import cn.howxu.mmcr.api.capability.facet.ItemHandlerFacet;
import cn.howxu.mmcr.api.capability.facet.ValueFacet;
import cn.howxu.mmcr.api.capability.facet.RecipeEnergyPrefetchFacet;
import cn.howxu.mmcr.api.capability.plan.CapabilityRequests;
import cn.howxu.mmcr.api.capability.plan.OutputPolicy;
import cn.howxu.mmcr.api.capability.plan.PlanningContext;
import cn.howxu.mmcr.api.capability.plan.PlanningReservations;
import cn.howxu.mmcr.api.capability.plan.RequirementPlan;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.storage.LongValueStorage;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.internal.storage.LongEnergyHandler;
import cn.howxu.mmcr.internal.storage.LongFluidStorage;
import cn.howxu.mmcr.internal.storage.LongItemStorage;
import cn.howxu.mmcr.internal.capability.NativeStackSync;
import cn.howxu.mmcr.internal.capability.NativeReservationAccess;
import cn.howxu.mmcr.util.IOType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;

/** Native handler planning used by the built-in item, fluid, and energy requirements. */
final class NativeRequirementPlanning {
    private NativeRequirementPlanning() {
    }

    static RequirementPlan item(ItemRequirement requirement, List<MachineCapability> capabilities,
                                PlanningContext context) {
        boolean insert = requirement.io() == RecipeModifier.IOType.OUTPUT;
        ItemStack requested = insert ? requirement.stack(null) : ItemStack.EMPTY;
        long perBatch = insert ? requested.getCount() : requirement.count();
        FinishOutputAmount expectation = insert
                ? FinishOutputAmount.forRequirement(requirement.chance(), context) : null;
        if (perBatch <= 0L || insert && (requested.isEmpty()
                || expectation.amount(perBatch, context.requestedParallelism()) == 0L)) {
            return new RequirementPlan(context.requirementIndex(), context.requestedParallelism(), List.of(), null);
        }
        boolean retained = !insert && requirement.consumeChance() <= 0F;
        long requestedAmount = insert ? expectation.amount(perBatch, context.requestedParallelism())
                : RequirementHandlerSupport.scaled(perBatch, retained ? 1L : context.requestedParallelism());
        List<MachineCapability> ordered = insert
                ? RequirementHandlerSupport.prioritizedOutputCapabilities(capabilities) : capabilities;
        long available = 0L;
        for (MachineCapability capability : ordered) {
            ItemHandlerFacet facet = capability.facet(ItemHandlerFacet.class).orElse(null);
            if (facet == null || facet.itemHandler() == null) continue;
            available = RequirementHandlerSupport.saturatingAdd(available,
                    itemAvailable(facet.itemHandler(), requirement, requested, insert, facet.supportsLargeStacks(),
                            context.reservations(), requestedAmount - available));
            if (available >= requestedAmount) break;
        }
        boolean partial = insert && context.outputPolicy() == OutputPolicy.ALLOW_PARTIAL;
        long maximum = insert ? expectation.maximum(perBatch, context.requestedParallelism(), available, partial)
                : retained ? available >= perBatch ? context.requestedParallelism() : 0L
                : maximum(context.requestedParallelism(), perBatch, available, false, partial);
        if (maximum <= 0L) return blocked(requirement, context, insert, requestedAmount, available);
        RequirementHandlerSupport.ConsumeProfile consumed = insert ? null
                : RequirementHandlerSupport.consumeProfile(requirement.consumeChance(), context.requestedParallelism(), context);
        return RequirementHandlerSupport.deferredPlan(context, maximum <= 0L ? context.requestedParallelism() : maximum,
                (parallelism, reservations) -> itemOperations(requirement, ordered, context, parallelism, requested,
                        insert, partial, consumed, expectation, reservations, true),
                RequirementHandlerSupport.reservationFactory((parallelism, reservations) -> itemOperations(
                        requirement, ordered, context, parallelism, requested, insert, partial, consumed, expectation,
                        reservations, false)));
    }

    static RequirementPlan.OperationPlan fixedItemDebit(ItemRequirement requirement, List<MachineCapability> ports,
                                                         PlanningContext context) {
        return itemOperations(requirement, ports, context, context.requestedParallelism(), ItemStack.EMPTY,
                false, false, new RequirementHandlerSupport.ConsumeProfile(null, 1F), null,
                context.reservations(), true);
    }

    static RequirementPlan fluid(FluidRequirement requirement, List<MachineCapability> capabilities,
                                 PlanningContext context) {
        boolean insert = requirement.io() == RecipeModifier.IOType.OUTPUT;
        FluidStack requested = insert ? requirement.stack() : FluidStack.EMPTY;
        long perBatch = insert ? requested.getAmount() : requirement.amount();
        FinishOutputAmount expectation = insert
                ? FinishOutputAmount.forRequirement(requirement.chance(), context) : null;
        if (perBatch <= 0L || insert && (requested.isEmpty()
                || expectation.amount(perBatch, context.requestedParallelism()) == 0L)) {
            return new RequirementPlan(context.requirementIndex(), context.requestedParallelism(), List.of(), null);
        }
        boolean retained = !insert && requirement.consumeChance() <= 0F;
        long requestedAmount = insert ? expectation.amount(perBatch, context.requestedParallelism())
                : RequirementHandlerSupport.scaled(perBatch, retained ? 1L : context.requestedParallelism());
        List<MachineCapability> ordered = insert
                ? RequirementHandlerSupport.prioritizedOutputCapabilities(capabilities) : capabilities;
        long available = 0L;
        for (MachineCapability capability : ordered) {
            FluidHandlerFacet facet = capability.facet(FluidHandlerFacet.class).orElse(null);
            if (facet == null || facet.fluidHandler() == null) continue;
            available = RequirementHandlerSupport.saturatingAdd(available,
                    fluidAvailable(facet.fluidHandler(), requirement, requested, insert, context.reservations(),
                            requestedAmount - available));
            if (available >= requestedAmount) break;
        }
        boolean partial = insert && context.outputPolicy() == OutputPolicy.ALLOW_PARTIAL;
        long maximum = insert ? expectation.maximum(perBatch, context.requestedParallelism(), available, partial)
                : retained ? available >= perBatch ? context.requestedParallelism() : 0L
                : maximum(context.requestedParallelism(), perBatch, available, false, partial);
        if (maximum <= 0L) return blocked(requirement, context, insert, requestedAmount, available);
        RequirementHandlerSupport.ConsumeProfile consumed = insert ? null
                : RequirementHandlerSupport.consumeProfile(requirement.consumeChance(), context.requestedParallelism(), context);
        return RequirementHandlerSupport.deferredPlan(context, maximum <= 0L ? context.requestedParallelism() : maximum,
                (parallelism, reservations) -> fluidOperations(requirement, ordered, context, parallelism, requested,
                        insert, partial, consumed, expectation, reservations, true),
                RequirementHandlerSupport.reservationFactory((parallelism, reservations) -> fluidOperations(
                        requirement, ordered, context, parallelism, requested, insert, partial, consumed, expectation,
                        reservations, false)));
    }

    static RequirementPlan energy(EnergyRequirement requirement, List<MachineCapability> capabilities,
                                  PlanningContext context) {
        boolean insert = requirement.io() == RecipeModifier.IOType.OUTPUT;
        long perBatch = requirement.fePerTick();
        if (perBatch <= 0L) return new RequirementPlan(context.requirementIndex(), context.requestedParallelism(), List.of(), null);
        List<MachineCapability> ordered = insert
                ? RequirementHandlerSupport.prioritizedOutputCapabilities(capabilities) : capabilities;
        long needed = RequirementHandlerSupport.scaled(perBatch, context.requestedParallelism());
        long available = 0L;
        for (MachineCapability capability : ordered) {
            available = RequirementHandlerSupport.saturatingAdd(available,
                    energyAvailable(capability, context.reservations(), insert));
            if (available >= needed) break;
        }
        boolean partial = insert && context.outputPolicy() == OutputPolicy.ALLOW_PARTIAL;
        long maximum = maximum(context.requestedParallelism(), perBatch, available, insert, partial);
        if (maximum <= 0L) return blocked(requirement, context, insert,
                RequirementHandlerSupport.scaled(perBatch, context.requestedParallelism()), available);
        return RequirementHandlerSupport.deferredPlan(context, maximum <= 0L ? context.requestedParallelism() : maximum,
                (parallelism, reservations) -> energyOperations(requirement, ordered, context, parallelism, insert,
                        partial, reservations, true),
                RequirementHandlerSupport.reservationFactory((parallelism, reservations) -> energyOperations(
                        requirement, ordered, context, parallelism, insert, partial, reservations, false)));
    }

    private static RequirementPlan.OperationPlan itemOperations(ItemRequirement requirement, List<MachineCapability> capabilities,
                                                                   PlanningContext context, long parallelism, ItemStack output,
                                                                    boolean insert, boolean partial,
                                                                    RequirementHandlerSupport.ConsumeProfile consumed,
                                                                    FinishOutputAmount expectation,
                                                                    PlanningReservations reservations,
                                                                    boolean materialize) {
        long batches = insert ? parallelism : consumed.consumedBatches(parallelism);
        long requestedAmount = insert ? expectation.amount(output.getCount(), parallelism) : 0L;
        long remaining = insert ? requestedAmount : RequirementHandlerSupport.scaled(requirement.count(), batches);
        List<cn.howxu.mmcr.api.capability.plan.CapabilityOperation> operations = new ArrayList<>();
        for (MachineCapability capability : capabilities) {
            ItemHandlerFacet facet = capability.facet(ItemHandlerFacet.class).orElse(null);
            if (facet == null || facet.itemHandler() == null || remaining <= 0L) continue;
            List<CapabilityRequests.ItemAction> actions = new ArrayList<>();
            IItemHandler handler = facet.itemHandler();
            if (insert && handler instanceof NativeReservationAccess access) {
                long moved = access.reserveOutput(output, remaining, reservations);
                if (moved >= 0L) {
                    if (materialize && moved > 0L) operations.add(capability.prepare(new CapabilityRequests.ItemRequest(
                            capability.type(), IOType.OUTPUT, parallelism,
                            List.of(new CapabilityRequests.ItemAction(-1, output, moved, true)))));
                    remaining -= moved;
                    continue;
                }
            }
            for (int slot = 0; slot < handler.getSlots() && remaining > 0L; slot++) {
                ItemStack current = reservations.item(handler, slot);
                if (!insert && (current.isEmpty() || requirement.item() == null || !requirement.item().test(current)
                        || !requirement.components().matches(current))) continue;
                if (insert && !handler.isItemValid(slot, output)
                        || insert && !current.isEmpty() && !ItemStack.isSameItemSameComponents(current, output)) continue;
                long capacity = insert ? itemCapacity(handler, slot, output) : itemCapacity(handler, slot);
                if (insert && !facet.supportsLargeStacks()) capacity = Math.min(capacity, output.getMaxStackSize());
                long moved = Math.min(remaining, insert ? capacity - reservations.itemAmount(handler, slot)
                         : reservations.itemAmount(handler, slot));
                if (insert) moved = Math.min(moved, reservations.nativeOutputAvailable(handler, output));
                if (moved <= 0L) continue;
                if (insert ? !reservations.reserveItemInsert(handler, slot, output, moved, capacity)
                        : !reservations.reserveItemExtract(handler, slot, current, moved)) continue;
                actions.add(new CapabilityRequests.ItemAction(slot, insert ? output : current, moved, insert));
                remaining -= moved;
            }
            if (materialize && !actions.isEmpty()) operations.add(capability.prepare(new CapabilityRequests.ItemRequest(
                    capability.type(), IOType.valueOf(requirement.io().name()), parallelism, actions)));
        }
        return operationResult(requirement, context, operations, remaining, insert, partial,
                requestedAmount);
    }

    private static RequirementPlan.OperationPlan fluidOperations(FluidRequirement requirement, List<MachineCapability> capabilities,
                                                                   PlanningContext context, long parallelism, FluidStack output,
                                                                    boolean insert, boolean partial,
                                                                    RequirementHandlerSupport.ConsumeProfile consumed,
                                                                    FinishOutputAmount expectation,
                                                                    PlanningReservations reservations,
                                                                    boolean materialize) {
        long batches = insert ? parallelism : consumed.consumedBatches(parallelism);
        long requestedAmount = insert ? expectation.amount(output.getAmount(), parallelism) : 0L;
        long remaining = insert ? requestedAmount : RequirementHandlerSupport.scaled(requirement.amount(), batches);
        List<cn.howxu.mmcr.api.capability.plan.CapabilityOperation> operations = new ArrayList<>();
        for (MachineCapability capability : capabilities) {
            FluidHandlerFacet facet = capability.facet(FluidHandlerFacet.class).orElse(null);
            if (facet == null || facet.fluidHandler() == null || remaining <= 0L) continue;
            IFluidHandler handler = facet.fluidHandler();
            if (insert && handler instanceof NativeReservationAccess access) {
                long moved = access.reserveOutput(output, remaining, reservations);
                if (moved >= 0L) {
                    if (materialize && moved > 0L) operations.add(capability.prepare(new CapabilityRequests.FluidRequest(
                            capability.type(), IOType.OUTPUT, parallelism,
                            List.of(new CapabilityRequests.FluidAction(-1, output, moved, true)))));
                    remaining -= moved;
                    continue;
                }
            }
            List<CapabilityRequests.FluidAction> actions = new ArrayList<>();
            for (int tank = 0; tank < handler.getTanks() && remaining > 0L; tank++) {
                FluidStack current = reservations.fluid(handler, tank);
                if (!insert && (current.isEmpty() || requirement.fluid() == null || !requirement.fluid().test(current))) continue;
                if (insert && !handler.isFluidValid(tank, output)
                        || insert && !current.isEmpty() && !FluidStack.isSameFluidSameComponents(current, output)) continue;
                long moved = Math.min(remaining, insert ? fluidCapacity(handler, tank) - reservations.fluidAmount(handler, tank)
                         : reservations.fluidAmount(handler, tank));
                if (insert) moved = Math.min(moved, reservations.nativeOutputAvailable(handler, output));
                if (moved <= 0L) continue;
                if (insert ? !reservations.reserveFluidInsert(handler, tank, output, moved, fluidCapacity(handler, tank))
                        : !reservations.reserveFluidExtract(handler, tank, current, moved)) continue;
                actions.add(new CapabilityRequests.FluidAction(tank, insert ? output : current, moved, insert));
                remaining -= moved;
            }
            if (materialize && !actions.isEmpty()) operations.add(capability.prepare(new CapabilityRequests.FluidRequest(
                    capability.type(), IOType.valueOf(requirement.io().name()), parallelism, actions)));
        }
        return operationResult(requirement, context, operations, remaining, insert, partial,
                requestedAmount);
    }

    static RequirementPlan.OperationPlan energyFixed(EnergyRequirement requirement, List<MachineCapability> capabilities,
                                                     PlanningContext context) {
        boolean insert = requirement.io() == RecipeModifier.IOType.OUTPUT;
        List<MachineCapability> ordered = insert
                ? RequirementHandlerSupport.prioritizedOutputCapabilities(capabilities) : capabilities;
        return energyOperations(requirement, ordered, context, context.requestedParallelism(), insert,
                insert && context.outputPolicy() == OutputPolicy.ALLOW_PARTIAL, context.reservations(), true);
    }

    private static RequirementPlan.OperationPlan energyOperations(EnergyRequirement requirement, List<MachineCapability> capabilities,
                                                                     PlanningContext context, long parallelism,
                                                                      boolean insert, boolean partial,
                                                                      PlanningReservations reservations,
                                                                      boolean materialize) {
        long remaining = RequirementHandlerSupport.scaled(requirement.fePerTick(), parallelism);
        List<cn.howxu.mmcr.api.capability.plan.CapabilityOperation> operations = new ArrayList<>();
        for (MachineCapability capability : capabilities) {
            if (remaining <= 0L) break;
            EnergyOutputAdmissionFacet admission = insert
                    ? capability.facet(EnergyOutputAdmissionFacet.class).orElse(null) : null;
            if (admission != null) {
                long available = Math.max(0L, admission.outputCapacity(reservations));
                if (available < remaining && !admission.supportsSplitOutput()) continue;
                long moved = Math.min(remaining, available);
                if (moved <= 0L) continue;
                EnergyOutputAdmissionFacet.OutputPlan planned = admission.planOutput(moved, reservations, materialize);
                if (planned.accepted() != moved) continue;
                if (materialize && planned.operation() != null) operations.add(planned.operation());
                remaining -= moved;
                continue;
            }
            EnergyStorageFacet facet = capability.facet(EnergyStorageFacet.class).orElse(null);
            ValueFacet<?> value = capability.facet(ValueFacet.class).orElse(null);
            IEnergyStorage nativeStorage = facet == null ? null : facet.energyStorage();
            LongValueStorage local = value != null && value.storage() instanceof LongValueStorage storage ? storage : null;
            long transfer = nativeStorage != null ? energyTransferLimit(nativeStorage)
                    : local == null ? 0L : local.transferLimit();
            long available = energyAvailable(capability, reservations, insert);
            long moved = Math.min(remaining, insert ? available : Math.min(available,
                    RequirementHandlerSupport.scaled(transfer, parallelism)));
            if (moved <= 0L) continue;
            if (nativeStorage != null ? !reservations.reserveValueTotal(nativeStorage, moved, insert)
                    : local == null || !reservations.reserveValueTotal(local, moved, insert)) continue;
            if (materialize) {
                operations.add(capability.prepare(new CapabilityRequests.ValueRequest(capability.type(),
                        IOType.valueOf(requirement.io().name()), parallelism, moved, insert)));
            }
            remaining -= moved;
        }
        return operationResult(requirement, context, operations, remaining, insert, partial,
                insert ? RequirementHandlerSupport.scaled(requirement.fePerTick(), parallelism) : 0L);
    }

    private static RequirementPlan.OperationPlan operationResult(MachineRequirement requirement, PlanningContext context,
                                                                   List<cn.howxu.mmcr.api.capability.plan.CapabilityOperation> operations,
                                                                   long remaining, boolean insert, boolean partial, long outputRequested) {
        long accepted = Math.max(0L, outputRequested - remaining);
        if (remaining > 0L && (!insert || !partial || accepted == 0L)) return new RequirementPlan.OperationPlan(List.of(),
                RequirementHandlerSupport.blocked(requirement, context, insert ? BuiltinFailureReasons.MISSING_OUTPUT
                        : requirement instanceof EnergyRequirement ? BuiltinFailureReasons.MISSING_ENERGY
                        : BuiltinFailureReasons.MISSING_INPUT, Map.of("shortfall", Long.toString(remaining))),
                RequirementHandlerSupport.outputSimulation(outputRequested, accepted));
        return new RequirementPlan.OperationPlan(operations, null,
                RequirementHandlerSupport.outputSimulation(outputRequested, accepted));
    }

    private static RequirementPlan blocked(MachineRequirement requirement, PlanningContext context, boolean insert,
                                           long requested, long available) {
        Map<String, String> details = Map.of("required", Long.toString(requested),
                "available", Long.toString(available));
        if (insert) {
            return RequirementPlan.withOutputSimulation(context.requirementIndex(), 0L, List.of(),
                    RequirementHandlerSupport.blocked(requirement, context, BuiltinFailureReasons.MISSING_OUTPUT,
                            details), RequirementHandlerSupport.outputSimulation(requested,
                            Math.min(requested, Math.max(0L, available))));
        }
        return RequirementHandlerSupport.blockedPlan(requirement, context,
                requirement instanceof EnergyRequirement ? BuiltinFailureReasons.MISSING_ENERGY
                        : BuiltinFailureReasons.MISSING_INPUT, details);
    }

    private static long itemAvailable(IItemHandler handler, ItemRequirement requirement, ItemStack output, boolean insert,
                                     boolean supportsLargeStacks, PlanningReservations reservations, long needed) {
        if (insert && handler instanceof NativeReservationAccess access) {
            long available = access.outputAvailable(output, reservations);
            if (available >= 0L) return available;
        }
        long result = 0L;
        for (int slot = 0; result < needed && slot < handler.getSlots(); slot++) {
            ItemStack stack = handler.getStackInSlot(slot);
            if (insert) {
                if (handler.isItemValid(slot, output) && (stack.isEmpty() || ItemStack.isSameItemSameComponents(stack, output))) {
                    long capacity = itemCapacity(handler, slot, output);
                    if (!supportsLargeStacks) capacity = Math.min(capacity, output.getMaxStackSize());
                    result = RequirementHandlerSupport.saturatingAdd(result,
                            Math.max(0L, capacity - itemAmount(handler, slot)));
                }
            } else if (!stack.isEmpty() && requirement.item() != null && requirement.item().test(stack)
                    && requirement.components().matches(stack)) result = RequirementHandlerSupport.saturatingAdd(result, itemAmount(handler, slot));
        }
        return result;
    }

    private static long maximum(long requested, long perBatch, long available, boolean insert, boolean partial) {
        long maximum = Math.min(requested, available / perBatch);
        if (insert && partial && available > 0L) return requested;
        return maximum;
    }

    private static long fluidAvailable(IFluidHandler handler, FluidRequirement requirement, FluidStack output, boolean insert,
                                      PlanningReservations reservations, long needed) {
        if (insert && handler instanceof NativeReservationAccess access) {
            long available = access.outputAvailable(output, reservations);
            if (available >= 0L) return available;
        }
        long result = 0L;
        for (int tank = 0; result < needed && tank < handler.getTanks(); tank++) {
            FluidStack stack = handler.getFluidInTank(tank);
            if (insert) {
                if (handler.isFluidValid(tank, output) && (stack.isEmpty() || FluidStack.isSameFluidSameComponents(stack, output))) {
                    result = RequirementHandlerSupport.saturatingAdd(result, Math.max(0L, fluidCapacity(handler, tank) - fluidAmount(handler, tank)));
                }
            } else if (!stack.isEmpty() && requirement.fluid() != null && requirement.fluid().test(stack)) {
                result = RequirementHandlerSupport.saturatingAdd(result, fluidAmount(handler, tank));
            }
        }
        return result;
    }

    private static long energyAvailable(MachineCapability capability, PlanningReservations reservations, boolean insert) {
        EnergyOutputAdmissionFacet admission = insert
                ? capability.facet(EnergyOutputAdmissionFacet.class).orElse(null) : null;
        if (admission != null) return Math.max(0L, admission.outputCapacity(reservations));
        EnergyStorageFacet facet = capability.facet(EnergyStorageFacet.class).orElse(null);
        if (facet != null && facet.energyStorage() != null) {
            return reservations.valueAvailable(facet.energyStorage(), insert);
        }
        ValueFacet<?> value = capability.facet(ValueFacet.class).orElse(null);
        if (value == null || !(value.storage() instanceof LongValueStorage storage)) return 0L;
        long available = reservations.valueAvailable(storage, insert);
        RecipeEnergyPrefetchFacet prefetch = capability.facet(RecipeEnergyPrefetchFacet.class).orElse(null);
        return !insert && prefetch != null
                ? Math.min(available, Math.max(0L, prefetch.availableForConsumption() - (storage.amount() - available)))
                : available;
    }

    private static long energyTransferLimit(IEnergyStorage storage) {
        return storage instanceof LongEnergyHandler longStorage ? longStorage.getTransferLimit() : Integer.MAX_VALUE;
    }

    private static long itemAmount(IItemHandler handler, int slot) {
        return handler instanceof LongItemStorage storage ? storage.amount(slot)
                : handler instanceof NativeStackSync.Item sync ? sync.amount(slot)
                : handler.getStackInSlot(slot).getCount();
    }

    private static long itemCapacity(IItemHandler handler, int slot) {
        return handler instanceof LongItemStorage storage ? storage.capacity(slot)
                : handler instanceof NativeStackSync.Item sync ? sync.capacity(slot) : handler.getSlotLimit(slot);
    }

    private static long itemCapacity(IItemHandler handler, int slot, ItemStack resource) {
        return handler instanceof NativeStackSync.Item sync ? sync.capacity(slot, resource) : itemCapacity(handler, slot);
    }

    private static long fluidAmount(IFluidHandler handler, int tank) {
        return handler instanceof LongFluidStorage storage ? storage.amount(tank)
                : handler instanceof NativeStackSync.Fluid sync ? sync.amount(tank)
                : handler.getFluidInTank(tank).getAmount();
    }

    private static long fluidCapacity(IFluidHandler handler, int tank) {
        return handler instanceof LongFluidStorage storage ? storage.capacity(tank)
                : handler instanceof NativeStackSync.Fluid sync ? sync.capacity(tank) : handler.getTankCapacity(tank);
    }
}
