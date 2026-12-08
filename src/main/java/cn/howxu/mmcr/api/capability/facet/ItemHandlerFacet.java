package cn.howxu.mmcr.api.capability.facet;

import cn.howxu.mmcr.internal.runtime.ControllerRuntimeSnapshot.CapabilityPresentation;
import cn.howxu.mmcr.internal.runtime.ControllerRuntimeSnapshot.StorageSlot;
import cn.howxu.mmcr.internal.storage.SlotAmounts;
import cn.howxu.mmcr.util.IOType;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.items.IItemHandler;

/**
 * Exposes a native item handler for a machine capability.
 *
 * @author howxu <dev@howxu.cn>
 */
public interface ItemHandlerFacet extends CapabilityFacet {
    IItemHandler itemHandler();

    static CapabilityPresentation describeStorage(IItemHandler handler, ResourceLocation type, IOType direction) {
        var amounts = handler instanceof SlotAmounts view ? view : null;
        return StorageViewFacet.slots(type, direction, handler.getSlots(), slot -> {
            var stack = handler.getStackInSlot(slot);
            return new StorageSlot(stack.isEmpty() ? "" : String.valueOf(stack.getItem()),
                    amounts == null ? stack.getCount() : amounts.amount(slot),
                    amounts == null ? handler.getSlotLimit(slot) : amounts.capacity(slot));
        });
    }

    default boolean supportsLargeStacks() {
        return false;
    }
}
