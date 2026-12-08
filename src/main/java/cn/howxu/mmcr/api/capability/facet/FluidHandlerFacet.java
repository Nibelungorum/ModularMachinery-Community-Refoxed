package cn.howxu.mmcr.api.capability.facet;

import cn.howxu.mmcr.internal.runtime.ControllerRuntimeSnapshot.CapabilityPresentation;
import cn.howxu.mmcr.internal.runtime.ControllerRuntimeSnapshot.StorageSlot;
import cn.howxu.mmcr.internal.storage.SlotAmounts;
import cn.howxu.mmcr.util.IOType;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

/**
 * Exposes a native fluid handler for a machine capability.
 *
 * @author howxu <dev@howxu.cn>
 */
public interface FluidHandlerFacet extends CapabilityFacet {
    IFluidHandler fluidHandler();

    static CapabilityPresentation describeStorage(IFluidHandler handler, ResourceLocation type, IOType direction) {
        var amounts = handler instanceof SlotAmounts view ? view : null;
        return StorageViewFacet.slots(type, direction, handler.getTanks(), slot -> {
            var stack = handler.getFluidInTank(slot);
            return new StorageSlot(stack.isEmpty() ? "" : String.valueOf(stack.getFluid()),
                    amounts == null ? stack.getAmount() : amounts.amount(slot),
                    amounts == null ? handler.getTankCapacity(slot) : amounts.capacity(slot));
        });
    }
}
