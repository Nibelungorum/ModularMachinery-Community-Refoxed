package cn.howxu.mmcr.compat.jei;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.compat.mekanism.ChemicalIngredient;
import cn.howxu.mmcr.api.machine.BlockPredicate;
import cn.howxu.mmcr.api.machine.definition.ModifierDefinition;
import cn.howxu.mmcr.api.machine.level.LevelType;
import cn.howxu.mmcr.api.machine.level.MachineLevel;
import cn.howxu.mmcr.api.recipe.MachineIngredient;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerRegistry;
import cn.howxu.mmcr.api.recipe.requirement.LevelRequirement;
import cn.howxu.mmcr.compat.jei.recipe.LevelRecipeLine;
import cn.howxu.mmcr.compat.jei.recipe.EnvironmentRecipeLine;
import cn.howxu.mmcr.api.recipe.requirement.PositionRequirement;
import cn.howxu.mmcr.api.recipe.requirement.TimeRequirement;
import cn.howxu.mmcr.compat.jei.recipe.RecipeText;
import cn.howxu.mmcr.compat.jei.recipe.layout.FixedRecipeLayout;
import cn.howxu.mmcr.compat.mekanism.loaded.LoadedChemicalRequirement;
import cn.howxu.mmcr.test.RecipeTestSupport;
import cn.howxu.mmcr.test.TestBootstrap;
import mezz.jei.api.gui.builder.IIngredientAcceptor;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.builder.IRecipeSlotBuilder;
import mezz.jei.api.gui.builder.ITooltipBuilder;
import mezz.jei.api.gui.ingredient.IRecipeSlotDrawable;
import mezz.jei.api.gui.widgets.IDrawableWidget;
import mezz.jei.api.gui.widgets.IRecipeExtrasBuilder;
import mezz.jei.api.gui.widgets.IRecipeWidgetTooltipCallback;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.ingredients.IIngredientRenderer;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mekanism.client.recipe_viewer.jei.MekanismJEI;
import net.minecraft.client.gui.Font;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import mekanism.api.MekanismAPI;
import mekanism.api.chemical.Chemical;
import mekanism.api.chemical.ChemicalBuilder;
import mekanism.api.chemical.ChemicalStack;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.crafting.FluidIngredient;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

class MachineRecipeCategoryTransferTest {

    @BeforeAll
    static void bootstrap() throws Exception {
        TestBootstrap.bootstrap();
        if (RequirementHandlerRegistry.canonicalType(LoadedChemicalRequirement.TYPE) == null) {
            RequirementHandlerRegistry.register(LoadedChemicalRequirement.TYPE);
        }
        LoadedChemicalRequirement.installUnavailableHandler();
        registerChemical("oxygen");
        registerChemical("hydrogen");
    }

    @Test
    void transferSlotsContainAllItemAndFluidInputsAndOutputs() throws Exception {
        FluidIngredient fluidInput = FluidIngredient.of(Fluids.WATER, Fluids.LAVA);
        MachineRecipe recipe = RecipeTestSupport.create(
                MMCR.id("jei_transfer_slots"), MMCR.id("blast_furnace"), 20,
                List.of(
                        new MachineIngredient.ItemIngredient(Ingredient.of(Items.IRON_INGOT), 4),
                        new MachineIngredient.FluidIngredient(fluidInput, 250)),
                List.of(new ItemStack(Items.GOLD_INGOT, 3)),
                List.of(), 0, 1, false,
                List.of(new FluidStack(Fluids.LAVA.builtInRegistryHolder(), 500, DataComponentPatch.builder()
                        .set(DataComponents.CUSTOM_NAME, Component.literal("Fluid output"))
                        .build())));
        MachineRecipeDisplay display = MachineRecipeDisplay.from(recipe);
        List<CapturedSlot> slots = new ArrayList<>();

        invokeAddTransferSlots(recipeLayoutBuilder(slots), display);

        assertThat(slots).extracting(CapturedSlot::role)
                .containsExactly(
                        RecipeIngredientRole.INPUT,
                        RecipeIngredientRole.INPUT,
                        RecipeIngredientRole.OUTPUT,
                        RecipeIngredientRole.OUTPUT);
        assertThat(slots).allSatisfy(slot -> {
            assertThat(slot.x()).isEqualTo(-1000);
            assertThat(slot.y()).isEqualTo(-1000);
        });
        assertThat(slots.get(0).fluidAdds()).extracting(CapturedFluid::fluid)
                .containsExactly(Fluids.WATER, Fluids.LAVA);
        assertThat(slots.get(0).fluidAdds()).extracting(CapturedFluid::amount)
                .containsOnly(250L);
        assertThat(slots.get(1).itemStacks()).singleElement()
                .extracting(ItemStack::getCount).isEqualTo(4);
        assertThat(slots.get(2).fluidAdds()).singleElement()
                .satisfies(add -> assertThat(add.fluid()).isEqualTo(Fluids.LAVA));
        assertThat(slots.get(2).fluidAdds()).singleElement()
                .extracting(CapturedFluid::amount).isEqualTo(500L);
        assertThat(slots.get(2).fluidAdds()).singleElement()
                .extracting(CapturedFluid::componentsPatch)
                .satisfies(patch -> {
                    assertThat(patch.isEmpty()).isFalse();
                    assertThat(patch).isEqualTo(display.fluidOutputs().getFirst().stack().getComponentsPatch());
                });
        assertThat(slots.get(3).itemAdds()).singleElement()
                .extracting(ItemStack::getCount).isEqualTo(3);
    }

    @Test
    void transferSlotsContainChemicalInputAndOutputWithRecipeAmounts() throws Exception {
        MachineRequirement chemicalInput = LoadedChemicalRequirement.input(
                ChemicalIngredient.chemical(ResourceLocation.parse("mekanism:oxygen"), 2_147_483_648L));
        MachineRequirement chemicalOutput = LoadedChemicalRequirement.output(
                ResourceLocation.parse("mekanism:hydrogen"), 750L, 1F);
        MachineRecipe recipe = MachineRecipe.fromCanonical(
                MMCR.id("jei_chemical_transfer_slots"), MMCR.id("chemical_transfer_machine"), 20,
                List.of(chemicalInput, chemicalOutput), List.of(), List.of(), 0, 1,
                false, false, false, Set.of());
        MachineRecipeDisplay display = MachineRecipeDisplay.from(recipe);
        List<CapturedSlot> slots = new ArrayList<>();

        invokeAddTransferSlots(recipeLayoutBuilder(slots), display);

        assertThat(slots).extracting(CapturedSlot::role)
                .containsExactly(RecipeIngredientRole.INPUT, RecipeIngredientRole.OUTPUT);
        assertThat(slots).allSatisfy(slot -> {
            assertThat(slot.x()).isEqualTo(-1000);
            assertThat(slot.y()).isEqualTo(-1000);
            assertThat(slot.chemicalAdds()).hasSize(1);
        });
        assertThat(slots.get(0).chemicalAdds()).singleElement()
                .satisfies(add -> {
                    assertThat(add.type()).isEqualTo(MekanismJEI.TYPE_CHEMICAL);
                    assertThat(add.stack().getAmount()).isEqualTo(2_147_483_648L);
                });
        assertThat(slots.get(1).chemicalAdds()).singleElement()
                .satisfies(add -> {
                    assertThat(add.type()).isEqualTo(MekanismJEI.TYPE_CHEMICAL);
                    assertThat(add.stack().getAmount()).isEqualTo(750);
                });
    }

    @Test
    void compactEnvironmentRowsAreTruncatedBeforeTooltipRegistrationAndHaveNoTransferSlots() throws Exception {
        var y = PositionRequirement.of(null, "[4,)", null);
        var display = MachineRecipeDisplay.from(MachineRecipe.fromCanonical(MMCR.id("env"), MMCR.id("pool"), 20,
                List.of(y, new TimeRequirement(List.of("[1,3]", "[5,7]")), y, y), List.of(), List.of(),
                0, 1, false, false, false, Set.of()));
        var slots = new ArrayList<CapturedSlot>();
        invokeAddTransferSlots(recipeLayoutBuilder(slots), display);
        assertThat(slots).isEmpty();
        var category = CombinedAirManaRecipeLayoutTest.category();
        for (var layout : FixedRecipeLayout.values()) {
            var lines = category.compactLines(display, layout.textRows());
            assertThat(lines).extracting(RecipeText::renderer).filteredOn(EnvironmentRecipeLine.class::isInstance).hasSize(layout.textRows() - 1);
            assertThat(lines).allMatch(line -> line.tooltip().isEmpty());
        }
        var big = MachineRecipeLayout.forDisplay(display, 4);
        var area = big.environmentRow(display, 0);
        assertThat(area.top()).isEqualTo(big.durationTextY() + 10);
        var loader = getClass().getClassLoader();
        var areas = new ArrayList<List<Object>>();
        var extras = (IRecipeExtrasBuilder) Proxy.newProxyInstance(loader, new Class<?>[]{IRecipeExtrasBuilder.class}, (p, m, args) -> {
            areas.add(List.of(args));
            return Proxy.newProxyInstance(loader, new Class<?>[]{IDrawableWidget.class}, (w, call, values) -> w);
        });
        new EnvironmentRecipeLine(y).addTooltip(extras, area);
        assertThat(areas).containsExactly(List.of(area.left(), area.top(), area.width(), area.height()));
    }

    @Test
    void levelRequirementOffersTheSameCandidatesInBigSlotsAndCompactText() {
        TestBootstrap.beginRegistration();
        ResourceLocation typeId = MMCR.id("slot_coil_type");
        ResourceLocation copperId = MMCR.id("slot_copper");
        ResourceLocation ironId = MMCR.id("slot_iron");
        TestBootstrap.registerType(new LevelType(typeId, Component.literal("Coils")));
        registerLevel(copperId, typeId, 0, Blocks.COPPER_BLOCK);
        registerLevel(ironId, typeId, 1, Blocks.IRON_BLOCK);
        registerLevel(MMCR.id("slot_gold"), typeId, 2, Blocks.GOLD_BLOCK);
        LevelRequirement requirement = LevelRequirement.input(typeId, ironId);
        MachineRecipe recipe = MachineRecipe.fromCanonical(
                MMCR.id("jei_level_slot"), MMCR.id("level_slot_test_machine"), 20,
                List.of(requirement), List.of(), List.of(), 0, 1, false, false, false, Set.of());
        MachineRecipeDisplay display = MachineRecipeDisplay.from(recipe);
        MachineRecipeLayout layout = MachineRecipeLayout.forDisplay(display, 4);
        List<CapturedSlot> slots = new ArrayList<>();

        MachineRecipeCategory.addLevelRequirementSlots(recipeLayoutBuilder(slots), layout, display, label -> 40);

        assertThat(slots).singleElement().satisfies(slot -> {
            assertThat(slot.role()).isEqualTo(RecipeIngredientRole.RENDER_ONLY);
            assertThat(slot.x()).isEqualTo(layout.durationTextX() + 34 + 2); // 40 text pixels at 0.85 scale
            assertThat(slot.y()).isEqualTo(layout.levelRequirementSlotY(display, 0));
            assertThat(slot.standardBackground()).isTrue();
            assertThat(slot.renderer).isNull();
            assertThat(slot.itemStacks()).extracting(ItemStack::getItem).containsExactly(Blocks.IRON_BLOCK.asItem(), Blocks.GOLD_BLOCK.asItem());
        });

        var category = CombinedAirManaRecipeLayoutTest.category();
        for (var fixed : FixedRecipeLayout.values()) {
            var lines = category.compactLines(display, fixed.textRows());
            assertThat(lines).extracting(RecipeText::renderer).filteredOn(LevelRecipeLine.class::isInstance)
                    .singleElement().satisfies(line -> assertThat(((LevelRecipeLine) line).candidates())
                            .extracting(ItemStack::getItem).containsExactly(Blocks.IRON_BLOCK.asItem(), Blocks.GOLD_BLOCK.asItem()));
        }

        var hosted = MachineRecipeDisplay.from(MachineRecipe.fromCanonical(recipe.id(), recipe.recipePoolId(), 20,
                List.of(requirement), List.of(), List.of(), 0, 1, false, false, false, Set.of(MMCR.id("host"))));
        assertThat(category.compactLines(hosted, FixedRecipeLayout.SMALL.textRows()))
                .extracting(RecipeText::renderer).noneMatch(LevelRecipeLine.class::isInstance);
    }

    @Test
    @SuppressWarnings("unchecked")
    void compactLevelTooltipUsesOnlyVisibleTextAndForwardsJeisRichTooltip() {
        var line = new LevelRecipeLine(Component.literal("Coils: Iron"),
                List.of(new ItemStack(Blocks.IRON_BLOCK), new ItemStack(Blocks.GOLD_BLOCK)));
        var font = new Font(null, false) {
            @Override public FormattedText substrByWidth(FormattedText text, int width) {
                return FormattedText.of(text.getString().substring(0, Math.min(width / 5, text.getString().length())));
            }
            @Override public int width(FormattedText text) { return text.getString().length() * 5; }
        };
        var loader = getClass().getClassLoader();
        var capture = new CapturedSlot(RecipeIngredientRole.RENDER_ONLY, 0, 0);
        List<ITooltipBuilder> forwarded = new ArrayList<>();
        var helper = (IGuiHelper) Proxy.newProxyInstance(loader, new Class<?>[]{IGuiHelper.class}, (proxy, method, args) -> {
            assertThat(method.getName()).isEqualTo("createRecipeSlotDrawable");
            ((Consumer<IIngredientAcceptor<?>>) args[1]).accept((IRecipeSlotBuilder) recipeSlotBuilder(capture));
            return Proxy.newProxyInstance(loader, new Class<?>[]{IRecipeSlotDrawable.class}, (slot, call, values) -> {
                assertThat(call.getName()).isEqualTo("getTooltip");
                forwarded.add((ITooltipBuilder) values[0]);
                return null;
            });
        });
        List<Integer> widths = new ArrayList<>();
        List<IRecipeWidgetTooltipCallback> callbacks = new ArrayList<>();
        var extras = (IRecipeExtrasBuilder) Proxy.newProxyInstance(loader, new Class<?>[]{IRecipeExtrasBuilder.class}, (proxy, method, args) -> {
            assertThat(method.getName()).isEqualTo("addTooltipArea");
            widths.add((int) args[2]);
            return Proxy.newProxyInstance(loader, new Class<?>[]{IDrawableWidget.class}, (widget, call, values) -> {
                callbacks.add((IRecipeWidgetTooltipCallback) values[0]);
                return widget;
            });
        });
        line.addTextTooltip(extras, helper, font, 8, 56, 160);
        assertThat(capture.itemStacks()).containsExactlyElementsOf(line.candidates());
        line.addTextTooltip(extras, helper, font, 8, 56, 32);
        new LevelRecipeLine(line.label(), List.of()).addTextTooltip(extras, helper, font, 8, 56, 160);
        assertThat(widths).containsExactly(47, 26); // 55px of text, then 30px after clipping, both at 0.85 scale.
        assertThat(forwarded).isEmpty();
        var tooltip = (ITooltipBuilder) Proxy.newProxyInstance(loader, new Class<?>[]{ITooltipBuilder.class}, (p, m, a) -> null);
        callbacks.getFirst().onTooltip(tooltip);
        assertThat(forwarded).singleElement().isSameAs(tooltip);
    }

    private static IRecipeLayoutBuilder recipeLayoutBuilder(List<CapturedSlot> slots) {
        return (IRecipeLayoutBuilder) Proxy.newProxyInstance(
                MachineRecipeCategoryTransferTest.class.getClassLoader(),
                new Class<?>[]{IRecipeLayoutBuilder.class},
                (proxy, method, arguments) -> {
                    if (method.getName().equals("addSlot") && arguments.length == 3
                            && arguments[0] instanceof RecipeIngredientRole role) {
                        CapturedSlot capture = new CapturedSlot(role,
                                ((Number) arguments[1]).intValue(), ((Number) arguments[2]).intValue());
                        slots.add(capture);
                        return recipeSlotBuilder(capture);
                    } else if (method.getName().equals("addInputSlot")
                            || method.getName().equals("addOutputSlot")) {
                        RecipeIngredientRole role = method.getName().equals("addInputSlot")
                                ? RecipeIngredientRole.INPUT : RecipeIngredientRole.OUTPUT;
                        int x = ((Number) arguments[0]).intValue();
                        int y = ((Number) arguments[1]).intValue();
                        CapturedSlot capture = new CapturedSlot(role, x, y);
                        slots.add(capture);
                        return recipeSlotBuilder(capture);
                    }
                    return null;
                });
    }

    private static void invokeAddTransferSlots(IRecipeLayoutBuilder builder,
                                               MachineRecipeDisplay display) throws Exception {
        Method method = MachineRecipeCategory.class.getDeclaredMethod(
                "addTransferSlots", IRecipeLayoutBuilder.class, MachineRecipeDisplay.class);
        method.setAccessible(true);
        method.invoke(null, builder, display);
    }

    private static void registerLevel(ResourceLocation id, ResourceLocation typeId, int priority, Block block) {
        TestBootstrap.registerLevel(new MachineLevel(id, typeId, priority,
                new BlockPredicate.OfBlockState(block.defaultBlockState()),
                new ItemStack(block.asItem()), ModifierDefinition.EMPTY));
    }

    @SuppressWarnings("unchecked")
    private static Object recipeSlotBuilder(CapturedSlot capture) {
        return Proxy.newProxyInstance(
                MachineRecipeCategoryTransferTest.class.getClassLoader(),
                new Class<?>[]{IRecipeSlotBuilder.class},
                (proxy, method, arguments) -> {
                    if (method.getName().equals("addItemStacks")) {
                        capture.itemStacks.addAll((List<ItemStack>) arguments[0]);
                    } else if (method.getName().equals("addItemStack")) {
                        capture.itemAdds.add((ItemStack) arguments[0]);
                    } else if (method.getName().equals("addFluidStack")) {
                        DataComponentPatch patch = arguments.length >= 3
                                ? (DataComponentPatch) arguments[2] : DataComponentPatch.EMPTY;
                        capture.fluidAdds.add(new CapturedFluid((Fluid) arguments[0],
                                ((Number) arguments[1]).longValue(), patch));
                    } else if (method.getName().equals("addIngredient")
                            && arguments[1] instanceof ChemicalStack stack) {
                        capture.chemicalAdds.add(new CapturedChemical((IIngredientType<?>) arguments[0], stack));
                    } else if (method.getName().equals("setStandardSlotBackground")) {
                        capture.standardBackground = true;
                    } else if (method.getName().equals("setCustomRenderer")) {
                        capture.renderer = (IIngredientRenderer<?>) arguments[1];
                    } else if (method.getName().equals("add") && arguments.length == 1
                            && arguments[0] instanceof ItemStack stack) {
                        capture.itemAdds.add(stack);
                    } else if (method.getName().equals("add") && arguments.length >= 2
                            && arguments[0] instanceof Fluid fluid) {
                        DataComponentPatch patch = arguments.length >= 3
                                ? (DataComponentPatch) arguments[2] : DataComponentPatch.EMPTY;
                        capture.fluidAdds.add(new CapturedFluid(fluid, ((Number) arguments[1]).longValue(), patch));
                    } else if (method.getName().equals("add") && arguments.length >= 2
                            && arguments[1] instanceof ChemicalStack stack) {
                        capture.chemicalAdds.add(new CapturedChemical((IIngredientType<?>) arguments[0], stack));
                    }
                    return method.getReturnType().isAssignableFrom(IRecipeSlotBuilder.class) ? proxy : null;
                });
    }

    private static final class CapturedSlot {
        private final RecipeIngredientRole role;
        private final int x;
        private final int y;
        private final List<ItemStack> itemStacks = new ArrayList<>();
        private final List<ItemStack> itemAdds = new ArrayList<>();
        private final List<CapturedFluid> fluidAdds = new ArrayList<>();
        private final List<CapturedChemical> chemicalAdds = new ArrayList<>();
        private IIngredientRenderer<?> renderer;
        private boolean standardBackground;

        private CapturedSlot(RecipeIngredientRole role, int x, int y) {
            this.role = role;
            this.x = x;
            this.y = y;
        }

        private RecipeIngredientRole role() {
            return role;
        }

        private int x() {
            return x;
        }

        private int y() {
            return y;
        }

        private List<ItemStack> itemStacks() {
            return itemStacks;
        }

        private List<ItemStack> itemAdds() {
            return itemAdds;
        }

        private List<CapturedFluid> fluidAdds() {
            return fluidAdds;
        }

        private List<CapturedChemical> chemicalAdds() {
            return chemicalAdds;
        }

        private boolean standardBackground() {
            return standardBackground;
        }
    }

    private record CapturedChemical(IIngredientType<?> type, ChemicalStack stack) {
    }

    private record CapturedFluid(Fluid fluid, long amount, DataComponentPatch componentsPatch) {
    }

    @SuppressWarnings({"unchecked", "removal"})
    private static void registerChemical(String path) {
        ResourceKey<Chemical> key = ResourceKey.create(MekanismAPI.CHEMICAL_REGISTRY_NAME,
                ResourceLocation.parse("mekanism:" + path));
        MappedRegistry<Chemical> registry = (MappedRegistry<Chemical>) MekanismAPI.CHEMICAL_REGISTRY;
        if (registry.getHolder(key).isPresent()) return;
        registry.unfreeze();
        if (registry.get(MekanismAPI.EMPTY_CHEMICAL_KEY) == null) {
            Registry.registerForHolder(registry, MekanismAPI.EMPTY_CHEMICAL_KEY, MekanismAPI.EMPTY_CHEMICAL);
        }
        Registry.registerForHolder(registry, key, new Chemical(ChemicalBuilder.builder()) {
            @Override
            public boolean isRadioactive() {
                return false;
            }
        });
        registry.freeze();
    }
}
