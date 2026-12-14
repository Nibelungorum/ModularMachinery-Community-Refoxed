package cn.howxu.mmcr.compat.jei.recipe;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.recipe.requirement.*;
import cn.howxu.mmcr.compat.jei.RecipeDetails;
import mezz.jei.api.gui.builder.ITooltipBuilder;
import mezz.jei.api.gui.widgets.IRecipeExtrasBuilder;
import mezz.jei.api.gui.widgets.IRecipeWidget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenPosition;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.Registries;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/** One declaration, never an ingredient slot. Only expanded tooltips need a live registry.
 * @author HowXu {@literal <dev@howxu.cn>}
 */
public final class EnvironmentRecipeLine implements RecipeDetails.Renderer {
    public static final int HEIGHT = 14;
    private static final int ICON = 12, LIMIT = 32;
    private static final String KEY = "jei.mmcr.environment.";
    private static long tagVersion;
    private static long resourceVersion;
    private final EnvironmentCondition condition;
    private final String kind;
    private final Component label;
    private final List<Component> hints;
    private List<ResourceLocation> icons;
    private @Nullable Set<ResourceKey<Level>> iconLevels;
    private long cachedResourceVersion = -1;
    private @Nullable ClientPacketListener connection;
    private long cachedTags = -1;
    private List<Component> details = List.of();

    public EnvironmentRecipeLine(EnvironmentCondition condition) {
        this.condition = condition;
        kind = condition.type().id().getPath();
        icons = condition instanceof WeatherRequirement weather ? weather.acceptedWeather().stream()
                .map(value -> texture("weather_" + value.getSerializedName())).toList() : List.of(texture(kind));
        if (condition instanceof PositionRequirement position) {
            var text = Component.empty();
            var axes = new ArrayList<Component>();
            axis(text, axes, "X", position.x());
            axis(text, axes, "Y", position.y());
            axis(text, axes, "Z", position.z());
            label = text;
            hints = List.copyOf(axes);
        } else if (condition instanceof TimeRequirement time) {
            var first = time.periods().getFirst();
            boolean multiple = time.periods().size() > 1;
            label = time.allDay() ? Component.translatable(KEY + "time.all")
                    : Component.translatable(KEY + (multiple ? "time.more" : "time"), clock(first.start()), clock(first.end()));
            hints = multiple ? time.periods().stream().map(period -> (Component) Component.translatable(KEY + "time.period",
                    clock(period.start()), clock(period.end()))).toList() : List.of();
        } else {
            boolean exclude;
            Stream<Component> values;
            if (condition instanceof DimensionRequirement dimension) {
                exclude = dimension.blacklist();
                values = dimension.dimensions().stream().map(this::name);
            } else if (condition instanceof BiomeRequirement biome) {
                exclude = biome.blacklist();
                values = Stream.concat(biome.biomes().stream().map(this::name), biome.biomeTags().stream().map(id -> Component.literal("#" + id)));
            } else {
                var weather = (WeatherRequirement) condition;
                exclude = weather.blacklist();
                values = weather.weather().stream().map(EnvironmentRecipeLine::weatherName);
            }
            var names = Component.empty();
            for (var value : values.toList()) {
                if (!names.getSiblings().isEmpty()) names.append(", ");
                names.append(value);
            }
            String prefix = KEY + kind + (exclude ? ".exclude" : ".include");
            label = Component.translatable(prefix, names);
            hints = List.of(Component.translatable(prefix + ".hint", names));
        }
    }

    public static void tagsUpdated() { tagVersion++; }
    public static void resourcesReloaded() { resourceVersion++; }
    public Component label() { return label; }

    private static String clock(int ticks) {
        int minutes = (ticks + 6000) % TimeRequirement.DAY * 60 / 1000;
        return minutes / 60 + ":" + (minutes % 60 < 10 ? "0" : "") + minutes % 60;
    }

    private static void axis(MutableComponent text, List<Component> axes,
                             String axis, @Nullable CoordinateRange range) {
        if (range == null) return;
        if (!axes.isEmpty()) text.append(" ");
        text.append(Component.translatable(KEY + "axis", axis, range.toString()));
        Component bound;
        if (range.lower() != null && range.lower().equals(range.upper())) {
            bound = Component.translatable(KEY + "equal", range.lower());
        } else {
            var lower = range.lower() == null ? null : Component.translatable(KEY + (range.lowerClosed() ? "ge" : "gt"), range.lower());
            var upper = range.upper() == null ? null : Component.translatable(KEY + (range.upperClosed() ? "le" : "lt"), range.upper());
            bound = lower == null ? upper : upper == null ? lower : Component.translatable(KEY + "between", lower, upper);
        }
        axes.add(Component.translatable(KEY + "axis.hint", axis, bound));
    }

    private Component name(ResourceLocation id) {
        return Component.translatableWithFallback(id.toLanguageKey(kind), id.toString());
    }

    private static Component weatherName(WeatherType value) {
        return Component.translatable(KEY + "weather." + value.getSerializedName());
    }

    private static Stream<ResourceLocation> allowedDimensions(DimensionRequirement dimension, Set<ResourceKey<Level>> levels) {
        return levels.stream().map(ResourceKey::location)
                .filter(id -> dimension.dimensions().contains(id) != dimension.blacklist());
    }

    private List<Component> allowed(@Nullable ClientPacketListener client) {
        if (condition instanceof WeatherRequirement weather) {
            return weather.acceptedWeather().stream().map(EnvironmentRecipeLine::weatherName).toList();
        }
        if (client == null) return List.of();
        if (condition instanceof DimensionRequirement dimension) {
            return names(allowedDimensions(dimension, client.levels()));
        }
        var biome = (BiomeRequirement) condition;
        return names(client.registryAccess().lookup(Registries.BIOME).stream().flatMap(registry -> registry.listElements())
                .filter(holder -> biome.accepts(holder.key().location(), tag -> holder.is(TagKey.create(Registries.BIOME, tag))))
                .map(holder -> holder.key().location()));
    }

    List<Component> names(Stream<ResourceLocation> allowed) {
        var ids = allowed.distinct().sorted(Comparator.comparing(ResourceLocation::toString)).toList();
        var result = new ArrayList<Component>();
        ids.stream().limit(LIMIT).map(this::name).forEach(result::add);
        if (ids.size() > LIMIT) result.add(Component.translatable(KEY + kind + ".remaining", ids.size() - LIMIT));
        return List.copyOf(result);
    }

    List<Component> tooltip(boolean shift, @Nullable ClientPacketListener client) {
        if (condition instanceof PositionRequirement || condition instanceof TimeRequirement) return hints;
        if (!shift) return List.of(Component.translatable(KEY + "shift", hints.getFirst()));
        if (client != connection || cachedTags != tagVersion) {
            connection = client;
            cachedTags = tagVersion;
            var heading = Component.translatable(KEY + kind + ".details");
            details = Stream.concat(Stream.of(heading), allowed(client).stream()).toList();
        }
        return details;
    }

    private static ResourceLocation texture(String name) { return MMCR.id("textures/gui/jei/recipe/environment/" + name + ".png"); }

    void updateDimensionIcons(Set<ResourceKey<Level>> levels, ResourceProvider resources) {
        // The connection owns one level set per login; resource packs can change independently.
        if (!(condition instanceof DimensionRequirement dimension)
                || (levels == iconLevels && cachedResourceVersion == resourceVersion)) return;
        var frames = allowedDimensions(dimension, levels).sorted(Comparator.comparing(ResourceLocation::toString))
                .map(id -> texture("dimension/" + id.getNamespace() + "/" + id.getPath()))
                .filter(path -> resources.getResource(path).isPresent()).toList();
        icons = frames.isEmpty() ? List.of(texture("dimension")) : frames;
        iconLevels = levels;
        cachedResourceVersion = resourceVersion;
    }

    @Nullable ResourceLocation icon(long gameTime) {
        return icons.isEmpty() ? null : icons.get(Math.floorMod(gameTime / 20, icons.size()));
    }

    public void addTooltip(IRecipeExtrasBuilder builder, ScreenRectangle row) {
        if (hints.isEmpty()) return;
        builder.addTooltipArea(row.left(), row.top(), row.width(), row.height()).setTooltip(this::fillTooltip);
    }

    public void fillTooltip(ITooltipBuilder tooltip) {
        tooltip.addAll(tooltip(Screen.hasShiftDown(), Minecraft.getInstance().getConnection()));
    }

    public void addBig(IRecipeExtrasBuilder builder, ScreenRectangle row) {
        addTooltip(builder, row);
        builder.addWidget(new IRecipeWidget() {
            @Override public ScreenPosition getPosition() { return row.position(); }
            @Override public void drawWidget(GuiGraphics graphics, double mouseX, double mouseY) {
                drawBig(graphics, 0, 0, row.width());
            }
        });
    }

    public void drawBig(GuiGraphics graphics, int x, int y, int width) {
        var minecraft = Minecraft.getInstance();
        var client = minecraft.getConnection();
        updateDimensionIcons(client == null ? Set.of() : client.levels(), minecraft.getResourceManager());
        var frame = icon(minecraft.level == null ? 0 : minecraft.level.getGameTime());
        if (frame != null) graphics.blit(frame, x, y + 1, 0, 0, ICON, ICON, ICON, ICON);
        graphics.pose().pushPose();
        graphics.pose().translate(x + ICON + 2, y + (HEIGHT - minecraft.font.lineHeight * RecipeText.SCALE) / 2, 0);
        graphics.pose().scale(RecipeText.SCALE, RecipeText.SCALE, 1);
        draw(graphics, 0, 0, (int) ((width - ICON - 2) / RecipeText.SCALE));
        graphics.pose().popPose();
    }

    @Override public void draw(GuiGraphics graphics, int x, int y, int width) {
        var font = Minecraft.getInstance().font;
        graphics.drawString(font, Language.getInstance().getVisualOrder(font.substrByWidth(label, width)), x, y, 0xFF404040, false);
    }
}
