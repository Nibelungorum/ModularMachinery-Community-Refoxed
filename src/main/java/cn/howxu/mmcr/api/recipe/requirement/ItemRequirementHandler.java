package cn.howxu.mmcr.api.recipe.requirement;

import cn.howxu.mmcr.internal.recipe.FinishOutputAmount;
import cn.howxu.mmcr.api.capability.async.AsyncCapabilityRequest;
import cn.howxu.mmcr.api.capability.async.AsyncResourceValue;
import cn.howxu.mmcr.internal.capability.NativeAsyncResourceValues;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.facet.ResourceFacet;
import cn.howxu.mmcr.api.capability.plan.CapabilityOperation;
import cn.howxu.mmcr.api.capability.plan.CapabilityRequests;
import cn.howxu.mmcr.api.capability.plan.OutputPolicy;
import cn.howxu.mmcr.api.capability.plan.PlanningContext;
import cn.howxu.mmcr.api.capability.plan.PlanningReservations;
import cn.howxu.mmcr.api.capability.plan.RequirementPlan;
import cn.howxu.mmcr.api.capability.storage.ResourceStorage;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.internal.recipe.OutputResourceStorage;
import cn.howxu.mmcr.api.recipe.IntegrationTypeHelper;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.util.IOType;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.transfer.item.ItemResource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.registries.BuiltInRegistries;
import java.util.function.Predicate;

/**
 * Plans built-in item requirements and owns their resource wakeups.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class ItemRequirementHandler implements RequirementHandler<ItemRequirement> {
    @Override
    public List<SearchOverlap> captureOverlap(ItemRequirement requirement) {
        if (requirement.item() == null) return List.of();
        try {
            var ids = requirement.item().items().map(holder -> BuiltInRegistries.ITEM.getKey(holder.value()))
                    .collect(Collectors.toSet());
            return List.of(new SearchOverlap(requirement.type().id(), ids, false));
        } catch (UnsupportedOperationException ignored) {
            return List.of(new SearchOverlap(requirement.type().id(), Set.of(), true));
        }
    }

    @Override
    public SearchDemand captureSearch(ItemRequirement item) {
        boolean output = item.io() == RecipeModifier.IOType.OUTPUT;
        var stack = item.stack(null);
        var resource = !output || stack.isEmpty() ? null : ItemResource.of(stack);
        var captured = resource == null ? null : new SearchDemand.Output(resource, NativeAsyncResourceValues.item(resource));
        var matcher = output || item.item() == null ? null : new SearchDemand.Matcher(
                List.of(item.item(), item.components()), values -> values.matching(item));
        return new SearchDemand(SearchDemand.Kind.RESOURCE, output ? stack.getCount() : item.count(),
                0D, item.chance(), item.consumeChance(), output || matcher != null,
                output ? BuiltinFailureReasons.MISSING_OUTPUT : BuiltinFailureReasons.MISSING_INPUT,
                captured, matcher, SearchDemand.Ports.STANDARD);
    }

    @Override
    public TickCapture.Demand captureTick(ItemRequirement item, long parallelism, TickCapture capture) {
        if (item.io() == RecipeModifier.IOType.OUTPUT && item.chance() != 1F) return null;
        long amount = item.io() == RecipeModifier.IOType.INPUT
                ? RequirementHandlerSupport.scaled(item.count(), parallelism) : RequirementHandlerSupport.scaled(item.stack(null).getCount(), parallelism);
        if (amount <= 0L || (item.io() == RecipeModifier.IOType.INPUT
                && (item.item() == null || item.consumeChance() < 1F))) return null;
        List<AsyncCapabilityRequest> requests = new ArrayList<>();
        if (item.io() == RecipeModifier.IOType.INPUT) {
            for (AsyncResourceValue value : capture.resources(item.type().id(), IOType.INPUT)) {
                ItemResource resource;
                try {
                    resource = NativeAsyncResourceValues.item(value);
                } catch (IllegalArgumentException exception) {
                    continue;
                }
                if (item.item().test(resource.toStack(1)) && item.components().matches(resource.toStack(1))) {
                    requests.add(TickCapture.request(item.type().id(), parallelism, value, amount, false));
                }
            }
        } else if (!item.stack(null).isEmpty()) {
            requests.add(TickCapture.request(item.type().id(), parallelism,
                    NativeAsyncResourceValues.item(ItemResource.of(item.stack(null))), amount, true));
        }
        return requests.isEmpty() ? null : new TickCapture.Demand(amount, requests);
    }

    @Override public Object derivationToken() { return this; }

    @Override
    public ItemRequirement applyModifiers(ItemRequirement requirement, List<RecipeModifier> modifiers) {
        if (requirement.io() == RecipeModifier.IOType.INPUT) {
            int count = IntegrationTypeHelper.asInt(IntegrationTypeHelper.applyItemInput(modifiers, requirement.count()));
            float consumeChance = IntegrationTypeHelper.applyItemInputChance(modifiers, requirement.consumeChance());
            return new ItemRequirement(requirement.io(), requirement.item(), count, requirement.stack(),
                    requirement.chance(), requirement.tags(), requirement.components(), consumeChance);
        }
        ItemStack stack = requirement.stack().copy();
        stack.setCount(IntegrationTypeHelper.asInt(
                IntegrationTypeHelper.applyItemOutput(modifiers, stack.getCount())));
        float chance = IntegrationTypeHelper.applyItemOutputChance(modifiers, requirement.chance());
        return new ItemRequirement(requirement.io(), requirement.item(), requirement.count(), stack, chance,
                requirement.tags(), requirement.components(), requirement.consumeChance());
    }

    @Override
    public ItemRequirement applyLevelModifiers(ItemRequirement requirement, double energyMultiplier,
                                               double outputMultiplier) {
        if (requirement.io() != RecipeModifier.IOType.OUTPUT) return requirement;
        ItemStack stack = requirement.stack().copy();
        stack.setCount(levelOutputCount(stack.getCount(), outputMultiplier));
        return new ItemRequirement(requirement.io(), requirement.item(), requirement.count(), stack,
                requirement.chance(), requirement.tags(), requirement.components(), requirement.consumeChance());
    }

    @Override
    public boolean overlaps(ItemRequirement requirement, MachineRequirement other) {
        if (!(other instanceof ItemRequirement right)
                || requirement.io() != RecipeModifier.IOType.INPUT
                || right.io() != RecipeModifier.IOType.INPUT
                || requirement.item() == null || right.item() == null) return false;
        try {
            return requirement.item().items().anyMatch(leftItem ->
                    right.item().items().anyMatch(rightItem -> leftItem.equals(rightItem)));
        } catch (UnsupportedOperationException ignored) {
            return true;
        }
    }

    private static int levelOutputCount(int original, double multiplier) {
        if (multiplier <= 0D) return 0;
        if (multiplier >= Integer.MAX_VALUE) return Integer.MAX_VALUE;
        int result = (int) Math.floor(original * multiplier);
        return original > 0 ? Math.max(1, result) : result;
    }

    @Override
    public RequirementPlan plan(ItemRequirement requirement, List<MachineCapability> capabilities,
                                PlanningContext context) {
        long parallelism = context.requestedParallelism();
        List<MachineCapability> plannedCapabilities = requirement.io() == RecipeModifier.IOType.OUTPUT
                ? RequirementHandlerSupport.prioritizedOutputCapabilities(capabilities) : capabilities;
        FinishOutputAmount output = requirement.io() == RecipeModifier.IOType.OUTPUT
                ? FinishOutputAmount.forRequirement(requirement.chance(), context) : null;
        if (output != null && output.amount(requirement.stack(null).getCount(), parallelism) == 0L) {
            return new RequirementPlan(context.requirementIndex(), parallelism, List.of(), null);
        }
        if (requirement.io() == RecipeModifier.IOType.INPUT && requirement.item() == null) {
            return RequirementHandlerSupport.blockedPlan(requirement, context, BuiltinFailureReasons.MISSING_INPUT);
        }
        boolean allowPartialOutput = requirement.io() == RecipeModifier.IOType.OUTPUT
                && context.outputPolicy() == OutputPolicy.ALLOW_PARTIAL;
        long maximum = itemMaximum(requirement, plannedCapabilities, parallelism, allowPartialOutput, output);
        if (maximum <= 0) {
            return requirement.io() == RecipeModifier.IOType.OUTPUT
                    ? RequirementHandlerSupport.blockedOutputPlan(requirement, context,
                    BuiltinFailureReasons.MISSING_OUTPUT,
                    output.amount(requirement.stack(null).getCount(), parallelism),
                    Map.of("required", Long.toString(output.amount(requirement.stack(null).getCount(), parallelism)),
                            "available", "0", "shortfall",
                            Long.toString(output.amount(requirement.stack(null).getCount(), parallelism))))
                    : RequirementHandlerSupport.blockedPlan(requirement, context, BuiltinFailureReasons.MISSING_INPUT,
                    Map.of("required", Long.toString(RequirementHandlerSupport.scaled(
                                    requirement.count(), requirement.consumeChance() <= 0F ? 1L : context.requestedParallelism())),
                            "available", Long.toString(matchingItemAmount(requirement, capabilities, Long.MAX_VALUE))));
        }
        if (requirement.io() == RecipeModifier.IOType.INPUT && requirement.consumeChance() <= 0F) {
            return new RequirementPlan(context.requirementIndex(), maximum, List.of(), null);
        }
        if (requirement.io() == RecipeModifier.IOType.OUTPUT && requirement.stack(null).isEmpty()) {
            return new RequirementPlan(context.requirementIndex(), maximum, List.of(), null);
        }
        RequirementHandlerSupport.ConsumeProfile consumed = requirement.io() == RecipeModifier.IOType.INPUT
                ? RequirementHandlerSupport.consumeProfile(requirement.consumeChance(), parallelism, context) : null;
        IOType direction = IOType.valueOf(requirement.io().name());
        return RequirementHandlerSupport.deferredPlan(context, maximum,
                (finalParallelism, reservations) -> planOperations(requirement, plannedCapabilities, finalParallelism,
                        context, consumed, output, reservations, direction, allowPartialOutput, true),
                RequirementHandlerSupport.reservationFactory((finalParallelism, reservations) -> planOperations(
                        requirement, plannedCapabilities, finalParallelism, context, consumed, output, reservations,
                        direction, allowPartialOutput, false)));
    }

    @Override
    public List<ResourceWakeup> resourceWakeups(ItemRequirement requirement) {
        if (requirement.io() == RecipeModifier.IOType.INPUT) {
            return List.of(new ResourceWakeup(Set.of(BuiltinFailureReasons.MISSING_INPUT.id(),
                            BuiltinFailureReasons.PER_TICK.id()),
                    WakeupReason.INPUT_AVAILABLE, itemMatcher(requirement)));
        }
        Predicate<Object> matcher = outputItemMatcher(requirement);
        return matcher == null ? List.of() : List.of(new ResourceWakeup(
                Set.of(BuiltinFailureReasons.MISSING_OUTPUT.id(), BuiltinFailureReasons.FINISH.id()),
                WakeupReason.OUTPUT_CAPACITY, matcher));
    }

    private static long itemMaximum(ItemRequirement requirement, List<MachineCapability> capabilities,
                                    long requested, boolean allowPartialOutputs, FinishOutputAmount output) {
        if (requirement.io() == RecipeModifier.IOType.INPUT) {
            long available = matchingItemAmount(requirement, capabilities, requirement.consumeChance() <= 0F
                    ? requirement.count() : RequirementHandlerSupport.scaled(requirement.count(), requested));
            if (requirement.count() <= 0) return requested;
            if (requirement.consumeChance() <= 0F) return available >= requirement.count() ? requested : 0L;
            return Math.min(requested, available / requirement.count());
        }
        ItemStack stack = requirement.stack(null);
        if (allowPartialOutputs && stack.isEmpty()) return 0;
        if (stack.isEmpty() || stack.getCount() <= 0) return requested;
        long capacity = 0L;
        long needed = allowPartialOutputs ? 1L : output.amount(stack.getCount(), requested);
        ItemResource resource = ItemResource.of(stack);
        for (MachineCapability capability : capabilities) {
            if (capacity >= needed) break;
            ResourceStorage<?> storage = RequirementHandlerSupport.resourceStorage(capability, ItemResource.class);
            if (storage == null) continue;
            if (storage instanceof OutputResourceStorage<?> outputStorage) {
                capacity = RequirementHandlerSupport.saturatingAdd(capacity,
                        outputCapacity(outputStorage, resource));
            } else {
                for (int slot = 0; capacity < needed && slot < storage.size(); slot++) {
                    Object current = storage.resource(slot);
                    if (current instanceof ItemResource existing && !existing.isEmpty() && !existing.equals(resource)) continue;
                    if (!storage.isValidResource(slot, resource)) continue;
                    long slotCapacity = storage.capacityResource(slot, resource);
                    ResourceFacet<?> facet = capability.facet(ResourceFacet.class).orElse(null);
                    if (facet == null || !facet.supportsLargeStacks()) {
                        slotCapacity = Math.min(slotCapacity, stack.getMaxStackSize());
                    }
                    capacity = RequirementHandlerSupport.saturatingAdd(capacity,
                            Math.max(0L, slotCapacity - storage.amount(slot)));
                }
            }
        }
        return output.maximum(stack.getCount(), requested, capacity, allowPartialOutputs);
    }

    private static RequirementPlan.OperationPlan planOperations(ItemRequirement requirement,
                                                                 List<MachineCapability> capabilities,
                                                                 long parallelism,
                                                                 PlanningContext context,
                                                                  RequirementHandlerSupport.ConsumeProfile consumed,
                                                                FinishOutputAmount output,
                                                                PlanningReservations reservations,
                                                                IOType direction,
                                                                boolean allowPartialOutputs,
                                                                boolean materialize) {
        long batches = requirement.io() == RecipeModifier.IOType.INPUT
                ? consumed.consumedBatches(parallelism) : parallelism;
        long amount = requirement.io() == RecipeModifier.IOType.INPUT
                ? RequirementHandlerSupport.scaled(requirement.count(), batches)
                : output.amount(requirement.stack(null).getCount(), parallelism);
        if (amount <= 0L) return new RequirementPlan.OperationPlan(List.of(), null);
        long requestedAmount = requirement.io() == RecipeModifier.IOType.OUTPUT
                ? amount : 0L;
        ItemResource requestedResource = requirement.io() == RecipeModifier.IOType.OUTPUT
                ? ItemResource.of(requirement.stack(null)) : null;
        int stackLimit = requirement.io() == RecipeModifier.IOType.OUTPUT
                ? requirement.stack(null).getMaxStackSize() : 0;
        Map<MachineCapability, List<CapabilityRequests.ResourceAction<ItemResource>>> actionMap = new LinkedHashMap<>();
        List<CapabilityOperation> dynamicOperations = new ArrayList<>();
        long remaining = amount;
        for (MachineCapability capability : capabilities) {
            ResourceStorage<?> storage = RequirementHandlerSupport.resourceStorage(capability, ItemResource.class);
            if (storage == null) continue;
            if (storage instanceof OutputResourceStorage<?> outputStorage
                    && requirement.io() == RecipeModifier.IOType.OUTPUT) {
                OutputResourceStorage.OutputPlan planned = planDynamicOutput(outputStorage, requestedResource,
                        remaining, reservations, materialize);
                long taken = planned.accepted();
                remaining -= taken;
                if (materialize && planned.operation() != null) {
                    dynamicOperations.add(planned.operation());
                }
                if (remaining == 0L) break;
                continue;
            }
            List<CapabilityRequests.ResourceAction<ItemResource>> actions = new ArrayList<>();
            for (int slot = 0; slot < storage.size() && remaining > 0L; slot++) {
                Object current = reservations.resource(storage, slot);
                long currentAmount = reservations.amount(storage, slot);
                if (requirement.io() == RecipeModifier.IOType.INPUT) {
                    if (currentAmount <= 0L || !(current instanceof ItemResource resource)
                            || !matchesItem(requirement, resource)) continue;
                    long moved = Math.min(remaining, currentAmount);
                    if (reservations.reserveExtract(storage, slot, resource, moved)) {
                        actions.add(new CapabilityRequests.ResourceAction<>(slot, resource, moved, false));
                        remaining -= moved;
                    }
                } else {
                    if (current instanceof ItemResource resource && !resource.isEmpty()
                            && !resource.equals(requestedResource)) continue;
                    if (!storage.isValidResource(slot, requestedResource)) continue;
                    long capacity = storage.capacityResource(slot, requestedResource);
                    ResourceFacet<?> facet = capability.facet(ResourceFacet.class).orElse(null);
                    if (facet == null || !facet.supportsLargeStacks()) {
                        capacity = Math.min(capacity, stackLimit);
                    }
                    long moved = Math.min(remaining, Math.max(0L, capacity - currentAmount));
                    if (moved > 0L && reservations.reserveInsert(storage, slot, requestedResource, moved)) {
                        actions.add(new CapabilityRequests.ResourceAction<>(slot, requestedResource, moved, true));
                        remaining -= moved;
                    }
                }
            }
            if (!actions.isEmpty()) actionMap.put(capability, actions);
            if (remaining == 0L) break;
        }
        if (remaining > 0L && !(allowPartialOutputs && requirement.io() == RecipeModifier.IOType.OUTPUT)) {
            boolean isOutput = requirement.io() == RecipeModifier.IOType.OUTPUT;
            return new RequirementPlan.OperationPlan(List.of(), RequirementHandlerSupport.blocked(requirement, context,
                    isOutput ? BuiltinFailureReasons.MISSING_OUTPUT : BuiltinFailureReasons.MISSING_INPUT,
                    Map.of("required", Long.toString(amount), "available", Long.toString(amount - remaining),
                            "shortfall", Long.toString(remaining))), RequirementHandlerSupport.outputSimulation(
                    requestedAmount, amount - remaining));
        }
        if (amount - remaining == 0L) {
            return new RequirementPlan.OperationPlan(List.of(),
                    RequirementHandlerSupport.blocked(requirement, context, BuiltinFailureReasons.MISSING_OUTPUT,
                            Map.of("required", Long.toString(amount), "available", "0", "shortfall",
                                    Long.toString(amount))),
                    RequirementHandlerSupport.outputSimulation(requestedAmount, 0L));
        }
        return RequirementHandlerSupport.resourceOperations(actionMap, dynamicOperations, direction, parallelism,
                materialize, RequirementHandlerSupport.outputSimulation(requestedAmount, amount - remaining));
    }

    /**
     * Casts a wildcard {@link OutputResourceStorage} to its raw form so the
     * caller can invoke {@code planOutput} with the runtime resource type.
     *
     * @author howxu <dev@howxu.cn>
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static OutputResourceStorage.OutputPlan planDynamicOutput(OutputResourceStorage<?> storage,
                                                                       Object resource, long amount,
                                                                       PlanningReservations reservations,
                                                                       boolean materialize) {
        return ((OutputResourceStorage) storage).planOutput(resource, amount, reservations, materialize);
    }

    /**
     * Casts a wildcard {@link OutputResourceStorage} to its raw form so the
     * caller can invoke {@code outputCapacity} with the runtime resource type.
     *
     * @author howxu <dev@howxu.cn>
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static long outputCapacity(OutputResourceStorage<?> storage, Object resource) {
        return ((OutputResourceStorage) storage).outputCapacity(resource);
    }

    private static boolean matchesItem(ItemRequirement requirement, ItemResource resource) {
        ItemStack stack = resource.toStack(Math.min(resource.getMaxStackSize(), Integer.MAX_VALUE));
        return requirement.item().test(stack) && requirement.components().matches(stack);
    }

    private static long matchingItemAmount(ItemRequirement requirement, List<MachineCapability> capabilities, long needed) {
        long amount = 0;
        for (MachineCapability capability : capabilities) {
            if (amount >= needed) break;
            ResourceStorage<?> storage = RequirementHandlerSupport.resourceStorage(capability, ItemResource.class);
            if (storage == null) continue;
            for (int slot = 0; amount < needed && slot < storage.size(); slot++) {
                if (storage.resource(slot) instanceof ItemResource resource
                        && !resource.isEmpty() && matchesItem(requirement, resource)) {
                    amount = RequirementHandlerSupport.saturatingAdd(amount, storage.amount(slot));
                }
            }
        }
        return amount;
    }

    private static Predicate<Object> itemMatcher(ItemRequirement requirement) {
        return resource -> resource instanceof ItemResource item
                && requirement.item() != null
                && requirement.item().test(item.toStack(Math.min(item.getMaxStackSize(), Integer.MAX_VALUE)))
                && requirement.components().matches(item.toStack(Math.min(item.getMaxStackSize(), Integer.MAX_VALUE)));
    }

    private static Predicate<Object> outputItemMatcher(ItemRequirement requirement) {
        ItemStack stack = requirement.stack(null);
        if (stack.isEmpty()) return null;
        return ItemResource.of(stack)::equals;
    }

    @Override
    public boolean hasFinishReceiver(ItemRequirement rule, List<MachineCapability> ports, PlanningContext context) {
        var key = ItemResource.of(rule.stack(null));
        return ports.stream().anyMatch(port -> RequirementHandlerSupport.hasResourceReceiver(
                RequirementHandlerSupport.resourceStorage(port, ItemResource.class), key, context));
    }

    @Override
    public boolean supportsInputDebit(ItemRequirement value) { return value.io().isInput() && value.consumeChance() == 1F && value.item() != null; }
}
