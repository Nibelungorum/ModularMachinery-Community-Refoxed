package cn.howxu.mmcr.mixin.level;

import cn.howxu.mmcr.internal.tile.DirectSignalWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observe only committed block changes, independent of UPDATE_NEIGHBORS.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
@Mixin(ServerLevel.class)
public abstract class ServerLevelSignalChangeMixin {
    @Inject(method = "updatePOIOnBlockStateChange", at = @At("RETURN"))
    private void mmcr$signalNeighbors(BlockPos pos, BlockState previous, BlockState current, CallbackInfo info) {
        if (previous != current) DirectSignalWatch.stateChanged((ServerLevel) (Object) this, pos);
    }
}
