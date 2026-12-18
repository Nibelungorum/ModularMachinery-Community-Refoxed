package cn.howxu.mmcr.compat.kubejs;

import cn.howxu.mmcr.api.machine.BlockPredicate;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import dev.latvian.mods.rhino.util.HideFromJS;
import net.minecraft.resources.ResourceLocation;

/**
 * Common port predicates for event.getAPI() and the machine, structure and stage builders.
 *
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public interface PortSelectorsJS {
    default BlockPredicate anyOfItemInput() { return KubeJSInterfaceHelpers.anyOfItemInput(); }
    default BlockPredicate anyOfItemOutput() { return KubeJSInterfaceHelpers.anyOfItemOutput(); }
    default BlockPredicate anyOfItemPorts() { return KubeJSInterfaceHelpers.anyOfItemPorts(); }
    default BlockPredicate anyItemInput() { return anyOfItemInput(); }
    default BlockPredicate anyItemOutput() { return anyOfItemOutput(); }
    default BlockPredicate anyItemPorts() { return anyOfItemPorts(); }

    default BlockPredicate anyOfFluidInput() { return KubeJSInterfaceHelpers.anyOfFluidInput(); }
    default BlockPredicate anyOfFluidOutput() { return KubeJSInterfaceHelpers.anyOfFluidOutput(); }
    default BlockPredicate anyOfFluidPorts() { return KubeJSInterfaceHelpers.anyOfFluidPorts(); }
    default BlockPredicate anyFluidInput() { return anyOfFluidInput(); }
    default BlockPredicate anyFluidOutput() { return anyOfFluidOutput(); }
    default BlockPredicate anyFluidPorts() { return anyOfFluidPorts(); }

    default BlockPredicate anyOfEnergyInput() { return KubeJSInterfaceHelpers.anyOfEnergyInput(); }
    default BlockPredicate anyOfEnergyOutput() { return KubeJSInterfaceHelpers.anyOfEnergyOutput(); }
    default BlockPredicate anyOfEnergyPorts() { return KubeJSInterfaceHelpers.anyOfEnergyPorts(); }
    default BlockPredicate anyEnergyInput() { return anyOfEnergyInput(); }
    default BlockPredicate anyEnergyOutput() { return anyOfEnergyOutput(); }
    default BlockPredicate anyEnergyPorts() { return anyOfEnergyPorts(); }

    default BlockPredicate anyOfChemicalInput() { return KubeJSInterfaceHelpers.anyOfChemicalInput(); }
    default BlockPredicate anyOfChemicalOutput() { return KubeJSInterfaceHelpers.anyOfChemicalOutput(); }
    default BlockPredicate anyOfChemicalPorts() { return KubeJSInterfaceHelpers.anyOfChemicalPorts(); }
    default BlockPredicate anyChemicalInput() { return anyOfChemicalInput(); }
    default BlockPredicate anyChemicalOutput() { return anyOfChemicalOutput(); }
    default BlockPredicate anyChemicalPorts() { return anyOfChemicalPorts(); }

    default BlockPredicate anyOfRadioactiveChemicalInput() { return KubeJSInterfaceHelpers.anyOfRadioactiveChemicalInput(); }
    default BlockPredicate anyOfRadioactiveChemicalOutput() { return KubeJSInterfaceHelpers.anyOfRadioactiveChemicalOutput(); }
    default BlockPredicate anyOfRadioactiveChemicalPorts() { return KubeJSInterfaceHelpers.anyOfRadioactiveChemicalPorts(); }
    default BlockPredicate anyRadioactiveChemicalInput() { return anyOfRadioactiveChemicalInput(); }
    default BlockPredicate anyRadioactiveChemicalOutput() { return anyOfRadioactiveChemicalOutput(); }
    default BlockPredicate anyRadioactiveChemicalPorts() { return anyOfRadioactiveChemicalPorts(); }

    default BlockPredicate anyOfHeatInput() { return KubeJSInterfaceHelpers.anyOfHeatInput(); }
    default BlockPredicate anyOfHeatOutput() { return KubeJSInterfaceHelpers.anyOfHeatOutput(); }
    default BlockPredicate anyOfHeatPorts() { return KubeJSInterfaceHelpers.anyOfHeatPorts(); }
    default BlockPredicate anyHeatInput() { return anyOfHeatInput(); }
    default BlockPredicate anyHeatOutput() { return anyOfHeatOutput(); }
    default BlockPredicate anyHeatPorts() { return anyOfHeatPorts(); }

    default BlockPredicate anyOfUpgradeBus() { return KubeJSInterfaceHelpers.anyOfUpgradeBus(); }
    default BlockPredicate anyUpgradeBus() { return anyOfUpgradeBus(); }
    default BlockPredicate parallelControllers() { return KubeJSInterfaceHelpers.parallelControllers(); }
    default BlockPredicate factoryController() { return KubeJSInterfaceHelpers.factoryController(); }
    default BlockPredicate smartInterface() { return KubeJSInterfaceHelpers.smartInterface(); }
    default BlockPredicate dataStorage() { return KubeJSInterfaceHelpers.dataStorage(); }
    default BlockPredicate networkInterface() { return KubeJSInterfaceHelpers.networkInterface(); }
    default BlockPredicate ports() { return KubeJSInterfaceHelpers.ports(); }
    default BlockPredicate port(String id) { return KubeJSInterfaceHelpers.port(id); }
    @HideFromJS
    default BlockPredicate port(ResourceLocation id) { return KubeJSInterfaceHelpers.port(id); }
    default BlockPredicate anyOfPort() { return KubeJSInterfaceHelpers.anyOfPort(); }
    default BlockPredicate anyOfPort(String... ids) { return KubeJSInterfaceHelpers.anyOfPort(ids); }
    @HideFromJS
    default BlockPredicate anyOfPort(ResourceLocation... ids) { return KubeJSInterfaceHelpers.anyOfPort(ids); }
    // Rhino cannot disambiguate multiple vararg overloads for string IDs.
    @HideFromJS
    default BlockPredicate anyOfPort(cn.howxu.mmcr.api.machine.definition.BlockPredicate... predicates) {
        return KubeJSInterfaceHelpers.anyOfPort(predicates);
    }

    default BlockPredicate anyOfPorts(String familyId, RecipeModifier.IOType direction) {
        return KubeJSInterfaceHelpers.anyOfPorts(familyId, direction);
    }
}
