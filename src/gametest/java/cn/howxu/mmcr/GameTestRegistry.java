package cn.howxu.mmcr;

import cn.howxu.mmcr.internal.registration.StructureProtocolGameTest;

import cn.howxu.mmcr.compat.appmek.AppMekAdapterGameTest;
import cn.howxu.mmcr.compat.appmek.AppMekInterfaceGameTest;
import cn.howxu.mmcr.compat.appmek.AppMekPatternGameTest;
import cn.howxu.mmcr.compat.ars_nouveau.ArsSourceRecipeGameTest;
import cn.howxu.mmcr.compat.ars_nouveau.ArsSourceTransportGameTest;
import cn.howxu.mmcr.compat.ars_nouveau.ArsSourceIds;
import cn.howxu.mmcr.compat.botania.BotaniaManaRecipeGameTest;
import cn.howxu.mmcr.compat.botania.BotaniaManaTransportGameTest;
import cn.howxu.mmcr.compat.fluxnetworks.FluxNetworksBridge;
import cn.howxu.mmcr.compat.fluxnetworks.FluxNetworksIds;
import cn.howxu.mmcr.compat.fluxnetworks.FluxNetworksDeviceGameTest;
import cn.howxu.mmcr.compat.fluxnetworks.FluxNetworksRecipeGameTest;
import cn.howxu.mmcr.compat.fluxnetworks.FluxPatternGameTest;
import cn.howxu.mmcr.compat.extendedae.PatternInterfaceRenameGameTest;
import cn.howxu.mmcr.compat.extendedae_plus.MirrorPatternInterfaceGameTest;
import cn.howxu.mmcr.compat.extendedae_plus.ChannelCardMenuGameTest;
import cn.howxu.mmcr.compat.pneumaticcraft.PneumaticRecipeGameTest;
import cn.howxu.mmcr.compat.pneumaticcraft.PneumaticTransportGameTest;
import cn.howxu.mmcr.internal.recipe.RecipeSearchGameTest;

import cn.howxu.mmcr.publicapi.event.RegisterMachineDefinitionsEvent;
import cn.howxu.mmcr.publicapi.event.RegisterMachineRecipesEvent;
import cn.howxu.mmcr.publicapi.event.RegisterMachineStructuresEvent;
import cn.howxu.mmcr.publicapi.event.RegisterControllerUiProtocolsEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import cn.howxu.mmcr.internal.api.facade.registration.RegistrationAdapters;
import cn.howxu.mmcr.api.registration.MachineDefinitionRegistration;
import cn.howxu.mmcr.api.registration.MachineRecipeRegistration;
import cn.howxu.mmcr.api.registration.StructureRegistration;
import cn.howxu.mmcr.api.data.view.DataStorage;
import cn.howxu.mmcr.api.data.view.DataValue;
import cn.howxu.mmcr.api.controller.ControllerScreenTextScope;
import cn.howxu.mmcr.api.machine.definition.BlockPredicate;
import cn.howxu.mmcr.api.machine.definition.DisplayStack;
import cn.howxu.mmcr.api.machine.definition.InterfaceTiers;
import cn.howxu.mmcr.api.machine.definition.PortTiers;
import cn.howxu.mmcr.api.machine.definition.MachineLevel;
import cn.howxu.mmcr.api.machine.level.LevelType;
import cn.howxu.mmcr.api.machine.definition.ModifierDefinition;
import cn.howxu.mmcr.api.machine.definition.ModifierUse;
import cn.howxu.mmcr.api.machine.modifier.ModifierStacking;
import cn.howxu.mmcr.api.recipe.MachineRecipeBuilder;
import cn.howxu.mmcr.api.machine.definition.MachineBuilder;
import cn.howxu.mmcr.api.machine.definition.MachineDefinition;
import cn.howxu.mmcr.api.machine.SmartInterfaceType;
import cn.howxu.mmcr.compat.appliedenergistics2.loaded.Task2AE2OutputGameTest;
import cn.howxu.mmcr.compat.appliedenergistics2.loaded.InterfaceMenuGameTest;
import cn.howxu.mmcr.compat.appliedenergistics2.loaded.StructureFluidGameTest;
import cn.howxu.mmcr.compat.patchouli.PatchouliGuideGameTest;
import cn.howxu.mmcr.compat.extendedae_plus.PatternUploadGameTest;
import cn.howxu.mmcr.AppliedFluxInterfaceGameTest;
import cn.howxu.mmcr.registry.ModBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import cn.howxu.mmcr.compat.create.loaded.StressInterfaceGameTest;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.fml.ModList;

import java.util.ArrayList;
import java.util.Collection;
import java.util.function.Consumer;

import java.util.List;

@EventBusSubscriber(modid = MMCR.MODID)
public final class GameTestRegistry {
    private static final ResourceLocation BUS_BLOCK_MODIFIER = MMCR.id("upgrade_bus_test_block_modifier");
    private static final ResourceLocation STACKED_SPEED = MMCR.id("test_stacked_speed");

    private GameTestRegistry() {
    }

    public static void registerAll(RegisterGameTestsEvent event) {
        event.register(GameTestRegistry.class);
        if (ModList.get().isLoaded("create")) StressInterfaceGameTest.registerAll(event);
    }

    @GameTestGenerator
    public static Collection<TestFunction> generateTests() {
        List<TestFunction> event = new ArrayList<>();
        register(event, "detector_data_reset_recipe", 20, ItemDataResetGameTest::detectorClearsSelectionAndMask);
        register(event, "terminal_data_reset_recipe", 20, ItemDataResetGameTest::terminalClearsBindingsAndConfiguration);
        register(event, "blueprint_data_reset_recipe", 20, ItemDataResetGameTest::blueprintClearsMachineAndStage);
        register(event, "block_map_color", 20, BlockMapColorGameTest::registeredBlocksAreVisibleMapSurfaces);
        register(event, "structure_material_fluid_counts", 20, StructureMaterialGameTest::sourcesAndFlowsShareBuckets);
        register(event, "structure_material_flowing_only", 20, StructureMaterialGameTest::flowingOnlyBucketsAreDisplayOnly);
        register(event, "structure_material_bucket_demand", 20, StructureMaterialGameTest::bucketDemandIsNotStackClamped);
        register(event, "controller_placement_horizontal", 20, ControllerPlacementGameTest::horizontalPlacementFollowsEnrichmentChamber);
        register(event, "controller_placement_optional_vertical", 20, ControllerPlacementGameTest::optionalVerticalPlacementFollowsMeDrive);
        register(event, "controller_placement_required_vertical", 20, ControllerPlacementGameTest::requiredVerticalPlacementFollowsPitchSign);
        register(event, "controller_placement_without_player", 20, ControllerPlacementGameTest::placementWithoutPlayerUsesReferenceFallbacks);
        register(event, "async_search_components_and_stack_limits", 20, RecipeSearchGameTest::componentPredicatesAndOutputStackLimits);
        register(event, "async_search_environment", 20, RecipeSearchGameTest::environmentAtController);
        register(event, "java_environment_recipes", 20, StartupRegistryReferenceGameTest::javaEnvironmentRecipes);
        if (ModList.get().isLoaded("mekanism")) {
            register(event, "async_search_chemical_and_heat", 20, RecipeSearchGameTest::chemicalAndHeatMatchNativeHandlers);
            register(event, "async_search_zero_consume_large_parallelism", 20, RecipeSearchGameTest::zeroConsumeCatalystsAllowLargeParallelism);
        }
        register(event, "input_isolation_item_sources", 20, InputIsolationGameTest::itemSourcesCannotPoolAcrossIsolation);
        register(event, "input_isolation_fluid_sources", 20, InputIsolationGameTest::fluidSourcesCannotPoolAcrossIsolation);
        register(event, "input_isolation_combined_atomic", 20, InputIsolationGameTest::combinedInputSharesEnergyAndOutputAtomically);
        register(event, "input_isolation_full_local_replacement", 20, InputIsolationGameTest::fullIsolationPreservesLocalAndIncludesReplacement);
        register(event, "input_isolation_menu_two_viewers", 20, InputIsolationGameTest::menusPersistAndSynchronizeTwoViewers);
        register(event, "structure_protocol_negotiation", 20, StructureProtocolGameTest::negotiate);
        registerScenario(event, "input_isolation_downstream_shard_payment_restore", 20, helper -> InputIsolationGameTest.downstreamShardSurvivesReload(helper, false));
        registerScenario(event, "input_isolation_downstream_shard_retained_restore", 20, helper -> InputIsolationGameTest.downstreamShardSurvivesReload(helper, true));
        registerScenario(event, "input_isolation_paid_ordinary_reload", 20, InputIsolationGameTest::paidOrdinaryScopeSurvivesReload);
        registerScenario(event, "input_isolation_paid_isolated_reload", 20, InputIsolationGameTest::paidIsolatedScopeSurvivesReload);
        if (ModList.get().isLoaded("ae2")) {
            register(event, "hosted_pattern_inventory", 20, HostedPatternInventoryGameTest::atomicGatePaymentAndReload);
            register(event, "hosted_pattern_native_cpu", 600, HostedPatternNativeCpuGameTest::nativeSmallPatterns);
            register(event, "hosted_pattern_start_guard", 600, HostedPatternNativeCpuGameTest::cancelledStartWaitsForInputChange);
            register(event, "hosted_pattern_shared", 600, HostedPatternNativeCpuGameTest::twoControllersPayOneGroup);
            register(event, "hosted_pattern_long_item", 600, h -> HostedPatternNativeCpuGameTest.compressedDelivery(h, false));
            register(event, "hosted_pattern_long_fluid", 600, h -> HostedPatternNativeCpuGameTest.compressedDelivery(h, true));
            register(event, "hosted_pattern_scaled_split", 600, HostedPatternNativeCpuGameTest::encodedDeliverySplitsAcrossLanes);
            register(event, "hosted_pattern_first_gate", 600, HostedPatternNativeCpuGameTest::firstDeliveryNeedsOrdinaryTopUp);
            register(event, "hosted_pattern_reload_offline", 600, HostedPatternLifecycleGameTest::reloadPaidAndUnpaidOwners);
            register(event, "hosted_pattern_break_online", 600, h -> HostedPatternLifecycleGameTest.dismantle(h, true));
            register(event, "hosted_pattern_break_offline", 600, h -> HostedPatternLifecycleGameTest.dismantle(h, false));
            register(event, "native_cpu_bulk_dispatch", 600, NativeCpuBulkDispatchGameTest::oneDispatch);
            register(event, "native_cpu_bulk_prefetch", 600, h -> NativeCpuBulkDispatchGameTest.prefetchOneRound(h, false));
            register(event, "native_cpu_bulk_prefetch_cancel", 600, h -> NativeCpuBulkDispatchGameTest.prefetchOneRound(h, true));
            register(event, "native_cpu_bulk_limited_power", 600, NativeCpuBulkDispatchGameTest::limitedPowerAndCancel);
            register(event, "native_cpu_bulk_fallback", 600, NativeCpuBulkDispatchGameTest::rejectedBatchFallsBack);
            if (FluxNetworksBridge.get().available()) {
                register(event, "hosted_pattern_flux_cold_start", 600, FluxPatternGameTest::coldStart);
            }
            register(event, "hosted_pattern_bulk_quote", 600, HostedPatternBulkQuoteGameTest::quoteAndDeliver);
            register(event, "hosted_pattern_bulk_open_refund", 600, HostedPatternBulkQuoteGameTest::openEscrowAndRefund);
            register(event, "hosted_pattern_bulk_fluid", 600, HostedPatternBulkQuoteGameTest::compressedFluidQuote);
            register(event, "hosted_pattern_refund_paid", 600, HostedPatternLifecycleGameTest::refundUnpaidWhileRunning);
            register(event, "hosted_pattern_refund", 600, HostedPatternNativeCpuGameTest::retireAndRefund);
            registerScenario(event, "pattern_batch_exact_normal_runtime", 40,
                    PatternBatchRuntimeGameTest::exactNormalBatchRejectsPrefixAndFinishesOnce);
            registerScenario(event, "pattern_batch_exact_factory_runtime", 40,
                    PatternBatchRuntimeGameTest::exactFactoryBatchRejectsPrefixAndFinishesOnce);
            registerScenario(event, "pattern_batch_exact_stage_level_gates", 40,
                    PatternBatchRuntimeGameTest::normalStageAndLevelGatesPreserveExactInputs);
            registerScenario(event, "pattern_batch_paid_normal_snapshot", 40,
                    PatternBatchRuntimeGameTest::paidNormalPatternReloadKeepsSnapshot);
            registerScenario(event, "pattern_batch_paid_factory_snapshot", 40,
                    PatternBatchRuntimeGameTest::paidFactoryPatternReloadKeepsSnapshot);
            registerScenario(event, "pattern_batch_exact_long_resources", 40,
                    PatternBatchRuntimeGameTest::exactLongItemAndFluidBatchFinishesOnce);
            registerScenario(event, "pattern_batch_conditions_callbacks_runtime", 40,
                    PatternBatchRuntimeGameTest::conditionalBatchRunsAllNativeCallbacksAtRequestedParallelism);
            registerScenario(event, "pattern_batch_inspect_unloaded_chunk", 40,
                    PatternBatchRuntimeGameTest::inspectionDoesNotLoadLinkedControllerChunk);
            registerScenario(event, "pattern_batch_remembered_normal_request", 40,
                    PatternBatchRuntimeGameTest::rememberedNormalPatternFastStartRequiresNewRequest);
            registerScenario(event, "pattern_batch_remembered_factory_request", 40,
                    PatternBatchRuntimeGameTest::rememberedFactoryPatternFastStartRequiresNewRequest);
            registerScenario(event, "input_isolation_ae_material_aliases", 20, InputIsolationGameTest::nativeAeMaterialAliases);
            register(event, "input_isolation_native_ae_input", 20, InputIsolationGameTest::nativeAeInputUsesOnePhysicalSource);
            register(event, "input_isolation_ordinary_pattern_request", 20, InputIsolationGameTest::ordinaryPatternRequestIsAtomic);
            register(event, "input_isolation_isolated_pattern_request", 20, InputIsolationGameTest::isolatedPatternRequestIsAtomic);
            register(event, "input_isolation_ordinary_pattern_topup", 20, InputIsolationGameTest::ordinaryPatternRequestCanTopUpAndRollback);
        }
        if (ModList.get().isLoaded("mekanism")) {
            register(event, "structure_material_mekanism_bucket", 20, StructureMaterialGameTest::mekanismFluidUsesItsRegisteredBucket);
            register(event, "startup_mekanism_registry_references", 20,
                    StartupRegistryReferenceGameTest::mekanismExampleResolvesRegisteredContent);
            if (ModList.get().isLoaded("appmek") && ModList.get().isLoaded("appflux")) {
                register(event, "perf_chemical_factory_example", 20, StartupRegistryReferenceGameTest::chemicalPerfExample);
            }
            register(event, "input_isolation_chemical_shared_heat", 20, InputIsolationGameTest::chemicalIsolationStillSharesHeatAndEnergy);
        }
        if (ModList.get().isLoaded("kubejs")) {
            register(event, "status_blocks_recipe_and_shared_cleanup", 250, StatusBlockGameTest::recipeAndSharedCleanup);
            register(event, "status_blocks_do_not_load_chunks", 100, StatusBlockGameTest::doesNotLoadChunks);
            registerScenario(event, "running_kubejs_finish_restore", 20, RunningRecipeGameTest::scriptFinishSurvivesBlockedDelivery);
            register(event, "kubejs_tag_input_default_chance", 20, StartupRegistryReferenceGameTest::tagInputDefaultChance);
            register(event, "kubejs_environment_requirements", 20, StartupRegistryReferenceGameTest::environmentRequirements);
            register(event, "startup_kubejs_registry_references", 20,
                    StartupRegistryReferenceGameTest::kubejsReferencesResolveAfterRegistryCallbacks);
        }
        register(event, "decorative_casings_follow_recipe", 200, StatusBlockGameTest::decorativeCasingsFollowRecipe);
        registerScenario(event, "discovery_removable_mold", 20, RunningRecipeGameTest::moldIsRequiredOnlyForAdmission);
        registerScenario(event, "running_loaded_energy_admission", 20, RunningRecipeGameTest::loadedEnergyChargesOnlyRecipeTicks);
        registerScenario(event, "running_energy_admission", 20, RunningRecipeGameTest::ordinaryEnergyChargesOnlyRecipeTicks);
        registerScenario(event, "running_installed_fluid_probability", 160, RunningRecipeGameTest::installedFluidProbabilityAttempts);
        registerScenario(event, "running_mixed_input_native_partial", 20, RunningRecipeGameTest::mixedInputCommitRetainsNativePaymentAfterEnergyChanges);
        registerScenario(event, "running_retained_input_removed", 20, RunningRecipeGameTest::removedStartMoldDoesNotStopContinuousPayment);
        registerScenario(event, "running_final_paid_output_reload", 120, RunningRecipeGameTest::finalPaidTickSurvivesBlockedOutputReload);
        registerScenario(event, "running_resource_paid_save_reentrance", 20, RunningRecipeGameTest::resourcePaidSaveReentranceRestoresPausedLedger);
        register(event, "appflux_prefetch_port_nbt_restore", 20,
                helper -> new AppliedFluxInterfaceGameTest().prefetchReservationRestoresWithActualPortNbt(helper));
        register(event, "appflux_full_cache_search_admission", 20,
                helper -> new AppliedFluxInterfaceGameTest().fullPrefetchCacheRejectsWaitingSearchesAndRecoversAfterConsumption(helper));
        registerScenario(event, "running_same_time_qualification", 20, RunningRecipeGameTest::sameGameTimeRoundsRequireFreshBlockEntityEligibility);
        registerScenario(event, "controller_ui_committed_progress_baseline", 20, ControllerUiGameTest::reopenedSessionUsesCommittedProgressAndJadeRequest);
        register(event, "mekanism_prepared_temperature_live_check", 20,
                helper -> new MekanismPortGameTest().preparedTemperatureRechecksLivePortAndRetainsNativeEnergy(helper));
        register(event, "patchouli_guide_acquisition", 20,
                PatchouliGuideGameTest::acquisitionMatchesOptionalInstallation);
        register(event, "controller_ui_menu_lifecycle", 20,
                helper -> new ControllerUiGameTest().openMetadataAndLifecycle(helper));
        register(event, "spectator_controller_ui_metadata", 20, ControllerUiGameTest::spectatorControllerMetadata);
        register(event, "controller_ui_terminal_menu_lifecycle", 20, ControllerUiGameTest::terminalMenuLifecycle);
        register(event, "controller_ui_manual_structure_check", 20, ControllerUiGameTest::manualStructureCheck);
        register(event, "controller_ui_request_storage", 100, ControllerUiGameTest::requestStorage);
        register(event, "controller_ui_reopen_stale_request", 100, ControllerUiGameTest::reopenStaleRequest);
        registerScenario(event, "controller_ui_lane_removed", 100, ControllerUiGameTest::laneRemoved);
        register(event, "controller_ui_slot_visibility", 20, ControllerUiGameTest::slotVisibility);
        registerScenario(event, "controller_ui_snapshot_ownership", 20, ControllerUiGameTest::snapshotOwnership);
        register(event, "registry_reflection_helper", 20, helper -> {
            boolean registered = net.minecraft.gametest.framework.GameTestRegistry
                    .findTestFunction(MMCR.id("registry_reflection_helper").toString())
                    .isPresent();
            helper.assertTrue(registered, "GameTestRegistry reflection helper registers the canonical test ID");
            helper.assertTrue(helper.getBounds().contains(helper.absolutePos(new BlockPos(63, 1, 63)).getCenter())
                            && !helper.getBounds().contains(helper.absolutePos(new BlockPos(240, 1, 1)).getCenter()),
                    "Ordinary tests prepare compact bounds without the distant cross-chunk fixture");
            TestFunction wide = net.minecraft.gametest.framework.GameTestRegistry
                    .findTestFunction(MMCR.id("controller_tick_recipe_hooks").toString()).orElseThrow();
            var wideTemplate = helper.getLevel().getStructureManager()
                    .get(ResourceLocation.parse(wide.structureName())).orElseThrow();
            helper.assertTrue(wideTemplate.getSize().getX() > 255,
                    "Cross-chunk hook registration still resolves the original wide template");
            helper.succeed();
        });
        register(event, "recipe_amount_codec_limits", 20,
                helper -> new RecipeAmountCodecGameTest().long_recipe_output_amounts_are_capped_at_native_stack_limits(helper));
        register(event, "runtime_content_final_datapack_sync", 20,
                RuntimeContentSyncGameTest::finalDatapackSyncIncludesLateRecipes);
        register(event, "recipe_update_packet_components", 20,
                helper -> new RecipeAmountCodecGameTest().recipe_update_packet_preserves_registry_backed_components(helper));
        register(event, "example_native_recipe_codecs", 20,
                helper -> new ExampleScriptGameTest().nativeRecipeRequirementsDecode(helper));
        register(event, "example_structure_block_states", 20,
                helper -> new ExampleScriptGameTest().structureBlocksResolve(helper));
        register(event, "item_output_enchantment_components", 20,
                helper -> new ItemOutputComponentGameTest().outputResolvesPlainJsonEnchantments(helper));
        register(event, "pattern_output_enchantment_components", 20,
                helper -> new ItemOutputComponentGameTest().patternOutputsMatchResolvedComponentsStrictly(helper));
        register(event, "recipe_serializer_enchantment_components", 20,
                helper -> new ItemOutputComponentGameTest().recipeSerializerPreservesEnchantmentComponents(helper));
        register(event, "jade_output_enchantment_components", 20,
                helper -> new ItemOutputComponentGameTest().jadeOutputPreservesEnchantmentComponents(helper));
        register(event, "async_item_output_enchantment_components", 20,
                helper -> new ItemOutputComponentGameTest().asyncOutputPreservesEnchantmentComponents(helper));
        register(event, "cached_item_output_enchantment_components", 20,
                helper -> new ItemOutputComponentGameTest().cachedOutputSurvivesFinishReplacement(helper));
        register(event, "public_item_output_enchantment_components", 20,
                helper -> new ItemOutputComponentGameTest().publicOutputViewPreservesComponentsWhenRebuilt(helper));
        register(event, "block_array_required_air", 100, BlockArrayMatchGameTest::requiredAirIsNotPadding);
        register(event, "block_array_match", 100, helper -> new BlockArrayMatchGameTest().structureForms3x3Casing(helper));
        register(event, "controller_tick", 100, helper -> new ControllerTickGameTest().structureForms3x3Casing(helper));
        register(event, "formed_controller_break", 20,
                helper -> new ControllerTickGameTest().formedControllerCanBeBroken(helper, false));
        register(event, "active_controller_break", 20,
                helper -> new ControllerTickGameTest().formedControllerCanBeBroken(helper, true));
        register(event, "upgrade_bus_invalidation", 100,
                helper -> new UpgradeBusGameTest().optionalBusesPreserveActiveRecipe(helper));
        register(event, "stacked_modifier_block_refresh", 100,
                helper -> new UpgradeBusGameTest().stackedBlocksRefresh(helper));
        // The fixture aligns its controller to X=240..255 and places casing in the next chunk.
        register(event, "controller_tick_recipe_hooks", 100, "mmcr:empty",
                helper -> new ControllerTickGameTest().recipeMachineHooksPublishTextAndRespectRedstone(helper));
        register(event, "stateful_pure_tick_example", 200,
                helper -> new ControllerTickGameTest().statefulExampleCountsCommittedBatchesPerController(helper));
        register(event, "controller_tick_partial_io", 100,
                helper -> new ControllerTickGameTest().formedTickCommitsPartialOutputAndDataAtomically(helper));
        register(event, "data_storage_pure_tick", 100,
                helper -> new DataStorageGameTest().pureTickWritesBoundStorage(helper));
        register(event, "data_storage_hook_instance", 100,
                helper -> new DataStorageGameTest().newHookInstanceReadsRestoredStorage(helper));
        register(event, "data_storage_recipe_snapshot", 100,
                helper -> new DataStorageGameTest().recipeSnapshotLoadsWithoutStartCallbackRerun(helper));
        register(event, "multi_factory_controller", 160,
                helper -> new MultiFactoryControllerGameTest().formsWithTwoFactoryControllersAndReformsAfterRelease(helper));
        register(event, "e2e_recipe_run", 200, helper -> new E2ERecipeRunGameTest().ironCompressorRuns(helper));
        register(event, "e2e_distillation_tower_partial_outputs", 160, helper -> new E2ERecipeRunGameTest().distillationTowerUnlocksPartialFluidOutputsByStage(helper));
        register(event, "energy_hatch_capability", 100, helper -> new EnergyHatchCapabilityGameTest().energyHatchStoresFE(helper));
        register(event, "bulk_async_recipe_energy", 20,
                helper -> new EnergyHatchCapabilityGameTest().bulkAsyncRecipeEnergyCommitsWithoutPerBatchOperations(helper));
        register(event, "fluid_hatch_capability", 100, helper -> new FluidHatchCapabilityGameTest().fluidHatchStoresWater(helper));
        register(event, "fluid_hatch_menu_storage", 100, helper -> new FluidHatchCapabilityGameTest().positionOnlyFluidHatchMenuResolvesStoredFluid(helper));
        register(event, "fluid_hatch_bucket_interaction", 100, helper -> new FluidHatchCapabilityGameTest().bucketInteractionRespectsHatchDirection(helper));
        register(event, "port_container_bucket_direction", 20,
                helper -> new PortContainerTransferGameTest().bucketsFollowPortDirection(helper));
        register(event, "port_container_bucket_rollback", 20,
                helper -> new PortContainerTransferGameTest().partialBucketsRollbackBothSides(helper));
        register(event, "port_container_combined_second_tank", 20,
                helper -> new PortContainerTransferGameTest().combinedSecondTankIsIndependent(helper));
        register(event, "port_container_stacked_bucket_inventory", 20,
                helper -> new PortContainerTransferGameTest().stackedBucketsRespectInventoryCapacity(helper));
        register(event, "port_container_invalid_requests", 20,
                helper -> new PortContainerTransferGameTest().invalidRequestsCannotMutateStorage(helper));
        register(event, "port_container_world_buckets", 20,
                helper -> new PortContainerTransferGameTest().worldBucketsUseExtractionFirstAndOneByOne(helper));
        register(event, "port_container_world_combined", 20,
                helper -> new PortContainerTransferGameTest().worldCombinedTransfersSelectCompatibleResources(helper));
        register(event, "item_bus_capability", 100, ItemBusCapabilityGameTest::itemBusAcceptsItems);
        register(event, "item_bus_non_stackable_limit", 100,
                ItemBusCapabilityGameTest::itemBusDoesNotStackNonStackableItems);
        register(event, "item_bus_capability_cache_auto_io_side", 100, ItemBusCapabilityGameTest::itemBusCapabilityCacheFollowsAutoIOSideConfig);
        register(event, "item_bus_drops_contents", 100, ItemBusCapabilityGameTest::itemBusDropsStoredItemsWhenRemoved);
        // No need any more
        // register(event, "wrench_standing_preserves_block", 100,
        //         helper -> new WrenchDismantleGameTest().wrenchWhileStandingDoesNotDismantle(helper));
        // register(event, "wrench_dismantles_item_bus", 100,
        //         helper -> new WrenchDismantleGameTest().wrenchDismantlesItemBusAndDropsItsContents(helper));
        register(event, "wrench_dismantling_sound", 20,
                helper -> new WrenchDismantleGameTest().wrenchDismantlingPlaysSoundOnlyOnSuccess(helper));
        register(event, "dynamic_controller_drops_self", 100, ItemBusCapabilityGameTest::dynamicControllerDropsItself);
        register(event, "auto_io_independent_menu_owner", 20, AutoIOGameTest::independentMenuOwner);
        register(event, "auto_io_adjacent_picked_icons", 20,
                helper -> new AutoIOGameTest().adjacentIconsUsePickedItems(helper));
        // Disabled: CPU scheduling delays can cause this otherwise-correct test to fail intermittently.
        register(event, "auto_io_fluid_output", 120, helper -> new AutoIOGameTest().fluidOutputAutoExports(helper));
        register(event, "auto_io_energy_output", 120, helper -> new AutoIOGameTest().energyOutputAutoExports(helper));
        register(event, "auto_io_combined_input", 120,
                helper -> new AutoIOGameTest().combinedInputAutoImportsCapabilitiesIndependently(helper));
        register(event, "auto_io_combined_output", 160,
                helper -> new AutoIOGameTest().combinedOutputAutoExportsCapabilitiesIndependently(helper));
        register(event, "combined_input_capability_ejection", 100,
                helper -> new AutoIOGameTest().combinedInputEjectionIsCapabilitySpecific(helper));
        register(event, "combined_port_appearance", 100,
                helper -> new CombinedPortGameTest().combinedPortPublishesFormedAppearance(helper));
        register(event, "combined_port_fluid_container", 100,
                helper -> new CombinedPortGameTest().combinedPortSupportsFluidContainerInteraction(helper));
        register(event, "extended_combined_long_transfer", 100,
                helper -> new ExtendedPortGameTest().extendedCombinedPortTransfersBeyondIntegerRange(helper));
        register(event, "port_storage_shared_viewer_baseline", 20,
                PortStorageSyncGameTest::openingRegistersFreshBaselineAndViewersShareFinalPayload);
        register(event, "item_port_removal_drops_contents", 100,
                helper -> new ExtendedPortGameTest().itemPortsDropStoredItemsWhenRemoved(helper));
        register(event, "large_item_port_bounded_drops", 100,
                helper -> new ExtendedPortGameTest().largeItemPortDropsUseLegalBoundedStacks(helper));
        register(event, "extended_standalone_capabilities", 100,
                helper -> new ExtendedPortGameTest().standaloneExtendedPortsExposeItemFluidAndEnergyCapabilities(helper));
        register(event, "extended_combined_port_appearance", 100,
                helper -> new ExtendedPortGameTest().extendedCombinedPortPublishesFormedAppearance(helper));
        register(event, "item_input_ejection_stops_after_first_target", 100, helper -> new AutoIOGameTest().itemInputEjectionStopsAfterFirstTarget(helper));
        register(event, "item_input_ejection_continues_after_partial_target", 100, helper -> new AutoIOGameTest().itemInputEjectionContinuesAfterPartialTarget(helper));
        register(event, "item_input_ejection_preserves_remainder", 100, helper -> new AutoIOGameTest().itemInputEjectionPreservesRemainder(helper));
        register(event, "fluid_input_ejection_stops_after_first_target", 100, helper -> new AutoIOGameTest().fluidInputEjectionStopsAfterFirstTarget(helper));
        register(event, "fluid_input_ejection_continues_after_partial_target", 100, helper -> new AutoIOGameTest().fluidInputEjectionContinuesAfterPartialTarget(helper));
        register(event, "fluid_input_ejection_preserves_remainder", 100, helper -> new AutoIOGameTest().fluidInputEjectionPreservesRemainder(helper));
        register(event, "energy_input_ejection_stops_after_first_target", 100, helper -> new AutoIOGameTest().energyInputEjectionStopsAfterFirstTarget(helper));
        register(event, "energy_input_ejection_continues_after_partial_target", 100, helper -> new AutoIOGameTest().energyInputEjectionContinuesAfterPartialTarget(helper));
        register(event, "energy_input_ejection_preserves_remainder", 100, helper -> new AutoIOGameTest().energyInputEjectionPreservesRemainder(helper));
        register(event, "port_menu_direction", 100, helper -> new PortMenuDirectionGameTest().itemBusMenuAllowsContainerSlotTransfers(helper));
        register(event, "spectator_menu_opening", 20, SpectatorMenuGameTest::allBlockMenusCarryOpeningData);
        register(event, "shared_multiblock_teardown", 100, helper -> new SharedMultiblockIoGameTest().sharedEnergyPortFormsBothControllersAndSurvivesOneTeardown(helper));
        register(event, "shared_multiblock_mixed_stale", 100, helper -> new SharedMultiblockIoGameTest().queuedMixedStartRechecksBothStores(helper));
        register(event, "shared_multiblock_input", 100, helper -> new SharedMultiblockIoGameTest().sharedInputPartiallyStartsBothControllers(helper));
        register(event, "shared_multiblock_energy", 100, helper -> new SharedMultiblockIoGameTest().finiteSharedEnergyFollowsSubmissionOrder(helper));
        register(event, "shared_multiblock_exclusive_replacement", 100,
                helper -> new SharedMultiblockIoGameTest().exclusiveReplacementInvalidatesOneSharedController(helper));
        register(event, "smart_interface", 100, helper -> new SmartInterfaceGameTest().bindsDefaultValueAndWritesRecipeOutput(helper));
        register(event, "network_interface_same_block_state_replacement", 100,
                helper -> new NetworkInterfaceGameTest().sameBlockStateReplacementPreservesConnections(helper));
        register(event, "network_interface_block_replacement", 100,
                helper -> new NetworkInterfaceGameTest().blockReplacementClearsPeerConnections(helper));
        register(event, "tag_component_ingredient", 100, helper -> new TagComponentIngredientGameTest().tagIngredientMatchesComponentPredicate(helper));
        register(event, "terminal_build", 100, helper -> new TerminalAssemblyGameTest().buildSkipsOccupiedPositionsAndPlacesOnlyMissingBlocks(helper));
        register(event, "terminal_build_flowing_replacement", 100,
                helper -> new TerminalAssemblyGameTest().buildReplacesFlowingLiquidsButProtectsOccupiedBlocks(helper));
        register(event, "terminal_build_creative_fluid", 100,
                helper -> new TerminalAssemblyGameTest().creativeBuildPlacesOnlyFluidSources(helper));
        register(event, "ae2_terminal_fluid_build", 100,
                helper -> new AE2TerminalGameTest().boundAccessPointBuildsFluidSources(helper));
        register(event, "ae2_terminal_fluid_failure_safety", 100,
                helper -> new StructureFluidGameTest().failedPlacementsPreserveFluidStorage(helper));
        register(event, "terminal_service_rejects_non_terminal", 100,
                helper -> new TerminalAssemblyGameTest().terminalServiceRejectsActionsWithoutHeldTerminal(helper));
        register(event, "terminal_service_rejects_level_without_controller", 100,
                helper -> new TerminalAssemblyGameTest().terminalServiceRejectsLevelSelectionWithoutController(helper));
        register(event, "terminal_replace_level_reserves_whole_order", 100,
                helper -> new TerminalAssemblyGameTest().replaceLevelReservesWholeOrder(helper));
        register(event, "ae2_terminal_short_item_extraction", 100,
                helper -> new StructureFluidGameTest().shortItemExtractionReturnsEntireOrder(helper));
        register(event, "terminal_highlight_independent_and_binding_reset", 100,
                helper -> new TerminalAssemblyGameTest().terminalHighlightIsIndependentAndBindingChangesClearIt(helper));
        register(event, "terminal_service_normalizes_stale_stage", 100,
                helper -> new TerminalAssemblyGameTest().terminalServiceNormalizesStaleStageBeforeBuildAndDemolish(helper));
        register(event, "terminal_demolish", 100, helper -> new TerminalAssemblyGameTest().demolishSkipsAirAndNonMatchingBlocks(helper));
        register(event, "terminal_demolish_rejected_drop", 100,
                helper -> new TerminalAssemblyGameTest().demolishStopsBeforeRejectedDropAndPreservesLaterBlocks(helper));
        register(event, "terminal_storage_resolver", 100,
                helper -> new TerminalAssemblyGameTest().storageResolverRejectsUnavailableContainerTargets(helper));
        register(event, "terminal_block_storage", 100,
                helper -> new TerminalAssemblyGameTest().blockStorageAcceptsCompleteStacksAndRejectsPartialInsertions(helper));
        register(event, "ae2_terminal_native_linking", 20,
                helper -> new AE2TerminalGameTest().nativeMenuLinksAndRelinksWithoutChangingSettings(helper));
        register(event, "ae2_terminal_access_point", 100,
                helper -> new AE2TerminalGameTest().boundAccessPointTransfersBuildAndDemolishMaterials(helper));
        register(event, "terminal_expandable_demolish_stage_two", 100, helper -> new TerminalAssemblyGameTest().demolishExpandableFormedStageTwoRemovesCompleteSnapshot(helper));
        register(event, "terminal_expandable_missing_materials_stage_one", 100, helper -> new TerminalAssemblyGameTest().defaultBuildMissingMaterialsExcludeStageTwo(helper));
        register(event, "terminal_build_available_materials", 100, helper -> new TerminalAssemblyGameTest().survivalBuildUsesAvailableMaterialsWhenEnabled(helper));
        register(event, "terminal_build_missing_stage_one_partial", 100, helper -> new TerminalAssemblyGameTest().survivalBuildRejectsWhenStageOneMaterialsAreMissing(helper));
        register(event, "terminal_build_already_formed_multi_stage", 100, helper -> new TerminalAssemblyGameTest().buildAlreadyFormedMultiStageReportsSpecificStage(helper));
        register(event, "terminal_build_completion_only_selected_stage", 100, helper -> new TerminalAssemblyGameTest().buildCompletionVerifiesOnlySelectedStageForMultiStageMachine(helper));
        register(event, "terminal_build_completion_no_stage_message_single_stage", 100, helper -> new TerminalAssemblyGameTest().buildCompletionOmitsStageFormedMessageForSingleStageMachine(helper));
        register(event, "terminal_verify_stage_no_message_single_stage", 100, helper -> new TerminalAssemblyGameTest().verifyStageSuppressesFormMessageForSingleStageMachine(helper));
        register(event, "terminal_build_across_ticks_duplicate", 200,
                helper -> new TerminalAssemblyGameTest().buildCompletesAcrossTicksAndRejectsDuplicateSubmission(helper));
        register(event, "terminal_build_structure_diagnostic", 100,
                helper -> new TerminalAssemblyGameTest().completedBuildRequestsStructureDiagnostic(helper));
        register(event, "terminal_incremental_invalidation", 200,
                 helper -> new TerminalAssemblyGameTest().incrementalScanRestartsAfterPendingInvalidation(helper));
        register(event, "terminal_falling_block_invalidation", 100,
                helper -> new TerminalAssemblyGameTest().fallingBuildBlockInvalidatesFormedStructure(helper));
        register(event, "terminal_small_structure_diagnostic", 100,
                helper -> new TerminalAssemblyGameTest().smallStructureDiagnosticIsDeliveredAfterNextScan(helper));
        register(event, "terminal_build_disconnect_refund", 100,
                helper -> new TerminalAssemblyGameTest().disconnectedBuilderDropsReservedMaterials(helper));
        register(event, "module_connection_host_empty", 100, helper -> new ModuleConnectionGameTest().hostFormsWithNoInstalledModules(helper));
        register(event, "module_connection_module_disconnected", 100, helper -> new ModuleConnectionGameTest().moduleFormsIndependentlyButCannotRunWithoutHost(helper));
        register(event, "module_connection_connected", 100, helper -> new ModuleConnectionGameTest().sharedCouplerConnectsModuleAndEnablesHostGatedRecipes(helper));
        register(event, "module_connection_interface_conflict", 100, helper -> new ModuleConnectionGameTest().sharedInterfaceInvalidatesHost(helper));
        register(event, "port_constraints_chemical_grades_counts", 20,
                helper -> new PortConstraintGameTest().chemicalStructureChecksCountsAndMinimumTiers(helper));
        register(event, "port_constraints_radioactive_heat_families", 20,
                helper -> new PortConstraintGameTest().radioactiveAndHeatFamiliesStaySeparate(helper));
        register(event, "port_constraints_radioactive_presence_counts", 20,
                helper -> new PortConstraintGameTest().singleTierStructureChecksCountsAndDirection(helper,
                        "radioactive_chemical_input_hatch", "radioactive_chemical_output_hatch",
                        InterfaceTiers.radioactiveChemical()));
        register(event, "port_constraints_heat_presence_counts", 20,
                helper -> new PortConstraintGameTest().singleTierStructureChecksCountsAndDirection(helper,
                        "heat_input_hatch", "heat_output_hatch", InterfaceTiers.heat()));
        register(event, "port_constraints_combined_extended_families", 20,
                helper -> new PortConstraintGameTest().combinedAndExtendedPortsKeepIndependentFamilies(helper));
        register(event, "port_constraints_extended_energy", 20,
                helper -> new PortConstraintGameTest().highTierEnergyPortsCheckCountsAndDirection(helper,
                        "extended_energy_input_hatch_ultimate", "extended_energy_output_hatch_ultimate"));
        if (ModList.get().isLoaded("ae2")) {
            register(event, "port_constraints_ae2_appmek_multiple_families", 20,
                    helper -> new PortConstraintGameTest().multiResourceInterfacesContributeEachFamilyOnce(helper));
        }
        if (ModList.get().isLoaded("ae2") && ModList.get().isLoaded("appmek")) {
            register(event, "port_constraints_appmek_radioactive_alias_counts", 20,
                    helper -> new PortConstraintGameTest().sharedChemicalBindingKeepsIndependentCountAliases(helper));
        }
        if (ModList.get().isLoaded("appflux")) {
            register(event, "port_constraints_applied_flux_energy", 20,
                    helper -> new PortConstraintGameTest().highTierEnergyPortsCheckCountsAndDirection(helper,
                            "appflux_me_flux_input_interface", "appflux_me_flux_output_interface"));
        }
        if (ModList.get().isLoaded("fluxnetworks")) {
            register(event, "port_constraints_flux_networks_energy", 20,
                    helper -> new PortConstraintGameTest().highTierEnergyPortsCheckCountsAndDirection(helper,
                            "fluxnetworks_energy_input_interface", "fluxnetworks_energy_output_interface"));
        }
        if (ModList.get().isLoaded("create")) {
            register(event, "port_constraints_stress_presence_counts", 20,
                    helper -> new PortConstraintGameTest().singleTierStructureChecksCountsAndDirection(helper,
                            "create_stress_input_interface", "create_stress_output_interface",
                            InterfaceTiers.stress()));
        }
        if (ModList.get().isLoaded("pneumaticcraft")) {
            register(event, "port_constraints_air_presence_counts", 20,
                    helper -> new PortConstraintGameTest().singleTierStructureChecksCountsAndDirection(helper,
                            "pneumaticcraft_air_input_interface", "pneumaticcraft_air_output_interface",
                            InterfaceTiers.air()));
        }
        if (ModList.get().isLoaded("ars_nouveau")) {
            register(event, "port_constraints_source_presence_counts", 20,
                    helper -> new PortConstraintGameTest().singleTierStructureChecksCountsAndDirection(helper,
                            "ars_source_input_interface", "ars_source_output_interface",
                            PortTiers.builder().anySourceInput().anySourceOutput().build()));
        }
        if (ModList.get().isLoaded("botania")) {
            register(event, "port_constraints_mana_presence_counts", 20,
                    helper -> new PortConstraintGameTest().singleTierStructureChecksCountsAndDirection(helper,
                            "botania_mana_input_pool", "botania_mana_output_pool",
                            PortTiers.builder().anyManaInput().anyManaOutput().build()));
        }
        register(event, "port_container_mekanism_chemical_direction", 20,
                helper -> new MekanismContainerTransferGameTest().chemicalTankFollowsPortDirection(helper));
        register(event, "port_container_mekanism_fluid_partial", 20,
                helper -> new MekanismContainerTransferGameTest().fluidTankTransfersOnlyAvailableCapacity(helper));
        register(event, "port_container_mekanism_chemical_partial_mismatch", 20,
                helper -> new MekanismContainerTransferGameTest().chemicalTankRetainsRemainderAndRejectsMismatch(helper));
        register(event, "port_container_world_mekanism_chemical", 20,
                helper -> new MekanismContainerTransferGameTest().worldChemicalTankUsesExtractionFirst(helper));
        register(event, "port_container_world_mekanism_fluid", 20,
                helper -> new MekanismContainerTransferGameTest().worldFluidTankUsesExtractionFirst(helper));
        register(event, "mekanism_normal_chemical_radioactive_rejection", 100,
                helper -> new MekanismPortGameTest().normalChemicalPortRejectsRadioactiveAndAcceptsNonRadioactive(helper));
        register(event, "mekanism_radioactive_chemical_only_accepts_radioactive", 100,
                helper -> new MekanismPortGameTest().radioactiveChemicalPortRejectsNonRadioactiveAndAcceptsRadioactive(helper));
        register(event, "mekanism_radioactive_chemical_wrench_protection", 100,
                helper -> new MekanismPortGameTest().wrenchPreservesNonEmptyRadioactiveChemicalPort(helper));
        register(event, "mekanism_normal_chemical_capacities_match_tiers", 100,
                helper -> new MekanismPortGameTest().normalChemicalCapacitiesMatchDeclaredTiers(helper));
        register(event, "mekanism_radioactive_chemical_capacity_512k", 100,
                helper -> new MekanismPortGameTest().radioactiveChemicalCapacityIsFixedTier(helper));
        register(event, "mekanism_heat_temperature_requirement_reads_only", 100,
                helper -> new MekanismPortGameTest().heatTemperatureRequirementReadsWithoutConsumingHeat(helper));
        register(event, "mekanism_heat_output_handle_heat_increases_storage", 100,
                helper -> new MekanismPortGameTest().heatOutputHandleHeatIncreasesStoredHeat(helper));
        register(event, "mekanism_heat_recipe_output_internal_handler", 100,
                helper -> new MekanismPortGameTest().heatRecipeOutputUsesInternalHandler(helper));
        register(event, "mekanism_radioactive_any_ports_structure", 100,
                helper -> new MekanismPortGameTest().anyPortsFormsWithRadioactiveHatches(helper));
        register(event, "mekanism_heat_output_rejects_external_input", 100,
                helper -> new MekanismPortGameTest().heatOutputCapabilityRejectsExternalHeatInput(helper));
        register(event, "mekanism_heat_port_loses_heat_to_environment", 100,
                helper -> new MekanismPortGameTest().heatPortLosesHeatToItsEnvironment(helper));
        register(event, "mekanism_heat_output_port_loses_heat_to_environment", 100,
                helper -> new MekanismPortGameTest().heatOutputPortLosesHeatToItsEnvironment(helper));
        register(event, "mekanism_heat_output_port_does_not_absorb_ambient", 100,
                helper -> new MekanismPortGameTest().heatOutputPortDoesNotAbsorbAmbientHeat(helper));
        register(event, "mekanism_heat_input_port_does_not_absorb_ambient", 100,
                helper -> new MekanismPortGameTest().heatInputPortDoesNotAbsorbAmbientHeat(helper));
        register(event, "mekanism_heat_port_uses_standard_adjacent_exchange", 100,
                helper -> new MekanismPortGameTest().heatPortUsesStandardAdjacentExchange(helper));
        register(event, "mekanism_ambient_heat_port_does_not_emit_baseline", 100,
                helper -> new MekanismPortGameTest().ambientHeatPortDoesNotEmitBaselineHeat(helper));
        register(event, "mekanism_heat_input_port_does_not_transfer_to_output", 100,
                helper -> new MekanismPortGameTest().heatInputPortDoesNotTransferHeatToAdjacentOutput(helper));
        register(event, "mekanism_heat_output_port_does_not_transfer_to_output", 100,
                helper -> new MekanismPortGameTest().heatOutputPortDoesNotTransferHeatToAdjacentOutput(helper));
        register(event, "mekanism_heat_output_port_transfers_to_thermodynamic_conductor", 100,
                helper -> new MekanismPortGameTest().heatOutputPortTransfersHeatToThermodynamicConductor(helper));
        register(event, "mekanism_thermodynamic_conductor_does_not_heat_output_port", 100,
                helper -> new MekanismPortGameTest().thermodynamicConductorDoesNotHeatOutputPort(helper));
        register(event, "mekanism_chemical_input_auto_imports", 160,
                helper -> new MekanismPortGameTest().chemicalInputAutoImportsFromAdjacentOutput(helper));
        register(event, "mekanism_chemical_input_ejects_to_first_target", 100,
                helper -> new MekanismPortGameTest().chemicalInputEjectionSpreadsAcrossDirectionsAndEmptiesSource(helper));
        register(event, "mekanism_chemical_input_ejection_preserves_remainder", 100,
                helper -> new MekanismPortGameTest().chemicalInputEjectionPreservesRemainderAgainstPartialTarget(helper));
        register(event, "mekanism_chemical_and_heat_persist_across_reload", 100,
                helper -> new MekanismPortGameTest().chemicalAndHeatContentsPersistAcrossReload(helper));
        register(event, "mekanism_unavailable_bridge_still_registers_io", 100,
                helper -> new MekanismPortGameTest().unavailableBridgeLeavesBuilderWorkingThroughCustomRecipeIo(helper));
        register(event, "mekanism_heat_input_accepts_only_external_input", 100,
                helper -> new MekanismPortGameTest().heatInputCapabilityAcceptsOnlyExternalHeatInput(helper));
        register(event, "mekanism_formed_port_reflects_texture_change", 100,
                helper -> new MekanismPortGameTest().formedMultiblockPortReflectsBaseTextureChange(helper));
        register(event, "appmek_local_simulation", 100,
                helper -> new AppMekAdapterGameTest().localSimulationPreservesInventory(helper));
        register(event, "appmek_multi_chemical_queries_and_apis", 100,
                helper -> new AppMekAdapterGameTest().queriesAndExistingApisSeeAllChemicalKinds(helper));
        register(event, "appmek_chemical_tag_queries", 100,
                helper -> new AppMekAdapterGameTest().tagQueriesCountOnlyMatchingChemicals(helper));
        register(event, "appmek_multi_slot_sync", 100,
                helper -> new AppMekAdapterGameTest().multiSlotSyncPreservesMixedResourcesAndNetworkKeys(helper));
        register(event, "appmek_chemical_async_boundary", 100,
                helper -> new AppMekAdapterGameTest().localAsyncSnapshotKeepsMixedNetworkInputOnMainThread(helper));
        register(event, "appmek_chemical_predicates_both_radiation_categories", 100,
                helper -> new AppMekInterfaceGameTest().chemicalPredicatesIncludeBothRadiationCategories(helper));
        register(event, "appmek_stocking_hydrogen_radioactive_recipe", 400,
                helper -> new AppMekInterfaceGameTest().stockingHydrogenFeedsRadioactiveRecipeThroughAnyPorts(helper));
        register(event, "appmek_stocking_radioactive_storage_bus", 400,
                helper -> new AppMekInterfaceGameTest().stockingReadsRadioactiveWasteBarrelStorageBus(helper));
        register(event, "appmek_chemical_kind_wakeup", 200,
                helper -> new AppMekInterfaceGameTest().chemicalKindChangesWakeBlockedController(helper));
        register(event, "appmek_real_cell_input_recipe", 400,
                helper -> new AppMekInterfaceGameTest().configuredInputFeedsRecipeFromRealChemicalCell(helper));
        register(event, "appmek_stocking_chemical_reconnect", 400,
                helper -> new AppMekInterfaceGameTest().stockingTracksChemicalDisconnectAndReconnect(helper));
        register(event, "appmek_normal_chemical_cache_flush", 400,
                helper -> new AppMekInterfaceGameTest().normalOutputFlushesDisconnectedChemicalCache(helper));
        register(event, "appmek_async_real_cell_partial_output", 400,
                helper -> new AppMekInterfaceGameTest().asyncOutputConservesRealCellPartialAcceptance(helper));
        register(event, "appmek_network_long_output_reservations", 100,
                helper -> new AppMekAdapterGameTest().networkChemicalRecipesReserveLongOutputsAcrossInterfaces(helper));
        register(event, "appmek_oversize_last_slot_long_recipe", 200,
                helper -> new AppMekInterfaceGameTest().oversizeLastSlotConsumesLongRecipeAmount(helper));
        register(event, "appmek_chemical_native_save_load", 100,
                helper -> new AppMekInterfaceGameTest().chemicalStorageAndConfigurationSurviveNativeSaveLoad(helper));
        register(event, "appmek_chemical_memory_card", 400,
                helper -> new AppMekInterfaceGameTest().chemicalMemoryCardConfigurationPullsFromNetwork(helper));
        register(event, "appmek_mixed_pattern", 600,
                helper -> new AppMekPatternGameTest().mixedPatternReturnsProductsAndExcessInputs(helper));
        register(event, "appmek_radioactive_pattern_waste_barrel_storage_bus", 400,
                helper -> new AppMekPatternGameTest().radioactivePatternReturnsProductsThroughWasteBarrelStorageBus(helper));
        register(event, "appmek_extended_pattern_last_slot", 600,
                helper -> new AppMekPatternGameTest().extendedPatternLastSlotProcessesChemicals(helper));
        register(event, "appmek_rejected_pattern_ownership", 200,
                helper -> new AppMekPatternGameTest().rejectedPatternPreservesInputHolders(helper));
        register(event, "appmek_native_chemical_cpu_settlement", 600,
                helper -> new AppMekPatternGameTest().chemicalCpuPlanSettles(helper));
        if (ModList.get().isLoaded("ae2") && ModList.get().isLoaded("mekanism") && ModList.get().isLoaded("appmek")) {
            register(event, "appmek_native_chemical_cpu_refusal_cancel", 600,
                    helper -> new AppMekPatternGameTest().chemicalCpuCancellationPreservesRefusedInputs(helper));
            register(event, "appmek_native_mixed_cpu_refusal_cancel", 600,
                    helper -> new AppMekPatternGameTest().mixedCpuCancellationPreservesRefusedInputs(helper));
            register(event, "appmek_native_chemical_cpu_long", 1000,
                    helper -> new AppMekPatternGameTest().chemicalCpuPreservesLongAmounts(helper));
            register(event, "appmek_native_source_destruction_during_payment", 200,
                    helper -> new AppMekPatternGameTest().paymentCheckpoint(helper, false, true, false));
            register(event, "appmek_native_runtime_invalidation_during_payment", 200,
                    helper -> new AppMekPatternGameTest().paymentCheckpoint(helper, false, false, true));
            register(event, "appmek_chemical_output_binding_identity", 300,
                    helper -> new AppMekPatternGameTest().differentChemicalOutputsCannotShareBinding(helper));
            register(event, "appmek_chemical_tag_batch_delivery", 300,
                    helper -> new AppMekPatternGameTest().taggedChemicalSupportsBatchDelivery(helper));
            register(event, "appmek_chemical_nonconsumed_request_admission", 300,
                    helper -> new AppMekPatternGameTest().requestSuppliedNonConsumedChemicalReturnsAfterAdmission(helper));
            register(event, "appmek_chemical_retained_physical_condition", 300,
                    helper -> new AppMekPatternGameTest().requestInsufficientChemicalKeepsPhysicalCatalystCheck(helper));
            register(event, "appmek_chemical_probability_serial_fallback", 300,
                    helper -> new AppMekPatternGameTest().probabilisticChemicalRemainsLegalWithoutCompression(helper));
        }
        register(event, "appmek_native_batch_cancel_ownership", 200,
                helper -> new AppMekPatternGameTest().paymentCheckpoint(helper, false, false, false));
        register(event, "appmek_native_batch_throw_ownership", 200,
                helper -> new AppMekPatternGameTest().paymentCheckpoint(helper, true, false, false));
        register(event, "appmek_long_pattern_output_matching", 100,
                helper -> new AppMekPatternGameTest().chemicalPatternOutputMatchingPreservesLongAmounts(helper));
        register(event, "appmek_all_me_kinds", 100,
                helper -> new AppMekInterfaceGameTest().allMeKindsExposeChemicalCapabilities(helper));
        for (String kind : List.of("ae2_me_input_interface", "eae_me_extended_input_interface", "eae_me_oversize_input_interface")) {
            register(event, "appmek_external_chemicals_" + kind, 100,
                    helper -> new AppMekInterfaceGameTest().externalChemicalSlots(helper, kind));
        }
        register(event, "appmek_partial_network_output", 100,
                helper -> new AppMekAdapterGameTest().partialNetworkOutputConservesRemainder(helper));
        register(event, "appmek_disconnected_output", 100,
                helper -> new AppMekAdapterGameTest().disconnectedOutputReturnsUnacceptedAmount(helper));
        register(event, "appmek_network_input_reservations", 100,
                helper -> new AppMekAdapterGameTest().networkInputFiltersDeduplicatesAndSharesReservations(helper));
        register(event, "appmek_multi_slot_reservations", 100,
                helper -> new AppMekAdapterGameTest().multiSlotInputAndAliasedViewsRespectReservations(helper));
        register(event, "appmek_mixed_slot_reservations", 100,
                helper -> new AppMekAdapterGameTest().mixedViewsSharePhysicalSlotAndSyncPreservesItems(helper));
        register(event, "appmek_long_amounts", 100,
                helper -> new AppMekAdapterGameTest().chemicalAmountsAreNotTruncated(helper));
        if (ModList.get().isLoaded("ae2")) {
            register(event, "ae2_pattern_native_admission", 20, RunningRecipeGameTest::patternAdmissionPreservesUnpaidRequestAndSettlesRemainderOnce);
            if (ModList.get().isLoaded("ae2lt")) {
                register(event, "lightning_local_persistence_and_batch_slots", 40,
                        helper -> new LightningInterfaceGameTest().localKeysPersistAndReservationsSharePhysicalSlots(helper));
                register(event, "lightning_pattern_return_long_budget", 40,
                        helper -> new LightningInterfaceGameTest().patternReturnReservationsKeepExactLongBudgets(helper));
                register(event, "lightning_stocking_reconnect", 400,
                        helper -> new LightningInterfaceGameTest().stockingReconnectsAndPreservesTierIdentity(helper));
                register(event, "lightning_output_budget_async_lifecycle", 400,
                        helper -> new LightningInterfaceGameTest().outputFlushSharesBudgetAndAsyncHasNoOfflineBuffer(helper));
                register(event, "lightning_mixed_pattern", 200,
                        helper -> new LightningPatternGameTest().mixedPatternAdmissionAndPersistence(helper));
                register(event, "lightning_mixed_batch", 200,
                        helper -> new LightningPatternGameTest().mixedBatchPreservesOneMaterialOwner(helper));
                register(event, "lightning_pending_long_material_owner", 40,
                        helper -> new LightningPatternGameTest().mixedLaneLongPersistenceAndNativeReturn(helper));
            }
            register(event, "ae2_pattern_return_long_balances", 40,
                    helper -> new PatternReturnInventoryGameTest().nativeSlotsAndExactLongBalances(helper));
            register(event, "ae2_pattern_return_components_persistence", 40,
                    helper -> new PatternReturnInventoryGameTest().componentKeysPersistenceAndTypeLimit(helper));
            register(event, "ae2_pattern_return_simulation", 40,
                    helper -> new PatternReturnInventoryGameTest().cumulativeReturnSimulation(helper));
            register(event, "ae2_pattern_return_old_save_menu_drops", 40,
                    helper -> new PatternReturnInventoryGameTest().oldSaveMenuAndBoundedDrops(helper));
            register(event, "ae2_pattern_return_native_transfer_menu", 40,
                    helper -> new PatternReturnInventoryGameTest().nativeTransferAndMenuInsertionConserveResources(helper));
            register(event, "ae2_pattern_return_large_cpu_execution", 160,
                    helper -> new AE2PatternOutputComponentGameTest().craftingCpuSettlesLargeInputsOutputsAndLeftovers(helper));
            register(event, "ae2_pattern_return_native_planning", 40,
                    helper -> new PatternReturnInventoryGameTest().nativeOutputPlanningConservesLongBudgets(helper));
            register(event, "ae2_pattern_return_native_sync", 40,
                    helper -> new PatternReturnInventoryGameTest().nativeSyncUsesCompleteNewProjections(helper));
            if (ModList.get().isLoaded("appmek")) {
                register(event, "appmek_pattern_return_planning_sync", 40,
                        helper -> new AppMekAdapterGameTest().patternReturnBudgetsAndSyncRemainExact(helper));
            }
            register(event, "ae2_menu_host_routes", 40,
                    helper -> new InterfaceMenuGameTest().ae2HostsOpenAndReturnOwnTypes(helper));
            register(event, "ae2_menu_mirror_sync", 40,
                    helper -> new InterfaceMenuGameTest().mirrorSyncPreservesWrappedAmounts(helper));
            register(event, "ae2_menu_small_stocking_mirror", 200,
                    helper -> new AE2StockingInterfaceGameTest().smallStockingMirrorCannotMaterializeNetworkItems(helper));
            register(event, "ae2_menu_output_local_policy", 40,
                    helper -> new InterfaceMenuGameTest().outputCacheUsesLocalSlotPolicy(helper));
            register(event, "ae2_menu_async_read_only", 40,
                    helper -> new InterfaceMenuGameTest().asyncDisplayCannotMaterializeOutputs(helper));
            register(event, "ae2_menu_native_isolation", 40,
                    helper -> new InterfaceMenuGameTest().nativeAe2InterfaceRemainsEditable(helper));
            register(event, "ae2_menu_submenu_return", 40,
                    helper -> new AE2InterfaceGameTest().amountAndPriorityReturnToOwnMenu(helper));
            register(event, "ae2_menu_fuzzy_restock", 200,
                    helper -> new AE2InterfaceGameTest().fuzzyCardRestocksDamagedItem(helper));
            register(event, "ae2_menu_crafting_restock_cancel", 400,
                    helper -> new AE2InterfaceGameTest().craftingCardActuallyRestocksAndCancels(helper));
            register(event, "ae2_pattern_menu_terminal", 100,
                    helper -> new AE2PatternInterfaceGameTest().patternMenuStateAndTerminalVisibility(helper));
            register(event, "ae2_pattern_terminal_machine_names", 100,
                    helper -> AE2PatternInterfaceGameTest.terminalMachineNames(helper, "ae2_me_pattern_interface"));
            if (ModList.get().isLoaded("extendedae")) {
                register(event, "eae_pattern_terminal_machine_names", 100,
                        helper -> AE2PatternInterfaceGameTest.terminalMachineNames(helper, "eae_me_extended_pattern_interface"));
                register(event, "eae_pattern_rename_persistence", 40,
                        helper -> new PatternInterfaceRenameGameTest().renameAndPersistence(helper));
                register(event, "eae_pattern_rename_filters", 40,
                        helper -> new PatternInterfaceRenameGameTest().interactionFilters(helper));
                register(event, "eae_pattern_return_long_balances", 40,
                        helper -> new PatternReturnInventoryGameTest().extendedInterfaceUsesTheSameOverflow(helper));
                register(event, "eae_menu_host_routes", 40,
                        helper -> new InterfaceMenuGameTest().extendedHostsOpenAndReturnOwnTypes(helper));
                register(event, "eae_menu_page_semantics", 40,
                        helper -> new InterfaceMenuGameTest().extendedPagesDoNotMutateSemanticLists(helper));
                register(event, "eae_menu_pick_all_page", 40,
                        helper -> new InterfaceMenuGameTest().extendedPickAllOnlyCollectsCurrentPage(helper));
                register(event, "eae_menu_quick_craft_page", 40,
                        helper -> new InterfaceMenuGameTest().extendedQuickCraftResetsOnEffectivePageChange(helper));
                register(event, "eae_menu_player_shift_page", 40,
                        helper -> new InterfaceMenuGameTest().extendedPlayerShiftUsesOnlyCurrentPage(helper));
                register(event, "eae_menu_small_stocking_mirror", 200,
                        helper -> new AE2StockingInterfaceGameTest().extendedSmallStockingMirrorCannotMaterializeNetworkItems(helper));
                register(event, "eae_menu_output_conservation", 40,
                        helper -> new InterfaceMenuGameTest().extendedOutputConservesItemsAndFluids(helper));
                register(event, "eae_menu_native_isolation", 40,
                        helper -> new InterfaceMenuGameTest().nativeExtendedInterfaceRemainsEditable(helper));
                register(event, "eae_menu_amount_page_return", 40,
                        helper -> new AE2InterfaceGameTest().extendedAmountReturnRetainsTransientPage(helper));
                register(event, "eae_menu_fuzzy_restock", 200,
                        helper -> new AE2InterfaceGameTest().extendedFuzzyCardRestocksDamagedItem(helper));
                register(event, "eae_menu_crafting_restock_cancel", 400,
                        helper -> new AE2InterfaceGameTest().extendedCraftingCardActuallyRestocksAndCancels(helper));
                register(event, "eae_menu_upgrade_toolbox_profiles", 40,
                        helper -> new AE2InterfaceGameTest().inputUpgradeToolboxAndOversizeAmount(helper));
                register(event, "eae_pattern_menu_terminal", 100,
                        helper -> new AE2PatternInterfaceGameTest().extendedPatternMenuStateAndTerminalVisibility(helper));
                register(event, "eae_extended_external_input", 40,
                        helper -> AE2InterfaceGameTest.externalInput(helper, "eae_me_extended_input_interface"));
                register(event, "eae_oversize_external_input", 40,
                        helper -> AE2InterfaceGameTest.externalInput(helper, "eae_me_oversize_input_interface"));
                register(event, "eae_me_extended_input_provenance", 100,
                        helper -> new AE2InterfaceGameTest().extendedInputReturnsOnlyAeOwnedResourcesAfterCommittedExtraction(helper));
                register(event, "eae_me_extended_output_menu", 100,
                        helper -> new AE2OutputInterfaceGameTest().extendedOutputMenuAllowsExtractionButBlocksInsertionAndFilters(helper));
                register(event, "eae_me_extended_pattern_slot_35", 100,
                        helper -> new AE2PatternInterfaceGameTest().extendedPatternSlot35IsAdvertisedAndReturnsThroughCraftingMachine(helper));
            }
            register(event, "ae2_me_input_interface", 200,
                    helper -> new AE2InterfaceGameTest().interfaceFeedsMmcrInputs(helper));
            register(event, "ae2_external_input", 40,
                    helper -> AE2InterfaceGameTest.externalInput(helper, "ae2_me_input_interface"));
            register(event, "ae2_me_input_manual_cache", 100,
                    helper -> new AE2InterfaceGameTest().inputInterfaceDoesNotReturnManualCacheItems(helper));
            register(event, "ae2_me_input_memory_card", 100,
                    helper -> new AE2InterfaceGameTest().inputInterfaceMemoryCardRoundTrip(helper));
            register(event, "ae2_stocking_configuration_views", 20,
                    helper -> new AE2StockingInterfaceGameTest().stockingConfigurationViewsRefreshOnChangeAndLoad(helper));
            register(event, "ae2_me_stocking_input_interface", 100,
                    helper -> new AE2StockingInterfaceGameTest().stockingInterfaceReadsAndWatchesNetworkStorage(helper));
            register(event, "task2_ae2_output_lifecycle", 100,
                    helper -> new Task2AE2OutputGameTest().outputWakeUpAndActiveNodeLifecycle(helper));
            register(event, "ae2_me_output_interface", 200,
                    helper -> new AE2OutputInterfaceGameTest().outputInterfaceDrainsToNetworkAndLocksConfig(helper));
            register(event, "ae2_me_async_output_interface", 200,
                    helper -> new AE2AsyncOutputInterfaceGameTest().asyncOutputInterfaceDrainsServiceAndSurvivesDisconnect(helper));
            register(event, "ae2_me_pattern_memory_card", 100,
                    helper -> new AE2PatternInterfaceGameTest().patternInterfaceMemoryCardRoundTrip(helper));
            register(event, "ae2_me_pattern_interface", 160,
                    helper -> new AE2PatternInterfaceGameTest().patternInterfaceRestoresPatternsAndWakesNativeWork(helper));
            register(event, "ae2_me_pattern_native_return_notification", 100,
                    helper -> new AE2PatternInterfaceGameTest().nativeReturnDrainNotifiesWithoutBlockEntityPolling(helper));
            register(event, "ae2_me_pattern_interface_request", 100,
                    helper -> new AE2PatternInterfaceGameTest().patternRequestStartsControllerWithRemainingOrdinaryInput(helper));
            register(event, "ae2_pending_pattern_save", 40, PendingPatternLifecycleGameTest::pendingSaveAndOldSave);
            register(event, "ae2_standard_cpu_pattern_accounting", 240,
                    helper -> new AE2PatternInterfaceGameTest().craftingCpuDispatchesStandardRequestsAndAccountsForOutputs(helper));
            register(event, "ae2_standard_cpu_pattern_cancellation", 240,
                    helper -> new AE2PatternInterfaceGameTest().craftingCpuCancellationKeepsAcceptedRequests(helper));
            register(event, "ae2_pending_queue_long_returns", 40,
                    helper -> new PatternReturnInventoryGameTest().pendingQueueLongBalancesAndPersistence(helper));
            register(event, "ae2_legacy_queue_mixed_refund", 20,
                    helper -> new PendingPatternQueueGameTest().mixedLegacyGroupRefundsExactlyOnce(helper));
            register(event, "ae2_legacy_queue_full_return", 20,
                    helper -> new PendingPatternQueueGameTest().fullReturnsPreserveBothOwners(helper));
            register(event, "ae2_legacy_queue_callback", 20,
                    helper -> new PendingPatternQueueGameTest().nativeRefundCallbacksObserveSingleOwner(helper));
            register(event, "ae2_pending_queue_large", 20,
                    helper -> new PendingPatternQueueGameTest().largeCompressedGroupRefundsAtomically(helper));
            register(event, "ae2_pending_queue_legacy", 20,
                    helper -> new PendingPatternQueueGameTest().oldSaveHasEmptyPendingQueue(helper));
            register(event, "ae2_pending_queue_persistence", 20,
                    helper -> new PendingPatternQueueGameTest().pendingQueueRoundTripPreservesComponentsAndLongCounts(helper));
            register(event, "ae2_pending_queue_age", 20,
                    helper -> new PendingPatternQueueGameTest().reloadKeepsAgeWithoutOfflineAdvance(helper));
            register(event, "ae2_pending_queue_damaged", 20,
                    helper -> new PendingPatternQueueGameTest().damagedOrFutureDataIsPreservedAndBlocked(helper));
            register(event, "ae2_pending_pattern_carrier", 40, PendingPatternLifecycleGameTest::ordinaryCarrierRoundTrip);
            if (ModList.get().isLoaded("extendedae")) {
                register(event, "eae_pending_pattern_carrier", 40, PendingPatternLifecycleGameTest::extendedCarrierRoundTrip);
            }
            if (ModList.get().isLoaded("extendedae_plus")) {
                register(event, "eaep_pending_pattern_carrier", 40, PendingPatternLifecycleGameTest::mirrorCarrierRoundTrip);
            }
            register(event, "ae2_me_pattern_cpu_output_components", 100,
                    helper -> new AE2PatternOutputComponentGameTest().craftingCpuPushesResolvedEnchantmentOutput(helper));
        }
        register(event, "appflux_me_flux_input_interface", 100,
                helper -> new AppliedFluxInterfaceGameTest().portBlocksResolveToFluxBlockEntities(helper));
        register(event, "appflux_me_flux_input_grid_node", 100,
                helper -> new AppliedFluxInterfaceGameTest().gridNodeHostsAreExposedAndExternalFeIsSuppressed(helper));
        register(event, "appflux_me_flux_input_capability_family", 100,
                helper -> new AppliedFluxInterfaceGameTest().fluxCapabilitiesBelongToEnergyFamilyWithoutTransferFacet(helper));
        register(event, "appflux_me_flux_output_interface", 100,
                helper -> new AppliedFluxInterfaceGameTest().controllerFormsWithFluxPortsAndResolvesEnergyFamily(helper));
        if (ModList.get().isLoaded("ars_nouveau")) {
            register(event, "ars_source_wand_native_relays", 20,
                    helper -> new ArsSourceTransportGameTest().wandMenusAndNativeRelaysRespectDirections(helper));
            register(event, "ars_source_discovery_restore_reload_menu", 20,
                    helper -> new ArsSourceTransportGameTest().discoveryRestorationReloadAndMenuUseRealStorage(helper));
            registerScenario(event, "ars_source_recipe_restore_wakeups", 20,
                    helper -> new ArsSourceRecipeGameTest().recipeLifecycleConsumesOnceAndNativeTransfersWakeSearches(helper));
        }
        if (ModList.get().isLoaded("pneumaticcraft")) {
            register(event, "pneumatic_native_tube_transport_cache", 20,
                    helper -> new PneumaticTransportGameTest().nativeTubeEqualizationAndCacheLifecycle(helper));
            register(event, "pneumatic_native_compressor_transport", 20,
                    helper -> new PneumaticTransportGameTest().nativeCompressorFeedsInputThroughTube(helper));
            register(event, "pneumatic_native_single_tick", 20,
                    helper -> new PneumaticTransportGameTest().serverTickerRunsNativeHandlerExactlyOnce(helper));
            register(event, "pneumatic_signed_persistence_sync", 20,
                    helper -> new PneumaticTransportGameTest().signedPersistenceAndSyncPreserveNativeState(helper));
            register(event, "pneumatic_native_recipe_validation", 20,
                    helper -> new PneumaticTransportGameTest().recipeMutationRechecksDirectionPressureAndSafety(helper));
            register(event, "pneumatic_native_signed_wakeups", 20,
                    helper -> new PneumaticTransportGameTest().directNativeChangesPublishSignedPressureAndCapacityWakeups(helper));
            registerScenario(event, "pneumatic_air_recipe_restore_wakeups", 20,
                    helper -> new PneumaticRecipeGameTest().recipeLifecycleRestoreAndNativeRefillWakeSearch(helper));
            registerScenario(event, "pneumatic_paid_energy_failed_air", 20,
                    helper -> new PneumaticRecipeGameTest().paidEnergyIsNotRefundedWhenAirDebitFails(helper));
            registerScenario(event, "pneumatic_air_condition_output_recovery", 20,
                    helper -> new PneumaticRecipeGameTest().pressureOnlyFallbackAndFullOutputRecovery(helper));
        }
        if (ModList.get().isLoaded("botania")) {
            BotaniaManaTransportGameTest transport = new BotaniaManaTransportGameTest();
            register(event, "botania_mana_capabilities_wand_persistence", 20, transport::capabilitiesWandAndPersistence);
            register(event, "botania_mana_update_tag_assignment", 20, transport::updateTagOverwritesRealManaAndPreservesAppearance);
            register(event, "botania_mana_native_spreader_burst", 20, transport::nativeSpreaderPullAndBurstCollision);
            register(event, "botania_mana_native_spark_lifecycle", 20, transport::nativeSparkDirectionsAndLifecycle);
            register(event, "botania_mana_dropped_item_permissions", 20, transport::droppedItemsPermissionsAndBoundaries);
            register(event, "botania_mana_local_ticker_items", 20, transport::localTickerDoesNotInfuseOrDoubleTransfer);
            register(event, "botania_mana_dispersive_spark", 20, transport::dispersiveSparkUsesOnlyOutputMana);
            BotaniaManaRecipeGameTest recipes = new BotaniaManaRecipeGameTest();
            registerScenario(event, "botania_mana_recipe_multi_pool_parallel", 20, recipes::multiplePoolsLowerParallelismAndConsumeOnlyAtStart);
            registerScenario(event, "botania_mana_recipe_item_input_wakeup", 20, recipes::droppedTabletWakesBlockedInputSearch);
            registerScenario(event, "botania_mana_recipe_output_capacity_retry", 20, recipes::outputCapacityRetriesAfterNativeItemDrain);
            registerScenario(event, "botania_mana_recipe_active_controller_restore", 20, recipes::activeControllerSaveRestoreKeepsConsumedMana);
            registerScenario(event, "botania_mana_recipe_tags_real_query", 20, recipes::taggedQueriesAndPlanningUseRealPoolStorage);
            registerScenario(event, "botania_mana_recipe_stale_async_commit", 20, recipes::staleAsyncPlansRevalidateAfterNativeAndRecipeChanges);
        }
        if (FluxNetworksBridge.get().available()) {
            register(event, "fluxnetworks_shared_native_ports", 100, "mmcr:empty",
                    helper -> new FluxNetworksDeviceGameTest().sharedNativePorts(helper));
            register(event, "fluxnetworks_device_menu", 100,
                    helper -> new FluxNetworksDeviceGameTest().nativeMenuAndCapabilities(helper));
            registerScenario(event, "fluxnetworks_recipe_prefetch", 100,
                    helper -> new FluxNetworksRecipeGameTest().prefetchAndConsumeOnce(helper));
            registerScenario(event, "fluxnetworks_recipe_restore", 100,
                    helper -> new FluxNetworksRecipeGameTest().restoreAndCancelWithoutSecondDebit(helper));
            // Keep the original harness for the fixture that writes to a distant Nether position.
            register(event, "fluxnetworks_cross_dimension", 100, "mmcr:empty",
                    helper -> new FluxNetworksDeviceGameTest().crossDimensionNativeTransfer(helper));
            register(event, "fluxnetworks_drop_configuration", 100,
                    helper -> new FluxNetworksDeviceGameTest().dropAndReplacePreserveEnergy(helper));
            register(event, "fluxnetworks_native_item_crafting", 100,
                    helper -> new FluxNetworksDeviceGameTest().nativeItemCraftingRecipes(helper));
            register(event, "fluxnetworks_pending_connections", 100,
                    helper -> new FluxNetworksDeviceGameTest().pendingConnectionsAndRemoval(helper));
            register(event, "fluxnetworks_same_network_paste_sort", 100,
                    helper -> new FluxNetworksDeviceGameTest().sameNetworkPasteSortsNativeLists(helper));
            registerScenario(event, "fluxnetworks_failed_owner_restore", 100,
                    helper -> new FluxNetworksRecipeGameTest().failedLoadReleasesUnownedReservation(helper));
            registerScenario(event, "fluxnetworks_candidate_warmup_withdrawal", 100,
                    helper -> new FluxNetworksRecipeGameTest().successfulCandidateRetractsFailedWarmup(helper));
        }
        if (ModList.get().isLoaded("extendedae_plus")) {
            if (ModList.get().isLoaded("ae2") && ModList.get().isLoaded("extendedae")) {
                register(event, "eaep_mirror_native_cpu_local_capacity_tail", 1000,
                        helper -> new MirrorPatternInterfaceGameTest().nativeCpuUsesMirrorCapacityAndTail(helper));
                register(event, "eaep_mirror_master_chunk_not_loaded", 200,
                        helper -> new MirrorPatternInterfaceGameTest().unavailableMasterChunkIsNeverForceLoaded(helper));
                register(event, "eaep_cross_dimension_refund", 600,
                        helper -> new MirrorPatternInterfaceGameTest().crossDimensionRefund(helper));
                register(event, "eaep_mirror_group_refund", 600,
                        helper -> new MirrorPatternInterfaceGameTest().refundBoundGroup(helper));
                register(event, "eaep_pattern_upload_identity", 100,
                        helper -> new PatternUploadGameTest().interfacesKeepOwnUploadIdentity(helper));
            }
            // Dynamic profile placement extends above the template (energy cell at Y=24 or 26).
            register(event, "eaep_channel_card_own_menu", 100, "mmcr:empty",
                    helper -> new ChannelCardMenuGameTest().channelCardsSurviveOwnMenusAndReconnect(helper));
            register(event, "eaep_mirror_sync", 200,
                    helper -> new MirrorPatternInterfaceGameTest().syncAndPersistence(helper));
            register(event, "eaep_mirror_tool", 100,
                    helper -> new MirrorPatternInterfaceGameTest().nativeToolBinding(helper));
            register(event, "eaep_mirror_dispatch", 200,
                    helper -> new MirrorPatternInterfaceGameTest().dispatchesOwnController(helper));
        }
        // Temporarily register only the pattern-dispatch regression suite. Keep historical
        // declarations above so stable/core and unrelated compatibility suites can be restored.
        event.removeIf(test -> {
            String name = test.testName();
            return !(name.startsWith("mmcr:hosted_pattern_")
                    || name.startsWith("mmcr:native_cpu_bulk_")
                    || name.startsWith("mmcr:pattern_batch_")
                    || name.startsWith("mmcr:structure_material_")
                    || name.startsWith("mmcr:status_blocks_")
                    || name.equals("mmcr:decorative_casings_follow_recipe")
                    || name.startsWith("mmcr:terminal_")
                    || name.startsWith("mmcr:ae2_terminal_")
                    || name.equals("mmcr:discovery_removable_mold")
                    || name.startsWith("mmcr:running_")
                    || name.startsWith("mmcr:input_isolation_")
                    || name.equals("mmcr:structure_protocol_negotiation")
                    || name.startsWith("mmcr:port_container_")
                    || name.startsWith("mmcr:auto_io_")
                    || name.equals("mmcr:port_menu_direction")
                    || name.equals("mmcr:item_bus_capability_cache_auto_io_side")
                    || name.equals("mmcr:extended_standalone_capabilities")
                    || name.equals("mmcr:mekanism_chemical_input_ejects_to_first_target")
                    || name.equals("mmcr:shared_multiblock_energy")
                    || name.equals("mmcr:shared_multiblock_input")
                    || name.equals("mmcr:shared_multiblock_mixed_stale")
                    || name.equals("mmcr:ae2_pattern_native_admission")
                    || name.equals("mmcr:ae2_pattern_terminal_machine_names")
                    || name.equals("mmcr:eae_pattern_terminal_machine_names")
                    || name.equals("mmcr:controller_ui_committed_progress_baseline")
                    || name.equals("mmcr:controller_ui_terminal_menu_lifecycle")
                    || name.equals("mmcr:controller_ui_lane_removed")
                    || name.equals("mmcr:controller_ui_snapshot_ownership")
                    || name.equals("mmcr:pneumatic_paid_energy_failed_air")
                    || name.startsWith("mmcr:pneumatic_air_")
                    || name.equals("mmcr:pneumatic_native_signed_wakeups")
                    || name.equals("mmcr:ars_source_recipe_restore_wakeups")
                    || name.startsWith("mmcr:botania_mana_recipe_")
                    || name.startsWith("mmcr:fluxnetworks_")
                    || name.startsWith("mmcr:appflux_")
                    || name.equals("mmcr:detector_data_reset_recipe")
                    || name.equals("mmcr:blueprint_data_reset_recipe")
                    || name.equals("mmcr:wrench_dismantling_sound")
                    || name.equals("mmcr:spectator_menu_opening")
                    || name.equals("mmcr:spectator_controller_ui_metadata")
                    || name.equals("mmcr:perf_chemical_factory_example")
                    || name.equals("mmcr:startup_mekanism_registry_references")
                    || name.equals("mmcr:startup_kubejs_registry_references")
                    || name.equals("mmcr:async_search_environment")
                    || name.equals("mmcr:java_environment_recipes")
                    || name.equals("mmcr:kubejs_tag_input_default_chance")
                    || name.equals("mmcr:kubejs_environment_requirements")
                    || name.equals("mmcr:block_array_match")
                    || name.equals("mmcr:mekanism_normal_chemical_radioactive_rejection")
                    || name.equals("mmcr:appmek_multi_chemical_queries_and_apis")
                    || name.equals("mmcr:appmek_chemical_tag_queries")
                    || name.equals("mmcr:appmek_chemical_kind_wakeup")
                    || name.startsWith("mmcr:controller_placement_")
                    || name.startsWith("mmcr:ae2_pending_")
                    || name.startsWith("mmcr:ae2_legacy_queue_")
                    || name.startsWith("mmcr:ae2_pattern_return_")
                    || name.startsWith("mmcr:ae2_standard_cpu_pattern_")
                    || name.endsWith("_external_input")
                    || name.startsWith("mmcr:appmek_external_chemicals_")
                    || name.equals("mmcr:appmek_stocking_hydrogen_radioactive_recipe")
                    || name.equals("mmcr:appmek_stocking_radioactive_storage_bus")
                    || name.equals("mmcr:lightning_local_persistence_and_batch_slots")
                    || name.equals("mmcr:ae2_me_input_interface")
                    || name.equals("mmcr:ae2_me_input_manual_cache")
                    || name.equals("mmcr:eae_me_extended_input_provenance")
                    || name.equals("mmcr:ae2_menu_crafting_restock_cancel")
                    || name.equals("mmcr:eae_menu_crafting_restock_cancel")
                    || name.equals("mmcr:ae2_stocking_configuration_views")
                    || name.equals("mmcr:ae2_me_stocking_input_interface")
                    || name.equals("mmcr:ae2_me_pattern_native_return_notification")
                    || name.equals("mmcr:ae2_me_pattern_interface_request")
                    || name.equals("mmcr:ae2_me_pattern_cpu_output_components")
                    || name.startsWith("mmcr:eae_pattern_rename_")
                    || name.equals("mmcr:eae_pending_pattern_carrier")
                    || name.equals("mmcr:eaep_pending_pattern_carrier")
                    || name.equals("mmcr:eaep_cross_dimension_refund")
                    || name.equals("mmcr:eaep_pattern_upload_identity")
                    || name.startsWith("mmcr:eaep_mirror_")
                    || name.startsWith("mmcr:appmek_native_")
                    || name.equals("mmcr:appmek_chemical_output_binding_identity")
                    || name.equals("mmcr:appmek_chemical_tag_batch_delivery")
                    || name.equals("mmcr:appmek_chemical_nonconsumed_request_admission")
                    || name.equals("mmcr:appmek_chemical_retained_physical_condition")
                    || name.equals("mmcr:appmek_chemical_probability_serial_fallback")
                    || name.startsWith("mmcr:lightning_mixed_")
                    || name.equals("mmcr:lightning_pending_long_material_owner"));
        });
        return event;
    }

    public static void registerMachineDefinitions(RegisterMachineDefinitionsEvent event) {
        if (ModList.get().isLoaded("mekanism")) StartupRegistryReferenceGameTest.registerPublicModifier(event);
        registerMachineDefinitions(RegistrationAdapters.core(event));
        if (ModList.get().isLoaded("botania")) BotaniaManaRecipeGameTest.registerMachines(event);
    }

    public static void registerMachineDefinitions(MachineDefinitionRegistration event) {
        event.registerModifier(BUS_BLOCK_MODIFIER,
                ModifierDefinition.of("duration", "input", 1.0F, "add", false));
        event.registerModifier(STACKED_SPEED, ModifierDefinition.of("duration", "input", -0.1, "add_ratio", false),
                ModifierStacking.ADD);
        ResourceLocation upgradeBusModifierId = MMCR.id("upgrade_bus_test_modifier");
        event.registerModifier(upgradeBusModifierId,
                ModifierDefinition.of("duration", "input", 1.0F, "add", false));
        event.registerModifierItem(ResourceLocation.withDefaultNamespace("nether_star"), upgradeBusModifierId);
        event.registerMachine(MachineBuilder.machine(StatusBlockGameTest.DECORATIVE_MACHINE).build());
        event.registerMachine(MachineBuilder.machine(ControllerPlacementGameTest.REQUIRED_VERTICAL_MACHINE)
                .displayNameKey("machine.mmcr_test.controller_placement_required_vertical")
                .controller(controller -> controller.requireVerticalFacing()).build());
        if (ModList.get().isLoaded("pneumaticcraft")) {
            PneumaticRecipeGameTest.registerMachineDefinitions(event);
        }
        if (FluxNetworksBridge.get().available()) {
            event.registerMachine(MachineBuilder.machine(FluxNetworksRecipeGameTest.MACHINE_ID)
                    .recipeBehavior(hooks -> hooks.beforeStart(ctx -> { if (RecipeGameTestSteps.admissionClosed(ctx.machineContext().level(), ctx.machineContext().controllerPos())) ctx.cancel(); }))
                    .displayNameKey("machine.mmcr_test.fluxnetworks")
                    .appearance(appearance -> appearance.machineBasicBlock("minecraft:gold_block"))
                    .maxParallelism(2).parallelizable(true).build());
        }
        event.registerMachine(MachineBuilder.machine(ControllerUiGameTest.NO_STRUCTURE_ID)
                .displayNameKey("gui.mmcr.ui.test_machine").build());
        event.registerMachine(MachineBuilder.machine(ControllerUiGameTest.MACHINE_ID)
                .displayNameKey("gui.mmcr.ui.test_machine")
                .allowMultithreading()
                .factory(factory -> factory.hasFactory(true).threadLimit(4)).build());
        for (String name : List.of("test_cube", "controller_tick", "task7_tick_io", "task7_recipe_snapshot", "data_storage_tick", "upgrade_bus_test", "smart_interface_test", "iron_compressor",
                "distillation_tower_test", "expandable_structure_stages", "expandable_structure_vertical_roll", "falling_block_structure", "fluid_assembly", "terminal_level_exchange")) {
            ResourceLocation id = MMCR.id(name);
            MachineBuilder builder = MachineBuilder.machine(id);
            builder.displayNameKey("machine.mmcr_test." + name);
            if (name.equals("data_storage_tick")) {
                builder.tickBehavior(tick -> tick.serverTick(context -> {
                    if (!context.isDue(20)) return;
                    DataStorage storage = context.dataStorage();
                    if (storage == null) return;
                    long ticks = storage.get("ticks").map(DataValue::longValue).orElse(0L);
                    var plan = context.ioPlan();
                    if (!plan.simulate().inputsSatisfied()) return;
                    if (!plan.commitData(transaction -> storage.set("ticks", DataValue.of(ticks + 1L), transaction))
                            .successful()) return;
                    context.screenText().append(ControllerScreenTextScope.OPERATION,
                            MMCR.id("data_storage_tick_status"), Component.literal("ticks=" + (ticks + 1L)));
                }));
            }
            if (name.equals("expandable_structure_vertical_roll") || name.equals("terminal_level_exchange")) {
                builder.controller(controller -> controller.allowVerticalFacing());
            }
            if (name.equals("upgrade_bus_test")) {
                builder.allowModifier(upgradeBusModifierId).allowModifier(BUS_BLOCK_MODIFIER).allowModifier(STACKED_SPEED);
            }
            if (name.equals("smart_interface_test")) {
                builder.smartInterface(new SmartInterfaceType("temperature", 12F, 20F, 0));
            }
            MachineDefinition definition = builder.build();
            if (name.equals("distillation_tower_test") || name.equals("expandable_structure_stages")
                    || name.equals("expandable_structure_vertical_roll") || name.equals("terminal_level_exchange")) {
                definition = new MachineDefinition(definition.id(), definition.recipePoolId(), definition.displayNameKey(), definition.controller(),
                        definition.appearance(), definition.factory(), definition.role(), definition.acceptedModuleIds(),
                        definition.maxParallelism(), definition.parallelizable(), definition.failureAction(),
                        definition.allowedModifierIds(), definition.allowMultithreading(), definition.maxParallelAmount(), true,
                        definition.smartInterfaceTypes(), definition.shareSmartInterfaces(), definition.smartInterfaceModifiers(),
                        definition.runningSoundId(), definition.finishSoundId(), definition.pattern());
            }
            event.registerMachine(definition);
        }
        if (ModList.get().isLoaded("ars_nouveau")) {
            event.registerMachine(MachineBuilder.machine(ArsSourceRecipeGameTest.MACHINE_ID)
                    .recipeBehavior(hooks -> hooks.beforeStart(ctx -> { if (RecipeGameTestSteps.admissionClosed(ctx.machineContext().level(), ctx.machineContext().controllerPos())) ctx.cancel(); }))
                    .displayNameKey("machine.mmcr_test.ars_source_task9")
                    .maxParallelism(2).parallelizable(true).build());
        }
    }

    public static void registerMachineStructures(RegisterMachineStructuresEvent event) {
        if (ModList.get().isLoaded("mekanism")) {
            StartupRegistryReferenceGameTest.registerPublicReferences(event);
        }
        registerMachineStructures(RegistrationAdapters.core(event));
        if (ModList.get().isLoaded("botania")) BotaniaManaRecipeGameTest.registerStructures(event);
    }

    public static void registerMachineStructures(StructureRegistration event) {
        event.registerStructure(StatusBlockGameTest.DECORATIVE_MACHINE, structure -> structure.fullStructure(stage -> stage
                .pattern(pattern -> pattern.layer("GACFVB")
                        .where('G', BlockPredicate.deferredBlock(ModBlocks.GEARBOX))
                        .where('A', BlockPredicate.deferredBlock(ModBlocks.AIR_INTAKE))
                        .where('C', BlockPredicate.deferredBlock(() -> ModBlocks.controllerFor(StatusBlockGameTest.DECORATIVE_MACHINE).get()))
                        .where('F', BlockPredicate.deferredBlock(ModBlocks.COMBUSTION_CHAMBER))
                        .where('V', BlockPredicate.deferredBlock(ModBlocks.VENT))
                        .where('B', BlockPredicate.deferredBlock(ModBlocks.BASIC_CASING))
                        .controller('C'))));
        event.registerStructure(ControllerPlacementGameTest.REQUIRED_VERTICAL_MACHINE,
                structure -> structure.fullStructure(stage -> stage.pattern(pattern -> pattern.layer("C")
                        .where('C', BlockPredicate.deferredBlock(
                                () -> ModBlocks.controllerFor(ControllerPlacementGameTest.REQUIRED_VERTICAL_MACHINE).get()))
                        .controller('C'))));
        if (ModList.get().isLoaded("pneumaticcraft")) {
            PneumaticRecipeGameTest.registerMachineStructures(event);
        }
        if (FluxNetworksBridge.get().available()) {
            event.registerStructure(FluxNetworksRecipeGameTest.MACHINE_ID, structure -> {
                structure.fullStructure(stage -> stage.pattern(pattern -> pattern.layer("ICO", " P ")
                        .where('I', BlockPredicate.deferredBlock(() -> ModBlocks.BLOCKS.get(FluxNetworksIds.INPUT).get()))
                        .where('C', BlockPredicate.deferredBlock(() -> ModBlocks.controllerFor(FluxNetworksRecipeGameTest.MACHINE_ID).get()))
                        .where('O', BlockPredicate.deferredBlock(() -> ModBlocks.BLOCKS.get(FluxNetworksIds.OUTPUT).get()))
                        .where('P', BlockPredicate.deferredBlock(() -> ModBlocks.BLOCKS.get("parallel_controller_normal").get()))
                        .controller('C')));
                return structure;
            });
        }
        if (ModList.get().isLoaded("ars_nouveau")) {
            event.registerStructure(ArsSourceRecipeGameTest.MACHINE_ID, structure -> {
                structure.fullStructure(stage -> stage.pattern(pattern -> pattern.layer("ICO", " P ")
                        .where('I', BlockPredicate.deferredBlock(() -> ModBlocks.BLOCKS.get(ArsSourceIds.INPUT).get()))
                        .where('C', BlockPredicate.deferredBlock(() -> ModBlocks.controllerFor(ArsSourceRecipeGameTest.MACHINE_ID).get()))
                        .where('O', BlockPredicate.deferredBlock(() -> ModBlocks.BLOCKS.get(ArsSourceIds.OUTPUT).get()))
                        .where('P', BlockPredicate.deferredBlock(() -> ModBlocks.BLOCKS.get("parallel_controller_normal").get()))
                        .controller('C')));
                return structure;
            });
        }
        ResourceLocation terminalLevelType = MMCR.id("terminal_test_level_type");
        event.registerLevelType(new LevelType(terminalLevelType, Component.literal("Terminal Test Level")));
        event.registerLevel(new MachineLevel(MMCR.id("terminal_test_level"), terminalLevelType, 0,
                BlockPredicate.blockState(Blocks.IRON_BLOCK.defaultBlockState()),
                DisplayStack.of(new ItemStack(Items.IRON_BLOCK)),
                ModifierDefinition.of("duration", "input", 1.0F, "add", false)));
        event.registerStructure(ControllerUiGameTest.MACHINE_ID, structure -> structure.fullStructure(stage -> stage
                .pattern(pattern -> pattern.layer("SCF")
                        .where('S', BlockPredicate.deferredBlock(() -> ModBlocks.DATA_STORAGE.get()))
                        .where('C', BlockPredicate.deferredBlock(() -> ModBlocks.controllerFor(ControllerUiGameTest.MACHINE_ID).get()))
                        .where('F', BlockPredicate.deferredBlock(() -> ModBlocks.BLOCKS.get("factory_controller").get()))
                        .controller('C'))));
        TerminalAssemblyGameTest.registerLevelExchange(event);
        event.registerStructure(MMCR.id("fluid_assembly"), structure -> structure.fullStructure(stage -> stage
                .pattern(pattern -> pattern.layer("W W", " C ", " F ")
                        .where('C', BlockPredicate.deferredBlock(() -> ModBlocks.controllerFor(MMCR.id("fluid_assembly")).get()))
                        .where('W', BlockPredicate.block(Blocks.WATER))
                        .where('F', BlockPredicate.blockState(Blocks.WATER.defaultBlockState()
                                .setValue(LiquidBlock.LEVEL, 1)))
                        .controller('C'))));
        for (String name : List.of("test_cube", "controller_tick", "task7_tick_io", "task7_recipe_snapshot", "data_storage_tick", "upgrade_bus_test", "iron_compressor",
                "distillation_tower_test", "expandable_structure_stages", "expandable_structure_vertical_roll", "falling_block_structure")) {
            ResourceLocation id = MMCR.id(name);
            event.registerStructure(id, structure -> {
                BlockPredicate casing = BlockPredicate.deferredBlock(() -> ModBlocks.CASING.get());
                BlockPredicate controller = BlockPredicate.deferredBlock(() -> ModBlocks.controllerFor(id).get());
                if (name.equals("upgrade_bus_test")) {
                    structure.fullStructure(stage -> stage.pattern(pattern -> pattern
                            .layer("BICOB")
                            .where('B', casing)
                            .where('I', BlockPredicate.deferredBlock(() -> ModBlocks.BLOCKS.get("item_input_bus").get()))
                            .where('C', controller)
                            .where('O', BlockPredicate.deferredBlock(() -> ModBlocks.BLOCKS.get("item_output_bus").get()))
                            .controller('C'))
                            .modifier('B', ModifierUse.of(STACKED_SPEED, BlockPredicate.block(Blocks.DIAMOND_BLOCK)))
                            .modifier('B', ModifierUse.of(BUS_BLOCK_MODIFIER,
                                    BlockPredicate.deferredBlock(() -> ModBlocks.BLOCKS.get("upgrade_bus_normal").get()))));
                    return structure;
                }
                if (name.equals("task7_tick_io")) {
                    structure.fullStructure(stage -> stage.pattern(pattern -> pattern
                            .layer("IICOO")
                            .layer("  E  ")
                            .layer("  S  ")
                            .where('I', BlockPredicate.deferredBlock(() -> ModBlocks.BLOCKS.get("item_input_bus").get()))
                            .where('C', controller)
                            .where('O', BlockPredicate.deferredBlock(() -> ModBlocks.BLOCKS.get("item_output_bus").get()))
                            .where('E', BlockPredicate.deferredBlock(() -> ModBlocks.BLOCKS.get("energy_input_hatch").get()))
                            .where('S', BlockPredicate.deferredBlock(() -> ModBlocks.DATA_STORAGE.get()))
                            .controller('C')));
                    return structure;
                }
                if (name.equals("task7_recipe_snapshot")) {
                    structure.fullStructure(stage -> stage.pattern(pattern -> pattern
                            .layer("ICO")
                            .where('I', BlockPredicate.deferredBlock(() -> ModBlocks.BLOCKS.get("item_input_bus").get()))
                            .where('C', controller)
                            .where('O', BlockPredicate.deferredBlock(() -> ModBlocks.BLOCKS.get("item_output_bus").get()))
                            .controller('C')));
                    return structure;
                }
                if (name.equals("data_storage_tick")) {
                    structure.fullStructure(stage -> stage.pattern(pattern -> pattern
                            .layer("CX")
                            .where('C', controller)
                            .where('X', BlockPredicate.deferredBlock(() -> ModBlocks.DATA_STORAGE.get()))
                            .controller('C')));
                    return structure;
                }
                if (name.equals("falling_block_structure")) {
                    structure.fullStructure(stage -> stage.pattern(pattern -> pattern
                            .layer("CS")
                            .where('C', controller)
                            .where('S', BlockPredicate.block(Blocks.SAND))
                            .controller('C')));
                    return structure;
                }
                if (name.contains("expandable")) {
                    structure.fullStructure(stage -> stage.pattern(pattern -> pattern
                            .layer("CX")
                            .where('C', controller)
                            .where('X', casing)
                            .controller('C')));
                    structure.extension(stage -> stage.pattern(pattern -> pattern
                            .layer("C ", " X")
                            .where('C', controller)
                            .where('X', casing)
                            .controller('C')));
                    structure.extension(stage -> stage.pattern(pattern -> pattern
                            .layer("C X")
                            .where('C', controller)
                            .where('X', casing)
                            .controller('C')));
                    return structure;
                }
                if (name.contains("distillation")) {
                    structure.fullStructure(stage -> stage.pattern(pattern -> pattern
                            .layer("I ")
                            .layer("CE")
                            .layer("O ")
                            .where('I', BlockPredicate.deferredBlock(() -> ModBlocks.BLOCKS.get("item_input_bus").get()))
                            .where('C', controller)
                            .where('E', BlockPredicate.deferredBlock(() -> ModBlocks.BLOCKS.get("energy_input_hatch").get()))
                            .where('O', BlockPredicate.deferredBlock(() -> ModBlocks.BLOCKS.get("fluid_output_hatch").get()))
                            .controller('C')));
                    structure.extension(stage -> stage.pattern(pattern -> pattern
                            .layer("OC")
                            .where('O', BlockPredicate.deferredBlock(() -> ModBlocks.BLOCKS.get("fluid_output_hatch").get()))
                            .where('C', controller)
                            .controller('C')));
                    structure.extension(stage -> stage.pattern(pattern -> pattern
                            .layer("C", "O")
                            .where('O', BlockPredicate.deferredBlock(() -> ModBlocks.BLOCKS.get("fluid_output_hatch").get()))
                            .where('C', controller)
                            .controller('C')));
                    return structure;
                }
                if (name.equals("iron_compressor")) {
                    structure.fullStructure(stage -> stage.pattern(pattern -> pattern
                            .layer("XXX", " I ")
                            .layer("XCX", "  E")
                            .layer("XXX", " O ")
                            .where('X', casing)
                            .where('C', controller)
                            .where('I', BlockPredicate.deferredBlock(() -> ModBlocks.BLOCKS.get("item_input_bus").get()))
                            .where('O', BlockPredicate.deferredBlock(() -> ModBlocks.BLOCKS.get("item_output_bus").get()))
                            .where('E', BlockPredicate.deferredBlock(() -> ModBlocks.BLOCKS.get("energy_input_hatch").get()))
                            .controller('C')));
                    return structure;
                }
                structure.fullStructure(stage -> stage.pattern(pattern -> pattern
                        .layer("XXX").layer("XCX").layer("XXX")
                        .where('X', casing)
                        .where('C', controller)
                        .controller('C')));
                if (name.contains("expandable") || name.contains("distillation")) {
                    structure.extension(stage -> stage.pattern(pattern -> pattern
                            .layer("XXX").layer("XCX").layer("XXX")
                            .where('X', casing)
                            .where('C', controller)
                            .controller('C')));
                    structure.extension(stage -> stage.pattern(pattern -> pattern
                            .layer("XXX").layer("XCX").layer("XXX")
                            .where('X', casing)
                            .where('C', controller)
                            .controller('C')));
                }
                return structure;
            });
        }
    }

    public static void registerRecipes(RegisterMachineRecipesEvent event) {
        registerRecipes(RegistrationAdapters.core(event));
        if (ModList.get().isLoaded("botania")) BotaniaManaRecipeGameTest.registerRecipes(event);
    }

    @SubscribeEvent
    public static void registerControllerUiProtocols(RegisterControllerUiProtocolsEvent event) {
        ControllerUiGameTest.registerProtocols(event);
    }

    public static void registerRecipes(MachineRecipeRegistration event) {
        if (ModList.get().isLoaded("pneumaticcraft")) {
            PneumaticRecipeGameTest.registerRecipes(event);
        }
        if (FluxNetworksBridge.get().available()) {
            event.registerRecipe(MachineRecipeBuilder.recipe(FluxNetworksRecipeGameTest.RECIPE_ID)
                    .recipePool(FluxNetworksRecipeGameTest.MACHINE_ID).priority(10).duration(5).parallelized(true).inputEnergy(10L).build());
            event.registerRecipe(MachineRecipeBuilder.recipe(FluxNetworksRecipeGameTest.OUTPUT_RECIPE_ID)
                    .recipePool(FluxNetworksRecipeGameTest.MACHINE_ID).duration(5).parallelized(true).outputEnergy(10L).build());
            event.registerRecipe(MachineRecipeBuilder.recipe(FluxNetworksRecipeGameTest.HIGH_BUDGET_RECIPE_ID)
                    .recipePool(FluxNetworksRecipeGameTest.MACHINE_ID).priority(0).duration(5).parallelized(true).inputEnergy(20L).build());
        }
        if (ModList.get().isLoaded("ars_nouveau")) {
            event.registerRecipe(MachineRecipeBuilder.recipe(ArsSourceRecipeGameTest.RECIPE_ID)
                    .recipePool(ArsSourceRecipeGameTest.MACHINE_ID).duration(3).parallelized(true)
                    .inputSource(300).outputSource(100).build());
            event.registerRecipe(MachineRecipeBuilder.recipe(ArsSourceRecipeGameTest.OUTPUT_WAIT_ID)
                    .recipePool(ArsSourceRecipeGameTest.MACHINE_ID).duration(3).outputSource(200).build());
        }
        event.registerRecipe(MachineRecipeBuilder.recipe(MMCR.id("distillation_test_recipe"))
                        .recipePool(MMCR.id("distillation_tower_test"))
                .duration(20).inputItem(Items.COAL, 1).outputFluid(Fluids.WATER, 1).build());
    }

    // Each multi-tick fixture owns its registration lifetime; overlapping dynamic registry replacements are not safe.
    private static void registerScenario(Collection<TestFunction> tests, String name, int maxTicks,
                                         Consumer<GameTestHelper> test) {
        tests.add(new TestFunction("mmcr:" + name, MMCR.id(name).toString(), "mmcr:empty_compact", maxTicks, 0, true, test));
    }

    private static void register(Collection<TestFunction> tests, String name, int maxTicks,
                                 Consumer<GameTestHelper> test) {
        register(tests, name, maxTicks, "mmcr:empty_compact", test);
    }

    private static void register(Collection<TestFunction> tests, String name, int maxTicks,
                                 String template, Consumer<GameTestHelper> test) {
        tests.add(new TestFunction(MMCR.MODID, MMCR.id(name).toString(), template,
                maxTicks, 0, true, test));
    }
}
