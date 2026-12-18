package cn.howxu.mmcr.compat.kubejs;

import cn.howxu.mmcr.api.capability.CapabilityType;
import cn.howxu.mmcr.api.compat.mekanism.MekanismPortFamilies;
import cn.howxu.mmcr.api.port.PortDefinition;
import cn.howxu.mmcr.internal.port.IOPortKind;
import cn.howxu.mmcr.internal.port.PortFamilyDescriptor;
import cn.howxu.mmcr.registry.ModBlocks;
import cn.howxu.mmcr.registry.PortKinds;
import cn.howxu.mmcr.test.TestBootstrap;
import cn.howxu.mmcr.util.IOType;
import dev.latvian.mods.rhino.ContextFactory;
import dev.latvian.mods.rhino.ScriptableObject;
import java.util.List;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** @author HowXu {@literal <dev@howxu.cn>} */
class PortSelectorsJSTest {
    @BeforeAll
    static void bootstrap() throws Exception {
        TestBootstrap.bootstrap();
    }

    @Test
    void rhino_matches_only_the_requested_family_and_direction_on_every_structure_entry_point() {
        PortKinds.clearForTesting();
        try {
            PortKinds.register(new TestPort("minecraft:stone", MekanismPortFamilies.HEAT, IOType.INPUT));
            PortKinds.register(new TestPort("minecraft:dirt", MekanismPortFamilies.HEAT, IOType.OUTPUT));
            PortKinds.register(new TestPort("minecraft:sand", MekanismPortFamilies.CHEMICAL, IOType.INPUT));
            PortKinds.register(new TestPort("minecraft:gravel", MekanismPortFamilies.CHEMICAL, IOType.OUTPUT));
            PortKinds.register(new TestPort("minecraft:gold_block", MekanismPortFamilies.RADIOACTIVE_CHEMICAL, IOType.INPUT));
            PortKinds.register(new TestPort("minecraft:iron_block", MekanismPortFamilies.RADIOACTIVE_CHEMICAL, IOType.OUTPUT));
            var event = new MMCRServerEventJS();
            String id = "test:port_selectors";
            for (var builder : List.of(event.getAPI(), new MachineBuilderJS(id), event.createStructure(id),
                    new MachineStructureStageBuilderJS(id))) {
                checkRhinoSelectors(event, builder);
            }
        } finally {
            PortKinds.clearForTesting();
        }
    }

    private static void checkRhinoSelectors(MMCRServerEventJS event, PortSelectorsJS builder) {
        var context = new ContextFactory().enter();
        var scope = context.initStandardObjects();
        ScriptableObject.putProperty(scope, "event", event, context);
        ScriptableObject.putProperty(scope, "b", builder, context);
        ScriptableObject.putProperty(scope, "states", List.of(Blocks.STONE, Blocks.DIRT, Blocks.SAND, Blocks.GRAVEL,
                Blocks.GOLD_BLOCK, Blocks.IRON_BLOCK, ModBlocks.BLOCKS.get("item_input_bus").get(),
                ModBlocks.BLOCKS.get("item_output_bus").get(), ModBlocks.BLOCKS.get("fluid_input_hatch").get(),
                ModBlocks.BLOCKS.get("fluid_output_hatch").get(), ModBlocks.BLOCKS.get("energy_input_hatch").get(),
                ModBlocks.BLOCKS.get("energy_output_hatch").get()).stream().map(block -> block.defaultBlockState()).toList(), context);
        context.evaluateString(scope, """
                var api = event.getAPI();
                event.createStructure('test:furnace').pattern('A').set('A', api.anyOf(
                    api.block('minecraft:stone_bricks'), api.anyOfItemInput(), api.anyOfItemOutput(),
                    api.anyOfHeatInput(), api.anyOfEnergyInput()));
                function check(predicate, expected, label) {
                    for (var s = 0; s < states.size(); s++) {
                        if (predicate.matches(states.get(s)) != expected.includes(s))
                            throw Error(label + ' matched wrong state: ' + states.get(s));
                    }
                }
                var names = ['Heat', 'Chemical', 'RadioactiveChemical', 'Item', 'Fluid', 'Energy'];
                for (var f = 0; f < names.length; f++) {
                    for (var prefix of ['anyOf', 'any']) {
                        var name = prefix + names[f];
                        check(b[name + 'Input'](), [2*f], name + 'Input');
                        check(b[name + 'Output'](), [2*f+1], name + 'Output');
                        check(b[name + 'Ports'](), [2*f, 2*f+1], name + 'Ports');
                    }
                }
                check(b.anyOfPorts('mekanism:heat', api.recipeIO().INPUT), [0], 'heat input family');
                check(b.anyOfPorts('mekanism:heat', api.recipeIO().OUTPUT), [1], 'heat output family');
                check(b.port('item_input_bus'), [6], 'port');
                check(b.anyOfPort('item_input_bus', 'mmcr:item_output_bus'), [6, 7], 'anyOfPort');
                if (!b.ports().matches(states.get(0))) throw Error('ports omitted heat');
                b.anyUpgradeBus(); b.factoryController(); b.networkInterface(); b.dataStorage(); b.smartInterface();
                """, builder.getClass().getSimpleName(), 1, null);
    }

    @Test
    void api_shortcuts_keep_port_tiers_and_exact_smart_interface_values() {
        var api = new KubeJSApi();
        assertThat(api.smartInterfaceInput("temperature", 10)).isEqualTo(api.smartInterfaceInput("temperature", 10, 10));
        var tiers = List.of(api.itemInputTier("small"), api.itemOutputTier("big"),
                api.fluidInputTier("normal"), api.fluidOutputTier("big"),
                api.energyInputTier("small"), api.energyOutputTier("ultimate"));
        assertThat(tiers).flatExtracting(tier -> tier.requirements()).extracting(requirement -> requirement.id())
                .containsExactly("item_input_bus>=small", "item_output_bus>=big", "fluid_input_hatch>=normal",
                        "fluid_output_hatch>=big", "energy_input_hatch>=small", "energy_output_hatch>=ultimate");
    }

    /** @author HowXu {@literal <dev@howxu.cn>} */
    private record TestPort(String id, ResourceLocation family, IOType ioType) implements IOPortKind {
        public BlockEntityType.BlockEntitySupplier<? extends BlockEntity> entityFactory() { return (pos, state) -> null; }
        public List<PortFamilyDescriptor> families() { return List.of(new PortFamilyDescriptor(family, ioType, 0, List.of())); }
        public PortDefinition definition() {
            return PortDefinition.of(ResourceLocation.parse(id), IOPortKind.binding(new CapabilityType(family), ioType, families()));
        }
    }
}
