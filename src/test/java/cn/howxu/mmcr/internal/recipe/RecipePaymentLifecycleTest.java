package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.plan.CapabilityResult;
import cn.howxu.mmcr.api.controller.ControllerScreenTextScope;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.machine.definition.RecipeBehavior;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.compat.appliedflux.loaded.capability.FluxEnergyInputCapability;
import cn.howxu.mmcr.compat.appliedflux.loaded.storage.FluxEnergyBuffer;
import cn.howxu.mmcr.internal.async.MachineAsyncCoordinator;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.multiblock.StructureClaimRegistry;
import cn.howxu.mmcr.internal.runtime.ControllerScreenTextState;
import cn.howxu.mmcr.internal.storage.LongEnergyStorage;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RecipeTestMachine;
import cn.howxu.mmcr.test.RecipeTestSupport;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static cn.howxu.mmcr.test.RecipeTestMachine.item;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.beginLevelTick;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.craftingRuntime;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.endLevelTick;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.materialMatch;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.runLevelTick;
import static org.assertj.core.api.Assertions.assertThat;

/** Recipe callbacks, paid handoff and prefetch at the actual server settlement boundary.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
class RecipePaymentLifecycleTest {
    private ServerThreadTestScope thread;
    private Map<Identifier, MachineRecipe> previous;
    private ServerLevel level;
    private RecipeTestMachine cell;

    @BeforeAll static void bootstrap() throws Exception {
        TestBootstrap.bootstrapCapabilities();
        ConfigTestSupport.ensureServerConfigLoaded();
    }
    @BeforeEach void setup() throws Exception {
        previous = RecipeRegistry.dynamicSnapshot();
        thread = ServerThreadTestScope.open();
    }
    @AfterEach void cleanup() throws Exception {
        try {
            if (level != null) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level));
            RecipeRegistry.replaceDynamic(previous);
        } finally { thread.close(); }
    }

    @ParameterizedTest @CsvSource({"0,true", "0,false", "1,true", "1,false"})
    void a_delivered_recipe_restarts_with_its_own_payment_or_searches_next_tick_for_a_newly_funded_one(int slots, boolean funded) throws Exception {
        var finish = new ArrayList<Long>();
        var behavior = RecipeBehavior.builder().beforeFinish(ctx -> finish.add(cell.output().itemStorage().amount(0))).build();
        cell = RecipeTestMachine.form("paid_short_handoff", slots, behavior);
        level = cell.level();
        var workers = new ArrayDeque<Runnable>();
        cell.installWorkers(MachineAsyncCoordinator.forTesting(workers::add));
        var recipe = cell.recipe("handoff_one_tick", 1, item(Items.IRON_INGOT), new EnergyRequirement(7));
        RecipeRegistry.replaceDynamic(Map.of(recipe.id(), recipe));
        cell.stock(Items.IRON_INGOT, funded ? 2 : 1);
        cell.energy().energyStorage().setAmount(100);
        var receipts = new ArrayList<Boolean>();
        cell.owner().submitRecipeCandidate(materialMatch(cell.owner(), recipe), receipts::add);
        assertThat(receipts).containsExactly(true);
        var first = cell.active().getFirst().activeRecipe();
        runLevelTick(level); endLevelTick(level);
        assertThat(cell.active().getFirst().finishPending()).isTrue();
        assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(93);
        assertThat(finish).isEmpty();
        assertThat(cell.output().itemStorage().amount(0)).isZero();
        var discovery = cell.owner().recipeRuntime();
        long searches = discovery.collectionsForTesting();
        runLevelTick(level); endLevelTick(level);
        assertThat(finish).containsExactly(0L);
        assertThat(cell.output().itemStorage().amount(0)).isOne();
        assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(93);
        assertThat(cell.input().itemStorage().amount(0)).isZero();
        assertThat(discovery.collectionsForTesting()).isEqualTo(searches);
        if (!funded) {
            assertThat(cell.active()).isEmpty();
            cell.stock(Items.IRON_INGOT, 1);
            runLevelTick(level);
            assertThat(discovery.collectionsForTesting()).isEqualTo(searches + 1);
            assertThat(cell.input().itemStorage().amount(0)).isOne();
            cell.drain(workers);
        }
        var next = cell.active().getFirst();
        assertThat(next.recipe()).isSameAs(recipe);
        assertThat(next.activeRecipe()).isNotSameAs(first);
        assertThat(next.tickCount()).isZero();
        assertThat(cell.input().itemStorage().amount(0)).isZero();
        runLevelTick(level); endLevelTick(level);
        assertThat(cell.output().itemStorage().amount(0)).isOne();
        assertThat(cell.energy().energyStorage().getAmountAsLong()).isEqualTo(86);
        runLevelTick(level); endLevelTick(level);
        assertThat(cell.active()).isEmpty();
        assertThat(finish).containsExactly(0L, 1L);
        assertThat(cell.output().itemStorage().amount(0)).isEqualTo(2);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void server_callback_and_its_screen_replacement_precede_a_contested_start(boolean veto) {
        var text = new AtomicReference<ControllerScreenTextState>();
        var hooks = new ArrayList<Thread>();
        var line = MMCR.id("admission");
        cell = RecipeTestMachine.form("contested_callback", 0, RecipeBehavior.builder().beforeStart(ctx -> {
            hooks.add(Thread.currentThread());
            var state = (ControllerScreenTextState) ctx.machineContext().screenText();
            text.set(state);
            state.append(ControllerScreenTextScope.CONTROLLER, line, Component.literal("quoted"));
            state.replace(line, Component.literal("checked"));
            state.append(ControllerScreenTextScope.OPERATION, MMCR.id("pending"), Component.literal("pending"));
            if (veto) ctx.cancel();
        }).build());
        level = cell.level();
        RuntimeTestFixtures.formNeighbor(cell.owner(), MMCR.id("callback_neighbor"), BlockPos.ZERO.east(2), cell.input());
        var recipe = cell.recipe("callback_start", 2, item(Items.IRON_INGOT));
        cell.stock(Items.IRON_INGOT, 1);
        var match = materialMatch(cell.owner(), recipe);
        assertThat(hooks).isEmpty();
        var receipts = new ArrayList<Boolean>();
        cell.owner().submitRecipeCandidate(match, receipts::add);
        assertThat(hooks).containsExactly(Thread.currentThread());
        var messages = text.get().snapshot().lines().stream().map(l -> l.text().getString()).toList();
        if (veto) assertThat(messages).containsExactly("checked"); // no operation to own its text
        else assertThat(messages).containsExactly("checked", "pending");
        assertThat(cell.input().itemStorage().amount(0)).isOne();
        assertThat(cell.active()).isEmpty();
        if (veto) assertThat(receipts).containsExactly(false);
        else assertThat(receipts).isEmpty();
        runLevelTick(level); endLevelTick(level);
        assertThat(receipts).containsExactly(!veto);
        assertThat(hooks).hasSize(1);
        assertThat(cell.input().itemStorage().amount(0)).isEqualTo(veto ? 1 : 0);
        if (veto) {
            assertThat(cell.active()).isEmpty();
            assertThat(cell.owner().recipeRuntime().freeSlots()).isOne();
        } else {
            var lane = cell.active().getFirst();
            assertThat(lane.tickCount()).isZero();
            var paid = lane.ledger().state();
            // Empty intermediate work is elapsed loaded time, not a worker task or an extra payment.
            runLevelTick(level); endLevelTick(level);
            assertThat(lane.tickCount()).isOne();
            assertThat(lane.ledger().state()).isEqualTo(paid);
            assertThat(cell.output().itemStorage().amount(0)).isZero();
            runLevelTick(level); runLevelTick(level); endLevelTick(level);
            assertThat(cell.output().itemStorage().amount(0)).isOne();
        }
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void prefetch_can_only_extract_on_the_server_after_the_shared_material_is_rechecked(boolean removeIron) {
        var source = new LongEnergyStorage(100, 100, null);
        source.setAmount(100);
        var buffer = new FluxEnergyBuffer();
        var quotes = new ArrayList<Thread>();
        var debits = new ArrayList<Thread>();
        var capability = new FluxEnergyInputCapability(buffer, "handoff_prefetch", amount -> {
            quotes.add(Thread.currentThread());
            return Optional.of(tx -> {
                debits.add(Thread.currentThread());
                if (source.forceExtract(amount, false) != amount) throw new AssertionError("unfunded network debit");
                return CapabilityResult.successful();
            });
        });
        var port = RuntimeTestFixtures.capabilityPort(BlockPos.ZERO.south(), capability);
        var input = RuntimeTestFixtures.itemInput(BlockPos.ZERO.east());
        var output = RuntimeTestFixtures.itemOutput(BlockPos.ZERO.west());
        var pool = MMCR.id("contested_prefetch");
        var owner = RuntimeTestFixtures.formedController(new DynamicMachine(pool, pool.getPath(),
                RuntimeTestFixtures.portPattern(input, output, port)), input, output, port);
        level = (ServerLevel) owner.getLevel();
        RuntimeTestFixtures.formNeighbor(owner, MMCR.id("prefetch_neighbor"), BlockPos.ZERO.east(2), input);
        assertThat(StructureClaimRegistry.get(level).sharedPortsOf(owner.getBlockPos())).containsExactly(input.getBlockPos());
        RuntimeTestFixtures.setItem(input.itemStorage(), 0, new ItemStack(Items.IRON_INGOT), 1);
        var recipe = RecipeTestSupport.create(MMCR.id("prefetch_only_at_payment"), pool, 2,
                List.of(item(Items.IRON_INGOT), new EnergyRequirement(2)), List.of(new ItemStack(Items.GOLD_NUGGET)));
        var match = materialMatch(owner, recipe);
        assertThat(quotes).isEmpty();
        var receipts = new ArrayList<Boolean>();
        owner.submitRecipeCandidate(match, receipts::add);
        assertThat(receipts).isEmpty();
        assertThat(debits).isEmpty();
        assertThat(buffer.reserved()).isZero();
        assertThat(source.getAmountAsLong()).isEqualTo(100);
        beginLevelTick(level, true);
        if (removeIron) RuntimeTestFixtures.setItem(input.itemStorage(), 0, ItemStack.EMPTY, 0);
        endLevelTick(level); endLevelTick(level);
        assertThat(receipts).containsExactly(!removeIron);
        assertThat(input.itemStorage().amount(0)).isZero();
        if (removeIron) {
            assertThat(debits).isEmpty();
            assertThat(source.getAmountAsLong()).isEqualTo(100);
            assertThat(buffer.amount()).isZero();
            assertThat(craftingRuntime(owner).active()).isFalse();
            return;
        }
        assertThat(quotes).isNotEmpty().containsOnly(Thread.currentThread());
        int startQuotes = quotes.size();
        assertThat(debits).containsExactly(Thread.currentThread());
        assertThat(source.getAmountAsLong()).isEqualTo(96);
        assertThat(buffer.amount()).isEqualTo(4);
        assertThat(buffer.reserved()).isEqualTo(4);
        for (int i = 1; i <= 2; i++) {
            runLevelTick(level); endLevelTick(level);
            assertThat(craftingRuntime(owner).tickCount()).isEqualTo(i);
            assertThat(buffer.reserved()).isEqualTo(4 - 2L * i);
            assertThat(buffer.amount()).isEqualTo(buffer.reserved());
            assertThat(output.itemStorage().amount(0)).isZero();
        }
        runLevelTick(level); endLevelTick(level);
        assertThat(output.itemStorage().resource(0).is(Items.GOLD_NUGGET)).isTrue();
        assertThat(output.itemStorage().amount(0)).isOne();
        assertThat(quotes).hasSize(startQuotes);
        assertThat(debits).containsExactly(Thread.currentThread());
        assertThat(source.getAmountAsLong()).isEqualTo(96);
    }
}
