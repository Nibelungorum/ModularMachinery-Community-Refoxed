package cn.howxu.mmcr.api.capability.storage;

import cn.howxu.mmcr.internal.runtime.ControllerRuntimeSnapshot.CapabilityPresentation;
import cn.howxu.mmcr.internal.runtime.ControllerRuntimeSnapshot.StorageSlot;
import cn.howxu.mmcr.util.IOType;
import cn.howxu.mmcr.util.SaturatingLong;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.transfer.resource.Resource;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Long-backed transactional storage for a resource type.
 *
 * @param <R> stored resource type
 * @author howxu <dev@howxu.cn>
 */
public interface ResourceStorage<R> extends CapabilityStorage.View {
    Class<R> resourceType();
    int size();

    default Object reservationIdentity() {
        return this;
    }

    /**
     * Stable address within {@link #reservationIdentity()}, compared by equality.
     * Views that reorder or filter the same storage must return the underlying address,
     * rather than their local slot index.
     */
    default Object reservationSlot(int slot) {
        return slot;
    }

    /**
     * Returns the resource in a slot, or {@code null} for an empty slot.
     */
    @Nullable
    R resource(int slot);

    long amount(int slot);

    long capacity(int slot, @Nullable R resource);

    boolean isValid(int slot, R resource);

    /** Structural insertion route, independent of free space. Extract-only views return false. */
    default boolean acceptsOutputs() { return true; }

    long insert(int slot, R resource, long amount, TransactionContext transaction);

    long extract(int slot, R resource, long amount, TransactionContext transaction);

    default long capacityResource(int slot, Object resource) {
        return resource == null
                ? capacity(slot, null)
                : resourceType().isInstance(resource) ? capacity(slot, resourceType().cast(resource)) : 0;
    }

    @Override
    default CapabilityPresentation describe(Identifier type, IOType direction) {
        int size = size();
        List<StorageSlot> slots = new ArrayList<>(size);
        long amount = 0L, capacity = 0L;
        for (int slot = 0; slot < size; slot++) {
            R resource = resource(slot);
            String id = resource == null || resource instanceof Resource empty && empty.isEmpty() ? "" : resource.toString();
            var row = new StorageSlot(id, amount(slot), capacityResource(slot, resource));
            slots.add(row);
            amount = SaturatingLong.add(amount, row.amount());
            capacity = SaturatingLong.add(capacity, row.capacity());
        }
        return new CapabilityPresentation(type, direction, amount, capacity, slots);
    }

    @Override
    default Object contentFingerprint() {
        List<SlotFingerprint> slots = new ArrayList<>(size());
        for (int slot = 0; slot < size(); slot++) {
            R resource = resource(slot);
            long capacity = capacity(slot, resource);
            slots.add(new SlotFingerprint(resource, amount(slot), capacity));
        }
        return new ResourceStorageFingerprint(resourceType().getName(), List.copyOf(slots));
    }

    default boolean isValidResource(int slot, Object resource) {
        return resourceType().isInstance(resource) && isValid(slot, resourceType().cast(resource));
    }

    default long insertResource(int slot, Object resource, long amount, TransactionContext transaction) {
        return resourceType().isInstance(resource)
                ? insert(slot, resourceType().cast(resource), amount, transaction) : 0;
    }

    default long extractResource(int slot, Object resource, long amount, TransactionContext transaction) {
        return resourceType().isInstance(resource)
                ? extract(slot, resourceType().cast(resource), amount, transaction) : 0;
    }

    record ResourceStorageFingerprint(String resourceType, List<SlotFingerprint> slots) { }

    record SlotFingerprint(Object resource, long amount, long capacity) { }
}
