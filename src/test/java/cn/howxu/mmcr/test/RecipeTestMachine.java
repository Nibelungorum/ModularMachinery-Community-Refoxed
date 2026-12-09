package cn.howxu.mmcr.test;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.machine.BlockArray;
import cn.howxu.mmcr.api.machine.BlockPredicate;
import cn.howxu.mmcr.api.machine.DynamicMachine;
import cn.howxu.mmcr.api.machine.MachineAppearanceSpec;
import cn.howxu.mmcr.api.machine.MachineControllerSpec;
import cn.howxu.mmcr.api.machine.MachineRole;
import cn.howxu.mmcr.api.machine.PortRequirementSpec;
import cn.howxu.mmcr.api.machine.PortTierRequirementSpec;
import cn.howxu.mmcr.api.machine.RecipeFailureActions;
import cn.howxu.mmcr.api.machine.definition.MachineBehavior;
import cn.howxu.mmcr.api.recipe.MachineOutput;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.internal.async.MachineAsyncCoordinator;
import cn.howxu.mmcr.internal.runtime.CraftingRuntime;
import cn.howxu.mmcr.internal.tile.EnergyInputHatchBlockEntity;
import cn.howxu.mmcr.internal.tile.FactorySchedulerBlockEntity;
import cn.howxu.mmcr.internal.tile.ItemInputBusBlockEntity;
import cn.howxu.mmcr.internal.tile.ItemOutputBusBlockEntity;
import cn.howxu.mmcr.internal.tile.MachineControllerBlockEntity;
import cn.howxu.mmcr.registry.ModBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;

/** A formed controller, its physical stores and its actual attached lanes in an isolated test Level.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public record RecipeTestMachine(MachineControllerBlockEntity owner, ItemInputBusBlockEntity input,
                                EnergyInputHatchBlockEntity energy, ItemOutputBusBlockEntity output) {
    /** Zero factory slots denotes an ordinary controller, with no scheduler block. */
    public static RecipeTestMachine form(String name, int slots, MachineBehavior behavior) {
        return form(null, BlockPos.ZERO, name, slots, behavior);
    }

    public static RecipeTestMachine form(@Nullable MachineControllerBlockEntity anchor, BlockPos pos, String name,
                                         int slots, MachineBehavior behavior) {
        var input = RuntimeTestFixtures.itemInput(pos.east());
        var energy = RuntimeTestFixtures.energyInput(pos.south());
        var output = RuntimeTestFixtures.itemOutput(pos.west());
        var ports = new ArrayList<BlockEntity>(List.of(input, energy, output));
        if (slots > 0) ports.add(new FactorySchedulerBlockEntity(pos.above(), ModBlocks.BLOCKS.get("factory_controller").get().defaultBlockState()));
        var pattern = new HashMap<BlockPos, BlockPredicate>();
        for (var port : ports) pattern.put(port.getBlockPos().subtract(pos), new BlockPredicate.OfBlock(port.getBlockState().getBlock()));
        var id = MMCR.id(name);
        var machine = new DynamicMachine(id, name, new BlockArray(pattern), MachineControllerSpec.defaultsFor(id),
                MachineAppearanceSpec.defaults(), PortRequirementSpec.none(), PortTierRequirementSpec.none(), List.of(), Map.of(),
                1, false, slots > 0, Math.max(1, slots), List.of(), MachineRole.NORMAL, Set.of(), List.of(),
                RecipeFailureActions.getDefaultAction(), behavior);
        var blocks = ports.toArray(BlockEntity[]::new);
        var owner = anchor == null ? RuntimeTestFixtures.formedController(machine, blocks) : RuntimeTestFixtures.formNeighbor(anchor, machine, pos, blocks);
        return new RecipeTestMachine(owner, input, energy, output);
    }

    public ServerLevel level() { return (ServerLevel) owner.getLevel(); }
    public List<CraftingRuntime> active() {
        if (owner.hasFactoryController()) return RuntimeTestFixtures.controllerRuntime(owner).factoryRuntime().activeRuntimes();
        var lane = RuntimeTestFixtures.craftingRuntime(owner);
        return lane.active() ? List.of(lane) : List.of();
    }

    /** Never registers or pays the recipe. Callers choose the catalog, material capture and payment boundary. */
    public MachineRecipe recipe(String name, int duration, MachineRequirement... inputs) {
        var rules = new ArrayList<>(List.of(inputs));
        var nugget = new ItemStack(Items.GOLD_NUGGET);
        rules.add(MachineRequirement.itemOutput(nugget));
        return MachineRecipe.fromCanonical(MMCR.id(name), owner.currentRecipePoolId(), duration, rules,
                List.of(new MachineOutput.ItemOutput(nugget, 1F)), List.of(), 0, 1, false, false, false, Set.of());
    }

    public static ItemRequirement item(Item item) { return new ItemRequirement(IOType.INPUT, Ingredient.of(item), 1, ItemStack.EMPTY); }
    public void stock(Item item, long amount) { input.itemHandler().setContents(0, new ItemStack(item), amount); }

    public void signal(boolean powered) {
        level().setBlock(owner.getBlockPos().below(), (powered ? Blocks.REDSTONE_TORCH : Blocks.AIR).defaultBlockState(), 3);
        owner.refreshDirectSignal();
        if (owner.isRedstonePaused() != powered) throw new AssertionError("Controller did not sample the adjacent torch");
    }

    /** Return held workers to the real Post fence, without advancing the game clock. */
    public void drain(Queue<Runnable> workers) {
        for (int pass = 0; pass < 100; pass++) {
            while (!workers.isEmpty()) workers.remove().run();
            RuntimeTestFixtures.endLevelTick(level());
            if (workers.isEmpty() && !MachineAsyncCoordinator.get(level()).hasPendingMainStepForTesting()) return;
        }
        throw new AssertionError("Discovery did not drain");
    }

    /** Only replaces the worker executor in this world; deadlines, main steps, IO and receipts remain real. */
    @SuppressWarnings("unchecked")
    public void installWorkers(MachineAsyncCoordinator coordinator) throws ReflectiveOperationException {
        var field = MachineAsyncCoordinator.class.getDeclaredField("COORDINATORS");
        field.setAccessible(true);
        ((Map<ServerLevel, MachineAsyncCoordinator>) field.get(null)).put(level(), coordinator);
    }
}
