package cn.howxu.mmcr.internal.recipe;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.CapabilityDirections;
import cn.howxu.mmcr.api.capability.CapabilityType;
import cn.howxu.mmcr.api.capability.CapabilityView;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.plan.PlanningContext;
import cn.howxu.mmcr.api.capability.plan.PlanningReservations;
import cn.howxu.mmcr.api.capability.plan.PlanningResult;
import cn.howxu.mmcr.api.recipe.OutputRegistry;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerRegistry;
import cn.howxu.mmcr.compat.mekanism.MekanismBridgeBootstrap;
import cn.howxu.mmcr.compat.mekanism.MekanismRecipeTypes;
import cn.howxu.mmcr.compat.mekanism.loaded.ChemicalPortCapability;
import cn.howxu.mmcr.compat.mekanism.loaded.LoadedChemicalRequirement;
import cn.howxu.mmcr.compat.mekanism.loaded.LoadedMekanismBridge;
import cn.howxu.mmcr.internal.capability.FluidHatchCapability;
import cn.howxu.mmcr.internal.capability.ItemBusCapability;
import cn.howxu.mmcr.internal.storage.LongFluidStorage;
import cn.howxu.mmcr.internal.storage.LongItemStorage;
import cn.howxu.mmcr.test.TestBootstrap;
import cn.howxu.mmcr.util.IOType;
import mekanism.api.MekanismAPI;
import mekanism.api.chemical.BasicChemicalTank;
import mekanism.api.chemical.Chemical;
import mekanism.api.chemical.ChemicalBuilder;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalTank;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** Partial finish batches may omit a destination, not truncate a payment to a present receiver.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
class FinishOutputReceiverTest {
    @BeforeAll static void bootstrap() throws Exception { TestBootstrap.bootstrapCapabilities(); }

    private static PlanningResult finish(List<MachineRequirement> outputs, List<MachineCapability> ports, long... amounts) {
        var context = new PlanningContext(1, 0, true, new PlanningReservations(), Map.of(), null, null,
                new FrozenFinishBatch(amounts));
        return new RequirementPlanner().planFixed(outputs, ports, context, IntStream.range(0, outputs.size()).boxed().toList());
    }

    @Test void fluid_and_item_must_both_fit_unless_the_fluid_has_no_destination() {
        var items = new LongItemStorage(1, 64, null);
        var fluids = new LongFluidStorage(1_000, null);
        List<MachineCapability> ports = List.of(new ItemBusCapability(items, IOType.OUTPUT), new FluidHatchCapability(fluids, IOType.OUTPUT));
        var water = new FluidStack(Fluids.WATER, 1_000);
        var outputs = List.of(MachineRequirement.itemOutput(new ItemStack(Items.IRON_INGOT, 64)), MachineRequirement.fluidOutput(water));

        fluids.setContents(0, water, 400);
        assertThat(finish(outputs, ports, 64, 1_000).successful()).isFalse();
        assertThat(items.amount(0)).isZero();
        assertThat(fluids.getAmountAsLong()).isEqualTo(400);
        fluids.clearContent();
        items.setContents(0, new ItemStack(Items.IRON_INGOT), 44);
        assertThat(finish(outputs, ports, 64, 1_000).successful()).isFalse();
        assertThat(items.amount(0)).isEqualTo(44);
        assertThat(fluids.getAmountAsLong()).isZero();
        items.setContents(0, ItemStack.EMPTY, 0);
        assertThat(finish(outputs, ports, 64, 1_000).plan().commit()).isTrue();
        assertThat(items.amount(0)).isEqualTo(64);
        assertThat(fluids.getAmountAsLong()).isEqualTo(1_000);

        items.setContents(0, ItemStack.EMPTY, 0);
        fluids.setContents(0, new FluidStack(Fluids.LAVA, 1), 1);
        assertThat(finish(outputs, ports, 64, 1_000).plan().commit()).isTrue();
        assertThat(items.amount(0)).isEqualTo(64);
        assertThat(fluids.getFluidInTank(0).getFluid()).isSameAs(Fluids.LAVA);
        assertThat(fluids.getAmountAsLong()).isOne();
    }

    @Test void chemical_receiver_uses_the_tank_identity_reserved_by_the_preceding_output() {
        try (var requirements = RequirementHandlerRegistry.openTestScope(); var outputs = OutputRegistry.openTestScope()) {
            MekanismBridgeBootstrap.installForTesting(MekanismBridgeBootstrap.selectForTesting(true));
            MekanismRecipeTypes.register();
            var first = chemical("finish_first");
            var second = chemical("finish_second");
            var tank = BasicChemicalTank.createAllValid(100, null);
            var view = new ChemicalPortCapability(tank, IOType.OUTPUT).view();
            var port = new LoadedMekanismBridge.ChemicalPort() {
                @Override public IChemicalTank chemicalTank() { return tank; }
                @Override public CapabilityType type() { return view.type(); }
                @Override public CapabilityDirections directions() { return view.directions(); }
                @Override public CapabilityView view() { return view; }
            };
            var a = LoadedChemicalRequirement.output(first.key().location(), 60, 1);
            var b = LoadedChemicalRequirement.output(second.key().location(), 60, 1);
            var result = finish(List.of(a, b), List.of(port), 60, 60);
            assertThat(tank.isEmpty()).isTrue();
            assertThat(result.successful()).isTrue();
            assertThat(result.plan().commit()).isTrue();
            assertThat(tank.getStack().getChemical()).isSameAs(first.value());
            assertThat(tank.getStored()).isEqualTo(60);

            assertThat(finish(List.of(a), List.of(port), 60).successful()).isFalse();
            assertThat(tank.getStored()).isEqualTo(60);
            // The same output through ordinary partial IO still inserts what fits.
            var partial = new RequirementPlanner().planFixed(List.of(a), List.of(port), new PlanningContext(1, 0, true), List.of(0));
            assertThat(partial.plan().commit()).isTrue();
            assertThat(tank.getStored()).isEqualTo(100);
            assertThat(finish(List.of(a), List.of(port), 60).successful()).isFalse();
            tank.setStack(new ChemicalStack(second, 17));
            assertThat(finish(List.of(a), List.of(port), 60).plan().commit()).isTrue();
            assertThat(tank.getStored()).isEqualTo(17);
        } finally { MekanismBridgeBootstrap.resetForTesting(); }
    }

    private static Holder.Reference<Chemical> chemical(String name) {
        var registry = (MappedRegistry<Chemical>) MekanismAPI.CHEMICAL_REGISTRY;
        var key = ResourceKey.create(MekanismAPI.CHEMICAL_REGISTRY_NAME, MMCR.id(name));
        if (registry.containsKey(key.location())) return registry.getHolderOrThrow(key);
        registry.unfreeze();
        if (!registry.containsKey(MekanismAPI.EMPTY_CHEMICAL_KEY.location())) {
            Registry.registerForHolder(registry, MekanismAPI.EMPTY_CHEMICAL_KEY, MekanismAPI.EMPTY_CHEMICAL);
        }
        var holder = Registry.registerForHolder(registry, key, new Chemical(ChemicalBuilder.builder()));
        registry.freeze();
        return holder;
    }
}
