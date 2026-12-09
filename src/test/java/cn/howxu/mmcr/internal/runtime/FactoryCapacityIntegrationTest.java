package cn.howxu.mmcr.internal.runtime;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.controller.ui.ControllerUiSnapshot;
import cn.howxu.mmcr.api.controller.ui.UiProtocolRegistration;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.machine.MachineControllerSpec;
import cn.howxu.mmcr.api.machine.MachineDefinitions;
import cn.howxu.mmcr.api.machine.MachineRegistration;
import cn.howxu.mmcr.api.machine.PortRequirementSpec;
import cn.howxu.mmcr.api.machine.definition.ModifierDefinition;
import cn.howxu.mmcr.api.machine.definition.RecipeBehavior;
import cn.howxu.mmcr.api.machine.modifier.MachineModifier;
import cn.howxu.mmcr.api.machine.modifier.ModifierStacking;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.ParallelTier;
import cn.howxu.mmcr.api.recipe.modifier.ModifierRegistry;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.client.controller.ui.ControllerUiClientSession;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.menu.ControllerMenuOpenData;
import cn.howxu.mmcr.internal.menu.FactoryControllerMenu;
import cn.howxu.mmcr.internal.network.ui.ControllerUiPayloadCodec;
import cn.howxu.mmcr.internal.network.ui.PktControllerUiSnapshotPayload;
import cn.howxu.mmcr.internal.port.UpgradeBusSize;
import cn.howxu.mmcr.internal.runtime.ui.ControllerUiSnapshotData;
import cn.howxu.mmcr.internal.tile.FactorySchedulerBlockEntity;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.internal.tile.ParallelControllerBlockEntity;
import cn.howxu.mmcr.internal.tile.UpgradeBusBlockEntity;
import cn.howxu.mmcr.registry.ModBlocks;
import cn.howxu.mmcr.registry.ModItems;
import cn.howxu.mmcr.registry.ModUIs;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RecipeTestMachine;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static cn.howxu.mmcr.test.RecipeTestMachine.item;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.endLevelTick;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.materialMatch;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.runLevelTick;
import static org.assertj.core.api.Assertions.assertThat;

/** Real upgrade notifications and the client-visible shape of the resulting paid lanes.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
class FactoryCapacityIntegrationTest {
    private ServerThreadTestScope thread;
    private ServerLevel level;

    @BeforeAll static void bootstrap() throws Exception {
        TestBootstrap.bootstrapCapabilities();
        ConfigTestSupport.ensureServerConfigLoaded();
    }
    @BeforeEach void setup() throws Exception { thread = ServerThreadTestScope.open(); }
    @AfterEach void cleanup() throws Exception {
        try { if (level != null) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level)); }
        finally { thread.close(); }
    }
    private static List<Boolean> submit(MachineControllerBlockEntity controller, MachineRecipe recipe) {
        var receipts = new ArrayList<Boolean>();
        controller.submitRecipeCandidate(materialMatch(controller, recipe), receipts::add);
        return receipts;
    }

    @Test void a_ratio_upgrade_changes_new_batches_not_the_paid_base_and_shrinking_discards_only_the_tail() {
        var id = MMCR.id("upgrade_admission");
        var upgrade = id.withSuffix("_boost");
        var veto = id.withSuffix("_single");
        if (MachineDefinitions.getRegistration(id) == null) {
            MachineDefinitions.beginRegistryPhase();
            MachineDefinitions.register(MachineRegistration.builder(id).allowModifier(upgrade).allowModifier(veto).build());
        }
        var scheduler = new FactorySchedulerBlockEntity(BlockPos.ZERO.west(), ModBlocks.BLOCKS.get("factory_controller").get().defaultBlockState());
        var bus = new UpgradeBusBlockEntity(UpgradeBusSize.NORMAL, BlockPos.ZERO.east(), ModBlocks.BLOCKS.get("upgrade_bus_normal").get().defaultBlockState());
        var parallel = new ParallelControllerBlockEntity(ParallelTier.NORMAL, BlockPos.ZERO.above(), ModBlocks.BLOCKS.get("parallel_controller_normal").get().defaultBlockState());
        parallel.setCurrentParallelism(4);
        var input = RuntimeTestFixtures.itemInput(BlockPos.ZERO.below());
        RuntimeTestFixtures.setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT), 32);
        var machine = new DynamicMachine(id, id.getPath(), RuntimeTestFixtures.portPattern(scheduler, bus, parallel, input),
                MachineControllerSpec.defaultsFor(id), PortRequirementSpec.none(), List.of(), Map.of(), 5, true, true, 1);
        var controller = RuntimeTestFixtures.formedController(machine, scheduler, bus, parallel, input);
        level = (ServerLevel) controller.getLevel();
        var factory = RuntimeTestFixtures.controllerRuntime(controller).factoryRuntime();
        var originalDefs = ModifierRegistry.definitions();
        var originalItems = ModifierRegistry.modifierItems();
        var originalStacking = new HashMap<Identifier, ModifierStacking>();
        var originalLimits = new HashMap<Identifier, Integer>();
        for (var key : originalDefs.keySet()) {
            originalStacking.put(key, ModifierRegistry.stacking(key));
            long limit = ModifierRegistry.cappedItemCount(key, Long.MAX_VALUE);
            if (limit != Long.MAX_VALUE) originalLimits.put(key, Math.toIntExact(limit));
        }
        var boost = new ModifierDefinition(List.of(MachineModifier.numeric("parallelism", "machine", 0.5, "add_ratio", false),
                MachineModifier.numeric("factory_threads", "machine", 2, "add_ratio", false),
                MachineModifier.numeric("recipe_threads", "recipe", -0.75, "add_ratio", false),
                MachineModifier.numeric("duration", "input", -0.25, "add_ratio", false)));
        var single = new ModifierDefinition(List.of(MachineModifier.parallelized(false),
                MachineModifier.numeric("factory_threads", "machine", 3, "add_ratio", false)));
        var diamond = new ItemStack(Items.DIAMOND);
        var redstone = new ItemStack(Items.REDSTONE);
        try {
            ModifierRegistry.installSnapshot(Map.of(upgrade, boost, veto, single), Map.of(upgrade, List.of(diamond), veto, List.of(redstone)));
            var recipes = new ArrayList<MachineRecipe>();
            for (int n = 0; n < 4; n++) recipes.add(MachineRecipe.fromCanonical(id.withSuffix("_" + n), id, 100,
                    List.of(item(Items.IRON_INGOT)), List.of(), List.of(), 0, 4, false, true, false, Set.of()));
            assertThat(controller.getFactoryController()).isSameAs(scheduler);
            assertThat(submit(controller, recipes.getFirst())).containsExactly(true);
            var base = factory.activeRuntimes().getFirst();
            var paid = base.activeRecipe();
            assertThat(base.parallelism()).isEqualTo(4);
            assertThat(input.itemStorage().amount(0)).isEqualTo(28);
            assertThat(submit(controller, recipes.get(1))).containsExactly(false);
            RuntimeTestFixtures.setItem(bus.itemStorage(), 0, diamond, 1);
            assertThat(factory.laneLimit()).isEqualTo(3);
            assertThat(submit(controller, recipes.getFirst())).containsExactly(false);
            assertThat(submit(controller, recipes.get(1))).containsExactly(true);
            assertThat(submit(controller, recipes.get(2))).containsExactly(true);
            var tails = factory.activeRuntimes().stream().filter(job -> job != base).toList();
            assertThat(tails).hasSize(2).allSatisfy(job -> {
                assertThat(job.totalTick()).isEqualTo(75);
                assertThat(job.parallelism()).isEqualTo(5);
            });
            assertThat(input.itemStorage().amount(0)).isEqualTo(18);
            RuntimeTestFixtures.extractItem(bus.itemStorage(), 0, 1, false);
            assertThat(factory.activeRuntimes()).containsExactly(base);
            assertThat(tails).noneMatch(factory::contains).noneMatch(CraftingRuntime::active);
            assertThat(controller.recipeRuntime().freeSlots()).isZero();
            assertThat(base.activeRecipe()).isSameAs(paid);
            assertThat(base.totalTick()).isEqualTo(100);
            assertThat(base.parallelism()).isEqualTo(4);
            assertThat(input.itemStorage().amount(0)).isEqualTo(18);
            RuntimeTestFixtures.setItem(bus.itemStorage(), 0, redstone, 1);
            assertThat(factory.laneLimit()).isEqualTo(4);
            for (int n = 1; n < 4; n++) assertThat(submit(controller, recipes.get(n))).containsExactly(true);
            runLevelTick(level); endLevelTick(level);
            assertThat(base.activeRecipe()).isSameAs(paid);
            assertThat(factory.activeRuntimes()).hasSize(4).allSatisfy(job -> {
                assertThat(job.parallelism()).isEqualTo(job == base ? 4 : 1);
                assertThat(job.tickCount()).isOne();
            });
            assertThat(input.itemStorage().amount(0)).isEqualTo(15);
        } finally { ModifierRegistry.installSnapshot(originalDefs, originalItems, originalStacking, originalLimits); }
    }

    @Test void removing_the_disperser_retires_the_paid_tail_on_the_next_ui_snapshot_not_at_its_old_deadline() throws Exception {
        var cell = RecipeTestMachine.form("tail_snapshot", 1, RecipeBehavior.defaults());
        var controller = cell.owner();
        level = cell.level();
        var scheduler = controller.getFactoryController();
        RuntimeTestFixtures.setItem(scheduler.itemStorage(), 0, new ItemStack(ModItems.THREAD_DISPERSER.get()), 1);
        cell.stock(Items.IRON_INGOT, 2); cell.energy().energyStorage().setAmount(100);
        var base = cell.recipe("base_output", 2, item(Items.IRON_INGOT), new EnergyRequirement(7));
        var tail = cell.recipe("tail_output", 2, item(Items.IRON_INGOT), new EnergyRequirement(11));
        assertThat(submit(controller, base)).containsExactly(true);
        assertThat(submit(controller, tail)).containsExactly(true);
        var factory = RuntimeTestFixtures.controllerRuntime(controller).factoryRuntime();
        var retired = cell.active().getLast();
        var opening = new ControllerMenuOpenData(UUID.randomUUID(), level.dimension(), controller.getBlockPos(),
                controller.currentRecipePoolId(), ControllerUiSnapshot.Kind.FACTORY, ControllerUiSnapshot.Role.NORMAL,
                false, 0, Optional.empty(), List.of());
        if (!ModUIs.FACTORY_CONTROLLER.isBound()) {
            var holder = DeferredHolder.class.getDeclaredField("holder"); holder.setAccessible(true);
            holder.set(ModUIs.FACTORY_CONTROLLER, Holder.direct(new MenuType<>(FactoryControllerMenu::clientOpen, FeatureFlags.VANILLA_SET)));
        }
        var menu = new FactoryControllerMenu(3, new Inventory(null, null), opening);
        var protocols = new UiProtocolRegistration(List.of(opening.machineId())); protocols.freeze();
        var client = new ControllerUiClientSession(menu, opening, Component.translatable("machine.mmcr.test_cube"),
                level.registryAccess(), protocols, Runnable::run, System::nanoTime,
                packet -> { throw new AssertionError("Unexpected request"); }, () -> true, () -> menu,
                () -> { throw new AssertionError("Valid factory data closed the menu"); });
        var cache = new ControllerUiSnapshotData.CaptureCache();
        int accounting = factory.accountingUpdatesForTesting();
        var before = send(controller, menu, client, cache, 1);
        assertThat(factory.accountingUpdatesForTesting()).isEqualTo(accounting);
        assertThat(client.snapshot().activeThreadCount()).isEqualTo(2);
        assertThat(client.snapshot().lanes()).extracting(lane -> lane.recipeId().orElseThrow()).containsExactly(base.id(), tail.id());
        runLevelTick(level);
        assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(82);
        var retiredPresentation = factory.threadSnapshots().getLast();
        var field = FactoryRuntime.class.getDeclaredField("laneThreadSnapshots");
        field.setAccessible(true);
        var cached = (Map<?, ?>) field.get(factory);
        assertThat(cached.containsValue(retiredPresentation)).isTrue();
        RuntimeTestFixtures.extractItem(scheduler.itemStorage(), 0, 1, false);
        var shrunk = send(controller, menu, client, cache, 2);
        assertThat(shrunk.sameShape(before)).isFalse();
        assertThat(factory.contains(retired)).isFalse();
        assertThat(cached.containsValue(retiredPresentation)).isFalse();
        assertThat(retired.active()).isFalse();
        assertThat(client.snapshot().threadLimit()).isOne();
        assertThat(client.snapshot().activeThreadCount()).isOne();
        assertThat(client.snapshot().lanes()).singleElement().satisfies(lane -> {
            assertThat(lane.id()).isEqualTo("base"); assertThat(lane.recipeId()).contains(base.id());
            assertThat(lane.tick()).isOne(); assertThat(lane.totalTick()).isEqualTo(2); assertThat(lane.parallelism()).isOne();
        });
        runLevelTick(level);
        var progressed = send(controller, menu, client, cache, 3);
        assertThat(progressed.sameShape(shrunk)).isTrue();
        assertThat(client.snapshot().lanes().getFirst().tick()).isEqualTo(2);
        runLevelTick(level); endLevelTick(level);
        send(controller, menu, client, cache, 4);
        assertThat(client.snapshot().activeThreadCount()).isZero();
        assertThat(client.isOpen()).isTrue();
        assertThat(cell.input().itemStorage().amount(0)).isZero();
        assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(75);
        assertThat(cell.output().itemStorage().amount(0)).isOne();
    }

    private ControllerUiSnapshotData send(MachineControllerBlockEntity controller, FactoryControllerMenu menu,
            ControllerUiClientSession client, ControllerUiSnapshotData.CaptureCache cache, long revision) {
        var opening = menu.uiOpenData();
        var snapshot = cache.capture(opening.sessionId(), revision, opening.dimension(), opening.pos(), controller.runtimeSnapshot(),
                null, false, List.of(), Map.of());
        var codec = PktControllerUiSnapshotPayload.STREAM_CODEC;
        var body = ControllerUiPayloadCodec.encodeBounded(codec, new PktControllerUiSnapshotPayload(menu.containerId,
                opening.sessionId(), revision, snapshot), level.registryAccess(), ControllerUiPayloadCodec.SNAPSHOT_LIMIT);
        var packet = ControllerUiPayloadCodec.decodeExact(codec, body, level.registryAccess(), ControllerUiPayloadCodec.SNAPSHOT_LIMIT);
        assertThat(packet.snapshotData()).isEqualTo(snapshot);
        client.handle(packet);
        assertThat(client.snapshot().revision()).isEqualTo(revision);
        return packet.snapshotData();
    }
}
