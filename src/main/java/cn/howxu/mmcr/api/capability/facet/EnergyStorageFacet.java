package cn.howxu.mmcr.api.capability.facet;

import cn.howxu.mmcr.internal.runtime.ControllerRuntimeSnapshot.CapabilityPresentation;
import cn.howxu.mmcr.internal.storage.LongEnergyHandler;
import cn.howxu.mmcr.util.IOType;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.energy.IEnergyStorage;
import java.util.List;

/**
 * Exposes a native energy storage for a machine capability.
 *
 * @author howxu <dev@howxu.cn>
 */
public interface EnergyStorageFacet extends CapabilityFacet {
    IEnergyStorage energyStorage();

    static CapabilityPresentation describeStorage(IEnergyStorage energy, ResourceLocation type, IOType direction) {
        return energy instanceof LongEnergyHandler handler
                ? new CapabilityPresentation(type, direction, handler.getAmountAsLong(), handler.getCapacityAsLong(), List.of())
                : new CapabilityPresentation(type, direction, energy.getEnergyStored(), energy.getMaxEnergyStored(), List.of());
    }
}
