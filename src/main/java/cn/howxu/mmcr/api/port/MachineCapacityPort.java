package cn.howxu.mmcr.api.port;

import cn.howxu.mmcr.api.recipe.MachineComponent;
import cn.howxu.mmcr.api.recipe.MachineComponentTile;
import cn.howxu.mmcr.internal.multiblock.ComponentClaimPolicy;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import org.jetbrains.annotations.Nullable;

/** A structure component supplying execution slots or parallelism without an IO storage.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public interface MachineCapacityPort extends MachineComponentTile {
    @Override default MachineComponent provideComponent() { return null; }

    interface Slots extends MachineCapacityPort {
        int threadCount();
        void bindOwner(@Nullable MachineControllerBlockEntity controller);
        @Override default ComponentClaimPolicy claimPolicy() { return ComponentClaimPolicy.SHARED_CAPACITY; }
    }

    interface Parallelism extends MachineCapacityPort {
        int currentParallelism();
    }
}
