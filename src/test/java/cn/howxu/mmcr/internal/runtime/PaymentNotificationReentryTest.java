package cn.howxu.mmcr.internal.runtime;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.internal.capability.EnergyHatchCapability;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.internal.storage.LongEnergyStorage;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RecipeTestSupport;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import cn.howxu.mmcr.util.IOType;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static cn.howxu.mmcr.test.RuntimeTestFixtures.endLevelTick;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.runLevelTick;
import static org.assertj.core.api.Assertions.assertThat;

/** @author HowXu {@literal <dev@howxu.cn>} */
class PaymentNotificationReentryTest {
    @BeforeAll static void bootstrap() throws Exception {
        TestBootstrap.bootstrapCapabilities();
        ConfigTestSupport.ensureServerConfigLoaded();
    }

    @Test void nested_level_posts_from_the_payment_notification_cannot_pay_or_advance_twice() throws Exception {
        var previous = RecipeRegistry.dynamicSnapshot();
        try (var thread = ServerThreadTestScope.open()) {
            var callback = new AtomicReference<Runnable>(() -> {});
            var store = new LongEnergyStorage(100, 100, () -> callback.get().run());
            store.setAmount(100);
            var hatch = RuntimeTestFixtures.capabilityPort(BlockPos.ZERO.east(), new EnergyHatchCapability(store.storage(), IOType.INPUT));
            var pool = MMCR.id("reentrant_payment");
            var owner = RuntimeTestFixtures.formedController(new DynamicMachine(pool, pool.getPath(), RuntimeTestFixtures.portPattern(hatch)), hatch);
            var level = (ServerLevel) owner.getLevel();
            try {
                var recipe = RecipeTestSupport.create(MMCR.id("reentrant_debit"), pool, 3, List.of(new EnergyRequirement(7)), List.of());
                RecipeRegistry.replaceDynamic(Map.of(recipe.id(), recipe));
                var receipts = new ArrayList<Boolean>();
                owner.submitRecipeCandidate(RuntimeTestFixtures.materialMatch(owner, recipe), receipts::add);
                assertThat(receipts).containsExactly(true);
                var lane = RuntimeTestFixtures.craftingRuntime(owner);
                var debits = new ArrayList<Long>();
                var nestedProgress = new ArrayList<Integer>();
                callback.set(() -> {
                    debits.add(store.getAmountAsLong());
                    if (debits.size() == 1) { // Reenter from the first real debit, not after the outer Post returns.
                        int before = lane.tickCount();
                        endLevelTick(level);
                        endLevelTick(level);
                        nestedProgress.add(lane.tickCount() - before);
                    }
                });

                runLevelTick(level);
                endLevelTick(level);
                assertThat(nestedProgress).containsExactly(0);
                assertThat(debits).containsExactly(93L);
                assertThat(store.getAmountAsLong()).isEqualTo(93);
                assertThat(lane.tickCount()).isOne();
                runLevelTick(level);
                assertThat(debits).containsExactly(93L, 86L);
                assertThat(store.getAmountAsLong()).isEqualTo(86);
                assertThat(lane.tickCount()).isEqualTo(2);
            } finally { LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level)); }
        } finally { RecipeRegistry.replaceDynamic(previous); }
    }
}
