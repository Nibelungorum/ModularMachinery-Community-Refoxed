package cn.howxu.mmcr.internal.sync;

import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier.IOType;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.client.controller.ControllerSpecCache;
import cn.howxu.mmcr.client.model.MachineAppearanceCache;
import cn.howxu.mmcr.config.ServerConfig;
import cn.howxu.mmcr.api.machine.BlockArray;
import cn.howxu.mmcr.api.machine.BlockPredicate;
import cn.howxu.mmcr.api.machine.MachineRegistry;
import cn.howxu.mmcr.api.machine.MachineAppearanceSpec;
import cn.howxu.mmcr.api.machine.MachineControllerSpec;
import cn.howxu.mmcr.api.machine.MachineDefinitions;
import cn.howxu.mmcr.api.machine.MachineRegistration;
import cn.howxu.mmcr.api.machine.MachineStructureDefinition;
import cn.howxu.mmcr.api.machine.MachineStructureRequirements;
import cn.howxu.mmcr.api.machine.MachineStructureRegistry;
import cn.howxu.mmcr.api.machine.PortRequirementSpec;
import cn.howxu.mmcr.api.machine.definition.PortTiers;
import cn.howxu.mmcr.api.recipe.MachineIngredient;
import cn.howxu.mmcr.api.recipe.MachineOutput;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.RecipeRegistry;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.modifier.SingleBlockModifierReplacement;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.api.recipe.requirement.FluidRequirement;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.LevelRequirement;
import cn.howxu.mmcr.api.recipe.requirement.DimensionRequirement;
import cn.howxu.mmcr.api.recipe.requirement.BiomeRequirement;
import cn.howxu.mmcr.api.recipe.requirement.PositionRequirement;
import cn.howxu.mmcr.api.recipe.requirement.WeatherRequirement;
import cn.howxu.mmcr.api.recipe.requirement.WeatherType;
import cn.howxu.mmcr.api.recipe.requirement.TimeRequirement;
import cn.howxu.mmcr.internal.network.PktRuntimeContentPayload;
import cn.howxu.mmcr.test.RecipeTestSupport;
import cn.howxu.mmcr.test.TestBootstrap;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderSet;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import com.mojang.serialization.Lifecycle;

import java.util.stream.Stream;
import java.util.Collections;

import cn.howxu.mmcr.api.machine.PortTierRequirementSpec;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.JsonOps;
import java.nio.charset.StandardCharsets;
import java.util.stream.IntStream;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RuntimeContentSnapshotTest {

    private static RegistryAccess registries;

    @BeforeAll
    static void bootstrap() throws Exception {
        TestBootstrap.bootstrap();
        MappedRegistry<Enchantment> enchantments = new MappedRegistry<>(Registries.ENCHANTMENT, Lifecycle.stable());
        VanillaRegistries.createLookup().lookupOrThrow(Registries.ENCHANTMENT).listElements()
                .forEach(holder -> Registry.register(enchantments,
                        holder.key().identifier(), holder.value()));
        enchantments.freeze();
        List<Registry<?>> activeRegistries = new ArrayList<>();
        RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY).registries()
                .forEach(entry -> activeRegistries.add(entry.value()));
        activeRegistries.add(enchantments);
        registries = new RegistryAccess.ImmutableRegistryAccess(activeRegistries);
    }

    @BeforeEach
    void restoreDefaultRuntimeState() {
        ClientRuntimeSnapshotBridge.resetForTesting();
        TestBootstrap.registerRuntimeBuiltins();
    }

    @Test
    void snapshotDefensivelyCopiesAllMaps() {
        Identifier machineId = MMCR.id("runtime_test_machine");
        Map<Identifier, MachineStructureDefinition> structures = mapWithOpaqueValue(machineId);
        Map<Identifier, MachineRecipe> recipes = mapWithOpaqueValue(machineId);
        Map<Identifier, MachineControllerSpec> controllerSpecs = mapWithOpaqueValue(machineId);
        Map<Identifier, MachineAppearanceSpec> appearances = mapWithOpaqueValue(machineId);
        RuntimeContentSnapshot snapshot = new RuntimeContentSnapshot(
                structures, recipes, controllerSpecs, appearances,
                Map.of(machineId, List.of(MMCR.id("runtime_pool"), MMCR.id("secondary_pool"))), 7L);

        structures.clear();
        recipes.clear();
        controllerSpecs.clear();
        appearances.clear();

        assertThat(snapshot.structures()).containsKey(machineId);
        assertThat(snapshot.recipes()).containsKey(machineId);
        assertThat(snapshot.controllerSpecs()).containsKey(machineId);
        assertThat(snapshot.appearances()).containsKey(machineId);
        assertThat(snapshot.machineRecipePools()).containsEntry(machineId,
                List.of(MMCR.id("runtime_pool"), MMCR.id("secondary_pool")));
        assertThatThrownBy(() -> snapshot.machineRecipePools().get(machineId).add(MMCR.id("third_pool")))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> snapshot.structures().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> snapshot.recipes().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> snapshot.controllerSpecs().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> snapshot.appearances().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> snapshot.machineRecipePools().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void structureSyncCodecRoundTripsPatternAndMetadata() {
        MachineStructureDefinition original = structure(MMCR.id("runtime_test_machine"));
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);

        MachineStructureSyncCodec.encode(buf, original);
        MachineStructureDefinition decoded = MachineStructureSyncCodec.decode(buf);

        assertThat(decoded.machineId()).isEqualTo(original.machineId());
        assertThat(decoded.declarations()).isEqualTo(original.declarations());
    }

    @Test
    void run_encoded_bytes_keep_independent_symbol_order_and_logical_limits() {
        Map<BlockPos, BlockPredicate> cells = new LinkedHashMap<>();
        Map<BlockPos, Character> glyphs = new LinkedHashMap<>();
        var air = new BlockPredicate.Air();
        for (int x = -10; x < 10; x++) cells.put(new BlockPos(x, 0, 0), air);
        for (int x = 9; x >= -10; x--) glyphs.put(new BlockPos(x, 0, 0), x < 0 ? ' ' : '空');
        var pattern = new BlockArray(cells, Map.of(), glyphs);
        var structure = new MachineStructureDefinition(MMCR.id("wire_air"), List.of(MachineStructureDefinition.Declaration.full(pattern)));
        var wire = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
        try {
            MachineStructureSyncCodec.encode(wire, structure, 20);
            BlockArray decoded = MachineStructureSyncCodec.decode(wire, 20).pattern();
            assertThat(decoded.pattern()).containsExactlyEntriesOf(cells);
            assertThat(decoded.symbolsByPosition()).containsExactlyEntriesOf(glyphs);
            wire.readerIndex(0);
            assertThatThrownBy(() -> MachineStructureSyncCodec.decode(wire, 19))
                    .hasMessageContaining("block pattern count");
        } finally {
            wire.release();
        }
    }

    @Test
    void structure_sync_preserves_mixed_builtin_and_mekanism_port_constraints() {
        var tiers = PortTierRequirementSpec.builder().anyItemInput().anyFluidOutput().anyEnergyInput()
                .minChemicalInput(PortTiers.ChemicalTier.ADVANCED).minChemicalOutput(PortTiers.ChemicalTier.ULTIMATE)
                .anyRadioactiveChemicalInput().anyRadioactiveChemicalOutput().anyHeatInput().anyHeatOutput().build();
        var generic = new PortTierRequirementSpec.Requirement(PortTierRequirementSpec.PortCategory.CUSTOM,
                cn.howxu.mmcr.util.IOType.INPUT, 3, "3", MMCR.id("test_shard"));
        tiers = new PortTierRequirementSpec(Stream.concat(tiers.requirements().stream(),
                Stream.of(generic)).toList());
        var counts = PortRequirementSpec.builder().range("chemical_input_hatch", 1, 2)
                .min("radioactive_chemical_output_hatch", 1).range("heat_input_hatch", 0, 1).build();
        var original = new MachineStructureDefinition(MMCR.id("mixed_port_sync"),
                new BlockArray(Map.of(BlockPos.ZERO, new BlockPredicate.OfBlock(Blocks.IRON_BLOCK))),
                counts, tiers, List.of(), MachineStructureRequirements.EMPTY);
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
        try {
            MachineStructureSyncCodec.encode(buf, original);
            var decoded = MachineStructureSyncCodec.decode(buf);
            assertThat(decoded.declarations()).isEqualTo(original.declarations());
            assertThat(decoded.portTierRequirements().validate(List.of()))
                    .isEqualTo(original.portTierRequirements().validate(List.of()));
        } finally {
            buf.release();
        }
    }

    @Test
    void structure_sync_rejects_inconsistent_mekanism_tiers_during_decode() throws Exception {
        var read = MachineStructureSyncCodec.class.getDeclaredMethod("readPortTierRequirements", RegistryFriendlyByteBuf.class);
        read.setAccessible(true);
        for (var category : List.of(PortTierRequirementSpec.PortCategory.CHEMICAL,
                PortTierRequirementSpec.PortCategory.RADIOACTIVE_CHEMICAL, PortTierRequirementSpec.PortCategory.HEAT)) {
            var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
            try {
                buf.writeVarInt(1);
                buf.writeEnum(category);
                buf.writeEnum(cn.howxu.mmcr.util.IOType.INPUT);
                buf.writeVarInt(category == PortTierRequirementSpec.PortCategory.CHEMICAL ? 0 : 8);
                ByteBufCodecs.STRING_UTF8.encode(buf,
                        category == PortTierRequirementSpec.PortCategory.CHEMICAL ? "ultimate" : "any");
                assertThatThrownBy(() -> read.invoke(null, buf)).hasCauseInstanceOf(IllegalArgumentException.class);
            } finally {
                buf.release();
            }
        }
    }

    @Test
    void structureSyncCodecRoundTripsModifierReplacementIdAndPredicate() {
        BlockArray blockArray = new BlockArray(Map.of(BlockPos.ZERO, new BlockPredicate.OfBlock(Blocks.IRON_BLOCK)),
                Map.of(), Map.of(BlockPos.ZERO, 'M'));
        MachineStructureRequirements requirements = MachineStructureRequirements.builder()
                .modifier('M', new SingleBlockModifierReplacement(MMCR.id("speed"),
                        new BlockPredicate.OfBlock(Blocks.DIAMOND_BLOCK)))
                .build(blockArray);
        MachineStructureDefinition original = new MachineStructureDefinition(MMCR.id("modifier_sync"), blockArray,
                PortRequirementSpec.none(), PortTierRequirementSpec.none(), List.of(), requirements);
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);

        MachineStructureSyncCodec.encode(buf, original);
        MachineStructureDefinition decoded = MachineStructureSyncCodec.decode(buf);

        SingleBlockModifierReplacement decodedReplacement = decoded.declarations().getFirst()
                .requirements().modifierReplacements().get('M').getFirst();
        assertThat(decodedReplacement.getModifierId()).isEqualTo(MMCR.id("speed"));
        assertThat(decodedReplacement.getModifiers()).isEmpty();
        assertThat(decodedReplacement.getDescriptiveStack().isEmpty()).isTrue();
        assertThat(decodedReplacement.getReplacement()).isEqualTo(new BlockPredicate.OfBlock(Blocks.DIAMOND_BLOCK));
    }

    @Test
    void environmentSyncRetainsSelectorsAndOriginalTimeDeclarations() {
        var original = MachineRecipe.fromCanonical(MMCR.id("environment"), MMCR.id("runtime_test_machine"), 20,
                List.of(new DimensionRequirement(List.of(Identifier.parse("overworld")), false),
                        BiomeRequirement.of(List.of("#c:is_hot", "minecraft:desert"), true), PositionRequirement.of(null, "[4,)", null),
                        new WeatherRequirement(List.of(WeatherType.CLEAR), true),
                        new TimeRequirement(List.of("[18000,24000]", "[0,6000]"))),
                List.of(), List.of(), 0, 1, false, false, false, Set.of());
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
        try {
            MachineRecipeSyncCodec.encode(buf, original);
            var decoded = MachineRecipeSyncCodec.decode(buf).requirements();
            assertThat(decoded.subList(0, 3)).isEqualTo(original.requirements().subList(0, 3));
            assertThat(((WeatherRequirement) decoded.get(3)).acceptedWeather()).containsExactly(WeatherType.RAIN, WeatherType.THUNDER);
            assertThat(((TimeRequirement) decoded.get(4)).time()).containsExactly("[18000,24000]", "[0,6000]");
        } finally {
            buf.release();
        }
    }

    @Test
    void recipeSyncCodecRoundTripsRuntimeRecipe() {
        MachineRecipe original = RecipeTestSupport.create(
                MMCR.id("sync_recipe"), MMCR.id("runtime_test_machine"), 40,
                List.of(new MachineIngredient.ItemIngredient(Ingredient.of(Items.IRON_INGOT), 2)),
                List.of(new ItemStack(Items.GOLD_INGOT, 4)),
                List.of(new RecipeModifier("input_bus", RecipeModifier.IOType.INPUT, 2F, RecipeModifier.Operation.MULTIPLY, false)),
                5, 3, true, List.of(), List.of(), true,
                 List.of(),
                true, Set.of(MMCR.id("runtime_host")));
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);

        MachineRecipeSyncCodec.encode(buf, original);
        MachineRecipe decoded = MachineRecipeSyncCodec.decode(buf);

        assertThat(decoded.id()).isEqualTo(original.id());
        assertThat(decoded.recipePoolId()).isEqualTo(original.recipePoolId());
        assertThat(decoded.tickTime()).isEqualTo(40);
        assertThat(decoded.priority()).isEqualTo(5);
        assertThat(decoded.maxThreads()).isEqualTo(3);
        assertThat(decoded.doesCancelRecipeOnPerTickFailure()).isTrue();
        assertThat(decoded.isParallelized()).isTrue();
        assertThat(decoded.allowPartialOutputs()).isTrue();
        assertThat(decoded.requiredHostIds()).containsExactly(MMCR.id("runtime_host"));
        assertThat(decoded.levelRequirements()).containsExactlyElementsOf(original.levelRequirements());
        assertThat(decoded.modifiers()).containsExactlyElementsOf(original.modifiers());
        assertThat(decoded.machineOutputs()).singleElement().isInstanceOfSatisfying(MachineOutput.ItemOutput.class, output -> {
            assertThat(output.stack().getItem()).isEqualTo(Items.GOLD_INGOT);
            assertThat(output.stack().getCount()).isEqualTo(4);
        });
        assertThat(decoded.requirements()).hasSameSizeAs(original.requirements());
        assertThat(decoded.requirements().getFirst()).satisfies(requirement -> {
            assertThat(requirement).isInstanceOf(ItemRequirement.class);
            ItemRequirement item = (ItemRequirement) requirement;
            assertThat(item.io()).isEqualTo(RecipeModifier.IOType.INPUT);
            assertThat(item.count()).isEqualTo(2);
        });
        assertThat(decoded.requirements().get(1)).satisfies(requirement -> {
            assertThat(requirement).isInstanceOf(ItemRequirement.class);
            ItemRequirement item = (ItemRequirement) requirement;
            assertThat(item.io()).isEqualTo(RecipeModifier.IOType.OUTPUT);
            assertThat(item.stack().getItem()).isEqualTo(Items.GOLD_INGOT);
            assertThat(item.stack().getCount()).isEqualTo(4);
        });
    }

    @Test
    void recipeSyncCodecNormalizesLegacyTagIngredientString() throws Exception {
        Method normalize = MachineRecipeSyncCodec.class.getDeclaredMethod("normalizeIngredient", JsonElement.class);
        normalize.setAccessible(true);

        var normalized = normalize.invoke(null, JsonParser.parseString("\"#minecraft:planks\""));

        assertThat(normalized).isInstanceOfSatisfying(JsonPrimitive.class, primitive ->
                assertThat(primitive.getAsString()).isEqualTo("#minecraft:planks"));
        var ops = RegistryOps.create(JsonOps.INSTANCE, registries);
        var encodedTag = Ingredient.CODEC.encodeStart(ops,
                Ingredient.of(HolderSet.emptyNamed(BuiltInRegistries.ITEM, ItemTags.LOGS))).getOrThrow();
        assertThat(encodedTag.getAsString()).isEqualTo("#minecraft:logs");
    }

    @Test
    void runtimeContentPayloadRoundTripsCompleteSnapshot() {
        Identifier machineId = MMCR.id("runtime_test_machine");
        RuntimeContentSnapshot snapshot = new RuntimeContentSnapshot(
                Map.of(machineId, structureWithLevelAndModifier(machineId)),
                Map.of(MMCR.id("sync_recipe"), recipe(MMCR.id("sync_recipe"), machineId)),
                Map.of(machineId, MachineControllerSpec.defaultsFor(machineId)),
                Map.of(machineId, new MachineAppearanceSpec(MMCR.id("basic_casing"), null, null,
                        MMCR.id("block/custom_idle"), MMCR.id("block/custom_active"))),
                Map.of(machineId, List.of(machineId, MMCR.id("secondary_pool"))),
                11L);
        PktRuntimeContentPayload payload = new PktRuntimeContentPayload(snapshot);
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);

        PktRuntimeContentPayload.STREAM_CODEC.encode(buf, payload);
        PktRuntimeContentPayload decoded = PktRuntimeContentPayload.STREAM_CODEC.decode(buf);

        assertThat(decoded.snapshot().structures()).containsOnlyKeys(machineId);
        assertThat(decoded.snapshot().recipes()).containsOnlyKeys(MMCR.id("sync_recipe"));
        assertThat(decoded.snapshot().machineRecipePools()).containsEntry(machineId,
                List.of(machineId, MMCR.id("secondary_pool")));
        assertThat(decoded.snapshot().contentVersion()).isEqualTo(11L);
        assertThat(decoded.snapshot().appearances().get(machineId).controllerIdleOverlayTexture())
                .isEqualTo(MMCR.id("block/custom_idle"));
        assertThat(decoded.snapshot().appearances().get(machineId).controllerActiveOverlayTexture())
                .isEqualTo(MMCR.id("block/custom_active"));
        MachineStructureDefinition decodedStructure = decoded.snapshot().structures().get(machineId);
        assertThat(decodedStructure.requirements().levelSlots()).containsEntry('L', MMCR.id("coil"));
        assertThat(decodedStructure.requirements().modifierReplacements()).containsKey('M');
    }

    @Test
    void runtimeContentPayloadRejectsDuplicateStructureKeys() {
        Identifier machineId = MMCR.id("runtime_test_machine");
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
        buf.writeVarInt(6);
        buf.writeVarInt(ServerConfig.DEFAULT_STRUCTURE_SYNC_MAX_BLOCKS);
        buf.writeVarInt(2);
        Identifier.STREAM_CODEC.encode(buf, machineId);
        MachineStructureSyncCodec.encode(buf, structure(machineId));
        Identifier.STREAM_CODEC.encode(buf, machineId);
        MachineStructureSyncCodec.encode(buf, structure(machineId));

        assertThatThrownBy(() -> PktRuntimeContentPayload.STREAM_CODEC.decode(buf))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Duplicate runtime content key");
    }

    @Test
    void runtimeContentPayloadRejectsStructureKeyIdMismatch() {
        Identifier key = MMCR.id("runtime_test_machine");
        Identifier structureId = MMCR.id("runtime_test_machine_new");
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
        buf.writeVarInt(6);
        buf.writeVarInt(ServerConfig.DEFAULT_STRUCTURE_SYNC_MAX_BLOCKS);
        buf.writeVarInt(1);
        Identifier.STREAM_CODEC.encode(buf, key);
        MachineStructureSyncCodec.encode(buf, structure(structureId));
        buf.writeVarInt(0);
        buf.writeVarInt(0);
        buf.writeVarInt(0);
        buf.writeVarInt(0);
        buf.writeVarLong(1L);

        assertThatThrownBy(() -> PktRuntimeContentPayload.STREAM_CODEC.decode(buf))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Structure key does not match machine id");
    }

    @Test
    void runtimeContentPayloadRejectsUnknownPayloadVersion() {
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
        buf.writeVarInt(7);

        assertThatThrownBy(() -> PktRuntimeContentPayload.STREAM_CODEC.decode(buf))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported runtime content payload version");
    }

    @Test
    void applyClientReplacesOldDynamicStructuresAndRecipes() {
        Identifier oldMachine = MMCR.id("runtime_test_machine");
        Identifier newMachine = MMCR.id("runtime_test_machine_new");
        Identifier oldRecipe = MMCR.id("old_synced_recipe");
        Identifier newRecipe = MMCR.id("new_synced_recipe");
        registerMachineIfMissing(oldMachine);
        registerMachineIfMissing(newMachine);
        MachineStructureRegistry.replaceDynamic(Map.of(oldMachine, structure(oldMachine)));
        RecipeRegistry.replaceDynamic(Map.of(oldRecipe, recipe(oldRecipe, oldMachine)));

        new RuntimeContentSnapshot(
                Map.of(newMachine, structure(newMachine)),
                Map.of(newRecipe, recipe(newRecipe, newMachine)),
                Map.of(newMachine, MachineControllerSpec.defaultsFor(newMachine)),
                Map.of(), Map.of(newMachine, List.of(newMachine)), 12L).applyClient();

        assertThat(MachineStructureRegistry.effectiveSnapshot()).containsOnlyKeys(newMachine);
        assertThat(RecipeRegistry.effectiveSnapshot()).containsOnlyKeys(newRecipe);
        assertThat(MachineRegistry.getMachine(oldMachine)).isNull();
        assertThat(RecipeRegistry.getRecipe(oldRecipe)).isNull();
    }

    @Test
    void applyClientRemovesDynamicContentOmittedFromSnapshot() {
        Identifier removedMachine = MMCR.id("runtime_test_machine");
        Identifier removedRecipe = MMCR.id("removed_synced_recipe");
        registerMachineIfMissing(removedMachine);
        MachineStructureRegistry.replaceDynamic(Map.of(removedMachine, structure(removedMachine)));
        RecipeRegistry.replaceDynamic(Map.of(removedRecipe, recipe(removedRecipe, removedMachine)));

        RuntimeContentSnapshot.empty().applyClient();

        assertThat(MachineStructureRegistry.effectiveSnapshot()).doesNotContainKey(removedMachine);
        assertThat(RecipeRegistry.effectiveSnapshot()).doesNotContainKey(removedRecipe);
        assertThat(MachineRegistry.getMachine(removedMachine)).isNull();
        assertThat(RecipeRegistry.getRecipe(removedRecipe)).isNull();
    }

    @Test
    void applyClientRejectsOlderSnapshotBeforeReplacingContent() {
        Identifier machineId = MMCR.id("runtime_test_machine");
        registerMachineIfMissing(machineId);
        RuntimeContentSnapshot current = new RuntimeContentSnapshot(
                Map.of(machineId, structure(machineId)), Map.of(), Map.of(), Map.of(),
                Map.of(machineId, List.of(machineId)), 20L);

        current.applyClient();
        new RuntimeContentSnapshot(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), 19L).applyClient();

        assertThat(MachineStructureRegistry.effectiveSnapshot()).containsOnlyKeys(machineId);
    }

    @Test
    void invalidSnapshotDoesNotPartiallyReplaceClientContent() {
        Identifier oldMachine = MMCR.id("runtime_test_machine");
        Identifier newMachine = MMCR.id("runtime_test_machine_new");
        registerMachineIfMissing(oldMachine);
        registerMachineIfMissing(newMachine);
        MachineStructureRegistry.replaceDynamic(Map.of(oldMachine, structure(oldMachine)));
        Map<Identifier, MachineStructureDefinition> before = MachineStructureRegistry.effectiveSnapshot();

        MachineRecipe invalidRecipe = recipe(MMCR.id("actual_recipe"), newMachine);
        RuntimeContentSnapshot invalid = new RuntimeContentSnapshot(
                Map.of(newMachine, structure(newMachine)),
                Map.of(MMCR.id("wrong_recipe_key"), invalidRecipe),
                Map.of(), Map.of(), Map.of(newMachine, List.of(newMachine)), 30L);

        assertThatThrownBy(invalid::applyClient).isInstanceOf(IllegalArgumentException.class);
        assertThat(MachineStructureRegistry.effectiveSnapshot()).isEqualTo(before);
    }

    @Test
    void invalidMachinePoolMappingDoesNotPartiallyReplaceClientContent() {
        Identifier oldMachine = MMCR.id("runtime_test_machine");
        Identifier newMachine = MMCR.id("runtime_test_machine_new");
        registerMachineIfMissing(oldMachine);
        registerMachineIfMissing(newMachine);
        MachineStructureRegistry.replaceDynamic(Map.of(oldMachine, structure(oldMachine)));
        Map<Identifier, MachineStructureDefinition> before = MachineStructureRegistry.effectiveSnapshot();

        RuntimeContentSnapshot invalid = new RuntimeContentSnapshot(
                Map.of(newMachine, structure(newMachine)), Map.of(), Map.of(), Map.of(), Map.of(), 30L);

        assertThatThrownBy(invalid::applyClient).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Missing machine recipe pool mapping");
        assertThat(MachineStructureRegistry.effectiveSnapshot()).isEqualTo(before);
    }

    @Test
    void clientUsesServerMachinePoolMappingForRecipeCatalogs() {
        Identifier machineId = MMCR.id("runtime_test_machine");
        Identifier serverPool = MMCR.id("server_recipe_pool");
        Identifier recipeId = MMCR.id("server_pool_recipe");
        registerMachineIfMissing(machineId);
        MachineRecipe recipe = RecipeTestSupport.create(recipeId, serverPool, 40,
                List.of(new MachineIngredient.ItemIngredient(Ingredient.of(Items.IRON_INGOT), 2)),
                List.of(new ItemStack(Items.GOLD_INGOT, 4)), List.of(), 0, 1, true,
                List.of(), List.of(), false, List.of(), true, Set.of());

        new RuntimeContentSnapshot(Map.of(machineId, structure(machineId)), Map.of(recipeId, recipe), Map.of(), Map.of(),
                Map.of(machineId, List.of(serverPool, MMCR.id("secondary_server_pool"))), 32L).applyClient();

        assertThat(MachineRegistry.recipePoolForMachine(machineId)).isEqualTo(serverPool);
        assertThat(MachineRegistry.recipePoolsForMachine(machineId))
                .containsExactly(serverPool, MMCR.id("secondary_server_pool"));
        assertThat(RecipeRegistry.catalogForPool(serverPool).recipes()).contains(recipe);
    }

    @Test
    void effectiveReadsWaitForCoordinatorCommitBoundary() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        Thread reader;
        synchronized (RuntimeContentVersion.lock()) {
            reader = new Thread(() -> {
                started.countDown();
                MachineStructureRegistry.effectiveSnapshot();
                RecipeRegistry.effectiveSnapshot();
                MachineRegistry.effectiveSnapshot();
            });
            reader.start();
            assertThat(started.await(1, TimeUnit.SECONDS)).isTrue();
            assertThat(reader.isAlive()).isTrue();
        }
        reader.join(1_000);
        assertThat(reader.isAlive()).isFalse();
    }

    @Test
    void applyingClientSnapshotDoesNotAdvanceServerContentVersion() {
        long before = RuntimeContentVersion.current();
        Identifier machineId = MMCR.id("runtime_test_machine");
        registerMachineIfMissing(machineId);

        new RuntimeContentSnapshot(Map.of(machineId, structure(machineId)), Map.of(), Map.of(), Map.of(),
                Map.of(machineId, List.of(machineId)), 31L)
                .applyClient();

        assertThat(RuntimeContentVersion.current()).isEqualTo(before);
    }

    @Test
    void newClientConnectionAcceptsLowerVersionFromAnotherServer() {
        Identifier machineId = MMCR.id("runtime_test_machine");
        registerMachineIfMissing(machineId);
        new RuntimeContentSnapshot(Map.of(machineId, structure(machineId)), Map.of(), Map.of(), Map.of(),
                Map.of(machineId, List.of(machineId)), 90L)
                .applyClient();

        ClientRuntimeSnapshotBridge.resetForConnection();

        assertThat(new RuntimeContentSnapshot(Map.of(machineId, structure(machineId)), Map.of(), Map.of(), Map.of(),
                Map.of(machineId, List.of(machineId)), 1L)
                .applyClient()).isTrue();
    }

    @Test
    void newClientConnectionRetainsRuntimeContentUntilSnapshotArrives() {
        Identifier machineId = MMCR.id("runtime_test_machine");
        registerMachineIfMissing(machineId);
        new RuntimeContentSnapshot(Map.of(machineId, structure(machineId)), Map.of(),
                Map.of(machineId, MachineControllerSpec.defaultsFor(machineId)),
                Map.of(machineId, MachineAppearanceSpec.defaults()), Map.of(machineId, List.of(machineId)), 90L).applyClient();

        ClientRuntimeSnapshotBridge.resetForConnection();

        assertThat(MachineStructureRegistry.effectiveSnapshot()).containsKey(machineId);
        assertThat(RecipeRegistry.effectiveSnapshot()).isEmpty();
        assertThat(ControllerSpecCache.snapshot()).isEmpty();
        assertThat(MachineAppearanceCache.snapshot()).isEmpty();
    }

    @Test
    void clientRejectsControllerSpecForAnotherMachine() {
        Identifier machineId = MMCR.id("runtime_test_machine");
        registerMachineIfMissing(machineId);
        RuntimeContentSnapshot invalid = new RuntimeContentSnapshot(
                Map.of(machineId, structure(machineId)), Map.of(),
                Map.of(machineId, MachineControllerSpec.defaultsFor(MMCR.id("runtime_test_machine_new"))), Map.of(),
                Map.of(machineId, List.of(machineId)), 92L);

        assertThatThrownBy(invalid::applyClient)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Controller spec key does not match spec id");
    }

    @Test
    void recipeCodecAcceptsMaximumFluidOutput() {
        MachineRecipe recipe = RecipeTestSupport.create(
                MMCR.id("oversized_fluid_recipe"), MMCR.id("runtime_test_machine"), 20,
                List.of(), List.of(), List.of(), 0, 1, false, List.of(),
                List.of(new FluidRequirement(RecipeModifier.IOType.OUTPUT, null, 0,
                        new FluidStack(Fluids.WATER, Integer.MAX_VALUE))));
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);

        assertThatCode(() -> MachineRecipeSyncCodec.encode(buf, recipe)).doesNotThrowAnyException();
    }

    @Test
    void recipeCodecRejectsOversizedRequirementCountOnEncode() {
        MachineRecipe recipe = RecipeTestSupport.create(
                MMCR.id("oversized_requirements_recipe"), MMCR.id("runtime_test_machine"), 20,
                List.of(), List.of(), List.of(), 0, 1, false, List.of(),
                Collections.nCopies(4097, new EnergyRequirement(1)));
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);

        assertThatThrownBy(() -> MachineRecipeSyncCodec.encode(buf, recipe))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid requirement count");
    }

    @Test
    void recipeCodecRejectsOversizedModifierCountOnEncode() {
        MachineRecipe recipe = RecipeTestSupport.create(
                MMCR.id("oversized_modifiers_recipe"), MMCR.id("runtime_test_machine"), 20,
                List.of(), List.of(), Collections.nCopies(1025,
                        new RecipeModifier("target", RecipeModifier.IOType.INPUT, 1F,
                                RecipeModifier.Operation.ADD, false)), 0, 1);
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);

        assertThatThrownBy(() -> MachineRecipeSyncCodec.encode(buf, recipe))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid modifier count");
    }

    @Test
    void recipeCodecRejectsOversizedRequiredHostCountOnEncode() {
        MachineRecipe recipe = RecipeTestSupport.create(
                MMCR.id("oversized_hosts_recipe"), MMCR.id("runtime_test_machine"), 20,
                List.of(), List.of(), List.of(), 0, 1, false, List.of(), List.of(), false,
                List.of(), false, hostIds(1025));
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);

        assertThatThrownBy(() -> MachineRecipeSyncCodec.encode(buf, recipe))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid required host count");
    }

    @Test
    void recipeCodecRejectsOversizedRequirementTagCountOnEncode() {
        MachineRecipe recipe = RecipeTestSupport.create(
                MMCR.id("oversized_tags_recipe"), MMCR.id("runtime_test_machine"), 20,
                List.of(), List.of(), List.of(), 0, 1, false, List.of(),
                List.of(new EnergyRequirement(1, Collections.nCopies(1025, "tag"))));
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);

        assertThatThrownBy(() -> MachineRecipeSyncCodec.encode(buf, recipe))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid tag count");
    }

    @Test
    void structureSyncCodecRejectsOversizedDeclarationCountOnEncode() {
        List<MachineStructureDefinition.Declaration> declarations = Collections.nCopies(1025,
                structure(MMCR.id("runtime_test_machine")).declarations().getFirst());
        MachineStructureDefinition original = new MachineStructureDefinition(MMCR.id("oversized"), declarations);
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);

        assertThatThrownBy(() -> MachineStructureSyncCodec.encode(buf, original))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid declaration count");
    }

    @Test
    void aPaletteOfDistinctPredicatesUsesTheStructureBudget() {
        Map<BlockPos, BlockPredicate> cells = new LinkedHashMap<>();
        for (int x = 0; x < 1025; x++) cells.put(BlockPos.ZERO.east(x), new BlockPredicate.Any());
        var pattern = new BlockArray(cells);
        var structure = new MachineStructureDefinition(MMCR.id("many_predicates"),
                List.of(MachineStructureDefinition.Declaration.full(pattern)));
        var wire = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
        try {
            MachineStructureSyncCodec.encode(wire, structure, cells.size());
            var restored = MachineStructureSyncCodec.decode(wire, cells.size()).pattern();
            assertThat(restored.pattern()).containsExactlyEntriesOf(cells);
            assertThat(restored.get(BlockPos.ZERO)).isNotSameAs(restored.get(BlockPos.ZERO.east()));
        } finally {
            wire.release();
        }
    }

    @Test
    void structureSyncCodecCountsExpandedGlyphCellsAgainstTheBudget() {
        Map<BlockPos, Character> glyphs = new LinkedHashMap<>();
        for (int x = 0; x < 3; x++) glyphs.put(BlockPos.ZERO.east(x), 'X');
        var pattern = new BlockArray(Map.of(BlockPos.ZERO, new BlockPredicate.Any()), Map.of(), glyphs);
        var structure = new MachineStructureDefinition(MMCR.id("glyph_budget"), List.of(MachineStructureDefinition.Declaration.full(pattern)));
        var wire = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
        try {
            assertThatThrownBy(() -> MachineStructureSyncCodec.encode(wire, structure, 2))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("symbol count");
            wire.clear();
            MachineStructureSyncCodec.encode(wire, structure, 3);
            assertThatThrownBy(() -> MachineStructureSyncCodec.decode(wire, 2))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("symbol run");
        } finally {
            wire.release();
        }
    }

    @Test
    void structureSyncCodecRejectsBlockPatternsWhoseCombinedSizeExceedsLimit() {
        Identifier machineId = MMCR.id("oversized_combined_structure");
        MachineStructureDefinition original = new MachineStructureDefinition(machineId,
                Collections.nCopies(2, structure(machineId).declarations().getFirst()));
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);

        assertThatThrownBy(() -> MachineStructureSyncCodec.encode(buf, original, 2))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid block pattern count: 4");
    }

    @SuppressWarnings("unchecked")
    private static <T> Map<Identifier, T> mapWithOpaqueValue(Identifier id) {
        Map<Identifier, T> map = new LinkedHashMap<>();
        map.put(id, (T) new Object());
        return map;
    }

    private static void registerMachineIfMissing(Identifier id) {
        if (MachineDefinitions.getRegistration(id) == null) {
            MachineDefinitions.register(MachineRegistration.builder(id).build());
        }
    }

    private static MachineStructureDefinition structure(Identifier id) {
        Map<BlockPos, BlockPredicate> pattern = new LinkedHashMap<>();
        pattern.put(BlockPos.ZERO, new BlockPredicate.OfBlock(Blocks.BLAST_FURNACE));
        pattern.put(BlockPos.ZERO.east(), new BlockPredicate.OfBlock(Blocks.IRON_BLOCK));
        BlockArray blockArray = new BlockArray(pattern, Map.of(), Map.of(BlockPos.ZERO.east(), 'L'))
                .tagged(BlockPos.ZERO.east(), "input_bus");
        PortRequirementSpec portRequirements = PortRequirementSpec.builder().min("item_input_bus", 1).build();
        return new MachineStructureDefinition(id, blockArray, portRequirements,
                PortTierRequirementSpec.none(), List.of(),
                MachineStructureRequirements.builder().levelSlot('L', MMCR.id("coil")).build(blockArray));
    }

    private static MachineStructureDefinition structureWithLevelAndModifier(Identifier id) {
        Map<BlockPos, BlockPredicate> pattern = new LinkedHashMap<>();
        pattern.put(BlockPos.ZERO, new BlockPredicate.OfBlock(Blocks.BLAST_FURNACE));
        pattern.put(BlockPos.ZERO.east(), new BlockPredicate.OfBlock(Blocks.IRON_BLOCK));
        pattern.put(BlockPos.ZERO.north(), new BlockPredicate.OfBlock(Blocks.GOLD_BLOCK));
        BlockArray blockArray = new BlockArray(pattern, Map.of(), Map.of(
                BlockPos.ZERO.east(), 'L', BlockPos.ZERO.north(), 'M'));
        MachineStructureRequirements requirements = MachineStructureRequirements.builder()
                .levelSlot('L', MMCR.id("coil"))
                .modifier('M', new SingleBlockModifierReplacement(MMCR.id("speed"),
                        new BlockPredicate.OfBlock(Blocks.DIAMOND_BLOCK)))
                .build(blockArray);
        return new MachineStructureDefinition(id, blockArray, PortRequirementSpec.none(),
                PortTierRequirementSpec.none(), List.of(), requirements);
    }

    private static MachineRecipe recipe(Identifier id, Identifier machineId) {
        return RecipeTestSupport.create(
                id, machineId, 40,
                List.of(new MachineIngredient.ItemIngredient(Ingredient.of(Items.IRON_INGOT), 2)),
                List.of(new ItemStack(Items.GOLD_INGOT, 4)),
                List.of(), 0, 1, true, List.of(), List.of(), false,
                List.of(), true, Set.of());
    }

    private static Set<Identifier> hostIds(int count) {
        return IntStream.range(0, count)
                .mapToObj(index -> MMCR.id("host_" + index))
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static String classBytes(Class<?> type) throws IOException {
        String resource = type.getSimpleName() + ".class";
        try (InputStream stream = type.getResourceAsStream(resource)) {
            if (stream == null) throw new IOException("Missing class resource " + resource);
            return new String(stream.readAllBytes(), StandardCharsets.ISO_8859_1);
        }
    }
}
