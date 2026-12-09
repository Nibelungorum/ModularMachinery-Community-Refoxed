package cn.howxu.mmcr;

import net.neoforged.neoforge.transfer.item.ItemResource;
import cn.howxu.mmcr.api.capability.storage.ResourceStorage;
import cn.howxu.mmcr.internal.runtime.FactoryRuntime;
import net.minecraft.world.item.ItemStack;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.HolderLookup;
import net.minecraft.util.ProblemReporter;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.TagValueInput;
import cn.howxu.mmcr.RecipeGameTestSteps;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.runtime.CraftingRuntime;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import java.util.ArrayList;
import java.util.List;

/** Admission and duplicate-Post observations for controller-backed GameTests.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class RecipeGameTestSteps {
    private RecipeGameTestSteps() {}

    /** Fresh block entities receive onLoad at the start of the next world BE phase, before recipe deadlines. */
    public static void afterLoad(GameTestHelper helper, MachineControllerBlockEntity controller, Runnable scenario) {
        helper.runAfterDelay(1, () -> {
            helper.assertTrue(controller.isLoadedRecipeOwner(helper.getLevel()) && controller.currentStructureSnapshot().formed(),
                    "The placed controller is loaded and formed before funding this scenario");
            scenario.run();
        });
    }

    public static void expectCandidate(GameTestHelper helper, CraftingRuntime runtime, MachineRecipe recipe,
                                       long maximum, boolean paid) {
        var receipts = new ArrayList<Boolean>();
        runtime.submitCandidate(recipe, maximum, null, () -> true, receipts::add);
        helper.assertTrue(receipts.equals(List.of(paid)), "Candidate " + recipe.id() + " expected payment=" + paid
                + ", receipts=" + receipts + ", failure=" + runtime.failure());
    }

    /** The block below a transport fixture is its local one-shot admission switch.
     * A closed switch cannot pause an already funded process, nor affect another controller. */
    public static boolean admissionClosed(ServerLevel level, BlockPos controller) {
        return level.getBlockState(controller.below()).is(Blocks.LAPIS_BLOCK);
    }

    public static void setAdmissionClosed(CraftingRuntime runtime, boolean closed) {
        var owner = runtime.controller();
        owner.getLevel().setBlockAndUpdate(owner.getBlockPos().below(), (closed ? Blocks.LAPIS_BLOCK : Blocks.AIR).defaultBlockState());
    }

    public static void singleBatchCandidate(GameTestHelper helper, CraftingRuntime runtime, MachineRecipe recipe,
                                            long maximum, boolean paid) {
        setAdmissionClosed(runtime, false);
        expectCandidate(helper, runtime, recipe, maximum, paid);
        setAdmissionClosed(runtime, true);
    }

    public static void post(GameTestHelper helper) {
        LevelTickFireEvents.onLevelTick(new LevelTickEvent.Post(() -> true, helper.getLevel()));
    }


    public static void setItem(ResourceStorage<ItemResource> storage, int slot, ItemStack stack, long count) {
        try (var tx = Transaction.openRoot()) {
            var old = storage.resource(slot);
            if (old != null && !old.isEmpty()) storage.extract(slot, old, storage.amount(slot), tx);
            if (count > 0 && storage.insert(slot, ItemResource.of(stack), count, tx) != count)
                throw new AssertionError("Item fixture did not fit in slot " + slot);
            tx.commit();
        }
    }

    public static ItemStack stack(ResourceStorage<ItemResource> storage, int slot) {
        var item = storage.resource(slot);
        return item == null ? ItemStack.EMPTY : item.toStack((int) Math.min(Integer.MAX_VALUE, storage.amount(slot)));
    }

    public static long forceExtract(ResourceStorage<ItemResource> storage, int slot, long count, boolean simulate) {
        try (var tx = Transaction.openRoot()) {
            var item = storage.resource(slot);
            long moved = item == null ? 0 : storage.extract(slot, item, count, tx);
            if (!simulate) tx.commit();
            return moved;
        }
    }

    public static long forceInsert(ResourceStorage<ItemResource> storage, int slot, ItemStack stack, long count, boolean simulate) {
        try (var tx = Transaction.openRoot()) {
            long moved = storage.insert(slot, ItemResource.of(stack), count, tx);
            if (!simulate) tx.commit();
            return moved;
        }
    }

    public static ItemStack extractItem(ResourceStorage<ItemResource> storage, int slot, int count, boolean simulate) {
        var item = storage.resource(slot);
        return item == null ? ItemStack.EMPTY : item.toStack((int) forceExtract(storage, slot, count, simulate));
    }

    public static ItemStack insertItem(ResourceStorage<ItemResource> storage, int slot, ItemStack stack, boolean simulate) {
        int moved = (int) forceInsert(storage, slot, stack, stack.getCount(), simulate);
        return stack.copyWithCount(stack.getCount() - moved);
    }

    public static void save(CraftingRuntime lane, CompoundTag tag, HolderLookup.Provider registries) {
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, registries);
        lane.save(output);
        tag.merge(output.buildResult());
    }

    public static void save(FactoryRuntime factory, CompoundTag tag, HolderLookup.Provider registries) {
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, registries);
        factory.save(output);
        tag.merge(output.buildResult());
    }

    public static ValueInput input(CompoundTag tag, HolderLookup.Provider registries) {
        return TagValueInput.create(ProblemReporter.DISCARDING, registries, tag);
    }
}
