package cn.howxu.mmcr.publicapi;

import cn.howxu.mmcr.internal.api.facade.registration.RegistrationAdapters;
import cn.howxu.mmcr.publicapi.event.RegisterMachineDefinitionsEvent;
import cn.howxu.mmcr.publicapi.event.RegisterMachineStructuresEvent;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.machine.RecipeFailureActions;
import cn.howxu.mmcr.api.machine.definition.BlockPredicate;
import cn.howxu.mmcr.api.machine.definition.PortTiers;
import cn.howxu.mmcr.api.machine.definition.MachineBuilder;
import cn.howxu.mmcr.api.machine.definition.MachineBehavior;
import cn.howxu.mmcr.api.machine.definition.MachineDefinition;
import cn.howxu.mmcr.api.machine.MachineRole;
import cn.howxu.mmcr.api.machine.definition.MachineStructureBuilder;
import cn.howxu.mmcr.api.machine.definition.MachineStructureDefinition;
import cn.howxu.mmcr.api.machine.definition.ModifierUse;
import cn.howxu.mmcr.api.machine.definition.PatternBuilder;
import cn.howxu.mmcr.api.machine.definition.RecipeBehavior;
import cn.howxu.mmcr.api.machine.definition.StructureStage;
import cn.howxu.mmcr.internal.api.facade.machine.MachineAdapters;
import cn.howxu.mmcr.internal.registration.MachineDefinitionConverter;
import cn.howxu.mmcr.api.registration.MachineDefinitionRegistration;
import cn.howxu.mmcr.api.registration.StructureRegistration;
import cn.howxu.mmcr.client.model.RuntimeMachineModelRegistry;
import cn.howxu.mmcr.datagen.ModRecipeProvider;
import cn.howxu.mmcr.internal.port.UpgradeBusSize;
import cn.howxu.mmcr.registry.ModBlocks;
import cn.howxu.mmcr.registry.ModItems;
import cn.howxu.mmcr.test.TestBootstrap;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.PackOutput;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.conditions.ICondition;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.registries.DeferredHolder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import net.minecraft.data.recipes.RecipeOutput;
import org.nibelungorum.builtin.ALLOY_FURNACE;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Verifies the public builders keep definitions and structures separate.
 * @author howxu <dev@howxu.cn>
 */
class PublicMachineBuilderTest {
    @BeforeAll
    static void bootstrapMinecraft() throws Exception { TestBootstrap.bootstrap(); }

    @Test
    void machine_builder_builds_base_properties_without_structure() {
        MachineDefinition definition = MachineBuilder.machine(MMCR.id("base_machine"))
                .displayNameKey("machine.mmcr.base_machine")
                .maxParallelism(4)
                .build();

        assertThat(definition.id()).isEqualTo(MMCR.id("base_machine"));
        assertThat(definition.displayNameKey()).isEqualTo("machine.mmcr.base_machine");
        assertThat(definition.behavior().kind()).isEqualTo(MachineBehavior.Kind.RECIPE);
        assertThat(definition.recipePoolIds()).containsExactly(MMCR.id("base_machine"));
        assertThat(MachineBuilder.class.getDeclaredMethods()).noneMatch(method ->
                method.getName().equals("pattern") || method.getName().equals("stage"));
        assertThat(definition.expandableStructure()).isFalse();
    }

    @Test
    void explicit_expansion_is_independent_of_startup_stage_detection() {
        var id = MMCR.id("expansion_flag");
        var declared = Machines.machine(id).expandableStructure().build();
        var disabled = Machines.machine(id).expandableStructure().expandableStructure(false).build();
        assertThat(declared.expandableStructure()).isTrue();
        assertThat(disabled.expandableStructure()).isFalse();
        assertThat(MachineDefinitionConverter.toStartupRegistration(MachineAdapters.unwrap(disabled))
                .expandableStructure()).isFalse();

        var structure = MachineStructureBuilder.structure()
                .fullStructure(s -> s.pattern(p -> p.layer("C").controller('C')));
        assertThat(MachineDefinitionConverter.toStartupRegistration(MachineAdapters.unwrap(declared),
                structure.build(id)).expandableStructure()).isTrue();
        var expanded = structure.expandStructure(s -> s.pattern(p -> p.layer("C").controller('C'))).build(id);
        assertThat(MachineDefinitionConverter.toStartupRegistration(MachineAdapters.unwrap(disabled), expanded)
                .expandableStructure()).isTrue();
    }

    @Test
    void machine_builder_preserves_ordered_recipe_pools_and_rejects_invalid_lists() {
        MachineDefinition definition = MachineBuilder.machine(MMCR.id("multi_pool_machine"))
                .recipePool(MMCR.id("ore_pool"), MMCR.id("alloy_pool"))
                .build();

        assertThat(definition.recipePoolIds()).containsExactly(MMCR.id("ore_pool"), MMCR.id("alloy_pool"));
        assertThat(definition.recipePoolId()).isEqualTo(MMCR.id("ore_pool"));
        assertThatThrownBy(() -> MachineBuilder.machine(MMCR.id("empty_pool_machine")).recipePool())
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("at least one");
        assertThatThrownBy(() -> MachineBuilder.machine(MMCR.id("duplicate_pool_machine"))
                .recipePool(MMCR.id("ore_pool"), MMCR.id("ore_pool")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Duplicate");
    }

    @Test
    void machine_builder_propagates_network_interface_specification() {
        var targetId = MMCR.id("network_target");
        MachineDefinition definition = MachineBuilder.machine(MMCR.id("network_source"))
                .networkInterface(2, 3)
                .allowNetworkMachine(targetId)
                .allowNetworkMachine(targetId)
                .build();

        assertThat(definition.networkInterface().maxCount()).isEqualTo(2);
        assertThat(definition.networkInterface().maxConnections()).isEqualTo(3);
        assertThat(definition.networkInterface().allowedMachineIds()).containsExactly(targetId);
    }

    @Test
    void machine_builder_retains_hooks_for_default_recipe_behavior() {
        AtomicInteger preCalls = new AtomicInteger();
        AtomicInteger postCalls = new AtomicInteger();

        MachineDefinition definition = MachineBuilder.machine(MMCR.id("hook_builder_machine"))
                .preServerTick(context -> preCalls.incrementAndGet())
                .postServerTick(context -> postCalls.incrementAndGet())
                .build();

        assertThat(definition.behavior()).isInstanceOf(RecipeBehavior.class);
        RecipeBehavior behavior = (RecipeBehavior) definition.behavior();
        behavior.preServerTick().accept(null);
        behavior.postServerTick().accept(null);
        assertThat(behavior.hasPreServerTick()).isTrue();
        assertThat(behavior.hasPostServerTick()).isTrue();
        assertThat(behavior.hasIdleStart()).isFalse();
        assertThat(behavior.hasIdleEnd()).isFalse();
        assertThat(behavior.hasBeforeStart()).isFalse();
        assertThat(behavior.hasRecipeTick()).isFalse();
        assertThat(behavior.hasBeforeFinish()).isFalse();
        assertThat(preCalls).hasValue(1);
        assertThat(postCalls).hasValue(1);
    }

    @Test
    void machine_builder_rejects_hooks_when_selecting_tick_behavior() {
        assertThatThrownBy(() -> MachineBuilder.machine(MMCR.id("invalid_hook_machine"))
                .preServerTick(context -> { })
                .tickBehavior(builder -> builder.serverTick(context -> { })))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("server tick hooks");

        assertThatThrownBy(() -> MachineBuilder.machine(MMCR.id("invalid_tick_hook_machine"))
                .tickBehavior(builder -> builder.serverTick(context -> { }))
                .postServerTick(context -> { }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("server tick hooks");
    }

    @Test
    void machine_definition_builder_preserves_metadata_factory_and_role_semantics() {
        var moduleId = MMCR.id("processing_module");
        var definition = MachineBuilder.machine(MMCR.id("arc_furnace"))
                .displayNameKey("machine.mmcr.arc_furnace")
                .controller(controller -> controller
                        .textures(MMCR.id("block/arc_front"), MMCR.id("block/arc_side"))
                        .allowVerticalFacing()
                        .tooltip("tooltip.mmcr.arc_furnace.0"))
                .appearance(appearance -> appearance
                        .machineBasicBlock(MMCR.id("steel_casing"))
                        .controllerBaseTexture(MMCR.id("block/steel_controller"))
                        .formedPortBaseTexture(MMCR.id("block/steel_port")))
                .factory(factory -> factory.hasFactory(true).threadLimit(4)
                        .thread("smelting", MMCR.id("arc_recipe")))
                .role(MachineRole.HOST)
                .acceptedModule(moduleId)
                .maxParallelism(8)
                .parallelizable(true)
                .failureAction(RecipeFailureActions.RESET)
                .build();

        assertThat(definition.controller().tooltip()).containsExactly("tooltip.mmcr.arc_furnace.0");
        assertThat(definition.controller().allowVerticalFacing()).isTrue();
        assertThat(definition.appearance().machineBasicBlock()).isEqualTo(MMCR.id("steel_casing"));
        assertThat(definition.factory().hasFactory()).isTrue();
        assertThat(definition.factory().threadLimit()).isEqualTo(4);
        assertThat(definition.factory().threads()).hasSize(1);
        assertThat(definition.role()).isEqualTo(MachineRole.HOST);
        assertThat(definition.acceptedModuleIds()).containsExactly(moduleId);
        assertThat(definition.maxParallelism()).isEqualTo(8);
        assertThat(definition.parallelizable()).isTrue();
        assertThat(definition.failureAction()).isEqualTo(RecipeFailureActions.RESET);
    }

    @Test
    void appearance_builder_overrides_controller_state_overlays() {
        var definition = MachineBuilder.machine(MMCR.id("arc_furnace"))
                .appearance(appearance -> appearance
                        .controllerIdleOverlayTexture(MMCR.id("block/arc_idle"))
                        .controllerActiveOverlayTexture(MMCR.id("block/arc_active")))
                .build();

        assertThat(definition.appearance().controllerIdleOverlayTexture()).isEqualTo(MMCR.id("block/arc_idle"));
        assertThat(definition.appearance().controllerActiveOverlayTexture()).isEqualTo(MMCR.id("block/arc_active"));
    }

    @Test
    void machine_definition_builder_enforces_role_and_factory_values() {
        var moduleId = MMCR.id("processing_module");

        assertThatThrownBy(() -> MachineBuilder.machine(MMCR.id("invalid_host"))
                .role(MachineRole.HOST).build())
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("accept");
        assertThatThrownBy(() -> MachineBuilder.machine(MMCR.id("invalid_normal"))
                .acceptedModule(moduleId).build())
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("HOST");
        assertThatThrownBy(() -> MachineBuilder.machine(MMCR.id("bad_factory"))
                .factory(factory -> factory.threadLimit(0)).build())
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("threadLimit");
    }

    @Test
    void alloy_furnace_builtin_registers_modifier_items_and_base_replacements() {
        ResourceLocation machineId = MMCR.id("alloy_furnace");
        var definitionEvent = new RegisterMachineDefinitionsEvent();
        ALLOY_FURNACE.registerDefinitions(definitionEvent);
        var definitions = RegistrationAdapters.core(definitionEvent);

        var structureEvent = new RegisterMachineStructuresEvent(List.of(machineId));
        ALLOY_FURNACE.registerStructures(structureEvent);
        var structures = RegistrationAdapters.core(structureEvent);

        ResourceLocation diamondId = MMCR.id("alloy_furnace_diamond_speedup");
        ResourceLocation goldId = MMCR.id("alloy_furnace_gold_doubling");
        var itemBindings = definitions.modifierSnapshot().resolveModifierItems();
        assertThat(definitions.definitions().get(machineId).allowedModifierIds()).containsExactlyInAnyOrder(diamondId, goldId);
        assertThat(itemBindings.get(diamondId)).singleElement()
                .satisfies(stack -> assertThat(stack.is(Items.DIAMOND_BLOCK)).isTrue());
        assertThat(itemBindings.get(goldId)).singleElement()
                .satisfies(stack -> assertThat(stack.is(Items.GOLD_BLOCK)).isTrue());

        var stage = structures.structures().get(machineId).stages().getFirst();
        assertThat(stage.pattern().predicates().get('M').block()).contains(Blocks.BLAST_FURNACE);
        assertThat(stage.requirements().modifierReplacements().get('M'))
                .extracting(ModifierUse::modifierId)
                .containsExactly(diamondId, goldId);
        assertThat(stage.requirements().modifierReplacements().get('M'))
                .extracting(ModifierUse::replacement)
                .allSatisfy(replacement -> assertThat(replacement).isNotNull());
    }

    @Test
    void recipe_provider_generates_all_upgrade_bus_tiers_and_model_entries() throws Exception {
        Method registerItem = TestBootstrap.class.getDeclaredMethod("registerItem", DeferredHolder.class);
        registerItem.setAccessible(true);
        Item modularium = (Item) registerItem.invoke(null, ModItems.MODULARIUM);
        Method bind = TestBootstrap.class.getDeclaredMethod("bind", Object.class, Object.class);
        bind.setAccessible(true);
        bind.invoke(null, ModItems.MODULARIUM, modularium);
        installRecipeTestTags();

        Map<ResourceLocation, Recipe<?>> recipes = new LinkedHashMap<>();
        RecipeOutput output = new RecipeOutput() {
            @Override
            public void accept(ResourceLocation id, Recipe<?> recipe, AdvancementHolder advancement,
                               ICondition... conditions) {
                recipes.put(id, recipe);
            }

            @Override
            public Advancement.Builder advancement() {
                return Advancement.Builder.recipeAdvancement();
            }
        };
        HolderLookup.Provider lookup = HolderLookup.Provider.create(Stream.of(BuiltInRegistries.ITEM.asLookup()));
        assertThat(lookup.lookupOrThrow(Registries.ITEM).get(Tags.Items.INGOTS_COPPER)).isPresent();
        ModRecipeProvider provider = new ModRecipeProvider(new PackOutput(Path.of(".")),
                CompletableFuture.completedFuture(lookup));
        Method buildRecipes = ModRecipeProvider.class.getDeclaredMethod("buildRecipes",
                RecipeOutput.class, HolderLookup.Provider.class);
        buildRecipes.setAccessible(true);
        buildRecipes.invoke(provider, output, lookup);

        for (UpgradeBusSize size : UpgradeBusSize.values()) {
            String id = "upgrade_bus_" + size.id();
            assertThat(recipes).containsKey(MMCR.id(id));
            assertThat(RuntimeMachineModelRegistry.dynamicBlockState(ModBlocks.BLOCKS.get(id).get()).variants())
                    .as("runtime block model %s", id).isNotEmpty();
            assertThat(ModItems.ITEMS).containsKey(id);
        }
        assertThat(recipes).containsKeys(MMCR.id("blueprint"), MMCR.id("key_card"), MMCR.id("data_storage"),
                MMCR.id("network_interface"), MMCR.id("multiblock_detector_reset"),
                MMCR.id("terminal_reset"), MMCR.id("blueprint_reset"));
    }

    private static void installRecipeTestTags() {
        Map<TagKey<Item>, List<Holder<Item>>> tags = new LinkedHashMap<>();
        tags.put(Tags.Items.INGOTS_COPPER, List.of(BuiltInRegistries.ITEM.wrapAsHolder(Items.COPPER_INGOT)));
        tags.put(Tags.Items.INGOTS_IRON, List.of(BuiltInRegistries.ITEM.wrapAsHolder(Items.IRON_INGOT)));
        tags.put(Tags.Items.DUSTS_REDSTONE, List.of(BuiltInRegistries.ITEM.wrapAsHolder(Items.REDSTONE)));
        tags.put(Tags.Items.DUSTS_GLOWSTONE, List.of(BuiltInRegistries.ITEM.wrapAsHolder(Items.GLOWSTONE_DUST)));
        tags.put(Tags.Items.STORAGE_BLOCKS_REDSTONE,
                List.of(BuiltInRegistries.ITEM.wrapAsHolder(Blocks.REDSTONE_BLOCK.asItem())));
        tags.put(Tags.Items.GEMS_DIAMOND, List.of(BuiltInRegistries.ITEM.wrapAsHolder(Items.DIAMOND)));
        tags.put(Tags.Items.CHESTS, List.of(BuiltInRegistries.ITEM.wrapAsHolder(Items.CHEST)));
        tags.put(Tags.Items.GLASS_PANES, List.of(BuiltInRegistries.ITEM.wrapAsHolder(Items.GLASS_PANE)));
        tags.put(Tags.Items.GEMS_LAPIS, List.of(BuiltInRegistries.ITEM.wrapAsHolder(Items.LAPIS_LAZULI)));
        tags.put(Tags.Items.GEMS_AMETHYST, List.of(BuiltInRegistries.ITEM.wrapAsHolder(Items.AMETHYST_SHARD)));
        tags.put(Tags.Items.INGOTS_GOLD, List.of(BuiltInRegistries.ITEM.wrapAsHolder(Items.GOLD_INGOT)));
        tags.put(Tags.Items.INGOTS_NETHERITE, List.of(BuiltInRegistries.ITEM.wrapAsHolder(Items.NETHERITE_INGOT)));
        tags.put(Tags.Items.NETHER_STARS, List.of(BuiltInRegistries.ITEM.wrapAsHolder(Items.NETHER_STAR)));
        tags.put(ItemTags.create(ResourceLocation.withDefaultNamespace("bookshelf_books")),
                List.of(BuiltInRegistries.ITEM.wrapAsHolder(Items.BOOK)));
        BuiltInRegistries.ITEM.bindTags(tags);
        assertThat(BuiltInRegistries.ITEM.getTag(Tags.Items.INGOTS_COPPER)).isPresent();
    }

    @Test
    void structure_builder_owns_main_structure_and_extensions() {
        MachineStructureDefinition structure = MachineStructureBuilder.structure()
                .fullStructure(stage -> stage.pattern(pattern -> pattern.layer("F")
                        .where('F', BlockPredicate.block(Blocks.FURNACE)).controller('F')))
                .extension(stage -> stage.pattern(pattern -> pattern.layer("C")
                        .where('C', BlockPredicate.block(Blocks.STONE)).controller('C')))
                .build(MMCR.id("tower"));

        assertThat(structure.machineId()).isEqualTo(MMCR.id("tower"));
        assertThat(structure.stages()).extracting("kind")
                .containsExactly(StructureStage.Kind.FULL,
                        StructureStage.Kind.EXTENSION);
    }

    @Test
    void structure_builder_preserves_ports_tiers_and_requirements() {
        var machineId = MMCR.id("structured_machine");
        var structure = MachineStructureBuilder.structure()
                .fullStructure(stage -> stage
                        .pattern(pattern -> pattern.layer("CFC")
                                .where('C', BlockPredicate.block(Blocks.STONE))
                                .where('F', BlockPredicate.block(Blocks.FURNACE)).controller('F'))
                        .ports(ports -> ports.min("item_input_bus", 1).range("energy_input_hatch", 1, 2))
                        .portTiers(tiers -> tiers.minItemInput(PortTiers.ItemTier.NORMAL)
                                .minFluidOutput(PortTiers.FluidTier.BIG)
                                .minEnergyInput(PortTiers.EnergyTier.NORMAL))
                        .requirements(requirements -> requirements
                                .levelSlot('C', MMCR.id("coil"))
                                 .modifier('C', ModifierUse.of(MMCR.id("gold_modifier"),
                                         BlockPredicate.block(Blocks.GOLD_BLOCK)))))
                .build(machineId);

        var stage = structure.stages().getFirst();
        assertThat(stage.portRequirements().requirements()).containsKeys("item_input_bus", "energy_input_hatch");
        assertThat(stage.portTiers().requirements()).extracting("minTierId")
                .containsExactly("normal", "big", "normal");
        assertThat(stage.requirements().levelSlots()).containsEntry('C', MMCR.id("coil"));
        assertThat(stage.requirements().modifierReplacements()).containsKey('C');
    }

    @Test
    void structure_builder_rejects_missing_main_structure() {
        assertThatThrownBy(() -> MachineStructureBuilder.structure()
                .extension(stage -> stage.pattern(pattern -> pattern.layer("C")
                        .where('C', BlockPredicate.block(Blocks.STONE)).controller('C')))
                .build(MMCR.id("missing_main")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Main machine structure");
    }

    @Test
    void structure_builder_expands_complete_levels_in_order() {
        var structure = MachineStructureBuilder.structure()
                .fullStructure(stage -> stage.pattern(pattern -> pattern.layer("F")
                        .where('F', BlockPredicate.block(Blocks.FURNACE)).controller('F')))
                .expandStructure(stage -> stage.pattern(pattern -> pattern.layer("S")
                        .where('S', BlockPredicate.block(Blocks.STONE)).controller('S')))
                .expandStructure(stage -> stage.pattern(pattern -> pattern.layer("I")
                        .where('I', BlockPredicate.block(Blocks.IRON_BLOCK)).controller('I')))
                .build(MMCR.id("expanded_levels"));

        assertThat(structure.stages()).extracting("kind")
                .containsExactly(StructureStage.Kind.FULL,
                        StructureStage.Kind.EXPANSION,
                        StructureStage.Kind.EXPANSION);
    }

    @Test
    void structure_builder_rejects_expansion_before_main_structure() {
        assertThatThrownBy(() -> MachineStructureBuilder.structure()
                .expandStructure(stage -> stage.pattern(pattern -> pattern.layer("S")
                        .where('S', BlockPredicate.block(Blocks.STONE)).controller('S'))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("expandStructure requires a full structure first");
    }

    @Test
    void structure_builder_rejects_multiple_main_structures() {
        assertThatThrownBy(() -> MachineStructureBuilder.structure()
                .fullStructure(stage -> stage.pattern(pattern -> pattern.layer("F")
                        .where('F', BlockPredicate.block(Blocks.FURNACE)).controller('F')))
                .fullStructure(stage -> stage.pattern(pattern -> pattern.layer("C")
                        .where('C', BlockPredicate.block(Blocks.STONE)).controller('C')))
                .build(MMCR.id("multiple_main")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Only one main machine structure");
    }

    @Test
    void pattern_builder_preserves_immutable_structure_values_and_rejects_invalid_bindings() {
        BlockPredicate casing = BlockPredicate.block(Blocks.STONE);
        BlockPredicate controller = BlockPredicate.block(Blocks.FURNACE);
        var pattern = PatternBuilder.pattern().layer("CCC", "C C", "CFC")
                .where('C', casing).where('F', controller).controller('F').build();

        assertThat(pattern.layers()).containsExactly(List.of("CCC", "C C", "CFC"));
        assertThatThrownBy(() -> pattern.layers().add(List.of("X")))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> PatternBuilder.pattern().layer("CC", "CCC"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("same width");
        assertThat(PatternBuilder.pattern().layer("CF")
                .where('C', casing).controller('F').build().predicates()).containsKey('F');
    }

    @Test
    void structure_builder_preserves_full_then_extension_conversion() {
        var machineId = MMCR.id("structure_conversion");
        var structure = MachineStructureBuilder.structure()
                .fullStructure(stage -> stage.pattern(pattern -> pattern.layer("F")
                        .where('F', BlockPredicate.block(Blocks.FURNACE)).controller('F')))
                .extension(stage -> stage.pattern(pattern -> pattern.layer("C")
                        .where('C', BlockPredicate.machineCoupler()).controller('C')))
                .build(machineId);

        assertThat(MachineDefinitionConverter.toStructureDefinition(structure).declarations())
                .extracting(cn.howxu.mmcr.api.machine.MachineStructureDefinition.Declaration::kind)
                .containsExactly(cn.howxu.mmcr.api.machine.MachineStructureDefinition.Declaration.Kind.FULL,
                        cn.howxu.mmcr.api.machine.MachineStructureDefinition.Declaration.Kind.EXTENSION);
    }
}
