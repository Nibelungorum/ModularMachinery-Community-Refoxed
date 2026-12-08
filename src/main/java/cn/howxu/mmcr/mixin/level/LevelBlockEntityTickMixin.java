package cn.howxu.mmcr.mixin.level;

import cn.howxu.mmcr.internal.tile.StructureCheckSchedule;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * NeoForge loads fresh block entities inside this method, before it starts the actual tickers.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
@Mixin(Level.class)
public abstract class LevelBlockEntityTickMixin {
    @Inject(method = "tickBlockEntities", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/TickRateManager;runsNormally()Z"))
    private void mmcr$dispatchStructureChecks(CallbackInfo callback) {
        if ((Object) this instanceof ServerLevel level) StructureCheckSchedule.dispatchLevelTick(level);
    }
}
