package cn.howxu.mmcr.compat.appliedenergistics2.loaded.storage;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.MEStorage;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.GenericStack;
import appeng.helpers.externalstorage.GenericStackInv;
import appeng.helpers.patternprovider.PatternProviderReturnInventory;
import cn.howxu.mmcr.mixin.compat.appliedenergistics2.GenericStackInvAccessor;
import cn.howxu.mmcr.internal.recipe.PlanningReadScope;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Native return slots followed by 256 hidden, long-sized overflow slots.
 * AE2 retains ownership of network injection, persistence and crafting settlement.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class PatternReturnInventory extends PatternProviderReturnInventory {
    private static final int OVERFLOW_SLOTS = 256;
    private final int nativeSlots;

    public PatternReturnInventory(Runnable listener) {
        super(listener);
        nativeSlots = size();
        ((GenericStackInvAccessor) (Object) this).mmcr$setStacks(Arrays.copyOf(stacks, nativeSlots + OVERFLOW_SLOTS));
    }

    /** The generic limit must not clamp hidden slots to the item's physical stack size. */
    @Override
    public long getMaxAmount(AEKey key) {
        return Long.MAX_VALUE;
    }

    public static long slotCapacity(GenericStackInv inventory, int slot, @Nullable AEKey key, AEKeyType type) {
        if (inventory instanceof PatternReturnInventory returns) return returns.slotCapacity(slot, key, type);
        return key == null ? inventory.getCapacity(type) : inventory.getMaxAmount(key);
    }

    private long slotCapacity(int slot, @Nullable AEKey key, AEKeyType type) {
        long maximum = slot < nativeSlots
                ? key == null ? super.getCapacity(type) : super.getMaxAmount(key)
                : Long.MAX_VALUE;
        if (key == null) return maximum;
        long remaining = keyBudget(key);
        if (remaining >= 0L) return Math.min(maximum, remaining + (key.equals(getKey(slot)) ? getAmount(slot) : 0L));
        // Preserve the excluding-this-slot limit for over-budget legacy data.
        long budget = Long.MAX_VALUE;
        for (int index = 0; index < size(); index++) {
            if (index != slot && key.equals(getKey(index))) {
                budget -= Math.min(budget, getAmount(index));
            }
        }
        return Math.min(maximum, budget);
    }

    public long remainingCapacity(AEKey key) {
        return Math.max(0L, keyBudget(key));
    }

    private long keyBudget(AEKey key) {
        // AE2 drains its backing array directly between insertion callbacks.
        return canInsert() ? PlanningReadScope.read(this, key, this::scanBudget) : scanBudget(key);
    }

    private long scanBudget(AEKey key) {
        long remaining = Long.MAX_VALUE;
        for (GenericStack stack : stacks) {
            if (stack == null || !key.equals(stack.what())) continue;
            if (stack.amount() < 0 || stack.amount() > remaining) return -1L;
            remaining -= stack.amount();
        }
        return remaining;
    }

    @Override
    public void setStack(int slot, @Nullable GenericStack stack) {
        if (stack != null) {
            if (stack.amount() < 0L) throw new IllegalArgumentException("Pattern return amount must be non-negative");
            long amount = Math.min(stack.amount(), slotCapacity(slot, stack.what(), stack.what().getType()));
            stack = amount == 0L ? null : new GenericStack(stack.what(), amount);
        }
        PlanningReadScope.invalidate(this);
        super.setStack(slot, stack);
    }

    @Override public void clear() {
        PlanningReadScope.invalidate(this);
        super.clear();
    }

    @Override public void readFromTag(ValueInput.ValueInputList input) {
        PlanningReadScope.invalidate(this);
        super.readFromTag(input);
        PlanningReadScope.invalidate(this);
    }

    @Override protected void revertToSnapshot(GenericStack[] snapshot) {
        // NeoForge rollback restores AE2's backing array without calling setStack.
        PlanningReadScope.invalidate(this);
        super.revertToSnapshot(snapshot);
    }

    @Override public boolean injectIntoNetwork(MEStorage storage, IActionSource source, Consumer<GenericStack> callback) {
        PlanningReadScope.invalidate(this);
        return super.injectIntoNetwork(storage, source, callback);
    }

    @Override
    public long insert(int slot, AEKey key, long amount, Actionable mode) {
        Objects.requireNonNull(key, "key");
        if (amount < 0L) throw new IllegalArgumentException("Pattern return amount must be non-negative");
        if (!canInsert() || !isAllowedIn(slot, key)) return 0L;
        AEKey current = getKey(slot);
        if (current != null && !current.equals(key)) return 0L;
        long currentAmount = getAmount(slot);
        long maximum = slotCapacity(slot, key, key.getType());
        long inserted = Math.min(amount, Math.max(0L, maximum - currentAmount));
        if (inserted > 0L && mode == Actionable.MODULATE) {
            setStack(slot, new GenericStack(key, currentAmount + inserted));
        }
        return inserted;
    }

    @Override
    public long insert(AEKey key, long amount, Actionable mode, IActionSource source) {
        if (amount < 0L) throw new IllegalArgumentException("Pattern return amount must be non-negative");
        try (var ignored = PlanningReadScope.openIfAbsent()) {
            return super.insert(key, Math.min(amount, remainingCapacity(key)), mode, source);
        }
    }

    @Override
    public void addDrops(List<ItemStack> drops, Level level, BlockPos pos) {
        // These inventories only belong to MMCR's two pattern hosts. Their block loot carries
        // every return slot in BLOCK_ENTITY_DATA; the native drop path must not own it too.
    }
}
