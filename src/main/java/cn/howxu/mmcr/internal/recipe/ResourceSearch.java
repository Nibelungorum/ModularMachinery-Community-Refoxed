package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.async.AsyncResourceValue;
import cn.howxu.mmcr.api.capability.facet.CapabilityFacet;
import cn.howxu.mmcr.internal.capability.BuiltinCapabilityDefinitions;
import cn.howxu.mmcr.internal.capability.NativeReservationAccess;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.Set;

/** A server-side keyed-resource capture. Only values, limits and physical pool numbers reach the worker.
 * @author howxu <dev@howxu.cn>
 */
public interface ResourceSearch extends RecipeSearchInput.Resource {
    @Override default long searchAmount() { return amount(); }
    @Override default Object portKey() { return predicateKey(); }
    @Override default Set<AsyncResourceValue> matchingResources(RecipeSearchResources resources) {
        return accepted(resources.all(type().capabilityIds()));
    }
    @Override default boolean acceptsCommitInput(AsyncResourceValue input) { return input.resourceId().equals(exactCommitInput()); }
    boolean searchAvailable();
    Object predicateKey();
    long amount();
    float chance();
    default boolean validResource() { return true; }
    default boolean matchesPort(MachineCapability port) { return true; }
    Set<AsyncResourceValue> accepted(Set<AsyncResourceValue> universe);
    /** Exact component-free resource authorized for native async extraction; search alone grants no permission. */
    default @Nullable ResourceLocation exactCommitInput() { return null; }
    ResourceLocation failure(boolean valid, boolean missingPort);
    default @Nullable ResourceLocation missingScopeReason() { return null; }
    default @Nullable ResourceLocation overlapIdentity() { return null; }

    /** One captured occurrence may alias slots of a different port or even another resource view. */
    interface Access extends CapabilityFacet {
        Object searchStorage();
        default Object searchIdentity() { return searchStorage() instanceof NativeReservationAccess access ? access.reservationIdentity() : searchStorage(); }
        default Object searchSlot(int slot) { return searchStorage() instanceof NativeReservationAccess access ? access.reservationSlot(slot) : slot; }
        default boolean requiresLiveSearch() { return searchStorage() instanceof NativeReservationAccess access && access.requiresServerOutputPlanning(); }

        static @Nullable Access of(MachineCapability port) {
            for (var facet : port.view().facets()) {
                if (Access.class.isAssignableFrom(facet)) {
                    var value = port.facet(facet).orElse(null);
                    if (value != null) return (Access) value;
                }
            }
            return port instanceof Access access ? access : BuiltinCapabilityDefinitions.nativeResourceStorage(port);
        }
    }
}
