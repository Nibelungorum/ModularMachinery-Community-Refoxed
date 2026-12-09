package cn.howxu.mmcr.internal.multiblock;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.internal.storage.LongResourceStorage;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.runtime.PatternStartReservation;
import cn.howxu.mmcr.internal.tile.EnergyInputHatchBlockEntity;
import cn.howxu.mmcr.internal.tile.ItemInputBusBlockEntity;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RecipeTestSupport;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import static cn.howxu.mmcr.test.RuntimeTestFixtures.craftingRuntime;
import static org.assertj.core.api.Assertions.assertThat;

/** Paid and pending admission identities, observed through actual receipts and native stores.
 * @author howxu <dev@howxu.cn>
 */
class ExecutionAdmissionTest {
    private ServerThreadTestScope thread;
    private ServerLevel level;
    private MachineControllerBlockEntity first, second;
    private ItemInputBusBlockEntity iron;
    private EnergyInputHatchBlockEntity energy;

    @BeforeAll static void bootstrap() throws Exception {
        TestBootstrap.bootstrap();
        TestBootstrap.bootstrapCapabilities();
        ConfigTestSupport.ensureServerConfigLoaded();
    }

    @BeforeEach void form() throws Exception {
        thread = ServerThreadTestScope.open();
        iron = RuntimeTestFixtures.itemInput(BlockPos.ZERO.east());
        energy = RuntimeTestFixtures.energyInput(BlockPos.ZERO.south());
        first = RuntimeTestFixtures.formedController(new DynamicMachine(MMCR.id("admission_first"), "admission",
                RuntimeTestFixtures.portPattern(iron, energy)), iron, energy);
        level = (ServerLevel) first.getLevel();
        second = RuntimeTestFixtures.formNeighbor(first, MMCR.id("admission_second"), BlockPos.ZERO.east(2), iron, energy);
        RuntimeTestFixtures.setItem(iron.itemStorage(), 0, new ItemStack(Items.IRON_INGOT), 32);
        energy.energyStorage().setAmount(1_000L);
    }

    @AfterEach void close() throws Exception {
        try { if (level != null) LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level)); }
        finally { thread.close(); }
    }

    private MachineRecipe recipe(MachineControllerBlockEntity owner, int duration) {
        return RecipeTestSupport.create(owner.currentRecipePoolId().withSuffix("_recipe"), owner.currentRecipePoolId(), duration,
                List.of(new ItemRequirement(IOType.INPUT, Ingredient.of(Items.IRON_INGOT), 1, ItemStack.EMPTY), new EnergyRequirement(7)), List.of());
    }

    private void tick() {
        RuntimeTestFixtures.beginLevelTick(level, true);
        RuntimeTestFixtures.endLevelTick(level);
        RuntimeTestFixtures.endLevelTick(level);
    }

    @Test void one_candidate_claims_the_slot_but_is_not_active_until_its_own_debit_succeeds() {
        var match = RuntimeTestFixtures.materialMatch(first, recipe(first, 10));
        var accepted = new ArrayList<Boolean>();
        var duplicates = new ArrayList<Boolean>();
        first.submitRecipeCandidate(match, accepted::add);
        first.submitRecipeCandidate(match, duplicates::add);
        assertThat(first.recipeRuntime().freeSlots()).isZero();
        assertThat(first.recipeRuntime().occupied(match.recipe().id())).isTrue();
        assertThat(accepted).isEmpty();
        assertThat(duplicates).containsExactly(false);
        assertThat(craftingRuntime(first).active()).isFalse();
        assertThat(iron.itemStorage().amount(0)).isEqualTo(32);
        assertThat(SharedIoCoordinator.get(level).settle(level)).isOne();
        assertThat(accepted).containsExactly(true);
        assertThat(iron.itemStorage().amount(0)).isEqualTo(31);
        var paid = craftingRuntime(first).activeRecipe();
        assertThat(paid).isNotNull();
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(1_000L);
        first.submitRecipeCandidate(match, duplicates::add);
        tick();
        assertThat(duplicates).containsExactly(false, false);
        assertThat(craftingRuntime(first).activeRecipe()).isSameAs(paid);
        assertThat(craftingRuntime(first).tickCount()).isOne();
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(993L);
        assertThat(iron.itemStorage().amount(0)).isEqualTo(31);
    }

    @Test void rejected_payment_releases_just_that_start_without_a_worker_acknowledgement() {
        var match = RuntimeTestFixtures.materialMatch(first, recipe(first, 3));
        var receipts = new ArrayList<Boolean>();
        first.submitRecipeCandidate(match, receipts::add);
        RuntimeTestFixtures.extractItem(iron.itemStorage(), 0, 32, false);
        SharedIoCoordinator.get(level).settle(level);
        assertThat(receipts).containsExactly(false);
        assertThat(first.recipeRuntime().freeSlots()).isOne();
        assertThat(first.recipeRuntime().occupied(match.recipe().id())).isFalse();
        assertThat(craftingRuntime(first).active()).isFalse();
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(1_000L);
        RuntimeTestFixtures.setItem(iron.itemStorage(), 0, new ItemStack(Items.IRON_INGOT), 1);
        first.submitRecipeCandidate(RuntimeTestFixtures.materialMatch(first, match.recipe()), receipts::add);
        SharedIoCoordinator.get(level).settle(level);
        assertThat(receipts).containsExactly(false, true);
        assertThat(iron.itemStorage().amount(0)).isZero();
    }

    @Test void retiring_paid_slots_reuses_real_capacity_without_an_ever_growing_terminal_backlog() {
        var recipe = recipe(first, 1);
        var receipts = new ArrayList<Boolean>();
        for (int i = 0; i < 32; i++) {
            assertThat(first.recipeRuntime().freeSlots()).isOne();
            first.submitRecipeCandidate(RuntimeTestFixtures.materialMatch(first, recipe), receipts::add);
            SharedIoCoordinator.get(level).settle(level);
            assertThat(craftingRuntime(first).active()).isTrue();
            tick(); // pay the one working tick
            tick(); // deliver and release this admission identity
            assertThat(craftingRuntime(first).active()).isFalse();
            assertThat(craftingRuntime(first).ledger().state().outputPaid()).isTrue();
            assertThat(first.recipeRuntime().occupied(recipe.id())).isFalse();
            assertThat(iron.itemStorage().amount(0)).isEqualTo(31 - i);
            assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(1_000L - 7L * (i + 1));
        }
        assertThat(receipts).hasSize(32).containsOnly(true);
    }

    @Test void stale_unpaid_request_cannot_spend_or_occupy_the_replacement_at_the_same_position() {
        var stale = new ArrayList<Boolean>();
        first.submitRecipeCandidate(RuntimeTestFixtures.materialMatch(first, recipe(first, 2)), stale::add);
        assertThat(stale).isEmpty();
        first.setRemoved();
        var replacement = RuntimeTestFixtures.formNeighbor(second, MMCR.id("admission_replacement"), first.getBlockPos(), iron, energy);
        var fresh = new ArrayList<Boolean>();
        replacement.submitRecipeCandidate(RuntimeTestFixtures.materialMatch(replacement, recipe(replacement, 2)), fresh::add);
        SharedIoCoordinator.get(level).settle(level);
        assertThat(stale).containsExactly(false);
        assertThat(fresh).containsExactly(true);
        tick();
        assertThat(craftingRuntime(first).active()).isFalse();
        assertThat(craftingRuntime(replacement).tickCount()).isOne();
        assertThat(iron.itemStorage().amount(0)).isEqualTo(31);
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(993L);
    }

    @Test void cancelling_one_paid_controller_does_not_touch_the_other_controllers_payment_or_clock() {
        var receipts = new ArrayList<Boolean>();
        for (var owner : List.of(second, first)) owner.submitRecipeCandidate(
                RuntimeTestFixtures.materialMatch(owner, recipe(owner, 5)), receipts::add);
        SharedIoCoordinator.get(level).settle(level);
        assertThat(receipts).containsExactly(true, true);
        assertThat(iron.itemStorage().amount(0)).isEqualTo(30);
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(1_000L);
        var retained = craftingRuntime(second).activeRecipe();
        first.invalidateFormedStructure();
        tick();
        assertThat(craftingRuntime(first).active()).isFalse();
        assertThat(craftingRuntime(second).activeRecipe()).isSameAs(retained);
        assertThat(craftingRuntime(second).tickCount()).isOne();
        assertThat(iron.itemStorage().amount(0)).isEqualTo(30);
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(993L);
    }

    @Test void a_failed_caller_transaction_rolls_back_payment_and_allows_a_fresh_proposal() {
        var runtime = craftingRuntime(first);
        var prepared = runtime.preparePatternStart(recipe(first, 4), 1L, List.of());
        assertThat(prepared).isNotNull();
        assertThat(runtime.reservePatternStart()).isTrue();
        assertThatThrownBy(() -> runtime.commitPatternStart(prepared,
                tx -> { throw new IllegalStateException("failed caller write"); })).isInstanceOf(IllegalStateException.class);
        assertThat(iron.itemStorage().amount(0)).isEqualTo(32);
        assertThat(runtime.ledger().state().paidAttempts()).isZero();
        var retry = runtime.preparePatternStart(recipe(first, 4), 1L, List.of());
        assertThat(runtime.reservePatternStart()).isTrue();
        assertThat(runtime.commitPatternStart(retry)).isTrue();
        assertThat(iron.itemStorage().amount(0)).isEqualTo(31);
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(1_000L);
    }

    @Test void cancelling_inside_a_native_material_write_never_replays_the_accepted_ownership() throws Exception {
        var runtime = craftingRuntime(first);
        var prepared = runtime.preparePatternStart(recipe(first, 4), 1L, List.of());
        assertThat(prepared).isNotNull();
        assertThat(runtime.reservePatternStart()).isTrue();
        var slots = iron.itemStorage();
        Field notification = LongResourceStorage.class.getDeclaredField("onChange");
        notification.setAccessible(true);
        Runnable original = (Runnable) notification.get(slots);
        var ownership = new ArrayList<Boolean>();
        var order = PatternStartReservation.reserved(prepared.recipe().source(), "", runtime, prepared,
                () -> runtime.releasePatternStart(prepared));
        notification.set(slots, (Runnable) () -> { original.run(); runtime.invalidate(); });
        try {
            assertThat(order.commit(tx -> ownership.add(true))).isTrue();
        } finally { notification.set(slots, original); }
        assertThat(order.status()).isEqualTo(PatternStartReservation.Status.COMMITTED);
        assertThat(order.commit(tx -> ownership.add(true))).isFalse();
        tick();
        assertThat(ownership).containsExactly(true);
        assertThat(runtime.active()).isFalse();
        assertThat(iron.itemStorage().amount(0)).isEqualTo(31);
        assertThat(energy.energyStorage().getAmountAsLong()).isEqualTo(1_000L);
    }
}
