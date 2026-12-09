package cn.howxu.mmcr.api.capability.storage;

import cn.howxu.mmcr.internal.runtime.ControllerRuntimeSnapshot.CapabilityPresentation;
import cn.howxu.mmcr.util.IOType;
import net.minecraft.resources.Identifier;

import java.util.List;

/**
 * Marker for storage protocols exposed by machine capabilities.
 * Consumers should obtain a typed storage through the capability facet that declares it.
 *
 * @author howxu <dev@howxu.cn>
 */
public interface CapabilityStorage {
    /**
     * Returns the stable content representation used when publishing capability state.
     * Mutable storage implementations must include all content that affects capability behavior.
     */
    Object contentFingerprint();

    /** The backing storage is bound through its facet; read quantities only when publishing a row.
     * @author HowXu {@literal <dev@howxu.cn>} */
    interface View extends CapabilityStorage {
        CapabilityPresentation describe(Identifier type, IOType direction);
    }

    /** A scalar value with no per-slot presentation.
     * @author HowXu {@literal <dev@howxu.cn>} */
    interface Quantity extends View {
        long amount();
        long capacity();

        @Override default CapabilityPresentation describe(Identifier type, IOType direction) {
            return new CapabilityPresentation(type, direction, amount(), capacity(), List.of());
        }
    }
}
