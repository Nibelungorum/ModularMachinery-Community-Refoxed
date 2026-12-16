package cn.howxu.mmcr;

import cn.howxu.mmcr.publicapi.event.RegisterMachineDefinitionsEvent;
import cn.howxu.mmcr.api.machine.BlockPredicate;
import cn.howxu.mmcr.api.machine.MachineDefinitions;
import cn.howxu.mmcr.api.machine.MachineStructureRegistry;
import cn.howxu.mmcr.api.machine.level.MachineLevelRegistry;
import cn.howxu.mmcr.api.capability.CapabilitySnapshot;
import cn.howxu.mmcr.api.controller.ControllerScreenTextScope;
import cn.howxu.mmcr.api.machine.definition.MachineBehaviorContext;
import cn.howxu.mmcr.api.machine.definition.MachineIoView;
import cn.howxu.mmcr.api.machine.definition.RecipeBehavior;
import cn.howxu.mmcr.api.machine.definition.RecipeStartContext;
import cn.howxu.mmcr.api.machine.definition.RecipeFinishContext;
import cn.howxu.mmcr.api.machine.modifier.MachineModifier;
import cn.howxu.mmcr.api.recipe.IntegrationTypeHelper;
import cn.howxu.mmcr.api.recipe.MachineIngredient;
import cn.howxu.mmcr.compat.kubejs.KubeJSApi;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.internal.runtime.ComponentRuntime;
import cn.howxu.mmcr.internal.runtime.ControllerScreenTextState;
import cn.howxu.mmcr.internal.runtime.JadeTextState;
import cn.howxu.mmcr.api.recipe.OutputRegistry;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.requirement.BiomeRequirement;
import cn.howxu.mmcr.api.recipe.requirement.EnvironmentCondition;
import cn.howxu.mmcr.api.recipe.requirement.EnvironmentSnapshot;
import cn.howxu.mmcr.api.recipe.requirement.TimeRequirement;
import cn.howxu.mmcr.api.recipe.requirement.WeatherType;
import cn.howxu.mmcr.api.recipe.modifier.ModifierRegistry;
import cn.howxu.mmcr.api.recipe.requirement.LevelRequirement;
import cn.howxu.mmcr.publicapi.event.RegisterMachineStructuresEvent;
import cn.howxu.mmcr.publicapi.recipe.modifier.Modifiers;
import cn.howxu.mmcr.publicapi.structure.BlockConditions;
import cn.howxu.mmcr.publicapi.structure.level.Levels;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.Direction;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;

import java.util.List;
import java.util.Set;

/** Real startup-script coverage for non-vanilla registry references.
 * @author howxu <dev@howxu.cn>
 */
public final class StartupRegistryReferenceGameTest {
    public static void registerPublicModifier(RegisterMachineDefinitionsEvent event) {
        Identifier modifierId = Identifier.parse("mmcr_test:public_mek_upgrade");
        event.registerModifierItem(Identifier.parse("mekanism:basic_control_circuit"), modifierId);
        event.registerModifier(modifierId, Modifiers.bundle());
    }

    public static void registerPublicReferences(RegisterMachineStructuresEvent event) {
        Identifier typeId = Identifier.parse("mmcr_test:public_induction_cell");
        event.registerLevel(Levels.level(Identifier.parse("mmcr_test:public_basic_induction_cell"), typeId, 0,
                BlockConditions.state("mekanism:basic_induction_cell"), Modifiers.bundle()));
        event.registerLevelType(Levels.type(typeId, Component.translatable("level.mmcr_test.public_induction_cell")));
    }

    public static void mekanismExampleResolvesRegisteredContent(GameTestHelper helper) {
        Identifier machineId = Identifier.parse("mmcr_kubejs:mekanism_registry_demo");
        helper.assertTrue(MachineDefinitions.getRegistration(machineId) != null,
                "The example machine was declared early enough to register its controller");
        assertLevel(helper, "mmcr_kubejs:basic_induction_cell", "mekanism:basic_induction_cell");
        assertLevel(helper, "mmcr_kubejs:advanced_induction_cell", "mekanism:advanced_induction_cell");
        assertBinding(helper, "mekanism:upgrade_speed", "mmcr_kubejs:mek_speed");
        assertBinding(helper, "mekanism:upgrade_energy", "mmcr_kubejs:mek_energy");
        assertBinding(helper, "mekanism:steel_casing", "mmcr_kubejs:mek_energy");
        assertLevel(helper, "mmcr_test:public_basic_induction_cell", "mekanism:basic_induction_cell");
        assertBinding(helper, "mekanism:basic_control_circuit", "mmcr_test:public_mek_upgrade");

        var structure = MachineStructureRegistry.dynamicSnapshot().get(machineId);
        helper.assertTrue(structure != null, "The shipped server script compiled the example structure");
        var replacement = structure.requirements().modifierReplacements().get('M').getFirst();
        var glass = BuiltInRegistries.BLOCK.getOptional(Identifier.parse("mekanism:structural_glass")).orElseThrow();
        helper.assertTrue(replacement.getReplacement().matches(glass.defaultBlockState()),
                "The modifier replacement uses the actual Mekanism block");
        helper.assertTrue(!replacement.getReplacement().matches(Blocks.AIR.defaultBlockState()),
                "The replacement did not fall back to air");
        var recipe = RecipeRegistry.getRecipe(Identifier.parse("mmcr_kubejs:mekanism_registry_demo/steel"));
        helper.assertTrue(recipe != null && recipe.requirements().stream().anyMatch(requirement ->
                        requirement instanceof LevelRequirement level
                                && level.levelId().equals(Identifier.parse("mmcr_kubejs:basic_induction_cell"))),
                "The example recipe resolved the startup level before recipe parsing");
        helper.succeed();
    }

    public static void javaEnvironmentRecipes(GameTestHelper helper) {
        var ids = Set.of(MMCR.id("environment/dry_dirt"), MMCR.id("environment/wet_dirt"));
        var examples = RecipeRegistry.recipesForPool(MMCR.id("blast_furnace")).stream()
                .filter(recipe -> ids.contains(recipe.id())).toList();
        for (var weather : WeatherType.values()) {
            var morning = new EnvironmentSnapshot(Level.OVERWORLD.identifier(), new BlockPos(0, 64, 0),
                    Biomes.PLAINS.identifier(), Set.of(), true, weather, 4000);
            var products = examples.stream()
                    .filter(recipe -> EnvironmentCondition.firstFailure(morning, recipe.environmentRequirements()) == null)
                    .flatMap(recipe -> OutputRegistry.itemStacks(recipe.machineOutputs()).stream())
                    .map(ItemStack::getItem).toList();
            var expected = weather == WeatherType.CLEAR ? Items.COARSE_DIRT : Items.MUD;
            helper.assertTrue(products.equals(List.of(expected)),
                    "Expected only " + expected + " at 10:00 in " + weather + ", got " + products);
        }
        helper.succeed();
    }

    public static void tagInputDefaultChance(GameTestHelper helper) {
        var api = new KubeJSApi();
        var tag = Identifier.parse("minecraft:planks");
        var expected = api.tagInput(tag, 2, 1F);
        for (var input : List.of(api.tagInput(tag, 2), api.tagInput(tag.toString(), 2))) {
            helper.assertTrue(input instanceof MachineIngredient.ItemIngredient item
                            && item.item().test(new ItemStack(Items.OAK_PLANKS)) && input.equals(expected),
                    "Omitting the consume chance preserves the bound plank tag and full consumption");
        }
        helper.succeed();
    }

    public static void environmentRequirements(GameTestHelper helper) {
        for (String id : List.of("mmcr_test:environment_builder", "mmcr_test:environment_factory")) {
            var recipe = RecipeRegistry.getRecipe(Identifier.parse(id));
            helper.assertTrue(recipe != null, "ServerEvents.recipes registered " + id);
            var types = recipe.requirements().stream().map(r -> r.type().id().getPath()).toList();
            helper.assertTrue(types.equals(List.of("item", "dimension", "biome", "position", "weather", "time")),
                    "Environment requirements append to the existing input in declaration order: " + types);
            helper.assertTrue(recipe.requirements().get(2) instanceof BiomeRequirement biome && biome.blacklist()
                    && biome.biomeTags().contains(Identifier.parse("c:is_hot")), "Unexpanded blacklist tag survives script loading");
            helper.assertTrue(recipe.requirements().getLast() instanceof TimeRequirement time && time.contains(0)
                    && time.contains(18000) && !time.contains(9000), "Script time ranges join across the seam");
        }
        var replacement = RecipeRegistry.getRecipe(Identifier.parse("mmcr_test:environment_replace"));
        helper.assertTrue(replacement != null && replacement.requirements().size() == 1
                && replacement.requirements().getFirst() instanceof TimeRequirement, "requirements replaces the original list");
        helper.succeed();
    }

    public static void kubejsReferencesResolveAfterRegistryCallbacks(GameTestHelper helper) {
        assertLevel(helper, "mmcr_test:kubejs_reference_coil", "kubejs:mmcr_reference_coil");
        assertBinding(helper, "kubejs:mmcr_reference_upgrade", "mmcr_test:kubejs_reference_speed");
        assertBinding(helper, "kubejs:mmcr_reference_coil", "mmcr_test:kubejs_reference_speed");
        assertSharedItemLimit(helper);
        var typeId = Identifier.parse("mmcr_test:kubejs_reference_coil");
        helper.assertTrue(MachineLevelRegistry.getType(typeId) != null
                        && MachineLevelRegistry.getLevel(typeId).typeId().equals(typeId),
                "A level declared before its type in another startup file resolves to that type");
        var horizontalLevel = MachineLevelRegistry.getLevel(Identifier.parse("mmcr_test:kubejs_reference_horizontal_log"));
        var horizontalLog = Blocks.OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.X);
        helper.assertTrue(horizontalLevel != null && horizontalLevel.typeId().equals(typeId)
                        && horizontalLevel.statePredicate().matches(horizontalLog)
                        && !horizontalLevel.statePredicate().matches(Blocks.OAK_LOG.defaultBlockState()),
                "Script level declarations preserve explicit state properties through deferred compilation");
        assertIdentifierOverloads(helper);
        helper.succeed();
    }

    private static void assertSharedItemLimit(GameTestHelper helper) {
        var speed = Identifier.parse("mmcr_test:kubejs_reference_speed");
        var items = ModifierRegistry.modifierItems().get(speed);
        var first = new ComponentRuntime.UpgradeBusSnapshot(BlockPos.ZERO, List.of(items.getFirst().copyWithCount(3)));
        var second = new ComponentRuntime.UpgradeBusSnapshot(BlockPos.ZERO.east(),
                List.of(items.getLast().copyWithCount(3)));
        var runtime = new ComponentRuntime();
        var machine = MachineDefinitions.getRegistration(Identifier.parse("mmcr_test:kubejs_identifier_overloads"));
        runtime.setAllowedModifierIds(machine.allowedModifierIds());
        runtime.replaceUpgradeBuses(List.of(first, second));
        helper.assertTrue(runtime.upgradeModifierUnits().getOrDefault(speed, 0L) == 6L
                        && runtime.upgradeItems().stream().mapToInt(ItemStack::getCount).sum() == 6,
                "Both carriers keep all six items even though only four are effective");
        helper.assertTrue(IntegrationTypeHelper.applyDuration(MachineModifier.recipeModifiers(runtime.modifierList()), 160) == 10,
                "The two buses share four duration halvings between them");
        runtime.replaceUpgradeBuses(List.of(first));
        helper.assertTrue(IntegrationTypeHelper.applyDuration(MachineModifier.recipeModifiers(runtime.modifierList()), 160) == 20,
                "Removing one bus leaves only three effective items");
    }

    private static void assertIdentifierOverloads(GameTestHelper helper) {
        Identifier machineId = Identifier.parse("mmcr_test:kubejs_identifier_overloads");
        var machine = MachineDefinitions.getRegistration(machineId);
        helper.assertTrue(machine != null, "Identifier overload creates a registered script machine");
        helper.assertTrue(machine.recipePoolIds().equals(List.of(Identifier.parse("mmcr_test:identifier_pool"),
                        Identifier.parse("mmcr_test:identifier_other_pool"))),
                "String varargs preserve recipe pool order");
        var controller = machine.controllerSpec();
        helper.assertTrue(controller.frontTexture().equals(Identifier.parse("minecraft:block/stone"))
                        && controller.sideTexture().equals(Identifier.parse("minecraft:block/dirt"))
                        && controller.topTexture().equals(Identifier.parse("minecraft:block/gravel"))
                        && controller.bottomTexture().equals(Identifier.parse("minecraft:block/sand")),
                "Four String texture arguments retain face order through Rhino");
        helper.assertTrue(machine.appearance().controllerBaseTexture().equals(Identifier.parse("minecraft:block/stone")),
                "Identifier arguments remain callable alongside String overloads through Rhino");
        var screen = new ControllerScreenTextState();
        var jade = new JadeTextState();
        var context = new MachineBehaviorContext(null, helper.getLevel(), BlockPos.ZERO, machineId, 0L, screen, null,
                new MachineIoView(new CapabilitySnapshot(List.of())), List.of(), jade);
        var recipe = MachineRecipe.fromCanonical(Identifier.parse("mmcr_test:identifier_recipe"),
                machine.recipePoolIds().getFirst(), 1, List.of(), List.of(), List.of(), 0, 1,
                false, false, false, Set.of());
        var behavior = (RecipeBehavior) machine.behavior();
        var start = new RecipeStartContext(context, recipe, 1, 1, 1, List.of(), List.of());
        behavior.beforeStart().accept(start);
        screen.clear(ControllerScreenTextScope.OPERATION);
        screen.flushReplacements();
        helper.assertTrue(start.cancelled() && screen.snapshot().lines().stream().map(line -> line.lineId()).toList()
                        .equals(List.of(Identifier.parse("mmcr_test:warning"), Identifier.parse("mmcr_test:details"))),
                "Cancelled JavaScript start retains ordered controller text added with String IDs");
        helper.assertTrue(screen.snapshot().lines().getFirst().text().equals(Component.translatable("message.mmcr_test.updated")),
                "Identifier replacement updates the line created with a String ID");
        behavior.beforeFinish().accept(new RecipeFinishContext(context, recipe, 1, 1, List.of()));
        helper.assertTrue(screen.snapshot().lines().size() == 1
                        && screen.snapshot().lines().getFirst().lineId().equals(Identifier.parse("mmcr_test:details"))
                        && jade.snapshot().lines().isEmpty(),
                "JavaScript removes the same controller and Jade lines using String IDs");
    }

    private static void assertLevel(GameTestHelper helper, String levelId, String blockId) {
        var block = BuiltInRegistries.BLOCK.getOptional(Identifier.parse(blockId)).orElseThrow();
        var level = MachineLevelRegistry.getLevel(Identifier.parse(levelId));
        helper.assertTrue(level != null && level.statePredicate() instanceof BlockPredicate.OfBlockState predicate
                        && predicate.state().getBlock() == block,
                "Level " + levelId + " resolves to " + blockId + ", not air");
    }

    private static void assertBinding(GameTestHelper helper, String itemId, String modifierId) {
        var item = BuiltInRegistries.ITEM.getOptional(Identifier.parse(itemId)).orElseThrow();
        Identifier modifier = Identifier.parse(modifierId);
        helper.assertTrue(modifier.equals(ModifierRegistry.modifierFor(new ItemStack(item))),
                "Registered item " + itemId + " provides modifier " + modifierId);
        var stacks = ModifierRegistry.modifierItems().get(modifier);
        helper.assertTrue(stacks != null && stacks.stream().anyMatch(stack -> stack.getItem() == item
                        && ItemStack.isSameItemSameComponents(stack, new ItemStack(item))),
                "The saved binding has the real item's bound default components");
    }
}
