package cn.howxu.mmcr.compat.fluxnetworks;

import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import cn.howxu.mmcr.api.recipe.MachineIngredient;
import cn.howxu.mmcr.api.recipe.MachineOutput;
import cn.howxu.mmcr.api.recipe.ParallelTier;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.compat.appmek.CompatPatternCpuFixture;
import cn.howxu.mmcr.compat.fluxnetworks.loaded.FluxNetworkInputBlockEntity;
import cn.howxu.mmcr.internal.tile.ParallelControllerBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;

import java.util.List;

import static cn.howxu.mmcr.compat.fluxnetworks.FluxNetworksGameTestFixtures.*;

/** @author HowXu {@literal <dev@howxu.cn>} */
public final class FluxPatternGameTest {
    public static void coldStart(GameTestHelper helper) {
        var iron = AEItemKey.of(Items.IRON_INGOT);
        var gold = AEItemKey.of(Items.GOLD_INGOT);
        var fixture = new CompatPatternCpuFixture(helper, "flux_pattern_cold_start", "ae2_me_pattern_interface", ParallelTier.PLUS,
                List.of(MachineRequirement.fromInput(new MachineIngredient.ItemIngredient(Ingredient.of(Items.IRON_INGOT), 1)),
                        new EnergyRequirement(10L), MachineRequirement.itemOutput(new ItemStack(Items.GOLD_INGOT))),
                List.of(new MachineOutput.ItemOutput(new ItemStack(Items.GOLD_INGOT), 1F)), FluxNetworksIds.INPUT);
        helper.<ParallelControllerBlockEntity>getBlockEntity(new BlockPos(0, 0, 1)).setCurrentParallelism(9);
        // The fixture's counting wrapper intentionally hides bulk dispatch. Publish the real provider instead.
        fixture.host.getMainNode().addService(ICraftingProvider.class, fixture.host.getLogic());
        fixture.host.getLogic().getPatternInv().setItemDirect(0, PatternDetailsHelper.encodeProcessingPattern(
                List.of(new GenericStack(iron, 1)), List.of(new GenericStack(gold, 1))));
        fixture.storage.setStack(0, new GenericStack(iron, 2));
        FluxNetworkInputBlockEntity point = helper.getBlockEntity(new BlockPos(2, 0, 0));
        point.getTransferHandler().setLimit(100L);
        var network = createNetwork(helper, player(helper));
        var supply = storage(helper, STORAGE, 500L);
        fixture.ready().thenExecute(() -> {
            connectAndCycle(supply, network);
            connectAndCycle(point, network);
        }).thenWaitUntil(() -> helper.assertTrue(fixture.grid().getCraftingService().isCraftable(gold), "Pattern published"))
                .thenExecute(() -> fixture.begin(gold, 2)).thenWaitUntil(fixture::awaitPlan).thenExecute(fixture::submit)
                .thenWaitUntil(() -> helper.assertTrue(fixture.dispatch() == 1, "Cold Point permits the first CPU delivery"))
                .thenExecute(() -> {
                    helper.assertTrue(fixture.cpu().getWaitingFor(gold) == 2 && fixture.cpu().getStored(iron) == 0
                                    && point.getTransferBuffer() == 0 && supply.getTransferBuffer() == 500,
                            "One bulk delivery transfers both inputs without debiting Flux during the quote");
                    fixture.cpu().setJobSuspended(false);
                }).thenWaitUntil(() -> {
                    helper.assertTrue(fixture.host.hostedPatterns().isEmpty(),
                            "Delivered inputs await start: point=" + point.getTransferBuffer() + ", supply=" + supply.getTransferBuffer()
                                    + ", crafting=" + fixture.controller.runtimeSnapshot().crafting());
                    helper.assertTrue(!fixture.cpu().hasJob() && fixture.stored(gold) == 2,
                            "CPU awaits output: waiting=" + fixture.cpu().getWaitingFor(gold) + ", stored=" + fixture.stored(gold)
                                    + ", crafting=" + fixture.controller.runtimeSnapshot().crafting());
                }).thenExecute(() -> {
                    // The Point may still hold unused energy prefetched for a subsequent batch.
                    helper.assertTrue(point.getTransferHandler().availableForPrefetch() == point.getTransferBuffer()
                                    && supply.getTransferBuffer() + point.getTransferBuffer() == 420,
                            "Expected one 2 x 4 ticks x 10 FE debit: point=" + point.getTransferBuffer()
                                    + ", reserved=" + point.getTransferHandler().reserved() + ", supply=" + supply.getTransferBuffer());
                    closeNetwork(network);
                }).thenSucceed();
    }
}
