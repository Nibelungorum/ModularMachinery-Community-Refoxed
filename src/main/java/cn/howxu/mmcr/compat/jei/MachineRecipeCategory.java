package cn.howxu.mmcr.compat.jei;

import cn.howxu.mmcr.api.machine.MachineDefinitions;
import cn.howxu.mmcr.api.machine.level.MachineLevel;
import cn.howxu.mmcr.api.machine.level.MachineLevelRegistry;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.api.recipe.requirement.FluidRequirement;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.api.recipe.requirement.LevelRequirement;
import cn.howxu.mmcr.api.recipe.requirement.StageRequirement;
import cn.howxu.mmcr.client.render.FluidGuiRenderer;
import cn.howxu.mmcr.compat.jei.recipe.RecipeText;
import cn.howxu.mmcr.compat.jei.recipe.layout.FixedRecipeLayout;
import cn.howxu.mmcr.internal.client.RecipeInformationRegistry;
import cn.howxu.mmcr.registry.ModBlocks;
import cn.howxu.mmcr.util.ReadableNumber;
import cn.howxu.mmcr.util.SaturatingLong;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.builder.IRecipeSlotBuilder;
import mezz.jei.api.gui.builder.ITooltipBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.drawable.IScalableDrawable;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.gui.widgets.IRecipeExtrasBuilder;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.ingredients.IIngredientRenderer;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.neoforge.NeoForgeTypes;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.recipe.types.IRecipeType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.neoforged.neoforge.fluids.FluidStack;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.stream.Stream;
import java.util.Comparator;
import java.util.Optional;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;

/**
 * JEI category for MMCR machine recipes.
 *
 * @author howxu <dev@howxu.cn>
 */
public final class MachineRecipeCategory implements IRecipeCategory<MachineRecipeDisplay> {

    private static final int FLUID_SLOT_CAPACITY = 1000;
    private static final float TEXT_SCALE = RecipeText.SCALE;
    private static final int TEXT_LINE_SPACING = MachineRecipeLayout.TEXT_LINE_SPACING;
    private static final float SMART_INTERFACE_TEXT_SCALE = 0.85F;
    private static final int SMART_INTERFACE_LINE_SPACING = MachineRecipeLayout.TEXT_LINE_SPACING;
    private static final int JEI_SLOT_SIZE = 16;
    private static final int LEVEL_LABEL_SLOT_GAP = 2;
    private static final int LEVEL_ITEM_CYCLE_TICKS = 60;
    static final int ITEM_OVERLAY_X = 0;
    static final int ITEM_OVERLAY_Y = 0;
    static final float ITEM_OVERLAY_SCALE = 0.6F;
    private static final IIngredientRenderer<FluidStack> FULL_FLUID_RENDERER = new IIngredientRenderer<>() {
        @Override
        public void render(GuiGraphicsExtractor guiGraphics, FluidStack fluid) {
            FluidGuiRenderer.drawFluid(guiGraphics, fluid, 0, 0, 16, 16);
        }

        // Required by JEI's legacy abstract interface; normal calls use the contextual overload.
        @Override
        @Deprecated(since = "29.31.0", forRemoval = true)
        @SuppressWarnings("removal")
        public List<Component> getTooltip(FluidStack fluid, TooltipFlag tooltipFlag) {
            Minecraft minecraft = Minecraft.getInstance();
            return getTooltip(fluid, Item.TooltipContext.of(minecraft.level), minecraft.player, tooltipFlag);
        }

        @Override
        public List<Component> getTooltip(FluidStack fluid, Item.TooltipContext context,
                @Nullable Player player, TooltipFlag tooltipFlag) {
            return fluidTooltip(fluid, context, player, tooltipFlag);
        }
    };

    private final Component title;
    private final IRecipeType<MachineRecipeDisplay> recipeType;
    private final IDrawable icon;
    private final @Nullable IDrawable heatIcon;
    private final IGuiHelper guiHelper;

    private final Identifier poolId;
    private final IIngredientManager ingredients;

    public MachineRecipeCategory(IGuiHelper guiHelper, Identifier poolId, Identifier iconMachineId, IIngredientManager ingredients) {
        this.guiHelper = guiHelper;
        this.poolId = poolId;
        this.ingredients = ingredients;
        this.title = Component.translatable(poolId.toLanguageKey("recipe_pool"));
        this.recipeType = JeiMachineRecipeTypes.forPool(poolId);
        this.icon = guiHelper.createDrawableItemLike(ModBlocks.controllerFor(iconMachineId).get());
        Identifier superheatingElement = Identifier.parse("mekanism:superheating_element");
        this.heatIcon = BuiltInRegistries.ITEM.containsKey(superheatingElement)
                ? guiHelper.createDrawableItemLike(BuiltInRegistries.ITEM.getValue(superheatingElement))
                : null;
    }

    @Override
    public IRecipeType<MachineRecipeDisplay> getRecipeType() {
        return recipeType;
    }

    @Override
    public Component getTitle() {
        return title;
    }

    @Override
    public int getWidth() {
        return 168;
    }

    public IScalableDrawable pageBackground() {
        var layout = FixedRecipeLayout.forPool(poolId);
        return layout == null ? JeiRecipeBackground.INSTANCE : layout.background();
    }

    @Override
    public int getHeight() {
        var layout = FixedRecipeLayout.forPool(poolId);
        if (layout != null) return layout.height();
        return switch (Minecraft.getInstance().getWindow().getGuiScale()) {
            case 1 -> 300;
            case 2 -> 280;
            case 3 -> 220;
            default -> 150;
        };
    }

    @Override
    public @Nullable IDrawable getIcon() {
        return icon;
    }

    @Override
    public void setRecipe(IRecipeLayoutBuilder builder, MachineRecipeDisplay recipe, IFocusGroup focuses) {
        var fixed = FixedRecipeLayout.forPool(recipe.recipePoolId());
        if (fixed != null) {
            fixed.setRecipe(builder, recipe, (slot, input) -> addEntry(builder, recipe, slot, input));
        } else {
            MachineRecipeLayout layout = MachineRecipeLayout.forDisplay(recipe);
            addRegion(builder, recipe, layout.inputs(), true);
            addRegion(builder, recipe, layout.outputs(), false);
            addLevelRequirementSlots(builder, layout, recipe, Minecraft.getInstance().font::width);
            builder.moveRecipeTransferButton(layout.transferButtonX(), layout.transferButtonY() - 3);
        }
        addTransferSlots(builder, recipe);
        JeiRecipeLine.Registry.lines(recipe).forEach(line -> line.index(builder));
    }

    @Override
    public void createRecipeExtras(IRecipeExtrasBuilder builder, MachineRecipeDisplay recipe, IFocusGroup focuses) {
        var fixed = FixedRecipeLayout.forPool(recipe.recipePoolId());
        if (fixed != null) {
            fixed.addExtras(builder, recipe, guiHelper.getSlotDrawable(), ingredients, compactLines(recipe, fixed.textRows()));
            return;
        }
        MachineRecipeLayout layout = MachineRecipeLayout.forDisplay(recipe);
        if (layout.arrow() != null) {
            addRecipeArrow(builder, guiHelper, layout.arrow());
        }
    }

    static void addRecipeArrow(IRecipeExtrasBuilder builder, IGuiHelper guiHelper, RecipeSlotLayout.Arrow arrow) {
        boolean vertical = arrow.height() > arrow.width();
        IDrawable drawable = new RecipeArrowDrawable(guiHelper.createAnimatedRecipeArrow(200), vertical);
        builder.addDrawableWidget(drawable).setPosition(arrow.x(), arrow.y());
    }

    @Override
    public void draw(MachineRecipeDisplay recipe, IRecipeSlotsView recipeSlotsView, GuiGraphicsExtractor guiGraphics, double mouseX, double mouseY) {
        if (FixedRecipeLayout.forPool(recipe.recipePoolId()) != null) return;
        MachineRecipeLayout layout = MachineRecipeLayout.forDisplay(recipe);
        long gameTime = Minecraft.getInstance().level == null ? 0L : Minecraft.getInstance().level.getGameTime();
        guiGraphics.pose().pushMatrix();
        guiGraphics.pose().scale(TEXT_SCALE, TEXT_SCALE);
        int textX = (int) (layout.durationTextX() / TEXT_SCALE);
        guiGraphics.text(Minecraft.getInstance().font,
                RecipeText.duration(recipe.durationTicks()),
                textX, (int) (layout.durationTextY() / TEXT_SCALE), 0xFF404040, false);

        int y = layout.durationTextY() + TEXT_LINE_SPACING;
        for (EnergyIngredient energy : recipe.energyInputs()) {
            guiGraphics.text(Minecraft.getInstance().font,
                    RecipeText.energy(energy, recipe.durationTicks()),
                    textX, (int) (y / TEXT_SCALE), 0xFF404040, false);
            y += TEXT_LINE_SPACING;
        }
        for (EnergyIngredient energy : recipe.energyOutputs()) {
            guiGraphics.text(Minecraft.getInstance().font,
                    RecipeText.energy(energy, recipe.durationTicks()),
                    textX, (int) (y / TEXT_SCALE), 0xFF404040, false);
            y += TEXT_LINE_SPACING;
        }
        if (recipe.minimumTemperature().isPresent()) {
            drawHeatLine(MachineRecipeDisplay.minimumTemperatureLabel(recipe.minimumTemperature().getAsDouble()),
                    guiGraphics, textX, (int) (y / TEXT_SCALE));
            y += TEXT_LINE_SPACING;
        }
        if (recipe.outputHeat().isPresent()) {
            drawHeatLine(MachineRecipeDisplay.outputHeatLabel(recipe.outputHeat().getAsDouble()),
                    guiGraphics, textX, (int) (y / TEXT_SCALE));
            y += TEXT_LINE_SPACING;
        }
        y = layout.lightningTextY(recipe);
        int lightningWidth = (int) ((getWidth() - layout.durationTextX() * 2) / TEXT_SCALE);
        for (var line : JeiRecipeLine.Registry.lines(recipe)) {
            line.draw(guiGraphics, textX, (int) (y / TEXT_SCALE), lightningWidth);
            y += TEXT_LINE_SPACING;
        }
        Component hostRequirement = hostRequirementComponent(recipe, gameTime);
        if (!hostRequirement.getString().isEmpty()) {
            y = layout.hostRequirementTextY();
            guiGraphics.text(Minecraft.getInstance().font, hostRequirement, textX,
                    (int) (y / TEXT_SCALE), 0xFF404040, false);
            y += TEXT_LINE_SPACING;
        }
        drawLevelRequirementLabels(recipe, layout, guiGraphics, textX);
        drawStageRequirementLabels(recipe, layout, guiGraphics, textX);
        y = layout.smartInterfaceTextY(recipe);
        guiGraphics.pose().popMatrix();
        guiGraphics.pose().pushMatrix();
        guiGraphics.pose().scale(SMART_INTERFACE_TEXT_SCALE, SMART_INTERFACE_TEXT_SCALE);
        textX = (int) (layout.durationTextX() / SMART_INTERFACE_TEXT_SCALE);
        for (MachineRecipeDisplay.SmartInterfaceDisplay smartInterface : recipe.smartInterfaceInputs()) {
            guiGraphics.text(Minecraft.getInstance().font, smartInterface.label(),
                    textX, (int) (y / SMART_INTERFACE_TEXT_SCALE), 0xFF404040, false);
            y += SMART_INTERFACE_LINE_SPACING;
        }
        for (MachineRecipeDisplay.SmartInterfaceDisplay smartInterface : recipe.smartInterfaceOutputs()) {
            guiGraphics.text(Minecraft.getInstance().font, smartInterface.label(),
                    textX, (int) (y / SMART_INTERFACE_TEXT_SCALE), 0xFF404040, false);
            y += SMART_INTERFACE_LINE_SPACING;
        }
        guiGraphics.pose().popMatrix();
        drawTextEntries(recipe, layout.inputs(), true, guiGraphics);
        drawTextEntries(recipe, layout.outputs(), false, guiGraphics);
        drawRecipeInformation(recipe, layout, guiGraphics);
    }

    private void drawHeatLine(Component label, GuiGraphicsExtractor guiGraphics, int x, int y) {
        var font = Minecraft.getInstance().font;
        if (heatIcon != null) {
            float iconScale = (float) font.lineHeight / heatIcon.getHeight();
            guiGraphics.pose().pushMatrix();
            guiGraphics.pose().translate(x, y);
            guiGraphics.pose().scale(iconScale, iconScale);
            heatIcon.draw(guiGraphics, 0, 0);
            guiGraphics.pose().popMatrix();
            x += (int) (heatIcon.getWidth() * iconScale) + 2;
        }
        guiGraphics.text(font, label, x, y, 0xFF404040, false);
    }

    private void drawRecipeInformation(MachineRecipeDisplay recipe, MachineRecipeLayout layout,
                                       GuiGraphicsExtractor guiGraphics) {
        List<Component> information = RecipeInformationRegistry.componentsFor(
                recipe.recipePoolId(), recipe.recipeId());
        int lineCount = Math.min(information.size(), layout.informationLineCapacity(recipe, getHeight()));
        if (lineCount == 0) return;

        var font = Minecraft.getInstance().font;
        int margin = layout.durationTextX();
        int maxTextWidth = (int) ((getWidth() - margin * 2) / TEXT_SCALE);
        int textX = (int) (margin / TEXT_SCALE);
        int y = layout.informationTextY(recipe);
        guiGraphics.pose().pushMatrix();
        guiGraphics.pose().scale(TEXT_SCALE, TEXT_SCALE);
        for (int index = 0; index < lineCount; index++) {
            var lines = font.split(information.get(index), maxTextWidth);
            if (!lines.isEmpty()) {
                guiGraphics.text(font, lines.getFirst(), textX, (int) (y / TEXT_SCALE), 0xFF404040, false);
            }
            y += TEXT_LINE_SPACING;
        }
        guiGraphics.pose().popMatrix();
    }

    @Override
    public void getTooltip(ITooltipBuilder tooltip, MachineRecipeDisplay recipe, IRecipeSlotsView recipeSlotsView, double mouseX, double mouseY) {
        if (FixedRecipeLayout.forPool(recipe.recipePoolId()) != null) return;
        MachineRecipeLayout layout = MachineRecipeLayout.forDisplay(recipe);
        smartInterfaceTooltip(recipe, layout, mouseX, mouseY).ifPresent(tooltip::add);
        lightningTooltip(recipe, layout, mouseX, mouseY).ifPresent(tooltip::add);
    }

    @Override
    public @Nullable Identifier getIdentifier(MachineRecipeDisplay recipe) {
        return recipe.recipeId();
    }

    private static List<JeiRecipeLine> compactLines(MachineRecipeDisplay recipe, int limit) {
        Stream<JeiRecipeLine> metadata = Stream.of(
                Stream.of(new RecipeText(RecipeText.duration(recipe.durationTicks()))),
                recipe.minimumTemperature().stream().mapToObj(t -> new RecipeText(MachineRecipeDisplay.minimumTemperatureLabel(t))),
                recipe.outputHeat().stream().mapToObj(h -> new RecipeText(MachineRecipeDisplay.outputHeatLabel(h))),
                JeiRecipeLine.Registry.lines(recipe).stream(),
                recipe.requiredHostIds().isEmpty() ? Stream.<RecipeText>empty() : Stream.of(new RecipeText(
                        () -> hostRequirementComponent(recipe, gameTime()), null)),
                sortedLevelRequirements(recipe.recipe()).stream().map(level -> new RecipeText(() -> {
                    var stack = levelCandidate(level, gameTime());
                    return levelLabel(level).copy().append(stack.isEmpty() ? Component.literal(level.levelId().toString()) : stack.getHoverName());
                }, null)),
                recipe.recipe().stageRequirements().stream().map(stage -> new RecipeText(stageRequirementLabel(stage))),
                Stream.concat(recipe.smartInterfaceInputs().stream(), recipe.smartInterfaceOutputs().stream())
                        .map(smart -> new RecipeText(smart::label, smart.tooltip())),
                RecipeInformationRegistry.componentsFor(recipe.recipePoolId(), recipe.recipeId()).stream().map(RecipeText::new)
        ).flatMap(stream -> stream);
        return metadata.limit(limit).toList();
    }

    private static long gameTime() {
        var level = Minecraft.getInstance().level;
        return level == null ? 0 : level.getGameTime();
    }

    static String inputOverlayText(float consumeChance, String language) {
        if (consumeChance == 0F) return language.startsWith("zh") ? "不消耗" : "Keep";
        return consumeChance < 1F ? Math.round(consumeChance * 100F) + "%" : "";
    }

    static String outputOverlayText(float chance) {
        return chance < 1F ? Math.round(chance * 100F) + "%" : "";
    }

    static Component levelLabel(LevelRequirement requirement) {
        var type = MachineLevelRegistry.getType(requirement.typeId());
        return type == null ? Component.empty() : type.displayName().copy().append(Component.literal(": "));
    }

    static List<ItemStack> levelCandidates(LevelRequirement requirement) {
        MachineLevel required = MachineLevelRegistry.getLevel(requirement.levelId());
        if (required == null) return List.of();
        return MachineLevelRegistry.levelsForType(requirement.typeId()).stream()
                .filter(level -> level.priority() >= required.priority())
                .sorted(Comparator.comparingInt(MachineLevel::priority)
                        .thenComparing(level -> level.id().toString()))
                .map(MachineRecipeCategory::levelDisplayStack)
                .filter(stack -> !stack.isEmpty())
                .toList();
    }

    private static ItemStack levelDisplayStack(MachineLevel level) {
        ItemStack representative = level.representative();
        if (!representative.isEmpty()) {
            return new ItemStack(representative.getItem().builtInRegistryHolder(), 1, representative.getComponentsPatch());
        }
        return level.statePredicate().preferredState()
                .map(state -> new ItemStack(state.getBlock().asItem()))
                .map(MachineRecipeCategory::jeiItemStack)
                .orElse(ItemStack.EMPTY);
    }

    static ItemStack levelCandidate(LevelRequirement requirement, long gameTime) {
        List<ItemStack> candidates = levelCandidates(requirement);
        return candidates.isEmpty() ? ItemStack.EMPTY
                : candidates.get((int) ((gameTime / LEVEL_ITEM_CYCLE_TICKS) % candidates.size()));
    }

    private static boolean isMinimumLevelCandidate(LevelRequirement requirement) {
        List<ItemStack> candidates = levelCandidates(requirement);
        if (candidates.isEmpty()) return false;
        Minecraft minecraft = Minecraft.getInstance();
        long gameTime = minecraft.level == null ? 0L : minecraft.level.getGameTime();
        return ItemStack.isSameItemSameComponents(levelCandidate(requirement, gameTime), candidates.getFirst());
    }

    static Component minimumLevelTooltip(LevelRequirement requirement) {
        return MachineLevelRegistry.getLevel(requirement.levelId()) == null
                ? Component.empty()
                : Component.translatable("jei.mmcr.machine_recipe.minimum_level");
    }

    static void addLevelRequirementSlots(IRecipeLayoutBuilder builder, MachineRecipeLayout layout,
            MachineRecipeDisplay recipe, ToIntFunction<Component> labelWidth) {
        int index = 0;
        for (LevelRequirement requirement : sortedLevelRequirements(recipe.recipe())) {
            Component label = levelLabel(requirement);
            int slotX = levelSlotX(layout.durationTextX(), labelWidth.applyAsInt(label));
            int slotY = layout.levelRequirementSlotY(recipe, index++);
            IRecipeSlotBuilder slot = builder.addSlot(RecipeIngredientRole.RENDER_ONLY, slotX, slotY);
            slot.setStandardSlotBackground();
            slot.setCustomRenderer(VanillaTypes.ITEM_STACK, levelItemRenderer(requirement));
            List<ItemStack> candidates = levelCandidates(requirement);
            if (!candidates.isEmpty()) {
                slot.add(candidates.getFirst());
            }
            slot.addRichTooltipCallback((view, tooltip) -> {
                if (isMinimumLevelCandidate(requirement)) {
                    tooltip.add(minimumLevelTooltip(requirement));
                }
            });
        }
    }

    private static int levelSlotX(int textX, int labelWidth) {
        return textX + labelWidth + LEVEL_LABEL_SLOT_GAP;
    }

    private static IIngredientRenderer<ItemStack> levelItemRenderer(LevelRequirement requirement) {
        return new IIngredientRenderer<>() {
            @Override
            public void render(GuiGraphicsExtractor guiGraphics, ItemStack ingredient) {
                Minecraft minecraft = Minecraft.getInstance();
                long gameTime = minecraft.level == null ? 0L : minecraft.level.getGameTime();
                ItemStack candidate = levelCandidate(requirement, gameTime);
                if (!candidate.isEmpty()) {
                    guiGraphics.fakeItem(candidate, 0, 0);
                    guiGraphics.itemDecorations(minecraft.font, candidate, 0, 0);
                }
            }

            // Required by JEI's legacy abstract interface; normal calls use the contextual overload.
            @Override
            @Deprecated(since = "29.31.0", forRemoval = true)
            @SuppressWarnings("removal")
            public List<Component> getTooltip(ItemStack ingredient, TooltipFlag tooltipFlag) {
                Minecraft minecraft = Minecraft.getInstance();
                return getTooltip(ingredient, Item.TooltipContext.of(minecraft.level), minecraft.player, tooltipFlag);
            }

            @Override
            public List<Component> getTooltip(ItemStack ingredient, Item.TooltipContext context,
                    @Nullable Player player, TooltipFlag tooltipFlag) {
                Minecraft minecraft = Minecraft.getInstance();
                ItemStack candidate = levelCandidate(requirement,
                        minecraft.level == null ? 0L : minecraft.level.getGameTime());
                return candidate.isEmpty()
                        ? List.of()
                        : candidate.getTooltipLines(context, player, tooltipFlag);
            }
        };
    }

    private static void drawLevelRequirementLabels(MachineRecipeDisplay recipe, MachineRecipeLayout layout,
            GuiGraphicsExtractor guiGraphics, int textX) {
        int index = 0;
        for (LevelRequirement requirement : sortedLevelRequirements(recipe.recipe())) {
            int slotY = layout.levelRequirementSlotY(recipe, index++);
            int labelY = slotY + (JEI_SLOT_SIZE - Minecraft.getInstance().font.lineHeight) / 2 + 2;
            guiGraphics.text(Minecraft.getInstance().font, levelLabel(requirement), textX,
                    (int) (labelY / TEXT_SCALE), 0xFF404040, false);
        }
    }

    private static void drawStageRequirementLabels(MachineRecipeDisplay recipe, MachineRecipeLayout layout,
            GuiGraphicsExtractor guiGraphics, int textX) {
        int y = layout.stageRequirementTextY(recipe);
        for (StageRequirement requirement : recipe.recipe().stageRequirements()) {
            guiGraphics.text(Minecraft.getInstance().font, stageRequirementLabel(requirement), textX,
                    (int) (y / TEXT_SCALE), 0xFF404040, false);
            y += TEXT_LINE_SPACING;
        }
    }

    static Component stageRequirementLabel(StageRequirement requirement) {
        return Component.translatable("jei.mmcr.machine_recipe.minimum_stage", requirement.minStage());
    }

    static Component hostRequirementComponent(MachineRecipeDisplay recipe, long gameTime) {
        if (recipe.requiredHostIds().isEmpty()) return Component.empty();
        List<Identifier> hostIds = List.copyOf(recipe.requiredHostIds());
        int index = (int) ((gameTime / 20) % hostIds.size());
        Identifier hostId = hostIds.get(index);
        var registration = MachineDefinitions.getRegistration(hostId);
        Component hostName = registration == null ? Component.literal(hostId.toString()) : registration.displayName();
        return Component.translatable("jei.mmcr.machine_recipe.required_host", hostName);
    }

    private static List<LevelRequirement> sortedLevelRequirements(MachineRecipe recipe) {
        return recipe.levelRequirements().stream()
                .sorted(Comparator.comparing((LevelRequirement requirement) -> requirement.typeId().toString())
                        .thenComparing(requirement -> requirement.levelId().toString()))
                .toList();
    }

    private static void addRegion(IRecipeLayoutBuilder builder, MachineRecipeDisplay recipe,
            MachineRecipeLayout.RegionPlan region, boolean input) {
        for (MachineRecipeLayout.SlotPlan slot : region.slots()) {
            addEntry(builder, recipe, slot, input);
        }
    }

    private static void addEntry(IRecipeLayoutBuilder builder, MachineRecipeDisplay recipe,
            MachineRecipeLayout.SlotPlan slot, boolean input) {
        IRecipeSlotBuilder jeiSlot = builder.addSlot(RecipeIngredientRole.RENDER_ONLY, slot.x(), slot.y());
        jeiSlot.setStandardSlotBackground();
        Optional<JeiDisplayEntry> entry = displayEntry(recipe, slot.entry(), input);
        if (entry.isEmpty()) return;
        if (entry.get().typeId().equals(ItemRequirement.TYPE.id())) {
            addItem(jeiSlot, recipe, slot.entry(), input);
        } else if (entry.get().typeId().equals(FluidRequirement.TYPE.id())) {
            addFluid(jeiSlot, recipe, slot.entry(), entry.get(), input);
        } else {
            addGeneric(jeiSlot, entry.get());
        }
    }

    private static Optional<JeiDisplayEntry> displayEntry(MachineRecipeDisplay recipe,
            MachineRecipeLayout.EntryPlan plan, boolean input) {
        if (plan.displayEntry() != null) return Optional.of(plan.displayEntry());
        var type = switch (plan.kind()) {
            case ITEM -> VanillaTypes.ITEM_STACK;
            case FLUID -> NeoForgeTypes.FLUID_STACK;
            case GENERIC, TEXT -> null;
        };
        return recipe.entries().stream()
                .filter(entry -> entry.role() == (input ? RecipeIngredientRole.INPUT : RecipeIngredientRole.OUTPUT))
                .filter(entry -> entry.ingredientType() == type)
                .skip(plan.index())
                .findFirst();
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    static void addGeneric(IRecipeSlotBuilder slot, JeiDisplayEntry entry) {
        if (entry.isTextOnly()) {
            slot.addRichTooltipCallback((view, tooltip) -> tooltip.add((Component) entry.ingredient()));
            return;
        }
        var adapter = JeiIngredientAdapterRegistry.get(entry.typeId());
        String quantity = entry.count() < 0L ? "" : adapter.map(value -> value.quantityText(entry.count()))
                .orElseGet(() -> itemQuantityText(entry.count()));
        String chance = !Float.isFinite(entry.chance()) || entry.chance() >= 1F ? ""
                : entry.role() == RecipeIngredientRole.INPUT ? inputOverlayText(entry.chance(), selectedLanguage())
                : outputOverlayText(entry.chance());
        setItemOverlay(slot, chance, quantity);
        slot.addRichTooltipCallback((view, tooltip) -> {
            if (entry.count() >= 0L) adapter.flatMap(value -> value.quantityTooltip(entry.count())).ifPresent(tooltip::add);
            if (entry.role() == RecipeIngredientRole.INPUT) appendConsumeChanceTooltip(tooltip, entry.chance(), true);
            else appendOutputChanceTooltip(tooltip, entry.chance());
        });
        if (entry.renderer() != null) {
            slot.setCustomRenderer((IIngredientType) entry.ingredientType(), entry.renderer());
        } else if (entry.ingredientType() == NeoForgeTypes.FLUID_STACK) {
            slot.setCustomRenderer(NeoForgeTypes.FLUID_STACK, FULL_FLUID_RENDERER);
        }
        if (entry.ingredient() instanceof List<?> ingredients) {
            slot.addIngredients((IIngredientType) entry.ingredientType(), ingredients);
            return;
        }
        slot.add((IIngredientType) entry.ingredientType(), entry.ingredient());
    }

    private static void drawTextEntries(MachineRecipeDisplay recipe, MachineRecipeLayout.RegionPlan region,
            boolean input, GuiGraphicsExtractor guiGraphics) {
        for (MachineRecipeLayout.SlotPlan slot : region.slots()) {
            if (slot.entry().kind() != MachineRecipeLayout.Kind.TEXT) continue;
            displayEntry(recipe, slot.entry(), input).ifPresent(entry -> guiGraphics.text(Minecraft.getInstance().font,
                    (Component) entry.ingredient(), slot.x(), slot.y() + 4, 0xFF404040, false));
        }
    }

    private static void addTransferSlots(IRecipeLayoutBuilder builder, MachineRecipeDisplay recipe) {
        for (MachineRecipeDisplay.FluidInputDisplay fluidDisplay : recipe.fluidInputs()) {
            IRecipeSlotBuilder slot = builder.addInputSlot(-1000, -1000);
            if (fluidDisplay.ingredient() == null) continue;
            int amount = fluidDisplay.amount();
            fluidDisplay.ingredient().fluids()
                    .forEach(fluid -> slot.add(fluid.value(), amount));
        }
        for (MachineRecipeDisplay.ItemInputDisplay item : recipe.itemInputs()) {
            IRecipeSlotBuilder slot = builder.addInputSlot(-1000, -1000);
            addActualItem(slot, item);
        }
        for (MachineRecipeDisplay.FluidOutputDisplay output : recipe.fluidOutputs()) {
            FluidStack fluid = output.stack();
            builder.addOutputSlot(-1000, -1000)
                    .add(fluid.getFluid(), fluid.getAmount(), fluid.getComponentsPatch());
        }
        for (MachineRecipeDisplay.ItemOutputDisplay output : recipe.itemOutputs()) {
            builder.addOutputSlot(-1000, -1000).add(output.stack());
        }
        for (JeiDisplayEntry entry : recipe.entries()) {
            if (entry.typeId().equals(ItemRequirement.TYPE.id())
                    || entry.typeId().equals(FluidRequirement.TYPE.id())) continue;
            var actual = JeiIngredientAdapterRegistry.get(entry.typeId())
                    .map(adapter -> adapter.actualIngredients(entry)).orElse(List.of());
            if (actual.isEmpty()) continue;
            addActualIngredients(builder, entry, actual);
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void addActualIngredients(IRecipeLayoutBuilder builder, JeiDisplayEntry entry, List<?> actual) {
        IRecipeSlotBuilder slot = entry.role() == RecipeIngredientRole.INPUT
                ? builder.addInputSlot(-1000, -1000) : builder.addOutputSlot(-1000, -1000);
        for (Object value : actual) slot.add((IIngredientType) entry.ingredientType(), value);
    }

    private static void addActualItem(IRecipeSlotBuilder slot, MachineRecipeDisplay.ItemInputDisplay item) {
        List<ItemStack> stacks = item.stacks();
        if (stacks.isEmpty() && item.ingredient() != null) {
            slot.add(item.ingredient());
        } else {
            slot.addItemStacks(stacks);
        }
    }

    private static void addItem(IRecipeSlotBuilder jeiSlot, MachineRecipeDisplay recipe,
            MachineRecipeLayout.EntryPlan entry, boolean input) {
        if (input) {
            MachineRecipeDisplay.ItemInputDisplay item = recipe.itemInputs().get(entry.index());
            String overlayText = inputOverlayText(item.consumeChance(), selectedLanguage());
            setItemOverlay(jeiSlot, overlayText, itemQuantityText(item.count()));
            jeiSlot.addRichTooltipCallback((view, tooltip) -> appendInputTooltip(tooltip, item));
            List<ItemStack> stacks = item.stacks().stream().map(MachineRecipeCategory::jeiItemStack).toList();
            if (stacks.isEmpty() && item.ingredient() != null) {
                jeiSlot.add(item.ingredient());
            } else {
                jeiSlot.addItemStacks(stacks);
            }
        } else {
            MachineRecipeDisplay.ItemOutputDisplay output = recipe.itemOutputs().get(entry.index());
            ItemStack stack = output.stack();
            String overlayText = outputOverlayText(output.chance());
            setItemOverlay(jeiSlot, overlayText, itemQuantityText(stack.getCount()));
            jeiSlot.addRichTooltipCallback((view, tooltip) -> appendOutputTooltip(tooltip, output));
            jeiSlot.add(jeiItemStack(stack));
        }
    }

    static ItemStack jeiItemStack(ItemStack stack) {
        return stack.copyWithCount(1);
    }

    static String describeAddedItemStack(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return "<empty>";
        String itemId = stack.getItem().builtInRegistryHolder().getRegisteredName();
        String components = stack.getComponents().keySet().stream()
                .map(type -> type + "=" + stack.get(type))
                .collect(Collectors.joining(", ", "[", "]"));
        String patch = stack.getComponentsPatch().entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .collect(Collectors.joining(", ", "[", "]"));
        return itemId + " x" + stack.getCount()
                + " name=" + stack.getHoverName().getString()
                + " components=" + components
                + " patch=" + patch;
    }

    private static void addFluid(IRecipeSlotBuilder jeiSlot, MachineRecipeDisplay recipe,
            MachineRecipeLayout.EntryPlan entry, JeiDisplayEntry display, boolean input) {
        if (input) {
            MachineRecipeDisplay.FluidInputDisplay fluidDisplay = recipe.fluidInputs().get(entry.index());
            if (!(display.ingredient() instanceof FluidStack fluid) || fluid.isEmpty()) return;
            setItemOverlay(jeiSlot, inputOverlayText(fluidDisplay.consumeChance(), selectedLanguage()),
                    fluidQuantityText(fluidDisplay.amount()));
            jeiSlot.setCustomRenderer(NeoForgeTypes.FLUID_STACK, FULL_FLUID_RENDERER)
                    .add(fluid.getFluid(), FLUID_SLOT_CAPACITY, fluid.getComponentsPatch());
            jeiSlot.addRichTooltipCallback((view, tooltip) -> {
                appendFluidQuantityTooltip(tooltip, fluidDisplay.amount());
                appendConsumeChanceTooltip(tooltip, fluidDisplay.consumeChance(), true);
            });
        } else {
            var output = recipe.fluidOutputs().get(entry.index());
            var stack = output.stack();
            setItemOverlay(jeiSlot, outputOverlayText(output.chance()), fluidQuantityText(stack.getAmount()));
            jeiSlot.setCustomRenderer(NeoForgeTypes.FLUID_STACK, FULL_FLUID_RENDERER)
                    .add(stack.getFluid(), FLUID_SLOT_CAPACITY, stack.getComponentsPatch());
            jeiSlot.addRichTooltipCallback((view, tooltip) -> {
                appendFluidQuantityTooltip(tooltip, stack.getAmount());
                appendOutputChanceTooltip(tooltip, output.chance());
            });
        }
    }

    private static String selectedLanguage() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft == null ? "" : minecraft.getLanguageManager().getSelected();
    }

    static void setItemOverlay(IRecipeSlotBuilder jeiSlot, String chanceText, String quantityText) {
        if (!chanceText.isEmpty() || !quantityText.isEmpty()) {
            jeiSlot.setOverlay(new JeiSlotOverlayDrawable(chanceText, quantityText), ITEM_OVERLAY_X, ITEM_OVERLAY_Y);
        }
    }


    static String itemQuantityText(long count) {
        return count > 1 ? ReadableNumber.formatForSlot(count, 0, "") : "";
    }

    static long saturatedEnergyTotal(long fePerTick, int durationTicks) {
        return SaturatingLong.multiply(fePerTick, durationTicks);
    }

    static String fluidQuantityText(int amount) {
        return amount <= 10
                ? ReadableNumber.formatForSlot(amount, 0, "mB")
                : ReadableNumber.formatForSlot(amount, 3, "B");
    }

    static String chemicalQuantityText(long amount) {
        return ReadableNumber.formatForSlot(amount, 3, "B");
    }

    static List<Component> fluidTooltip(FluidStack fluid, Item.TooltipContext context,
            @Nullable Player player, TooltipFlag tooltipFlag) {
        return fluid.getTooltipLines(context, player, tooltipFlag);
    }

    static String itemTooltipQuantity(int count) {
        return count > 1 ? ReadableNumber.formatExact(count) : "";
    }

    static String fluidTooltipQuantity(int amount) {
        return amount <= 10
                ? ReadableNumber.formatExact(amount) + "mB"
                : fluidBucketText(amount, 3);
    }

    public static String chemicalTooltipQuantity(long amount) {
        return BigDecimal.valueOf(amount, 3)
                .setScale(3, RoundingMode.DOWN)
                .stripTrailingZeros()
                .toPlainString() + "B";
    }

    private static String fluidBucketText(int amount, int decimalPlaces) {
        return BigDecimal.valueOf(amount, 3)
                .setScale(decimalPlaces, RoundingMode.DOWN)
                .stripTrailingZeros()
                .toPlainString() + "B";
    }

    private static void appendInputTooltip(ITooltipBuilder tooltip, MachineRecipeDisplay.ItemInputDisplay item) {
        String quantity = itemTooltipQuantity(item.count());
        if (!quantity.isEmpty()) {
            tooltip.add(Component.translatable("jei.mmcr.machine_recipe.item_count", quantity));
        }
        if (item.consumeChance() == 0F) {
            tooltip.add(Component.translatable("jei.mmcr.machine_recipe.keep"));
        } else if (item.consumeChance() < 1F) {
            tooltip.add(Component.translatable("jei.mmcr.machine_recipe.consume_chance",
                    Math.round(item.consumeChance() * 100F) + "%"));
        }
        if (item.hasUnexportedComponentConstraints()) {
            tooltip.add(Component.translatable("jei.mmcr.machine_recipe.component_constraints"));
        }
    }

    private static void appendOutputTooltip(ITooltipBuilder tooltip, MachineRecipeDisplay.ItemOutputDisplay output) {
        String quantity = itemTooltipQuantity(output.stack().getCount());
        if (!quantity.isEmpty()) {
            tooltip.add(Component.translatable("jei.mmcr.machine_recipe.item_count", quantity));
        }
        appendOutputChanceTooltip(tooltip, output.chance());
    }

    private static void appendOutputChanceTooltip(ITooltipBuilder tooltip, float chance) {
        if (chance < 1F) {
            tooltip.add(Component.translatable("jei.mmcr.machine_recipe.output_chance",
                    Math.round(chance * 100F) + "%"));
        }
    }

    private static void appendFluidQuantityTooltip(ITooltipBuilder tooltip, int amount) {
        String quantity = fluidTooltipQuantity(amount);
        if (!quantity.isEmpty()) {
            tooltip.add(Component.translatable("jei.mmcr.machine_recipe.fluid_amount", quantity));
        }
    }


    static void appendConsumeChanceTooltip(ITooltipBuilder tooltip, float consumeChance, boolean input) {
        if (!input) return;
        if (consumeChance == 0F) {
            tooltip.add(Component.translatable("jei.mmcr.machine_recipe.keep"));
        } else if (consumeChance < 1F) {
            tooltip.add(Component.translatable("jei.mmcr.machine_recipe.consume_chance",
                    Math.round(consumeChance * 100F) + "%"));
        }
    }

    static Optional<Component> lightningTooltip(MachineRecipeDisplay recipe, MachineRecipeLayout layout,
                                               double mouseX, double mouseY) {
        if (mouseX < layout.durationTextX() || mouseX >= layout.width() - layout.durationTextX()) {
            return Optional.empty();
        }
        int y = layout.lightningTextY(recipe);
        for (var line : JeiRecipeLine.Registry.lines(recipe)) {
            if (mouseY >= y && mouseY < y + TEXT_LINE_SPACING) return line.tooltip();
            y += TEXT_LINE_SPACING;
        }
        return Optional.empty();
    }

    private static Optional<Component> smartInterfaceTooltip(MachineRecipeDisplay recipe, MachineRecipeLayout layout,
            double mouseX, double mouseY) {
        if (mouseX < layout.durationTextX()) return Optional.empty();
        int y = layout.smartInterfaceTextY(recipe);
        for (MachineRecipeDisplay.SmartInterfaceDisplay smartInterface : recipe.smartInterfaceInputs()) {
            if (mouseY >= y && mouseY < y + TEXT_LINE_SPACING) return Optional.of(smartInterface.tooltip());
            y += SMART_INTERFACE_LINE_SPACING;
        }
        for (MachineRecipeDisplay.SmartInterfaceDisplay smartInterface : recipe.smartInterfaceOutputs()) {
            if (mouseY >= y && mouseY < y + TEXT_LINE_SPACING) return Optional.of(smartInterface.tooltip());
            y += SMART_INTERFACE_LINE_SPACING;
        }
        return Optional.empty();
    }

}
