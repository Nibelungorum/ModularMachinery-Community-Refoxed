package cn.howxu.mmcr.client.gui;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.internal.capability.BuiltinCapabilityDefinitions;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.ExecutionStatus;
import cn.howxu.mmcr.api.capability.status.FailureOccurrence;
import cn.howxu.mmcr.api.capability.status.FailurePhase;
import cn.howxu.mmcr.api.machine.BlockPredicate;
import cn.howxu.mmcr.api.machine.definition.ModifierDefinition;
import cn.howxu.mmcr.api.machine.level.LevelType;
import cn.howxu.mmcr.api.machine.level.MachineLevel;
import cn.howxu.mmcr.api.recipe.helper.CraftingStatus;
import cn.howxu.mmcr.internal.network.PktMachineStatePayload;
import cn.howxu.mmcr.internal.menu.ItemBusMenu;
import cn.howxu.mmcr.internal.menu.MachineControllerMenu;
import cn.howxu.mmcr.registry.ModUIs;
import cn.howxu.mmcr.test.TestBootstrap;
import cn.howxu.mmcr.util.IOType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.client.resources.language.ClientLanguage;
import net.minecraft.locale.Language;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.NeoForgeMod;
import net.neoforged.neoforge.fluids.FluidType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeAll;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import sun.misc.Unsafe;

import static org.assertj.core.api.Assertions.assertThat;

class MenuScreenTest {
    private static Language previousLanguage;

    @BeforeAll
    static void bootstrap() throws Exception {
        TestBootstrap.bootstrap();
        bindDeferredHolder(NeoForgeMod.WATER_TYPE, new FluidType(FluidType.Properties.create().descriptionId("block.minecraft.water")));
        injectTranslations();
        bind(ModUIs.ITEM_BUS, new MenuType<>((containerId, playerInventory) -> new ItemBusMenu(containerId, playerInventory), FeatureFlags.VANILLA_SET));
        bind(ModUIs.MACHINE_CONTROLLER, new MenuType<>(MachineControllerMenu::clientOpen, FeatureFlags.VANILLA_SET));
    }

    @AfterAll
    static void restoreLanguage() {
        Language.inject(previousLanguage);
    }

    @Test
    void auto_io_label_uses_resolved_port_io_type_before_owner_fallback() {
        assertThat(AbstractPortScreen.isOutputPort(IOType.OUTPUT, null)).isTrue();
        assertThat(AbstractPortScreen.isOutputPort(IOType.OUTPUT, IOType.INPUT)).isTrue();
        assertThat(AbstractPortScreen.isOutputPort(IOType.INPUT, IOType.OUTPUT)).isFalse();
        assertThat(AbstractPortScreen.isOutputPort(null, IOType.OUTPUT)).isTrue();
        assertThat(AbstractPortScreen.isOutputPort(null, null)).isFalse();
    }

    @Test
    void auto_io_control_tooltip_uses_capability_and_direction() {
        assertThat(AbstractPortScreen.controlLabel(BuiltinCapabilityDefinitions.ITEM_TYPE.id(), false).getString())
                .isEqualTo("Item Input Control");
        assertThat(AbstractPortScreen.controlLabel(BuiltinCapabilityDefinitions.FLUID_TYPE.id(), true).getString())
                .isEqualTo("Fluid Output Control");
        assertThat(AbstractPortScreen.controlLabel(ResourceLocation.parse("example:item"), false).getString())
                .isEqualTo("example:item Input Control");
    }

    @Test
    void module_status_lines_remain_visible_before_formation_and_mark_offline_modules_red() {
        List<ControllerTextLine> hostLines = MachineControllerScreen.moduleStatusLines(
                true, false, 1, Optional.empty());
        List<ControllerTextLine> offlineModuleLines = MachineControllerScreen.moduleStatusLines(
                false, true, 0, Optional.empty());
        List<ControllerTextLine> connectedModuleLines = MachineControllerScreen.moduleStatusLines(
                false, true, 0, Optional.of(MMCR.id("test_host")));

        assertThat(hostLines).singleElement().satisfies(line ->
                assertThat(line.color()).isEqualTo(MachineControllerScreen.STATUS_LABEL_COLOR));
        assertThat(offlineModuleLines).singleElement().satisfies(line ->
                assertThat(line.color()).isEqualTo(MachineControllerScreen.UNFORMED_STATUS_COLOR));
        assertThat(connectedModuleLines).singleElement().satisfies(line ->
                assertThat(line.color()).isEqualTo(MachineControllerScreen.STATUS_LABEL_COLOR));
    }

    @Test
    void auto_io_page_hides_item_bus_port_slots() {
        ItemBusMenu menu = new ItemBusMenu(1, new Inventory(null));
        Slot portSlot = menu.getSlot(0);
        Slot playerSlot = menu.getSlot(menu.playerInventorySlotStart());

        assertThat(AbstractPortScreen.hidesSlotOnAutoIOPage(menu, true, portSlot, 0)).isTrue();
        assertThat(AbstractPortScreen.hidesSlotOnAutoIOPage(menu, true, playerSlot, menu.playerInventorySlotStart())).isFalse();
        assertThat(AbstractPortScreen.hidesSlotOnAutoIOPage(menu, false, portSlot, 0)).isFalse();
    }

    @Test
    void normal_item_bus_page_does_not_hide_slots_after_auto_io_mode() {
        ItemBusMenu menu = new ItemBusMenu(1, new Inventory(null));
        Slot portSlot = menu.getSlot(0);

        assertThat(AbstractPortScreen.hidesSlotOnAutoIOPage(menu, false, portSlot, 0)).isFalse();
    }

    @Test
    void auto_io_toggle_and_eject_buttons_share_the_same_button_style() {
        assertThat(AbstractPortScreen.AutoIOToggleButton.class)
                .isAssignableTo(AbstractPortScreen.AutoIOStyledButton.class);
        assertThat(AbstractPortScreen.EjectButton.class)
                .isAssignableTo(AbstractPortScreen.AutoIOStyledButton.class);
    }

    @Test
    void selected_capability_state_can_choose_a_non_first_capability() throws Exception {
        CapabilitySelectionScreen screen = (CapabilitySelectionScreen) unsafe().allocateInstance(
                CapabilitySelectionScreen.class);
        ResourceLocation item = BuiltinCapabilityDefinitions.ITEM_TYPE.id();
        ResourceLocation fluid = BuiltinCapabilityDefinitions.FLUID_TYPE.id();

        screen.choose(fluid);

        assertThat(screen.resolve(List.of(item, fluid))).isEqualTo(fluid);
        assertThat(screen.resolve(List.of())).isNull();
        screen.pressPageButton(List.of(), false);
        assertThat(screen.autoIOPage).isFalse();
        screen.pressPageButton(List.of(item), false);
        assertThat(screen.autoIOPage).isTrue();
        screen.pressPageButton(List.of(item), false);
        screen.pressPageButton(List.of(item, fluid), true);
        assertThat(screen.resolve(List.of(item, fluid))).isEqualTo(fluid);
        screen.pressPageButton(List.of(item, fluid), false);
        var shard = ResourceLocation.parse("example:shard");
        var ids = List.of(item, fluid, shard);
        screen.pressPageButton(ids, true);
        assertThat(screen.autoIOPage).isFalse();
        screen.pressPageButton(ids, false);
        assertThat(screen.autoIOPage).isTrue();
        assertThat(screen.resolve(ids)).isEqualTo(shard);
        assertThat(screen.resolve(List.of(item))).isEqualTo(item);
    }

    @Test
    void controller_progress_percent_uses_active_recipe_ticks() {
        assertThat(MachineControllerScreen.progressPercent(25, 100)).isEqualTo(25);
        assertThat(MachineControllerScreen.progressPercent(0, 0)).isEqualTo(0);
    }

    @Test
    void controller_detail_rows_use_scaled_pose_coordinates() {
        assertThat(MachineControllerScreen.detailTextY(34)).isEqualTo(40);
    }

    @Test
    void controller_detail_lines_preserve_snapshot_order() {
        ResourceLocation levelTypeId = MMCR.id("menu_test_level_type");
        ResourceLocation levelId = MMCR.id("menu_test_level");
        LevelType levelType = new LevelType(levelTypeId, Component.literal("Menu Test Level"));
        MachineLevel level = new MachineLevel(levelId, levelTypeId, 1,
                new BlockPredicate.OfBlockState(Blocks.IRON_BLOCK.defaultBlockState()),
                ItemStack.EMPTY, ModifierDefinition.EMPTY);
        TestBootstrap.registerType(levelType);
        TestBootstrap.registerLevel(level);

        MachineControllerMenu menu = MachineControllerMenu.clientOpen(1, new Inventory(null));
        ExecutionStatus failure = ExecutionStatus.blocked(MMCR.id("menu_test_failure"), MMCR.id("menu_test_source"),
                FailureOccurrence.at(BuiltinFailureReasons.MISSING_INPUT, MMCR.id("menu_test_source"),
                        FailurePhase.REQUIREMENT_PLAN, null, null, Map.of()));
        menu.applyClientSnapshot(new PktMachineStatePayload(
                BlockPos.ZERO, "mmcr:recipe", true, true,
                List.of(levelId.toString()), "mmcr:test_cube", 2, 3, true,
                "mmcr:host", CraftingStatus.Status.CRAFTING, "", failure, true, true,
                4, 20, 6, 8, false, 0, 0, 2, 3, Map.of(), 0, 1));

        assertThat(MachineControllerScreen.detailLines(menu)).containsExactly(
                new ControllerTextLine(Component.translatable("gui.mmcr.controller.status_label")
                        .append(Component.literal(" "))
                        .append(Component.translatable("gui.mmcr.controller.running")), 0xFF55FF55),
                new ControllerTextLine(Component.translatable("gui.mmcr.controller.recipe_pool",
                        Component.literal("mmcr:test_cube")), MachineControllerScreen.STATUS_LABEL_COLOR,
                        null, List.of(), 0, MMCR.id("test_cube")),
                new ControllerTextLine(MachineControllerScreen.levelLine(level),
                        MachineControllerScreen.STATUS_LABEL_COLOR),
                new ControllerTextLine(Component.translatable(
                        "gui.mmcr.controller.last_failure",
                        Component.translatable("gui.mmcr.controller.failure.missing_input")),
                        MachineControllerScreen.STATUS_LABEL_COLOR),
                new ControllerTextLine(Component.translatable(
                        "gui.mmcr.controller.module_connected", Component.literal("mmcr:host")),
                        MachineControllerScreen.STATUS_LABEL_COLOR),
                new ControllerTextLine(MachineControllerScreen.parallelSlotLine(2),
                        MachineControllerScreen.STATUS_LABEL_COLOR),
                new ControllerTextLine(MachineControllerScreen.parallelLine(6, 8),
                        MachineControllerScreen.STATUS_LABEL_COLOR),
                new ControllerTextLine(Component.translatable(
                        "gui.mmcr.controller.progress", "20%"), -1),
                new ControllerTextLine(Component.translatable(
                        "gui.mmcr.controller.redstone_stopped"), MachineControllerScreen.STATUS_LABEL_COLOR));
    }

    private static void bind(Object deferredHolder, MenuType<?> menuType) throws Exception {
        bindDeferredHolder(deferredHolder, menuType);
    }

    private static void bindDeferredHolder(Object deferredHolder, Object value) throws Exception {
        Class<?> type = deferredHolder.getClass();
        Field holder = null;
        while (type != null && holder == null) {
            try {
                holder = type.getDeclaredField("holder");
            } catch (NoSuchFieldException ignored) {
                type = type.getSuperclass();
            }
        }
        if (holder == null) throw new NoSuchFieldException("holder");
        holder.setAccessible(true);
        holder.set(deferredHolder, Holder.direct(value));
    }

    private static void injectTranslations() throws Exception {
        previousLanguage = Language.getInstance();
        var constructor = ClientLanguage.class.getDeclaredConstructor(Map.class, boolean.class);
        constructor.setAccessible(true);
        Language.inject(constructor.newInstance(Map.of(
                "mmcr.auto_io.resource.minecraft.item", "Item",
                "mmcr.auto_io.resource.minecraft.fluid", "Fluid",
                "mmcr.auto_io.resource_input", "%s Input Control",
                "mmcr.auto_io.resource_output", "%s Output Control",
                "gui.mmcr.fluid", "Fluid: %s",
                "block.minecraft.water", "Water"), false));
    }

    private static Unsafe unsafe() throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (Unsafe) field.get(null);
    }

    private static final class CapabilitySelectionScreen extends AbstractPortScreen<ItemBusMenu> {
        private CapabilitySelectionScreen() {
            super(null, null, Component.empty(), 166);
        }

        private void choose(ResourceLocation capabilityId) {
            selectCapability(capabilityId);
        }

        private ResourceLocation resolve(List<ResourceLocation> capabilityIds) {
            return selectedCapabilityId(capabilityIds);
        }

        @Override
        protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        }

        @Override protected BlockPos portPos() { return BlockPos.ZERO; }
        @Override protected IOType ownerIOType() { return IOType.INPUT; }
        @Override protected int portSlotCount() { return 0; }
        @Override protected ResourceLocation texture(boolean autoIOPage) { return MMCR.id("textures/gui/test.png"); }
    }
}
