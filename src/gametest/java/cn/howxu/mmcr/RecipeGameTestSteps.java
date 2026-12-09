package cn.howxu.mmcr;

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
}
