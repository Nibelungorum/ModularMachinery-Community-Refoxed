package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.async.AsyncCapabilityRequest;
import cn.howxu.mmcr.api.capability.async.AsyncCapabilitySnapshot;
import cn.howxu.mmcr.api.capability.async.AsyncResourceAction;
import cn.howxu.mmcr.api.capability.async.AsyncResourceValue;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerSupport;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerRegistry;
import cn.howxu.mmcr.api.recipe.requirement.ScalarRecipeRule;
import cn.howxu.mmcr.util.IOType;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

/** Server-side description supplied by the requirement. Only the captured rule reaches a worker.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public interface RecipeSearchInput {
    static @Nullable RecipeSearchInput forRequirement(MachineRequirement requirement) {
        var input = requirement.searchInput();
        if (input == null) return null;
        var type = requirement.type();
        var handler = RequirementHandlerRegistry.handlerFor(type);
        return handler != null && handler == type.handler() && input.availableFor(requirement) ? input : null;
    }

    interface Capture {
        RecipeSearchSnapshot.Rule resource(int index, Resource input, List<Integer> matching);
        RecipeSearchSnapshot.Rule scalar(int index, MachineRequirement requirement, ScalarRecipeRule rule, List<Integer> matching);
        ConditionCapture.Ports conditions();
    }

    default boolean searchAvailable() { return true; }
    default boolean availableFor(MachineRequirement requirement) { return searchAvailable(); }
    default boolean matchesPort(MachineCapability port) { return true; }
    /** Equal non-null keys promise identical filters, snapshot support and slot limits within this family. */
    default @Nullable Object portKey() { return null; }
    default @Nullable ResourceLocation missingScopeReason() { return null; }
    default boolean usesPorts() { return true; }
    boolean supportsSnapshot(MachineRequirement requirement, MachineCapability port, @Nullable AsyncCapabilitySnapshot snapshot);
    RecipeSearchSnapshot.Rule captureInput(int index, MachineRequirement requirement, List<Integer> matching, Capture capture);

    /** False requests the complete capture rather than assuming which families a descriptor needs. */
    default boolean collectDescriptorFamilies(MachineRequirement requirement, Set<ResourceLocation> families) { return false; }

    /** Search equivalence alone does not authorize native writes. */
    default @Nullable AsyncRequirementPlanner.Requirement prepareCommit(int index, MachineRequirement requirement,
            long parallelism, Function<ResourceLocation, Set<AsyncResourceValue>> inputs) { return null; }

    interface Resource extends RecipeSearchInput, MachineRequirement {
        @Override default RecipeSearchInput searchInput() { return this; }
        @Override default boolean supportsSnapshot(MachineRequirement requirement, MachineCapability port, @Nullable AsyncCapabilitySnapshot snapshot) {
            return snapshot instanceof AsyncCapabilitySnapshot.Resource;
        }
        @Override default RecipeSearchSnapshot.Rule captureInput(int index, MachineRequirement requirement, List<Integer> matching, Capture capture) {
            return capture.resource(index, this, matching);
        }

        @Override default boolean collectDescriptorFamilies(MachineRequirement requirement, Set<ResourceLocation> families) {
            if (io().isInput()) families.addAll(type().capabilityIds());
            return true;
        }
        /** Equal keys in this declaration family must have the same validity and select the same captured resources. */
        Object predicateKey();
        long searchAmount();
        float chance();
        default boolean validResource() { return true; }
        Set<AsyncResourceValue> matchingResources(RecipeSearchResources resources);
        default long inputLimit(MachineCapability port, int slot) { return Long.MAX_VALUE; }
        default ResourceLocation failure(boolean valid, boolean missingPort) { return BuiltinFailureReasons.MISSING_INPUT.id(); }

        default boolean acceptsCommitInput(AsyncResourceValue input) { return false; }
        default @Nullable AsyncResourceValue commitOutput() { return null; }
        @Override default @Nullable AsyncRequirementPlanner.Requirement prepareCommit(int index, MachineRequirement requirement,
                long parallelism, Function<ResourceLocation, Set<AsyncResourceValue>> inputs) {
            boolean insert = !io().isInput();
            if ((insert ? chance() : consumptionProbability()) != 1F || searchAmount() <= 0L) return null;
            long amount = RequirementHandlerSupport.scaled(searchAmount(), parallelism);
            var families = type().capabilityIds();
            if (families.size() != 1) return null; // No unambiguous native request family.
            var id = families.iterator().next();
            var output = insert ? commitOutput() : null;
            if (insert && output == null) return null;
            var values = insert ? Stream.of(output) : inputs.apply(id).stream().filter(this::acceptsCommitInput);
            List<AsyncCapabilityRequest> requests = values.map(value -> (AsyncCapabilityRequest) new AsyncCapabilityRequest.Resource(
                    id, parallelism, List.of(new AsyncResourceAction(value, amount, insert)))).toList();
            return requests.isEmpty() ? null : new AsyncRequirementPlanner.Requirement(index, amount,
                    insert ? IOType.OUTPUT : IOType.INPUT, requests);
        }
    }
}
