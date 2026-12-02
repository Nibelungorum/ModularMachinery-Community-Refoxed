package cn.howxu.mmcr.mixin.compat.appliedenergistics2;

import appeng.helpers.patternprovider.PatternProviderLogic;
import appeng.helpers.patternprovider.PatternProviderLogicHost;
import appeng.helpers.patternprovider.PatternProviderReturnInventory;
import appeng.api.implementations.blockentities.ICraftingMachine;
import appeng.api.crafting.IPatternDetails;
import appeng.api.config.LockCraftingMode;
import cn.howxu.mmcr.api.compat.appliedenergistics2.BulkPatternProvider;
import cn.howxu.mmcr.compat.appliedenergistics2.loaded.BulkPatternProviderSource;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.Nullable;
import java.util.Set;
import cn.howxu.mmcr.compat.appliedenergistics2.loaded.storage.PatternReturnInventory;
import cn.howxu.mmcr.compat.appliedenergistics2.loaded.tile.PatternInterfaceHost;
import cn.howxu.mmcr.compat.appliedenergistics2.loaded.tile.PatternInterfaceBlockEntity;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * Propagates native pattern return-inventory drains to the MMCR pattern host.
 *
 * @author howxu <dev@howxu.cn>
 */
@Mixin(PatternProviderLogic.class)
public abstract class PatternProviderLogicMixin implements BulkPatternProviderSource {
    @Shadow
    @Final
    private PatternProviderLogicHost host;

    @Shadow
    @Final
    private List<IPatternDetails> patterns;

    @Shadow public abstract boolean isBusy();
    @Shadow public abstract LockCraftingMode getCraftingLockedReason();
    @Shadow private Set<Direction> getActiveSides() { throw new AssertionError(); }

    @Override
    public @Nullable BulkPatternProvider mmcr$bulkPatternProvider() {
        if (!(host instanceof PatternInterfaceBlockEntity owner)) return null;
        return (pattern, inputs, max) -> {
            if (!(owner.getLevel() instanceof ServerLevel level) || !level.getServer().isSameThread()
                    || !owner.hostedOnline() || !patterns.contains(pattern) || isBusy()
                    || getCraftingLockedReason() != LockCraftingMode.NONE || getActiveSides().isEmpty()) return 0;
            return owner.craftingMachine().suggestPatternCopies(pattern, inputs, max);
        };
    }

    @Inject(method = "updatePatterns", at = @At(value = "INVOKE",
            target = "Lappeng/api/networking/crafting/ICraftingProvider;requestUpdate(Lappeng/api/networking/IManagedGridNode;)V"))
    private void mmcr$syncHostedDefinitions(CallbackInfo callback) {
        if (host instanceof PatternInterfaceBlockEntity patternHost) patternHost.syncHostedPatterns(patterns);
    }

    @Unique
    private long[] mmcr$returnInventoryAmounts = new long[0];

    @WrapOperation(method = "<init>(Lappeng/api/networking/IManagedGridNode;Lappeng/helpers/patternprovider/PatternProviderLogicHost;I)V",
            at = @At(value = "NEW", target = "(Ljava/lang/Runnable;)Lappeng/helpers/patternprovider/PatternProviderReturnInventory;"))
    private PatternProviderReturnInventory mmcr$createReturnInventory(Runnable listener,
                                                                      Operation<PatternProviderReturnInventory> original) {
        return host instanceof PatternInterfaceHost ? new PatternReturnInventory(listener) : original.call(listener);
    }

    @WrapOperation(method = "clearContent", at = @At(value = "INVOKE",
            target = "Lappeng/helpers/patternprovider/PatternProviderReturnInventory;clear()V"))
    private void mmcr$preserveCarrierReturns(PatternProviderReturnInventory inventory, Operation<Void> original) {
        // Clearing transient native patterns/sendList must not erase the block carrier's material owner.
        if (!(host instanceof PatternInterfaceHost)) original.call(inventory);
    }

    @Inject(method = "doWork", at = @At("HEAD"))
    private void mmcr$recordReturnInventoryAmount(CallbackInfoReturnable<Boolean> callback) {
        if (host instanceof PatternInterfaceHost) {
            PatternProviderLogic logic = (PatternProviderLogic) (Object) this;
            if (mmcr$returnInventoryAmounts.length != logic.getReturnInv().size()) {
                mmcr$returnInventoryAmounts = new long[logic.getReturnInv().size()];
            }
            for (int slot = 0; slot < mmcr$returnInventoryAmounts.length; slot++) {
                mmcr$returnInventoryAmounts[slot] = logic.getReturnInv().getAmount(slot);
            }
        }
    }

    @Inject(method = "doWork", at = @At("RETURN"))
    private void mmcr$notifyReturnInventoryDrain(CallbackInfoReturnable<Boolean> callback) {
        if (host instanceof PatternInterfaceHost patternHost
                && mmcr$returnInventoryDrained()) {
            patternHost.onNativeReturnInventoryDrained();
        }
    }

    @Unique
    private boolean mmcr$returnInventoryDrained() {
        PatternProviderLogic logic = (PatternProviderLogic) (Object) this;
        if (mmcr$returnInventoryAmounts.length != logic.getReturnInv().size()) return false;
        for (int slot = 0; slot < mmcr$returnInventoryAmounts.length; slot++) {
            if (logic.getReturnInv().getAmount(slot) < mmcr$returnInventoryAmounts[slot]) return true;
        }
        return false;
    }

    @WrapOperation(method = "pushPattern", at = @At(value = "INVOKE",
            target = "Lappeng/api/implementations/blockentities/ICraftingMachine;of(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;)Lappeng/api/implementations/blockentities/ICraftingMachine;"))
    private ICraftingMachine mmcr$findCraftingMachine(Level level, BlockPos pos, Direction side,
                                                      Operation<ICraftingMachine> original) {
        return host instanceof PatternInterfaceHost patternHost
                ? patternHost.craftingMachine()
                : original.call(level, pos, side);
    }
}
