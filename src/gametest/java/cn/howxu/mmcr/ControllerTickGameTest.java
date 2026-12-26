package cn.howxu.mmcr;

import cn.howxu.mmcr.api.capability.plan.OutputFit;
import cn.howxu.mmcr.api.machine.MachineStructureRegistry;
import cn.howxu.mmcr.api.capability.plan.OutputPolicy;
import cn.howxu.mmcr.api.data.DataValue;
import cn.howxu.mmcr.api.machine.BlockArray;
import cn.howxu.mmcr.api.machine.BlockPredicate;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.machine.Machine;
import cn.howxu.mmcr.api.machine.MachineRegistry;
import cn.howxu.mmcr.api.controller.ControllerScreenTextScope;
import cn.howxu.mmcr.api.machine.definition.RecipeBehavior;
import cn.howxu.mmcr.api.machine.definition.MachineIoPlan;
import cn.howxu.mmcr.api.machine.definition.TickBehavior;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;
import cn.howxu.mmcr.api.recipe.component.DataComponentPredicateSet;
import cn.howxu.mmcr.client.controller.ControllerScreenTextCache;
import cn.howxu.mmcr.api.recipe.MachineIngredient;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.internal.block.MachineControllerBlock;
import cn.howxu.mmcr.internal.event.ControllerSyncEvents;
import cn.howxu.mmcr.internal.event.ControllerUiEvents;
import cn.howxu.mmcr.internal.menu.MachineControllerMenu;
import cn.howxu.mmcr.internal.network.PktControllerScreenTextPayload;
import cn.howxu.mmcr.internal.network.ui.PktControllerUiSnapshotPayload;
import cn.howxu.mmcr.internal.network.ui.ControllerUiPayloadCodec;
import cn.howxu.mmcr.internal.runtime.ControllerScreenTextSnapshot;
import cn.howxu.mmcr.internal.tile.DataStorageBlockEntity;
import cn.howxu.mmcr.internal.tile.EnergyInputHatchBlockEntity;
import cn.howxu.mmcr.internal.tile.ItemInputBusBlockEntity;
import cn.howxu.mmcr.internal.tile.ItemOutputBusBlockEntity;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.publicapi.runtime.MachineRuntime;
import cn.howxu.mmcr.internal.tile.MachineControllerRuntime;
import cn.howxu.mmcr.registry.ModBlocks;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.GameType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RedstoneTorchBlock;
import cn.howxu.mmcr.internal.storage.LongItemStorage;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;

import java.util.ArrayList;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public class ControllerTickGameTest {

    public void formedControllerCanBeBroken(GameTestHelper helper, boolean active) {
        ResourceLocation machineId = MMCR.id("controller_tick");
        BlockPos pos = new BlockPos(1, 1, 1);
        for (int x = 0; x < 3; x++) for (int z = 0; z < 3; z++)
            helper.setBlock(new BlockPos(x, 1, z), ModBlocks.CASING.get().defaultBlockState());
        helper.setBlock(pos, ModBlocks.controllerFor(machineId).get().defaultBlockState());
        MachineControllerBlockEntity controller = helper.getBlockEntity(pos);
        controller.setMachine(MachineRegistry.getMachine(machineId));
        controller.setFormed(true);
        BlockPos worldPos = helper.absolutePos(pos);
        ServerLevel level = helper.getLevel();
        level.setBlock(worldPos, level.getBlockState(worldPos).setValue(MachineControllerBlock.ACTIVE, active), 3);
        helper.assertTrue(level.getBlockEntity(worldPos) == controller && !controller.isRemoved()
                        && level.getBlockState(worldPos).getValue(MachineControllerBlock.FORMED),
                "Controller property updates preserve the formed block entity");

        ServerPlayer player = observer(helper);
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_PICKAXE));
        helper.assertTrue(player.gameMode.destroyBlock(worldPos), "Player can break the formed controller");
        helper.assertTrue(level.getBlockState(worldPos).isAir(), "Breaking does not restore the controller block");
        helper.assertTrue(level.getBlockEntity(worldPos) == null && controller.isRemoved(),
                "Breaking removes the controller entity and its ticker");
        helper.assertTrue(!controller.structureSnapshot().formed(), "Breaking clears the formed runtime");
        helper.succeed();
    }

    public void structureForms3x3Casing(GameTestHelper helper) {
        ResourceLocation machineId = MMCR.id("controller_tick");
        helper.assertTrue(MachineRegistry.getMachine(machineId) != null,
                "GameTest startup installs the machine registry entry");
        helper.assertTrue(MachineStructureRegistry.effectiveSnapshot().containsKey(machineId),
                "GameTest startup installs the effective structure");
        helper.assertTrue(!MachineRegistry.getCompiledStages(machineId).isEmpty(),
                "GameTest startup compiles the effective structure");

        DynamicMachine registeredMachine = (DynamicMachine) MachineRegistry.getMachine(machineId);
        AtomicBoolean writeText = new AtomicBoolean();
        AtomicReference<String> callbackText = new AtomicReference<>("forming complete");
        Machine tickMachine = new DynamicMachine(registeredMachine.registryName(), registeredMachine.displayNameKey(),
                registeredMachine.pattern(), registeredMachine.controller(), registeredMachine.appearance(),
                registeredMachine.portRequirements(), registeredMachine.portTierRequirements(),
                registeredMachine.dynamicPatterns(), registeredMachine.modifierReplacements(),
                registeredMachine.maxParallelism(), registeredMachine.parallelizable(), registeredMachine.hasFactory(),
                registeredMachine.factoryThreadLimit(), registeredMachine.factoryThreads(), registeredMachine.role(),
                registeredMachine.acceptedModuleIds(), registeredMachine.structureStages(),
                registeredMachine.failureAction(), TickBehavior.builder().serverTick(context -> {
                    if (writeText.get()) context.screenText().append(ControllerScreenTextScope.CONTROLLER,
                            MMCR.id("controller_tick_status"), Component.literal(callbackText.get()));
                }).build());

        for (int x = 0; x < 3; x++) for (int z = 0; z < 3; z++)
            helper.setBlock(new BlockPos(x, 1, z), ModBlocks.CASING.get().defaultBlockState());

        BlockPos controllerBlockPos = new BlockPos(1, 1, 1);
        helper.setBlock(controllerBlockPos, ModBlocks.controllerFor(machineId).get().defaultBlockState());
        MachineControllerBlockEntity controller = helper.getBlockEntity(controllerBlockPos);
        BlockPos controllerPos = controller.getBlockPos();
        ControllerScreenTextCache.clear(controllerPos);
        controller.setMachine(tickMachine);
        controller.serverTick();
        helper.assertTrue(controller.boundMachine().isPresent(), "Controller binds the startup machine");
        ServerPlayer observer = observer(helper);
        observer.containerMenu = new MachineControllerMenu(1, new Inventory(helper.makeMockPlayer(GameType.SURVIVAL)), controller);
        helper.getLevel().players().add(observer);
        ControllerSyncEvents.onMenuOpen(new PlayerContainerEvent.Open(observer, observer.containerMenu));
        helper.assertTrue(screenTextPackets(observer) == 1
                        && lastScreenTextPacket(observer).controllerPos().equals(controllerPos)
                        && lastScreenTextPacket(observer).lines().isEmpty(),
                "Menu Open sends one empty baseline before the first callback text");
        helper.runAtTickTime(10, () -> {
            helper.assertTrue(controller.structureSnapshot().formed(), "Structure formed after bounded scan");
            int payloadsBeforeFirst = screenTextPackets(observer);
            writeText.set(true);
            controller.serverTick();
            ControllerScreenTextSnapshot first = screenTextSnapshot(controller);
            helper.assertTrue(first.lines().size() == 1
                            && first.lines().getFirst().text().getString().equals("forming complete"),
                    "formed controller publishes controller-scoped text");
            helper.assertTrue(screenTextPackets(observer) == payloadsBeforeFirst + 1,
                    "formed controller sends the first text snapshot to the active menu observer");
            applyLastScreenTextPacket(observer);
            helper.assertTrue(hasText(ControllerScreenTextCache.linesAt(controllerPos), "forming complete"),
                    "first controller text snapshot reaches the client cache");

            int payloadsBeforeUpdate = screenTextPackets(observer);
            callbackText.set("updated");
            controller.serverTick();
            ControllerScreenTextSnapshot updated = screenTextSnapshot(controller);
            helper.assertTrue(updated.lines().size() == 1
                            && updated.lines().getFirst().text().getString().equals("updated"),
                    "controller-scoped keyed text replaces the previous line");
            helper.assertTrue(screenTextPackets(observer) == payloadsBeforeUpdate + 1,
                    "updated controller text sends one replacement snapshot");
            applyLastScreenTextPacket(observer);
            helper.assertTrue(hasText(ControllerScreenTextCache.linesAt(controllerPos), "updated"),
                    "replacement controller text reaches the client cache");
            long unchangedRevision = updated.revision();
            int payloadCount = screenTextPackets(observer);
            controller.serverTick();
            helper.assertTrue(screenTextSnapshot(controller).revision() == unchangedRevision
                            && screenTextPackets(observer) == payloadCount,
                    "unchanged controller text does not mutate or resend a payload");

            int payloadsBeforeReset = screenTextPackets(observer);
            controller.invalidateFormedStructure();
            applyLastScreenTextPacket(observer);
            helper.assertTrue(screenTextSnapshot(controller).lines().isEmpty()
                            && screenTextPackets(observer) == payloadsBeforeReset + 1
                            && lastScreenTextPacket(observer).lines().isEmpty()
                            && ControllerScreenTextCache.linesAt(controllerPos).isEmpty(),
                    "reset clears controller-scoped text and synchronizes the empty snapshot");
            ControllerSyncEvents.onMenuClose(new PlayerContainerEvent.Close(observer, observer.containerMenu));
            observer.containerMenu = observer.inventoryMenu;
            helper.getLevel().players().remove(observer);
            helper.succeed();
        });
    }

    public void recipeMachineHooksPublishTextAndRespectRedstone(GameTestHelper helper) {
        ResourceLocation machineId = MMCR.id("controller_tick");
        helper.assertTrue(MachineRegistry.getMachine(machineId) != null,
                "GameTest startup installs the machine registry entry");
        helper.assertTrue(MachineStructureRegistry.effectiveSnapshot().containsKey(machineId),
                "GameTest startup installs the effective structure");
        helper.assertTrue(!MachineRegistry.getCompiledStages(machineId).isEmpty(),
                "GameTest startup compiles the effective structure");

        DynamicMachine registeredMachine = (DynamicMachine) MachineRegistry.getMachine(machineId);
        AtomicBoolean invokeHooks = new AtomicBoolean();
        AtomicInteger preCalls = new AtomicInteger();
        AtomicInteger postCalls = new AtomicInteger();
        Machine recipeMachine = new DynamicMachine(registeredMachine.registryName(), registeredMachine.displayNameKey(),
                registeredMachine.pattern(), registeredMachine.controller(), registeredMachine.appearance(),
                registeredMachine.portRequirements(), registeredMachine.portTierRequirements(),
                registeredMachine.dynamicPatterns(), registeredMachine.modifierReplacements(),
                registeredMachine.maxParallelism(), registeredMachine.parallelizable(), registeredMachine.hasFactory(),
                registeredMachine.factoryThreadLimit(), registeredMachine.factoryThreads(), registeredMachine.role(),
                registeredMachine.acceptedModuleIds(), registeredMachine.structureStages(),
                registeredMachine.failureAction(), RecipeBehavior.builder()
                        .preServerTick(context -> {
                            if (!invokeHooks.get()) return;
                            preCalls.incrementAndGet();
                            context.screenText().append(ControllerScreenTextScope.CONTROLLER,
                                    MMCR.id("recipe_hook_status"), Component.literal("pre"));
                        })
                        .postServerTick(context -> {
                            if (!invokeHooks.get()) return;
                            postCalls.incrementAndGet();
                            context.screenText().append(ControllerScreenTextScope.CONTROLLER,
                                    MMCR.id("recipe_hook_status"), Component.literal(postCalls.get() == 1 ? "post" : "post recovered"));
                        })
                        .build());

        int controllerX = 240 + 15 - Math.floorMod(helper.absolutePos(BlockPos.ZERO).getX(), 16);
        BlockPos controllerBlockPos = new BlockPos(controllerX, 1, 1);
        ServerLevel level = helper.getLevel();
        helper.setBlock(controllerBlockPos, ModBlocks.controllerFor(machineId).get().defaultBlockState());
        MachineControllerBlockEntity controller = helper.getBlockEntity(controllerBlockPos);
        BlockPos controllerPos = controller.getBlockPos();
        ChunkPos crossChunk = new ChunkPos((controllerPos.getX() + 1) >> 4, controllerPos.getZ() >> 4);
        level.setChunkForced(crossChunk.x, crossChunk.z, true);
        controller.setMachine(recipeMachine);
        controller.setStructureCheckIntervalForTesting(1);
        controller.setStructureScanBatchesForTesting(1);
        ServerPlayer observer = observer(helper);
        observer.containerMenu = new MachineControllerMenu(1, new Inventory(helper.makeMockPlayer(GameType.SURVIVAL)), controller);
        level.players().add(observer);
        ControllerScreenTextCache.clear(controllerPos);
        ControllerSyncEvents.onMenuOpen(new PlayerContainerEvent.Open(observer, observer.containerMenu));
        helper.assertTrue(screenTextPackets(observer) == 1
                        && lastScreenTextPacket(observer).controllerPos().equals(controllerPos)
                        && lastScreenTextPacket(observer).lines().isEmpty(),
                "Menu Open sends one empty baseline before recipe hooks");

        helper.runAfterDelay(2, () -> {
            invokeHooks.set(true);
            controller.serverTick();
            helper.assertTrue(!controller.structureSnapshot().formed()
                            && preCalls.get() == 0 && postCalls.get() == 0,
                    "unformed recipe machine does not invoke machine-level hooks");
            invokeHooks.set(false);
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
                if (x != 0 || z != 0) {
                    helper.setBlock(controllerBlockPos.offset(x, 0, z), ModBlocks.CASING.get().defaultBlockState());
                }
            }
            controller.handleStructureBlockChanged(controllerBlockPos.offset(1, 0, 0));
            controller.serverTick();
            helper.runAfterDelay(10, () -> {
                helper.assertTrue(controller.structureSnapshot().formed()
                                && controller.structureSnapshot().structureAreaLoaded()
                                && controller.structureSnapshot().criticalChunks().contains(crossChunk),
                        "formed recipe machine has a loaded structure area spanning the critical chunk");
                invokeHooks.set(true);
                int packetsBefore = screenTextPackets(observer);
                controller.serverTick();
                helper.assertTrue(preCalls.get() == 1 && postCalls.get() == 1,
                        "formed recipe machine invokes both machine-level hooks");
                ControllerScreenTextSnapshot snapshot = runtime(controller).screenText().snapshot();
                helper.assertTrue(snapshot.lines().size() == 1
                                && snapshot.lines().getFirst().lineId().equals(MMCR.id("recipe_hook_status"))
                                && snapshot.lines().getFirst().text().getString().equals("post"),
                        "post hook replaces the keyed text written by pre hook");
                helper.assertTrue(screenTextPackets(observer) == packetsBefore + 1,
                        "hook text sends one controller payload");
                applyLastScreenTextPacket(observer);
                helper.assertTrue(hasText(ControllerScreenTextCache.linesAt(controllerPos), "post"),
                        "hook text reaches the client cache");
                invokeHooks.set(false);

                int pausedPackets = screenTextPackets(observer);
                helper.setBlock(controllerBlockPos.below(), Blocks.REDSTONE_TORCH.defaultBlockState());
                controller.serverTick();
                helper.assertTrue(controller.isRedstonePaused(), "redstone signal pauses the recipe machine");
                var paused = MachineRuntime.query(level, controllerPos).orElseThrow();
                helper.assertTrue(paused.redstonePaused() && !paused.active(), "Inspection distinguishes pause from activity");
                helper.assertTrue(preCalls.get() == 1 && postCalls.get() == 1
                                && screenTextPackets(observer) == pausedPackets,
                        "redstone pause skips hooks and does not resend unchanged text");

                // Changing LIT in place with no neighbor updates must be visible in this same game tick.
                BlockPos torch = controllerPos.below();
                level.setBlock(torch, level.getBlockState(torch).setValue(RedstoneTorchBlock.LIT, false),
                        Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                controller.serverTick();
                helper.assertTrue(!controller.isRedstonePaused(), "unnotified signal change resumes the recipe machine");
                helper.setBlock(controllerBlockPos.below(), Blocks.AIR.defaultBlockState());

                ControllerSyncEvents.onMenuClose(new PlayerContainerEvent.Close(observer, observer.containerMenu));
                observer.containerMenu = observer.inventoryMenu;
                level.players().remove(observer);
                level.setChunkForced(crossChunk.x, crossChunk.z, false);
                MachineControllerBlockEntity.markStructureChunkUnloaded(level, crossChunk);
                helper.assertTrue(!controller.structureSnapshot().structureAreaLoaded(),
                        "unload notification updates the published structure state");
                helper.runAfterDelay(2, () -> {
                    invokeHooks.set(true);
                    int callsBeforeUnload = preCalls.get() + postCalls.get();
                    controller.serverTick();
                    helper.assertTrue(preCalls.get() + postCalls.get() == callsBeforeUnload,
                            "unloaded recipe machine does not invoke machine-level hooks");
                    invokeHooks.set(false);

                    level.setChunkForced(crossChunk.x, crossChunk.z, true);
                    level.players().add(observer);
                    helper.runAfterDelay(2, () -> {
                        MachineControllerBlockEntity.markStructureChunkDirty(level, crossChunk);
                        helper.assertTrue(level.hasChunk(crossChunk.x, crossChunk.z)
                                        && controller.structureSnapshot().formed()
                                        && controller.structureSnapshot().structureAreaLoaded(),
                                "formed recipe machine recovers after its critical area is loaded");
                        int reopeningPackets = uiSnapshotPackets(observer).size();
                        observer.setPos(controllerPos.getX() + 0.5, controllerPos.getY(), controllerPos.getZ() + 0.5);
                        MachineControllerMenu recoveryMenu = new MachineControllerMenu(2, new Inventory(observer), controller);
                        observer.containerMenu = recoveryMenu;
                        ControllerSyncEvents.onMenuOpen(new PlayerContainerEvent.Open(observer, observer.containerMenu));
                        ControllerUiEvents.opened(new PlayerContainerEvent.Open(observer, observer.containerMenu));
                        var baseline = decodeUiSnapshot(observer);
                        var baselineText = baseline.snapshotData().lines();
                        var currentText = screenTextSnapshot(controller).lines();
                        helper.assertTrue(recoveryMenu.uiServerSession().active()
                                        && uiSnapshotPackets(observer).size() == reopeningPackets + 1
                                        && baseline.containerId() == recoveryMenu.containerId
                                        && baseline.sessionId().equals(recoveryMenu.uiOpenData().sessionId())
                                        && baseline.snapshotData().controllerPos().equals(controllerPos)
                                        && baselineText.size() == currentText.size() && baselineText.size() == 1
                                        && baselineText.getFirst().id().equals(currentText.getFirst().lineId())
                                        && baselineText.getFirst().text().equals(currentText.getFirst().text()),
                                "Recovery Open sends exactly one current baseline before the next hook callback");
                        invokeHooks.set(true);
                        int restoredPackets = uiSnapshotPackets(observer).size();
                        controller.serverTick();
                        recoveryMenu.broadcastChanges();
                        helper.assertTrue(preCalls.get() == 2 && postCalls.get() == 2,
                                "loaded formed recipe machine invokes hooks after area recovery");
                        var recovered = decodeUiSnapshot(observer);
                        helper.assertTrue(uiSnapshotPackets(observer).size() == restoredPackets + 1
                                        && recovered.sessionId().equals(baseline.sessionId())
                                        && recovered.revision() > baseline.revision()
                                        && recovered.snapshotData().lines().size() == 1
                                        && recovered.snapshotData().lines().getFirst().id().equals(MMCR.id("recipe_hook_status"))
                                        && recovered.snapshotData().lines().getFirst().text().getString().equals("post recovered")
                                        && baseline.snapshotData().lines().getFirst().text().getString().equals("post"),
                                "Recovered hook text round-trips through the actual UI codec without changing the opening baseline");
                        ControllerSyncEvents.onMenuClose(new PlayerContainerEvent.Close(observer, observer.containerMenu));
                        ControllerUiEvents.closed(new PlayerContainerEvent.Close(observer, observer.containerMenu));
                        observer.containerMenu = observer.inventoryMenu;
                        level.players().remove(observer);
                        helper.succeed();
                    });
                });
            });
        });
    }

    public void redstonePausesAndResumesControllerRecipeProgress(GameTestHelper helper) {
        BlockPos controllerPos = new BlockPos(1, 1, 1);
        BlockPos inputPos = controllerPos.offset(1, 0, 0);
        helper.setBlock(controllerPos, ModBlocks.controllerFor(MMCR.id("controller_tick")).get().defaultBlockState());
        helper.setBlock(inputPos, ModBlocks.BLOCKS.get("item_input_bus").get().defaultBlockState());
        insert(helper.<ItemInputBusBlockEntity>getBlockEntity(inputPos).nativeItemHandler(), 0,
                new ItemStack(Items.IRON_INGOT));
        ResourceLocation recipeId = MMCR.id("controller_tick_redstone_pause");
        RecipeRegistry.registerStatic(MachineRecipe.fromCanonical(recipeId, MMCR.id("controller_tick"), 20,
                List.of(MachineRequirement.fromInput(
                        new MachineIngredient.ItemIngredient(Ingredient.of(Items.IRON_INGOT), 1))), List.of(),
                List.of(), 0, 1, false, false, false, Set.of()));

        MachineControllerBlockEntity controller = helper.getBlockEntity(controllerPos);
        controller.setMachine(MachineRegistry.getMachine(MMCR.id("controller_tick")));
        controller.serverTick();
        controller.serverTick();
        int progressBeforePause = controller.runtimeSnapshot().crafting().tick();
        helper.assertTrue(progressBeforePause > 0, "Recipe started before redstone pause");

        helper.setBlock(controllerPos.above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        for (int tick = 0; tick < 4; tick++) controller.serverTick();
        helper.assertTrue(controller.isRedstonePaused(), "Direct redstone signal pauses controller");
        helper.assertTrue(controller.runtimeSnapshot().crafting().status().isPaused(),
                "Powered controller publishes paused crafting state");

        helper.setBlock(controllerPos.above(), Blocks.AIR.defaultBlockState());
        controller.serverTick();
        helper.assertTrue(controller.runtimeSnapshot().crafting().recipeId() != null,
                "Removing redstone resumes the paused recipe");
        helper.assertTrue(controller.runtimeSnapshot().crafting().tick() > progressBeforePause,
                "Recipe resumes from paused progress");
        helper.succeed();
    }

    public void statefulExampleCountsCommittedBatchesPerController(GameTestHelper helper) {
        var firstPos = new BlockPos(2, 2, 3);
        var secondPos = firstPos.above(4);
        var first = placeStatefulExample(helper, firstPos);
        var second = placeStatefulExample(helper, secondPos);
        var firstInput = helper.<ItemInputBusBlockEntity>getBlockEntity(firstPos.west()).nativeItemHandler();
        var secondInput = helper.<ItemInputBusBlockEntity>getBlockEntity(secondPos.west()).nativeItemHandler();
        var firstOutput = helper.<ItemOutputBusBlockEntity>getBlockEntity(firstPos.east()).nativeItemHandler();
        var secondOutput = helper.<ItemOutputBusBlockEntity>getBlockEntity(secondPos.east()).nativeItemHandler();
        insert(firstInput, 0, new ItemStack(Items.IRON_INGOT));

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(showsBatches(first, 1) && showsBatches(second, 0),
                        "Only the controller supplied with iron counts a conversion"))
                .thenExecute(() -> {
                    helper.assertTrue(count(firstOutput, Items.GOLD_NUGGET) == 1 && count(secondOutput, Items.GOLD_NUGGET) == 0,
                            "The displayed batch counts match actual outputs");
                    insert(firstInput, 0, new ItemStack(Items.IRON_INGOT));
                    insert(secondInput, 0, new ItemStack(Items.IRON_INGOT));
                })
                .thenWaitUntil(() -> helper.assertTrue(showsBatches(first, 2) && showsBatches(second, 1),
                        "Both controllers retain their own batch count"))
                .thenExecute(() -> helper.assertTrue(count(firstOutput, Items.GOLD_NUGGET) == 2
                                && count(secondOutput, Items.GOLD_NUGGET) == 1,
                        "Each subsequent batch produced one more nugget"))
                .thenSucceed();
    }

    private static MachineControllerBlockEntity placeStatefulExample(GameTestHelper helper, BlockPos origin) {
        ResourceLocation id = MMCR.id("stateful_pure_tick_machine");
        Machine machine = MachineRegistry.getMachine(id);
        helper.assertTrue(machine != null, "Built-in provider registers the stateful example");
        machine.pattern().symbolsByPosition().forEach((relative, symbol) -> {
            if (symbol == 'X') helper.setBlock(origin.offset(relative), Blocks.GREEN_TERRACOTTA);
            if (symbol == 'A') helper.setBlock(origin.offset(relative), Blocks.GREEN_WOOL);
        });
        helper.setBlock(origin.west(), ModBlocks.BLOCKS.get("item_input_bus").get());
        helper.setBlock(origin.east(), ModBlocks.BLOCKS.get("item_output_bus").get());
        BlockPos energyPos = origin.north().west();
        helper.setBlock(energyPos, ModBlocks.BLOCKS.get("energy_input_hatch").get());
        helper.<EnergyInputHatchBlockEntity>getBlockEntity(energyPos).energyStorage().setAmount(1_000);
        helper.setBlock(origin, ModBlocks.controllerFor(id).get().defaultBlockState()
                .setValue(MachineControllerBlock.FACING, Direction.SOUTH));
        return helper.getBlockEntity(origin);
    }

    private static boolean showsBatches(MachineControllerBlockEntity controller, long batches) {
        Component expected = Component.translatable("gui.mmcr_test.stateful_pure_tick.completed_batches", batches);
        return screenTextSnapshot(controller).lines().stream().anyMatch(line -> line.text().equals(expected));
    }

    public void formedTickCommitsPartialOutputAndDataAtomically(GameTestHelper helper) {
        ResourceLocation machineId = MMCR.id("task7_tick_io");
        BlockPos controllerPos = new BlockPos(3, 1, 3);
        BlockPos firstInputPos = controllerPos.west();
        BlockPos secondInputPos = controllerPos.west(2);
        BlockPos firstOutputPos = controllerPos.east();
        BlockPos secondOutputPos = controllerPos.east(2);
        BlockPos energyPos = controllerPos.south();
        BlockPos storagePos = controllerPos.south(2);

        helper.setBlock(controllerPos, ModBlocks.controllerFor(machineId).get().defaultBlockState()
                .setValue(MachineControllerBlock.FACING, Direction.SOUTH));
        helper.setBlock(firstInputPos, ModBlocks.BLOCKS.get("item_input_bus").get().defaultBlockState());
        helper.setBlock(secondInputPos, ModBlocks.BLOCKS.get("item_input_bus").get().defaultBlockState());
        helper.setBlock(firstOutputPos, ModBlocks.BLOCKS.get("item_output_bus").get().defaultBlockState());
        helper.setBlock(secondOutputPos, ModBlocks.BLOCKS.get("item_output_bus").get().defaultBlockState());
        helper.setBlock(energyPos, ModBlocks.BLOCKS.get("energy_input_hatch").get().defaultBlockState());
        helper.setBlock(storagePos, ModBlocks.DATA_STORAGE.get().defaultBlockState());

        ItemInputBusBlockEntity firstInput = helper.getBlockEntity(firstInputPos);
        ItemInputBusBlockEntity secondInput = helper.getBlockEntity(secondInputPos);
        ItemOutputBusBlockEntity firstOutput = helper.getBlockEntity(firstOutputPos);
        ItemOutputBusBlockEntity secondOutput = helper.getBlockEntity(secondOutputPos);
        EnergyInputHatchBlockEntity energy = helper.getBlockEntity(energyPos);
        DataStorageBlockEntity storage = helper.getBlockEntity(storagePos);
        insert(firstInput.nativeItemHandler(), 0, new ItemStack(Items.IRON_INGOT));
        insert(secondInput.nativeItemHandler(), 0, new ItemStack(Items.IRON_INGOT));
        insert(firstOutput.nativeItemHandler(), 0, new ItemStack(Items.GOLD_NUGGET, 63));
        fillOutput(firstOutput, 0);
        fillOutput(secondOutput, -1);
        energy.energyStorage().setAmount(5L);
        storage.storage().set("ticks", DataValue.of(0L));

        DynamicMachine registeredMachine = (DynamicMachine) MachineRegistry.getMachine(machineId);
        AtomicBoolean executed = new AtomicBoolean();
        Machine tickMachine = new DynamicMachine(machineId, registeredMachine.displayNameKey(), new BlockArray(Map.of(
                firstInputPos.subtract(controllerPos), new BlockPredicate.OfBlock(
                        ModBlocks.BLOCKS.get("item_input_bus").get()),
                secondInputPos.subtract(controllerPos), new BlockPredicate.OfBlock(
                        ModBlocks.BLOCKS.get("item_input_bus").get()),
                firstOutputPos.subtract(controllerPos), new BlockPredicate.OfBlock(
                        ModBlocks.BLOCKS.get("item_output_bus").get()),
                secondOutputPos.subtract(controllerPos), new BlockPredicate.OfBlock(
                        ModBlocks.BLOCKS.get("item_output_bus").get()),
                energyPos.subtract(controllerPos), new BlockPredicate.OfBlock(
                        ModBlocks.BLOCKS.get("energy_input_hatch").get()),
                storagePos.subtract(controllerPos), new BlockPredicate.OfBlock(ModBlocks.DATA_STORAGE.get()))),
                registeredMachine.controller(), registeredMachine.appearance(), registeredMachine.portRequirements(),
                registeredMachine.portTierRequirements(), registeredMachine.dynamicPatterns(),
                registeredMachine.modifierReplacements(), registeredMachine.maxParallelism(),
                registeredMachine.parallelizable(), registeredMachine.hasFactory(), registeredMachine.factoryThreadLimit(),
                registeredMachine.factoryThreads(), registeredMachine.role(), registeredMachine.acceptedModuleIds(),
                List.of(), registeredMachine.failureAction(),
                TickBehavior.builder().serverTick(context -> {
                    if (!executed.compareAndSet(false, true)) return;
                    helper.assertTrue(context.dataStorage() != null,
                            "Tick callback resolves the formed DataStorage");
                    MachineIoPlan plan = context.ioPlan()
                            .addInput(new ItemRequirement(
                                    IOType.INPUT,
                                    Ingredient.of(Items.IRON_INGOT), 2, ItemStack.EMPTY, 1F,
                                    DataComponentPredicateSet.EMPTY, 1F))
                            .addInput(new EnergyRequirement(5))
                            .addOutput(new ItemRequirement(
                                    IOType.OUTPUT, null, 0,
                                    new ItemStack(Items.GOLD_NUGGET, 3), 1F,
                                    DataComponentPredicateSet.EMPTY, 1F),
                                    OutputPolicy.ALLOW_PARTIAL);
                    List<ItemStack> firstInputBeforeSimulation = snapshot(firstInput.nativeItemHandler());
                    List<ItemStack> secondInputBeforeSimulation = snapshot(secondInput.nativeItemHandler());
                    List<ItemStack> firstOutputBeforeSimulation = snapshot(firstOutput.nativeItemHandler());
                    List<ItemStack> secondOutputBeforeSimulation = snapshot(secondOutput.nativeItemHandler());
                    long energyBeforeSimulation = energy.energyStorage().getAmountAsLong();
                    Map<String, DataValue> dataBeforeSimulation = storage.storage().values();
                    MachineIoPlan.Simulation simulation = plan.simulate();
                    helper.assertTrue(simulation.inputsSatisfied() && simulation.energySatisfied(),
                            "Tick simulation accepts the complete input and energy plan");
                    helper.assertTrue(simulation.outputs().size() == 1
                                    && simulation.outputs().getFirst().requested() == 3L
                                    && simulation.outputs().getFirst().accepted() == 1L
                                    && simulation.outputs().getFirst().fit() == OutputFit.PARTIAL,
                            "Tick simulation reports the one-item partial output fit");
                    helper.assertTrue(sameStacks(firstInputBeforeSimulation, snapshot(firstInput.nativeItemHandler()))
                                    && sameStacks(secondInputBeforeSimulation, snapshot(secondInput.nativeItemHandler()))
                                    && sameStacks(firstOutputBeforeSimulation, snapshot(firstOutput.nativeItemHandler()))
                                    && sameStacks(secondOutputBeforeSimulation, snapshot(secondOutput.nativeItemHandler()))
                                    && energy.energyStorage().getAmountAsLong() == energyBeforeSimulation
                                    && dataBeforeSimulation.equals(storage.storage().values()),
                            "Tick simulation leaves input, energy, output, and DataStorage state unchanged");
                    MachineIoPlan.CommitResult commit = plan.commit(transaction ->
                            storage.storage().set("ticks", DataValue.of(1L), transaction));
                    helper.assertTrue(commit.successful(), "Tick commit succeeds with the shared transaction");
                }).build());

        MachineControllerBlockEntity controller = helper.getBlockEntity(controllerPos);
        controller.setMachine(tickMachine);
        helper.runAtTickTime(20, () -> {
            helper.assertTrue(controller.structureSnapshot().formed(), "Real Tick machine forms with all I/O parts");
            helper.assertTrue(executed.get(), "Formed Tick machine invokes its server callback");
            helper.assertTrue(count(firstInput.nativeItemHandler(), Items.IRON_INGOT)
                            + count(secondInput.nativeItemHandler(), Items.IRON_INGOT) == 0L,
                    "Tick commit consumes both input buses according to the complete plan");
            helper.assertTrue(energy.energyStorage().getAmountAsLong() == 0L,
                    "Tick commit consumes the complete energy plan");
            helper.assertTrue(firstOutput.nativeItemHandler().amount(0) == 64L
                            && count(firstOutput.nativeItemHandler(), Items.GOLD_NUGGET) - 63L == 1L
                            && count(secondOutput.nativeItemHandler(), Items.GOLD_NUGGET) == 0L,
                    "Partial output commit writes only the accepted item");
            helper.assertTrue(storage.storage().get("ticks").map(DataValue.of(1L)::equals).orElse(false),
                    "DataStorage writes commit with the Tick I/O transaction");
            helper.succeed();
        });
    }

    private static void fillOutput(ItemOutputBusBlockEntity output, int retainedGoldSlot) {
        LongItemStorage itemStorage = output.nativeItemHandler();
        for (int slot = 0; slot < itemStorage.size(); slot++) {
                if (slot != retainedGoldSlot) {
                itemStorage.setContents(slot, new ItemStack(Items.COBBLESTONE), 64L);
                }
        }
    }

    private static void insert(LongItemStorage storage, int slot, ItemStack stack) {
        storage.setContents(slot, stack, stack.getCount());
    }

    private static long count(LongItemStorage storage, Item item) {
        long amount = 0L;
        for (int slot = 0; slot < storage.size(); slot++) {
            ItemStack resource = storage.resource(slot);
            if (!resource.isEmpty() && resource.is(item)) amount += storage.amount(slot);
        }
        return amount;
    }

    private static List<ItemStack> snapshot(LongItemStorage storage) {
        List<ItemStack> stacks = new ArrayList<>(storage.size());
        for (int slot = 0; slot < storage.size(); slot++) {
            ItemStack resource = storage.resource(slot);
            stacks.add(resource.isEmpty() ? ItemStack.EMPTY
                    : resource.copyWithCount((int) Math.min(storage.amount(slot), Integer.MAX_VALUE)));
        }
        return List.copyOf(stacks);
    }

    private static boolean sameStacks(List<ItemStack> expected, List<ItemStack> actual) {
        if (expected.size() != actual.size()) return false;
        for (int slot = 0; slot < expected.size(); slot++) {
            ItemStack expectedStack = expected.get(slot);
            ItemStack actualStack = actual.get(slot);
            if (expectedStack.isEmpty() || actualStack.isEmpty()) {
                if (expectedStack.isEmpty() != actualStack.isEmpty()) return false;
                continue;
            }
            if (expectedStack.getCount() != actualStack.getCount()
                    || !ItemStack.isSameItemSameComponents(expectedStack, actualStack)) return false;
        }
        return true;
    }

    private static ControllerScreenTextSnapshot screenTextSnapshot(MachineControllerBlockEntity controller) {
        return runtime(controller).screenText().snapshot();
    }

    private static MachineControllerRuntime runtime(MachineControllerBlockEntity controller) {
        try {
            Field field = MachineControllerBlockEntity.class.getDeclaredField("runtime");
            field.setAccessible(true);
            return (MachineControllerRuntime) field.get(controller);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Unable to inspect controller text snapshot", exception);
        }
    }

    private static ServerPlayer observer(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerPlayer player = new ServerPlayer(server, helper.getLevel(),
                new GameProfile(UUID.randomUUID(), "mmcr-controller-tick-observer"),
                ClientInformation.createDefault());
        player.connection = new RecordingConnection(server, player);
        return player;
    }

    private static int screenTextPackets(ServerPlayer player) {
        return (int) ((RecordingConnection) player.connection).packets.stream()
                .filter(packet -> packet instanceof ClientboundCustomPayloadPacket(
                        net.minecraft.network.protocol.common.custom.CustomPacketPayload payload
                )
                        && payload instanceof PktControllerScreenTextPayload)
                .count();
    }

    private static List<PktControllerUiSnapshotPayload> uiSnapshotPackets(ServerPlayer player) {
        return ((RecordingConnection) player.connection).packets.stream()
                .filter(ClientboundCustomPayloadPacket.class::isInstance)
                .map(packet -> ((ClientboundCustomPayloadPacket) packet).payload())
                .filter(PktControllerUiSnapshotPayload.class::isInstance)
                .map(PktControllerUiSnapshotPayload.class::cast).toList();
    }

    private static PktControllerUiSnapshotPayload decodeUiSnapshot(ServerPlayer player) {
        byte[] bytes = ControllerUiPayloadCodec.encodeBounded(PktControllerUiSnapshotPayload.STREAM_CODEC,
                uiSnapshotPackets(player).getLast(), player.level().registryAccess(), ControllerUiPayloadCodec.SNAPSHOT_LIMIT);
        return ControllerUiPayloadCodec.decodeExact(PktControllerUiSnapshotPayload.STREAM_CODEC, bytes,
                player.level().registryAccess(), ControllerUiPayloadCodec.SNAPSHOT_LIMIT);
    }

    private static PktControllerScreenTextPayload lastScreenTextPacket(ServerPlayer player) {
        return ((RecordingConnection) player.connection).packets.stream()
                .filter(packet -> packet instanceof ClientboundCustomPayloadPacket(
                        net.minecraft.network.protocol.common.custom.CustomPacketPayload payload
                )
                        && payload instanceof PktControllerScreenTextPayload)
                .map(packet -> (PktControllerScreenTextPayload) ((ClientboundCustomPayloadPacket) packet).payload())
                .reduce((first, second) -> second)
                .orElseThrow();
    }

    private static void applyLastScreenTextPacket(ServerPlayer player) {
        PktControllerScreenTextPayload payload = lastScreenTextPacket(player);
        ControllerScreenTextCache.replace(payload.controllerPos(), payload.revision(), payload.lines());
    }

    private static boolean hasText(List<ControllerScreenTextSnapshot.Line> lines, String text) {
        return lines.stream().anyMatch(line -> line.text().getString().equals(text));
    }

    /**
     * Captures controller screen text payloads without requiring a network client.
     *
     * @author howxu <dev@howxu.cn>
     */
    private static final class RecordingConnection extends ServerGamePacketListenerImpl {
        private final List<Packet<?>> packets = new ArrayList<>();

        private RecordingConnection(MinecraftServer server, ServerPlayer player) {
            super(server, new Connection(PacketFlow.CLIENTBOUND), player,
                    CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "mmcr-controller-tick-connection"), false));
        }

        @Override
        public void send(Packet<?> packet) {
            packets.add(packet);
        }
    }
}
