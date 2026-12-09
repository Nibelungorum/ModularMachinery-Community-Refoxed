package cn.howxu.mmcr.compat.fluxnetworks;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.compat.fluxnetworks.loaded.FluxNetworkInputCapability;
import cn.howxu.mmcr.compat.fluxnetworks.loaded.FluxNetworkPointHandler;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.test.RecipeTestSupport;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static cn.howxu.mmcr.test.RecipeTestMachine.item;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.endLevelTick;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.materialMatch;
import static cn.howxu.mmcr.test.RuntimeTestFixtures.runLevelTick;
import static org.assertj.core.api.Assertions.assertThat;

/** @author HowXu {@literal <dev@howxu.cn>} */
class FluxPointCancellationTest {
    @BeforeAll static void bootstrap() throws Exception {
        FluxNetworksTestBootstrap.bootstrap();
        ConfigTestSupport.ensureServerConfigLoaded();
    }

    @Test void cancelling_one_lane_releases_only_its_unspent_point_energy() throws Exception {
        var previous = RecipeRegistry.dynamicSnapshot();
        try (var thread = ServerThreadTestScope.open()) {
            var point = new FluxNetworkPointHandler(() -> true, () -> 1L, () -> {});
            point.setLimit(30);
            point.requestWarmup(30);
            point.onCycleStart();
            point.addToBuffer(30);
            var port = RuntimeTestFixtures.capabilityPort(BlockPos.ZERO.south(), new FluxNetworkInputCapability(point, () -> "shared_point"));
            var input = RuntimeTestFixtures.itemInput(BlockPos.ZERO.east());
            var pool = MMCR.id("point_cancellation");
            var owner = RuntimeTestFixtures.formedFactory(pool, 2, 1, port, input);
            var level = (ServerLevel) owner.getLevel();
            try {
                var first = RecipeTestSupport.create(MMCR.id("point_first"), pool, 3, List.of(item(Items.IRON_INGOT), new EnergyRequirement(5)), List.of());
                var second = first.withId(MMCR.id("point_second"));
                RecipeRegistry.replaceDynamic(Map.of(first.id(), first, second.id(), second));
                input.itemHandler().setContents(0, new ItemStack(Items.IRON_INGOT), 2);
                var receipts = new ArrayList<Boolean>();
                for (var recipe : List.of(first, second)) owner.submitRecipeCandidate(materialMatch(owner, recipe), receipts::add);
                assertThat(receipts).containsExactly(true, true);
                assertThat(input.itemHandler().amount(0)).isZero();
                assertThat(point.reserved()).isEqualTo(30);

                var factory = RuntimeTestFixtures.controllerRuntime(owner).factoryRuntime();
                var cancelled = factory.activeRuntimes().stream().filter(lane -> first.id().equals(lane.recipe().id())).findFirst().orElseThrow();
                var survivor = factory.activeRuntimes().stream().filter(lane -> second.id().equals(lane.recipe().id())).findFirst().orElseThrow();
                runLevelTick(level);
                assertThat(cancelled.tickCount()).isOne();
                assertThat(survivor.tickCount()).isOne();
                assertThat(point.getBuffer()).isEqualTo(20);
                assertThat(point.reserved()).isEqualTo(20);

                cancelled.invalidate();
                cancelled.invalidate();
                endLevelTick(level);
                assertThat(cancelled.active()).isFalse();
                assertThat(point.getBuffer()).isEqualTo(20);
                assertThat(point.reserved()).isEqualTo(10);
                assertThat(point.availableForPrefetch()).isEqualTo(10);
                runLevelTick(level);
                assertThat(survivor.tickCount()).isEqualTo(2);
                assertThat(point.getBuffer()).isEqualTo(15);
                assertThat(point.reserved()).isEqualTo(5);
            } finally { LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(level)); }
        } finally { RecipeRegistry.replaceDynamic(previous); }
    }
}
