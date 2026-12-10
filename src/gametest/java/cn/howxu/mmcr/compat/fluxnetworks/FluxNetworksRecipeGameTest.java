package cn.howxu.mmcr.compat.fluxnetworks;

import cn.howxu.mmcr.RecipeGameTestSequence;
import static cn.howxu.mmcr.RecipeGameTestSteps.*;

import cn.howxu.mmcr.LegacyContracts;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.facet.RecipeEnergyPrefetchFacet;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.recipe.CraftingContext;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.MachineRecipeBuilder;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.internal.recipe.AsyncRequirementPlanner;
import cn.howxu.mmcr.internal.recipe.EffectiveRecipeSet;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.compat.fluxnetworks.loaded.FluxNetworkInputBlockEntity;
import cn.howxu.mmcr.internal.runtime.CraftingRuntime;
import cn.howxu.mmcr.internal.registration.MachineRecipeConverter;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import sonar.fluxnetworks.common.connection.FluxNetwork;
import sonar.fluxnetworks.common.device.TileFluxStorage;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static cn.howxu.mmcr.compat.fluxnetworks.FluxNetworksGameTestFixtures.*;

/** Whole-duration parallel prefetch and allocation recovery through the actual crafting runtime.
 * @author howxu <dev@howxu.cn>
 */
public final class FluxNetworksRecipeGameTest {
    public static final ResourceLocation MACHINE_ID = MMCR.id("fluxnetworks_test_machine");
    public static final ResourceLocation RECIPE_ID = MMCR.id("fluxnetworks_test_recipe");
    public static final ResourceLocation OUTPUT_RECIPE_ID = MMCR.id("fluxnetworks_test_output");
    public static final ResourceLocation HIGH_BUDGET_RECIPE_ID = MMCR.id("fluxnetworks_test_high_budget");

    private static void withLoadedRig(GameTestHelper helper, Consumer<MachineRig> scenario) {
        var rig = machine(helper);
        setAdmissionClosed(runtime(rig.controller()).craftingRuntime(), true);
        form(helper, rig.controller());
        afterLoad(helper, rig.controller(), () -> scenario.accept(rig));
    }

    public void prefetchAndConsumeOnce(GameTestHelper helper) {
        withLoadedRig(helper, rig -> checkPrefetch(helper, rig));
    }

    private void checkPrefetch(GameTestHelper helper, MachineRig rig) {
        FluxNetwork network = createNetwork(helper, player(helper));
        TileFluxStorage supply = storage(helper, STORAGE, 500L);
        connectAndCycle(supply, network);
        connectAndCycle(rig.input(), network);
        connectAndCycle(rig.output(), network);
        var runtime = runtime(rig.controller()).craftingRuntime();
        MachineRecipe recipe = recipe(helper, RECIPE_ID);
        singleBatchCandidate(helper, runtime, recipe, 2, false);
        rig.input().getTransferHandler().onCycleStart();
        helper.assertTrue(!runtime.active() && rig.input().getTransferBuffer() == 0L
                        && rig.input().getTransferHandler().getRequest() == 100L
                        && rig.input().getTransferHandler().reserved() == 0L && supply.getTransferBuffer() == 500L,
                "Failed start publishes the entire 10 FE/t x 5 duration x 2 parallel budget, without committing anything");
        singleBatchCandidate(helper, runtime, recipe, 2, false);
        network.onEndServerTick();
        helper.assertTrue(supply.getTransferBuffer() == 400L && rig.input().getTransferBuffer() == 100L,
                "Repeated failed candidates publish one demand; actual native Storage supplies only 100 FE");
        singleBatchCandidate(helper, runtime, recipe, 2, true);
        helper.assertTrue(runtime.active() && runtime.parallelism() == 2
                        && rig.input().getTransferHandler().reserved() == 100L && rig.input().getTransferBuffer() == 100L,
                "Retry reserves the arrived whole-duration parallel budget without consuming it at start");
        // Only this Point stops accepting new transfers. The paid allocation must last five real ticks on its own.
        rig.input().getTransferHandler().setLimit(0L);
        var sequence = new RecipeGameTestSequence(helper, () -> { rig.controller().invalidateFormedStructure(); closeNetwork(network); });
        for (int tick = 1; tick <= 5; tick++) {
            long remaining = 100L - 20L * tick;
            sequence.after(1, () -> {
                singleBatchCandidate(helper, runtime, recipe, 2, false);
                helper.assertTrue(rig.input().getTransferBuffer() == remaining && rig.input().getTransferHandler().reserved() == remaining
                                && supply.getTransferBuffer() == 400L, "Expected remaining " + remaining + " from one native budget: " + balances(rig, supply));
            });
        }
        sequence.after(0, () -> {
        helper.assertTrue(runtime.finishPending() && rig.input().getTransferBuffer() == 0L
                        && rig.input().getTransferHandler().reserved() == 0L,
                "Five recipe settlements conserve the single 100 FE native prefetch");
        });
        sequence.after(1, () -> {
        post(helper);
        helper.assertTrue(!runtime.active() && supply.getTransferBuffer() == 400L,
                "Completion and repeated idle calls never consume energy twice");

        var simulation = new CraftingContext(rig.output().capabilitySnapshot()).planRequirements(
                List.of(new EnergyRequirement(RecipeModifier.IOType.OUTPUT, 10L)), 2, Map.of());
        helper.assertTrue(simulation.successful() && rig.output().getTransferBuffer() == 0L
                        && supply.getTransferBuffer() == 400L,
                "Actual Plug output admission planning is side-effect free and uses the native Storage's request limiter");
        singleBatchCandidate(helper, runtime, recipe(helper, OUTPUT_RECIPE_ID), 2, true);
        helper.assertTrue(runtime.active() && runtime.parallelism() == 2 && rig.output().getTransferBuffer() == 0L,
                "Output-only recipe start produces nothing in advance");
        });
        for (int tick = 1; tick <= 5; tick++) {
            long stored = 400L + 20L * tick;
            sequence.after(1, () -> {
                helper.assertTrue(rig.output().getTransferBuffer() == 20L, "Each paid tick commits one parallel rate to the Plug");
                network.onEndServerTick();
                helper.assertTrue(rig.output().getTransferBuffer() == 0 && supply.getTransferBuffer() == stored,
                        "Native cycle drains exactly one committed rate");
            });
        }
        sequence.after(1, () -> {
        post(helper);
        network.onEndServerTick();
        helper.assertTrue(!runtime.active() && supply.getTransferBuffer() == 500L,
                "Parallel output completes once and restores exactly 100 FE to the native network");

            sequence.succeed();
        });
    }

    public void restoreAndCancelWithoutSecondDebit(GameTestHelper helper) {
        withLoadedRig(helper, rig -> checkRestoreAndCancel(helper, rig));
    }

    private void checkRestoreAndCancel(GameTestHelper helper, MachineRig rig) {
        ServerPlayer owner = player(helper);
        FluxNetwork network = createNetwork(helper, owner);
        rig.input().getTransferHandler().setLimit(1000L);
        TileFluxStorage supply = storage(helper, STORAGE, 500L);
        connectAndCycle(supply, network);
        connectAndCycle(rig.input(), network);
        connectAndCycle(rig.output(), network);
        var original = runtime(rig.controller()).craftingRuntime();
        MachineRecipe recipe = recipe(helper, RECIPE_ID);
        warmAndStart(helper, original, recipe, 2, network);
        String key = rig.input().capabilitySnapshot().facets(RecipeEnergyPrefetchFacet.class).getFirst().reservationKey();
        // Keep the next budget at the source until after the saved owner is rebound.
        rig.input().getTransferHandler().setLimit(0L);
        class State {
            MachineRig loaded;
            CraftingRuntime restored;
            FluxNetworkInputBlockEntity input;
            long paid;
            MachineRig pasted;
            FluxNetworkInputBlockEntity pastedInput;
            CraftingRuntime pastedRuntime;
        }
        var state = new State();
        var sequence = new RecipeGameTestSequence(helper, () -> closeNetwork(network));
        sequence.after(1, () -> {
            helper.assertTrue(rig.input().getTransferBuffer() == 80L && rig.input().getTransferHandler().reserved() == 80L,
                    "One real settlement consumes 20 FE before saving the active allocation: " + balances(rig, supply));
            CompoundTag savedRuntime = new CompoundTag();
            original.save(savedRuntime, helper.getLevel().registryAccess());
            var allocations = savedRuntime.getCompound("recipe").getCompound("data")
                    .getList("prefetched_energy_allocations", Tag.TAG_COMPOUND);
            helper.assertTrue(allocations.size() == 1 && allocations.getCompound(0).getString("key").equals(key)
                            && allocations.getCompound(0).getLong("amount") == 80L,
                    "Actual runtime serializes one dimension/position-keyed remaining Flux allocation");
            rig.input().getTransferHandler().setLimit(1000L);
            CompoundTag savedPort = rig.input().saveWithFullMetadata(helper.getLevel().registryAccess());
            CompoundTag savedController = rig.controller().saveWithFullMetadata(helper.getLevel().registryAccess());
            state.loaded = reloadMachine(helper, rig, savedController, savedPort, network, true);
        });
        sequence.until(() -> helper.assertTrue(state.loaded.controller().runtimeRestorationComplete(),
                "Loaded controller has bound both real Flux ports"));
        sequence.after(0, () -> {
            state.input = state.loaded.input();
            state.restored = runtime(state.loaded.controller()).craftingRuntime();
            network.onEndServerTick();
            helper.assertTrue(state.restored.active() && state.restored.parallelism() == 2 && state.restored.tickCount() == 1
                            && state.input.getTransferBuffer() == 180L && state.input.getTransferHandler().reserved() == 80L
                            && supply.getTransferBuffer() == 300L
                            && state.input.getNetwork() == network && network.getConnectionByPos(state.input.getGlobalPos()) == state.input,
                    "Rebind remaining allocation and prefetch one next batch: " + balances(state.loaded, supply)
                            + ", active=" + state.restored.active() + ", failure=" + state.restored.failure());
            var old = LegacyContracts.load("flux");
            old.getCompound("recipe").getCompound("data").getList("prefetched_energy_allocations", Tag.TAG_COMPOUND)
                    .getCompound(0).putString("key", key); // same endpoint, relocated GameTest arena
            state.restored.load(old, state.loaded.controller().resourceDomain(), helper.getLevel().registryAccess());
            state.restored.rebindCurrentVersions();
            singleBatchCandidate(helper, state.restored, recipe, 2, false);
            network.onEndServerTick();
            helper.assertTrue(state.restored.active() && state.input.getTransferBuffer() == 180L
                            && state.input.getTransferHandler().reserved() == 80L && supply.getTransferBuffer() == 300L,
                    "Repeated load and active start remain idempotent against actual native supply");
        });
        sequence.after(1, () -> {
            helper.assertTrue(state.input.getTransferBuffer() == 160L && state.input.getTransferHandler().reserved() == 60L,
                    "Restored allocation consumes only the next parallel settlement from the reloaded local buffer");
            state.restored.invalidate();
            tickDevice(state.input);
            network.onEndServerTick();
            helper.assertTrue(!state.restored.active() && state.input.getTransferHandler().reserved() == 0L
                            && state.input.getTransferBuffer() == 0L && supply.getTransferBuffer() == 460L,
                    "Cancellation returns both unused allocation and next-batch energy to their native source");
            warmAndStart(helper, state.restored, recipe, 1, network);
            helper.assertTrue(state.restored.active() && state.input.getTransferHandler().reserved() == 50L,
                    "Next actual recipe obtains its whole-duration single batch from the refunded network");
        });
        sequence.after(5, () -> {
            helper.assertTrue(state.restored.finishPending(), "Whole single batch is paid");
        });
        sequence.after(1, () -> {
            helper.assertTrue(!state.restored.active(), "The single admitted batch finishes");
            network.onEndServerTick();
            helper.assertTrue(state.input.getTransferBuffer() == 50L && state.input.getTransferHandler().reserved() == 0L
                            && supply.getTransferBuffer() == 360L,
                    "Completion consumes exactly 50 FE and retains one next-batch budget for continuation");

            warmAndStart(helper, state.restored, recipe, 2, network);
            state.paid = supply.getTransferBuffer();
            helper.assertTrue(state.input.getTransferBuffer() == 100L && state.input.getTransferHandler().reserved() == 100L
                            && state.paid == 310L,
                    "A new real parallel batch pays only its 50 FE shortfall");
            FluxNetworksDeviceGameTest.configure(state.loaded.output(), "live-settings", 29, 1000L, true);
            FluxNetworksDeviceGameTest.pasteFrom(helper, owner, state.loaded.output(), state.input);
            helper.assertTrue(state.restored.active() && state.input.getTransferBuffer() == 100L
                            && state.input.getTransferHandler().reserved() == 100L && state.input.getRawPriority() == 29
                            && state.input.getSurgeMode(),
                    "Settings-only native paste keeps the active runtime and its paid committed reservation intact");
            CompoundTag pastedPort = state.input.saveWithFullMetadata(helper.getLevel().registryAccess());
            CompoundTag pastedController = state.loaded.controller().saveWithFullMetadata(helper.getLevel().registryAccess());
            // Capture immediately after paste, with no cancel/restart workaround; only then simulate disk teardown.
            state.pasted = reloadMachine(helper, state.loaded, pastedController, pastedPort, network, false);
        });
        sequence.until(() -> helper.assertTrue(state.pasted.controller().runtimeRestorationComplete(),
                "Pasted settings are observed after the replacement onLoad"));
        sequence.after(0, () -> {
            state.pastedInput = state.pasted.input();
            state.pastedRuntime = runtime(state.pasted.controller()).craftingRuntime();
            network.onEndServerTick();
            helper.assertTrue(state.pastedRuntime.active() && state.pastedRuntime.tickCount() == 0
                            && state.pastedInput.getTransferBuffer() == 200L && state.pastedInput.getTransferHandler().reserved() == 100L
                            && state.pastedInput.getRawPriority() == 29 && state.pastedInput.getSurgeMode() && supply.getTransferBuffer() == state.paid - 100L,
                    "Direct post-paste save restores owner and settings, reserving once and warming one next batch");
        });
        sequence.after(1, () -> {
            helper.assertTrue(state.pastedRuntime.tickCount() == 1 && state.pastedInput.getTransferBuffer() == 180L
                            && state.pastedInput.getTransferHandler().reserved() == 80L && supply.getTransferBuffer() == state.paid - 100L,
                    "The restored post-paste runtime really settles its next 20 FE from the paid local reservation");
            state.pasted.controller().invalidateFormedStructure();
            tickDevice(state.pastedInput);
            network.onEndServerTick();
            helper.assertTrue(!state.pastedRuntime.active() && state.pastedInput.getTransferHandler().reserved() == 0L
                            && state.pastedInput.getTransferBuffer() == 0L && state.pastedInput.getTransferHandler().getRequest() == 0L
                            && supply.getTransferBuffer() == state.paid + 80L,
                    "Real controller teardown cancels reservations and refunds all unused energy without losing consumed energy");

            form(helper, state.pasted.controller());
            singleBatchCandidate(helper, state.pastedRuntime, recipe(helper, OUTPUT_RECIPE_ID), 2, true);
        });
        sequence.after(1, () -> {
            helper.assertTrue(state.pasted.output().getTransferBuffer() == 20L, "Real output runtime commits energy before teardown");
            state.pasted.controller().invalidateFormedStructure();
            helper.assertTrue(!state.pastedRuntime.active() && state.pasted.output().getTransferBuffer() == 20L,
                    "Unformation blocks new admission but preserves already-committed native Plug output");
            network.onEndServerTick();
            helper.assertTrue(state.pasted.output().getTransferBuffer() == 0L && supply.getTransferBuffer() == state.paid + 100L,
                    "Unformed Plug still drains committed output through the actual native network");

            sequence.succeed();
        });
    }

    public void failedLoadReleasesUnownedReservation(GameTestHelper helper) {
        withLoadedRig(helper, rig -> checkFailedLoad(helper, rig));
    }

    private void checkFailedLoad(GameTestHelper helper, MachineRig rig) {
        FluxNetwork network = createNetwork(helper, player(helper));
        rig.input().getTransferHandler().setLimit(1000L);
        TileFluxStorage supply = storage(helper, STORAGE, 500L);
        connectAndCycle(supply, network);
        connectAndCycle(rig.input(), network);
        var runtime = runtime(rig.controller()).craftingRuntime();
        // A real prior definition shares the ID/pool but no longer matches the startup catalog's duration=5.
        MachineRecipe priorDefinition = MachineRecipeConverter.toRecipe(MachineRecipeBuilder.recipe(RECIPE_ID)
                .recipePool(MACHINE_ID).duration(4).parallelized(true).inputEnergy(10L).build(),
                Map.of(), Map.of());
        warmAndStart(helper, runtime, priorDefinition, 2, network);
        rig.input().getTransferHandler().setLimit(0L);
        class State {
            MachineRig loaded;
            CraftingRuntime restored;
            FluxNetworkInputBlockEntity input;
        }
        var state = new State();
        var sequence = new RecipeGameTestSequence(helper, () -> closeNetwork(network));
        sequence.after(1, () -> {
            helper.assertTrue(rig.input().getTransferBuffer() == 60L && rig.input().getTransferHandler().reserved() == 60L
                            && supply.getTransferBuffer() == 420L,
                    "Prior recipe version really pays 80 FE and settles 20 FE before its definition changes: " + balances(rig, supply));
            rig.input().getTransferHandler().setLimit(1000L);
            CompoundTag savedController = rig.controller().saveWithFullMetadata(helper.getLevel().registryAccess());
            CompoundTag savedPort = rig.input().saveWithFullMetadata(helper.getLevel().registryAccess());
            state.loaded = reloadMachine(helper, rig, savedController, savedPort, network, true);
        });
        sequence.until(() -> helper.assertTrue(state.loaded.controller().runtimeRestorationComplete(),
                "Stale owner is considered after topology restoration"));
        sequence.after(0, () -> {
            state.input = state.loaded.input();
            state.restored = runtime(state.loaded.controller()).craftingRuntime();
            helper.assertTrue(!state.restored.active() && state.restored.failure() != null
                            && state.restored.failure().reason().equals(BuiltinFailureReasons.RECIPE_LOAD),
                    "Reject the old saved definition: " + balances(state.loaded, supply) + ", active=" + state.restored.active()
                            + ", failure=" + state.restored.failure());
            tickDevice(state.input);
            network.onEndServerTick();
            helper.assertTrue(state.input.getTransferHandler().reserved() == 0L && state.input.getTransferBuffer() == 0L,
                    "Actual load rejects the stale definition and refunds its now-ownerless reservation");
            helper.assertTrue(supply.getTransferBuffer() == 480L, "Failed owner restore returns paid energy without replacing consumed energy");
            warmAndStart(helper, state.restored, recipe(helper, RECIPE_ID), 1, network);
            helper.assertTrue(state.restored.active() && state.input.getTransferHandler().reserved() == 50L,
                    "A current recipe reserves its whole budget from the recovered source network");
        });
        sequence.after(5, () -> {
            helper.assertTrue(state.restored.finishPending(), "The funded batch reaches its paid boundary");
        });
        sequence.after(1, () -> {
            helper.assertTrue(!state.restored.active(), "The single funded batch is complete");
            network.onEndServerTick();
            helper.assertTrue(state.input.getTransferBuffer() == 50L && state.input.getTransferHandler().reserved() == 0L
                            && supply.getTransferBuffer() == 380L,
                    "Recovery consumes exactly its local budget and leaves one unreserved continuation batch");
            state.restored.stopEnergyPrefetch();
            tickDevice(state.input);
            network.onEndServerTick();
            helper.assertTrue(state.input.getTransferBuffer() == 0L && supply.getTransferBuffer() == 430L,
                    "Confirmed idle refunds continuation energy, conserving both recipes' actual consumption");

            sequence.succeed();
        });
    }

    public void successfulCandidateRetractsFailedWarmup(GameTestHelper helper) {
        withLoadedRig(helper, rig -> checkRetractedWarmup(helper, rig));
    }

    private void checkRetractedWarmup(GameTestHelper helper, MachineRig rig) {
        FluxNetwork network = createNetwork(helper, player(helper));
        rig.input().getTransferHandler().setLimit(200L);
        TileFluxStorage supply = storage(helper, STORAGE, 500L);
        connectAndCycle(supply, network);
        connectAndCycle(rig.input(), network);
        rig.input().getTransferHandler().requestWarmup(100L);
        network.onEndServerTick();
        helper.assertTrue(rig.input().getTransferBuffer() == 100L && supply.getTransferBuffer() == 400L,
                "The Point holds a real reusable budget while another 100 FE of same-tick limit remains available");
        MachineRecipe high = recipe(helper, HIGH_BUDGET_RECIPE_ID);
        MachineRecipe low = recipe(helper, RECIPE_ID);
        var snapshot = rig.controller().currentRuntimeSnapshot();
        var capabilities = rig.controller().componentRuntime().capabilities();
        var search = AsyncRequirementPlanner.captureRecipeSearch(snapshot, List.of(high, low), 1, capabilities,
                List.of(), RecipeRegistry.catalogForPool(MACHINE_ID).version(), new EffectiveRecipeSet.Cache());
        var cursor = search.newPlanner();
        var expensive = search.result(cursor.advance(1)).matches().getFirst();
        helper.assertTrue(expensive.recipe() == high && rig.input().getTransferHandler().reserved() == 0,
                "Material search returns the high candidate without reserving or reading FE");
        var runtime = runtime(rig.controller()).craftingRuntime();
        singleBatchCandidate(helper, runtime, expensive.recipe(), 2, false);
        rig.input().getTransferHandler().onCycleStart();
        helper.assertTrue(rig.input().getTransferHandler().getRequest() == 100L && rig.input().getTransferHandler().reserved() == 0,
                "Actual high-budget payment refuses and publishes its missing 100 FE");
        var selected = search.result(cursor.advance(1)).matches().getFirst();
        helper.assertTrue(selected.recipe() == low, "The same search cursor returns the low candidate");
        singleBatchCandidate(helper, runtime, selected.recipe(), 2, true);
        helper.assertTrue(runtime.active() && runtime.parallelism() == 2
                        && rig.input().getTransferHandler().reserved() == 100L,
                "Low-budget activation owns exactly the arrived local whole-duration budget");
        network.onEndServerTick();
        helper.assertTrue(rig.input().getTransferHandler().getRequest() == 0L
                        && rig.input().getTransferBuffer() == 200L && supply.getTransferBuffer() == 300L,
                "Successful activation replaces failed-candidate hints with exactly one next-batch allocation");
        var sequence = new RecipeGameTestSequence(helper, () -> closeNetwork(network));
        sequence.after(1, () -> {
            network.onEndServerTick();
            helper.assertTrue(rig.input().getTransferBuffer() == 180L && rig.input().getTransferHandler().reserved() == 80L
                            && supply.getTransferBuffer() == 300L,
                    "Actual settlement consumes 20 FE while retaining only the selected recipe's next batch");

            sequence.succeed();
        });
    }

    private static String balances(MachineRig rig, TileFluxStorage supply) {
        return "point=" + rig.input().getTransferBuffer() + ", reserved=" + rig.input().getTransferHandler().reserved()
                + ", supply=" + supply.getTransferBuffer() + ", plug=" + rig.output().getTransferBuffer()
                + ", progress=" + runtime(rig.controller()).craftingRuntime().tickCount();
    }

    private static MachineRecipe recipe(GameTestHelper helper, ResourceLocation id) {
        MachineRecipe recipe = RecipeRegistry.getRecipe(id);
        helper.assertTrue(recipe != null, "Flux recipe fixture was registered by startup lifecycle: " + id);
        return recipe;
    }

    private static void warmAndStart(GameTestHelper helper, CraftingRuntime runtime, MachineRecipe recipe,
                                     int parallelism, FluxNetwork network) {
        setAdmissionClosed(runtime, false);
        var receipts = new java.util.ArrayList<Boolean>();
        runtime.submitCandidate(recipe, parallelism, null, () -> true, receipts::add);
        helper.assertTrue(receipts.size() == 1, "Uncontested Flux candidate resolves synchronously");
        if (!receipts.getFirst()) {
            network.onEndServerTick();
            singleBatchCandidate(helper, runtime, recipe, parallelism, true);
        }
        setAdmissionClosed(runtime, true);
        helper.assertTrue(runtime.active() && runtime.parallelism() == parallelism,
                "Explicit native cycle supplies the whole budget before the actual runtime admits the batch: recipe="
                        + recipe.id() + " failure=" + runtime.failure() + " ledger=" + runtime.ledger().state());
    }


}
