package cn.howxu.mmcr.internal.tile;

import cn.howxu.mmcr.api.machine.definition.RecipeBehavior;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.capability.CapabilitySnapshot;
import cn.howxu.mmcr.internal.capability.ItemBusCapability;
import cn.howxu.mmcr.internal.storage.LongItemStorage;
import cn.howxu.mmcr.util.IOType;
import cn.howxu.mmcr.LevelStub;
import cn.howxu.mmcr.internal.capability.BuiltinCapabilityDefinitions;
import cn.howxu.mmcr.internal.event.LevelTickFireEvents;
import cn.howxu.mmcr.test.ConfigTestSupport;
import cn.howxu.mmcr.registry.ModBlocks;
import cn.howxu.mmcr.test.RuntimeTestFixtures;
import cn.howxu.mmcr.test.RecipeTestMachine;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import cn.howxu.mmcr.test.TestBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.capabilities.Capabilities;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Final automatic IO port behavior tests.
 *
 * @author howxu <dev@howxu.cn>
 */
class AutoIOPortTest {
    @BeforeAll
    static void bootstrapMinecraft() throws Exception {
        TestBootstrap.bootstrapCapabilities();
        ConfigTestSupport.ensureServerConfigLoaded();
    }

    @Test
    void configuration_selects_the_eligible_occurrence_not_the_first_matching_id() {
        var storage = new LongItemStorage(1, 64, () -> {});
        var input = new ItemBusCapability(storage, IOType.INPUT);
        var snapshot = new CapabilitySnapshot(List.of(new ItemBusCapability(storage, IOType.OUTPUT),
                new ItemBusCapability(null, storage, IOType.INPUT, false), input, input));
        var port = new ItemInputBusBlockEntity(BlockPos.ZERO, ModBlocks.BLOCKS.get("item_input_bus").get().defaultBlockState()) {
            @Override public CapabilitySnapshot capabilitySnapshot() { return snapshot; }
        };
        assertThat(port.configurableAutoIOIds()).containsExactly(input.type().id());
        assertThat(port.configurableAutoIOCapability(input.type())).isSameAs(input);
        port.setAutoIOEnabled(input.type(), true);
        assertThat(port.autoIOConfig(input.type()).enabled()).isTrue();
    }

    @Test
    void input_ejection_retries_after_a_missing_target_and_completes_the_transfer() {
        ItemInputBusBlockEntity source = RuntimeTestFixtures.itemInput(BlockPos.ZERO);
        ItemOutputBusBlockEntity target = RuntimeTestFixtures.itemOutput(new BlockPos(1, 0, 0));
        setItems(source, 3L);
        Level level = LevelStub.createWithBlockEntities(List.of(source, target));
        source.setLevel(level);
        target.setLevel(level);

        assertThat(source.ejectContents()).isFalse();
        assertThat(source.itemHandler().amount(0)).isEqualTo(3L);

        LevelStub.setCapability(level, Capabilities.ItemHandler.BLOCK, target.getBlockPos(),
                itemHandler(target, true, false));

        assertThat(source.ejectContents()).isTrue();
        assertThat(source.itemHandler().amount(0)).isZero();
        assertThat(target.itemHandler().amount(0)).isEqualTo(3L);
    }

    @Test
    void auto_io_uses_only_enabled_sides_and_publishes_configuration_changes() {
        ItemOutputBusBlockEntity source = RuntimeTestFixtures.itemOutput(BlockPos.ZERO);
        ItemInputBusBlockEntity target = RuntimeTestFixtures.itemInput(new BlockPos(1, 0, 0));
        setItems(source, 3L);
        Level level = LevelStub.createWithBlockEntities(List.of(source, target));
        source.setLevel(level);
        target.setLevel(level);
        LevelStub.setCapability(level, Capabilities.ItemHandler.BLOCK, target.getBlockPos(),
                itemHandler(target, true, false));
        int updatesBefore = LevelStub.sentBlockUpdates(level);

        source.setAutoIOEnabled(true);
        source.setAllAutoIOSides(false);
        source.setAutoIOSide(Direction.EAST, true);
        for (int tick = 0; tick < 6; tick++) source.serverTick();

        assertThat(source.autoIOConfig().enabled()).isTrue();
        assertThat(source.autoIOConfig().enabledSides()).containsExactly(Direction.EAST);
        assertThat(source.autoIOCandidateCount()).isEqualTo(1);
        assertThat(source.itemHandler().amount(0)).isZero();
        assertThat(target.itemHandler().amount(0)).isEqualTo(3L);
        assertThat(LevelStub.sentBlockUpdates(level)).isGreaterThan(updatesBefore);
    }

    @Test
    void full_ejection_moves_real_contents_to_the_available_adjacent_port() {
        ItemInputBusBlockEntity source = RuntimeTestFixtures.itemInput(BlockPos.ZERO);
        ItemOutputBusBlockEntity target = RuntimeTestFixtures.itemOutput(new BlockPos(1, 0, 0));
        setItems(source, 4L);
        Level level = LevelStub.createWithBlockEntities(List.of(source, target));
        source.setLevel(level);
        target.setLevel(level);
        LevelStub.setCapability(level, Capabilities.ItemHandler.BLOCK, target.getBlockPos(),
                itemHandler(target, true, false));

        assertThat(source.ejectContents()).isTrue();
        assertThat(source.itemHandler().amount(0)).isZero();
        assertThat(target.itemHandler().amount(0)).isEqualTo(4L);
    }

    @Test
    void normal_ejection_moves_only_the_first_resource_while_shift_moves_all_resources() {
        ItemInputBusBlockEntity source = RuntimeTestFixtures.itemInput(BlockPos.ZERO);
        ItemOutputBusBlockEntity target = RuntimeTestFixtures.itemOutput(new BlockPos(1, 0, 0));
        setItem(source, 0, Items.IRON_INGOT, 3L);
        setItem(source, 1, Items.GOLD_INGOT, 4L);
        Level level = LevelStub.createWithBlockEntities(List.of(source, target));
        source.setLevel(level);
        target.setLevel(level);
        LevelStub.setCapability(level, Capabilities.ItemHandler.BLOCK, target.getBlockPos(),
                itemHandler(target, true, false));

        assertThat(source.ejectContents(BuiltinCapabilityDefinitions.ITEM_TYPE, false)).isTrue();
        assertThat(source.itemHandler().amount(0)).isZero();
        assertThat(source.itemHandler().amount(1)).isEqualTo(4L);

        assertThat(source.ejectContents(BuiltinCapabilityDefinitions.ITEM_TYPE, true)).isTrue();
        assertThat(source.itemHandler().amount(1)).isZero();
        assertThat(target.itemHandler().amount(0) + target.itemHandler().amount(1)).isEqualTo(7L);
    }

    @Test
    void extended_item_ejection_ignores_the_automatic_io_stack_limit() {
        ExtendedItemBusBlockEntity source = extendedItemBus("extended_item_input_bus_basic", BlockPos.ZERO);
        ExtendedItemBusBlockEntity target = extendedItemBus("extended_item_output_bus_basic", new BlockPos(1, 0, 0));
        setItem(source, 0, Items.IRON_INGOT, 2_100L);
        Level level = LevelStub.createWithBlockEntities(List.of(source, target));
        source.setLevel(level);
        target.setLevel(level);
        LevelStub.setCapability(level, Capabilities.ItemHandler.BLOCK, target.getBlockPos(),
                itemHandler(target, true, false));

        assertThat(source.ejectContents(BuiltinCapabilityDefinitions.ITEM_TYPE, false)).isTrue();
        assertThat(source.itemHandler().amount(0)).isZero();
        assertThat(target.itemHandler().amount(0)).isEqualTo(2_100L);
    }

    @Test
    void extended_fluid_ejection_uses_the_selected_control_mode() {
        ExtendedFluidHatchBlockEntity source = extendedFluidHatch("extended_fluid_input_hatch_basic", BlockPos.ZERO);
        ExtendedFluidHatchBlockEntity target = extendedFluidHatch("extended_fluid_input_hatch_basic",
                new BlockPos(1, 0, 0));
        source.fluidHandler(Direction.NORTH).setContents(0, new FluidStack(Fluids.WATER, 1), 2_000L);
        source.fluidHandler(Direction.NORTH).setContents(1, new FluidStack(Fluids.LAVA, 1), 3_000L);
        Level level = LevelStub.createWithBlockEntities(List.of(source, target));
        source.setLevel(level);
        target.setLevel(level);
        LevelStub.setCapability(level, Capabilities.FluidHandler.BLOCK, target.getBlockPos(),
                target.nativeFluidHandler());

        assertThat(source.ejectContents(BuiltinCapabilityDefinitions.FLUID_TYPE, false)).isTrue();
        assertThat(source.fluidHandler(Direction.NORTH).amount(0)).isZero();
        assertThat(source.fluidHandler(Direction.NORTH).amount(1)).isEqualTo(3_000L);

        assertThat(source.ejectContents(BuiltinCapabilityDefinitions.FLUID_TYPE, true)).isTrue();
        assertThat(source.fluidHandler(Direction.NORTH).amount(1)).isZero();
        assertThat(target.fluidHandler(Direction.NORTH).amount(0)
                + target.fluidHandler(Direction.NORTH).amount(1)).isEqualTo(5_000L);
    }

    @Test
    void output_port_rejects_manual_ejection_without_mutating_contents() {
        ItemOutputBusBlockEntity output = RuntimeTestFixtures.itemOutput(BlockPos.ZERO);
        setItems(output, 2L);

        assertThat(output.ejectContents()).isFalse();
        assertThat(output.itemHandler().amount(0)).isEqualTo(2L);
    }

    @Test
    void auto_io_does_not_eject_a_port_used_by_an_active_factory_lane() throws Exception {
        var previous = RecipeRegistry.dynamicSnapshot();
        try (var thread = ServerThreadTestScope.open()) {
            var cell = RecipeTestMachine.form("factory_port_owner", 1, RecipeBehavior.defaults());
            try {
                var source = cell.input();
                var target = RuntimeTestFixtures.itemInput(source.getBlockPos().east());
                var level = cell.level();
                level.setBlock(target.getBlockPos(), target.getBlockState(), 3);
                RuntimeTestFixtures.replaceBlockEntity(cell.owner(), target);
                RuntimeTestFixtures.setCapability(level, Capabilities.ItemHandler.BLOCK, target.getBlockPos(), itemHandler(target, true, false));
                var recipe = cell.recipe("factory_port_ownership", 1, RecipeTestMachine.item(Items.COPPER_INGOT));
                RecipeRegistry.replaceDynamic(Map.of(recipe.id(), recipe));
                setItems(source, 3L);
                setItem(source, 1, Items.COPPER_INGOT, 1L);
                var paid = new ArrayList<Boolean>();
                cell.owner().submitRecipeCandidate(RuntimeTestFixtures.materialMatch(cell.owner(), recipe), paid::add);
                assertThat(paid).containsExactly(true);
                assertThat(source.itemHandler().amount(1)).isZero();
                assertThat(cell.active()).hasSize(1);
                assertThat(source.isUsedByActiveRecipe()).isTrue();
                assertThat(source.ejectContents()).isFalse();
                assertThat(source.itemHandler().amount(0)).isEqualTo(3L);
                assertThat(target.itemHandler().amount(0)).isZero();

                RuntimeTestFixtures.runLevelTick(level);
                RuntimeTestFixtures.runLevelTick(level);
                assertThat(cell.output().itemHandler().amount(0)).isOne();
                assertThat(cell.active()).isEmpty();
                assertThat(source.isUsedByActiveRecipe()).isFalse();
                assertThat(source.ejectContents()).isTrue();
                assertThat(source.itemHandler().amount(0)).isZero();
                assertThat(target.itemHandler().resource(0).is(Items.IRON_INGOT)).isTrue();
                assertThat(target.itemHandler().amount(0)).isEqualTo(3L);
            } finally {
                LevelTickFireEvents.onLevelUnload(new LevelEvent.Unload(cell.level()));
                RecipeRegistry.replaceDynamic(previous);
            }
        }
    }

    private static void setItems(ItemBusBlockEntity port, long amount) {
        setItem(port, 0, Items.IRON_INGOT, amount);
    }

    private static void setItem(ItemBusBlockEntity port, int slot, net.minecraft.world.item.Item item, long amount) {
        ItemStack stack = new ItemStack(item);
        stack.set(DataComponents.MAX_STACK_SIZE, 64);
        port.itemHandler().forceInsert(slot, stack, amount, false);
    }

    private static ExtendedItemBusBlockEntity extendedItemBus(String id, BlockPos pos) {
        return new ExtendedItemBusBlockEntity(pos, ModBlocks.BLOCKS.get(id).get().defaultBlockState());
    }

    private static ExtendedFluidHatchBlockEntity extendedFluidHatch(String id, BlockPos pos) {
        return new ExtendedFluidHatchBlockEntity(pos, ModBlocks.BLOCKS.get(id).get().defaultBlockState());
    }

    @SuppressWarnings("unchecked")
    private static IItemHandler itemHandler(ItemBusBlockEntity port, boolean canInsert, boolean canExtract) {
        try {
            Class<?> type = Class.forName("cn.howxu.mmcr.internal.event.ModCapabilities$DirectionalItemHandler");
            Constructor<?> constructor = null;
            for (Constructor<?> candidate : type.getDeclaredConstructors()) {
                if (candidate.getParameterCount() == 3) {
                    constructor = candidate;
                    break;
                }
            }
            if (constructor == null) throw new NoSuchMethodException("Item capability adapter constructor");
            constructor.setAccessible(true);
            return (IItemHandler) constructor.newInstance(port.nativeItemHandler(), canInsert, canExtract);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Unable to create the production item capability adapter", exception);
        }
    }
}
