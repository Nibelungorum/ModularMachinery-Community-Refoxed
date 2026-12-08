package cn.howxu.mmcr.api.capability.facet;

import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.internal.capability.BuiltinCapabilityDefinitions;
import cn.howxu.mmcr.internal.recipe.ResourceSearch;
import cn.howxu.mmcr.internal.runtime.ControllerRuntimeSnapshot.CapabilityPresentation;
import cn.howxu.mmcr.internal.runtime.ControllerRuntimeSnapshot.StorageSlot;
import cn.howxu.mmcr.util.IOType;
import cn.howxu.mmcr.util.SaturatingLong;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.function.Function;
import java.util.function.IntFunction;

/** Binds one physical backing store, without reading its contents. Quantities are read only to publish a row.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
@FunctionalInterface
public interface StorageViewFacet extends CapabilityFacet {
    @Nullable Binding<?> bind(MachineCapability capability);

    interface Renderer<S> { CapabilityPresentation describe(S storage, ResourceLocation type, IOType direction); }

    record Binding<S>(S storage, Renderer<S> renderer) implements ResourceSearch.Access {
        @Override public Object searchStorage() { return storage; }
        public CapabilityPresentation describe(ResourceLocation type, IOType direction) {
            return renderer.describe(storage, type, direction);
        }
    }

    static @Nullable Binding<?> find(MachineCapability capability) {
        var explicit = capability.facet(StorageViewFacet.class).orElse(null);
        return explicit != null ? explicit.bind(capability) : BuiltinCapabilityDefinitions.nativeStorage(capability);
    }

    static <F extends CapabilityFacet, S> StorageViewFacet of(Class<F> facet, Function<F, S> storage, Renderer<S> renderer) {
        return capability -> {
            var backing = capability.facet(facet).map(storage).orElse(null);
            return backing == null ? null : new Binding<>(backing, renderer);
        };
    }

    static CapabilityPresentation slots(ResourceLocation type, IOType direction, int size, IntFunction<StorageSlot> read) {
        var slots = new ArrayList<StorageSlot>(size);
        long amount = 0L, capacity = 0L;
        for (int i = 0; i < size; i++) {
            var slot = read.apply(i);
            slots.add(slot);
            amount = SaturatingLong.add(amount, slot.amount());
            capacity = SaturatingLong.add(capacity, slot.capacity());
        }
        return new CapabilityPresentation(type, direction, amount, capacity, slots);
    }
}
