package cn.howxu.mmcr.compat.jei.recipe;

import cn.howxu.mmcr.api.recipe.requirement.*;
import cn.howxu.mmcr.test.TestBootstrap;
import net.minecraft.core.registries.Registries;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static cn.howxu.mmcr.api.recipe.requirement.WeatherType.*;
import static org.assertj.core.api.Assertions.assertThat;

/** @author HowXu {@literal <dev@howxu.cn>} */
class EnvironmentRecipeLineTest {
    private static final String DIMENSION_PATH = "assets/mmcr/textures/gui/jei/recipe/environment/dimension/";
    private static Language original;

    @BeforeAll static void translations() throws Exception {
        TestBootstrap.bootstrap();
        original = Language.getInstance();
        var entries = new HashMap<String, String>();
        try (var stream = EnvironmentRecipeLineTest.class.getResourceAsStream("/assets/mmcr/lang/zh_cn.json")) {
            Language.loadFromJson(stream, entries::put);
        }
        entries.put("biome.minecraft.desert", "沙漠");
        Language.inject(new Language() {
            public String getOrDefault(String key, String fallback) { return entries.getOrDefault(key, fallback); }
            public boolean has(String key) { return entries.containsKey(key); }
            public boolean isDefaultRightToLeft() { return false; }
            public FormattedCharSequence getVisualOrder(FormattedText text) { return original.getVisualOrder(text); }
        });
    }

    @AfterAll static void restore() { Language.inject(original); }

    @Test void timeMergesBeforeAbbreviationAndShowsEveryPeriodWithoutShift() {
        var morning = new EnvironmentRecipeLine(new TimeRequirement(List.of("[0,6000]", "[18000,24000]")));
        assertThat(morning.label().getString()).isEqualTo("时间: 0:00-12:00");
        assertThat(morning.tooltip(false, null)).isEmpty();
        var multiple = new EnvironmentRecipeLine(new TimeRequirement(List.of("[8000,9000]", "[3000,6000]")));
        assertThat(multiple.label().getString()).isEqualTo("时间: 9:00-12:00或...");
        assertThat(multiple.tooltip(false, null)).extracting(Component::getString).containsExactly("9:00-12:00", "14:00-15:00");
        assertThat(new EnvironmentRecipeLine(new TimeRequirement(List.of("[0,24000]"))).label().getString()).isEqualTo("时间: 全天");
    }

    @Test void positionExplainsOnlyRestrictedAxesAndPreservesOpenEnds() {
        var line = new EnvironmentRecipeLine(PositionRequirement.of("(4,8]", "[4,]", null));
        assertThat(line.label().getString()).isEqualTo("X: (4,8] Y: [4,)");
        assertThat(line.tooltip(false, null)).extracting(Component::getString)
                .containsExactly("X坐标必须大于4且小于等于8", "Y坐标必须大于等于4");
        assertThat(new EnvironmentRecipeLine(PositionRequirement.of("(,0)", null, "[7,7]")).tooltip(true, null))
                .extracting(Component::getString).containsExactly("X坐标必须小于0", "Z坐标必须等于7");
    }

    @Test void weatherFramesAndExpandedDetailsAreTheAllowedSet() {
        var line = new EnvironmentRecipeLine(new WeatherRequirement(List.of(CLEAR), true));
        assertThat(line.tooltip(false, null)).extracting(Component::getString).containsExactly("接受除晴天之外的天气 [Shift详情]");
        assertThat(line.tooltip(true, null)).extracting(Component::getString).containsExactly("接受以下天气:", "雨天", "雷暴");
        var included = new EnvironmentRecipeLine(new WeatherRequirement(List.of(RAIN, THUNDER), false));
        assertThat(included.tooltip(true, null)).extracting(Component::getString).containsExactly("接受以下天气:", "雨天", "雷暴");
        for (long tick : List.of(0L, 19L, 40L)) assertThat(line.icon(tick).getPath()).endsWith("weather_rain.png");
        for (long tick : List.of(20L, 39L)) assertThat(line.icon(tick).getPath()).endsWith("weather_thunder.png");
        assertThat(new EnvironmentRecipeLine(new WeatherRequirement(List.of(values()), true)).icon(20)).isNull();
        var all = new EnvironmentRecipeLine(new WeatherRequirement(List.of(THUNDER, RAIN, CLEAR, RAIN), false));
        assertThat(all.icon(60)).isEqualTo(all.icon(0));
        assertThat(all.icon(0).getPath()).endsWith("weather_clear.png");
    }

    private static MultiPackResourceManager dimensionPack(Path root) throws IOException {
        var icons = Files.createDirectories(root.resolve(DIMENSION_PATH + "minecraft"));
        // Frame selection only queries resource presence, not image contents.
        for (String name : List.of("overworld.png", "the_nether.png", "the_end.png")) {
            Files.createFile(icons.resolve(name));
        }
        var info = new PackLocationInfo("test", Component.empty(), PackSource.DEFAULT, Optional.empty());
        return new MultiPackResourceManager(PackType.CLIENT_RESOURCES, List.of(new PathPackResources(info, root)));
    }

    @Test void dimensionFramesFollowTheAllowedWorldsAndSkipMissingIcons(@TempDir Path root) throws IOException {
        var moon = ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse("space:moon"));
        var worlds = Set.of(moon, Level.OVERWORLD, Level.NETHER, Level.END);
        var line = new EnvironmentRecipeLine(new DimensionRequirement(List.of(moon.location(), Level.NETHER.location(),
                Level.OVERWORLD.location(), Level.NETHER.location()), false));
        try (var resources = dimensionPack(root)) {
            line.updateDimensionIcons(worlds, resources);
            assertThat(line.icon(0).getPath()).endsWith("dimension/minecraft/overworld.png");
            assertThat(line.icon(19)).isEqualTo(line.icon(0));
            assertThat(line.icon(20).getPath()).endsWith("dimension/minecraft/the_nether.png");
            assertThat(line.icon(40)).isEqualTo(line.icon(0));
            var excluded = new EnvironmentRecipeLine(new DimensionRequirement(List.of(Level.OVERWORLD.location()), true));
            excluded.updateDimensionIcons(worlds, resources);
            assertThat(excluded.icon(0).getPath()).endsWith("dimension/minecraft/the_end.png");
            assertThat(excluded.icon(20).getPath()).endsWith("dimension/minecraft/the_nether.png");
            excluded.updateDimensionIcons(Set.of(Level.NETHER), resources);
            assertThat(excluded.icon(0)).isEqualTo(line.icon(20)).isEqualTo(excluded.icon(20));
            excluded.updateDimensionIcons(Set.of(), resources);
            assertThat(excluded.icon(0).getPath()).endsWith("environment/dimension.png");
        }
    }

    @Test void dimensionIconsRefreshAfterResourcePackChangesWithoutHover(@TempDir Path root) throws IOException {
        var moon = ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse("space:planets/moon"));
        var other = ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse("other:planets/moon"));
        var worlds = Set.of(moon, other);
        var line = new EnvironmentRecipeLine(new DimensionRequirement(List.of(moon.location(), other.location()), false));
        try (var resources = dimensionPack(root)) {
            line.updateDimensionIcons(worlds, resources);
            var fallback = line.icon(0);
            assertThat(fallback.getPath()).endsWith("environment/dimension.png");
            var directory = root.resolve(DIMENSION_PATH);
            var image = Files.createDirectories(directory.resolve("space/planets")).resolve("moon.png");
            Files.createFile(image);
            line.updateDimensionIcons(worlds, resources);
            assertThat(line.icon(0)).isEqualTo(fallback);
            EnvironmentRecipeLine.resourcesReloaded();
            line.updateDimensionIcons(worlds, resources);
            assertThat(line.icon(0).getPath()).endsWith("dimension/space/planets/moon.png");
            assertThat(line.icon(20)).isEqualTo(line.icon(0));
            var otherImage = Files.createDirectories(directory.resolve("other/planets")).resolve("moon.png");
            Files.createFile(otherImage);
            EnvironmentRecipeLine.resourcesReloaded();
            line.updateDimensionIcons(worlds, resources);
            assertThat(line.icon(0).getPath()).endsWith("dimension/other/planets/moon.png");
            assertThat(line.icon(20).getPath()).endsWith("dimension/space/planets/moon.png");
            Files.delete(otherImage);
            Files.delete(image);
            EnvironmentRecipeLine.resourcesReloaded();
            line.updateDimensionIcons(worlds, resources);
            assertThat(line.icon(0)).isEqualTo(fallback);
        }
    }

    @Test void namedSelectorsAndTagsStayInTheSummaryAndOnlyUniqueAllowedIdsAreCounted() {
        var worlds = new EnvironmentRecipeLine(new DimensionRequirement(List.of(ResourceLocation.parse("overworld"), ResourceLocation.parse("the_nether")), false));
        assertThat(worlds.tooltip(false, null)).extracting(Component::getString).containsExactly("接受主世界, 下界维度 [Shift详情]");
        assertThat(worlds.tooltip(true, null)).extracting(Component::getString).containsExactly("接受以下维度:");
        var biome = BiomeRequirement.of(List.of("minecraft:desert", "#c:is_hot"), true);
        var line = new EnvironmentRecipeLine(biome);
        assertThat(line.tooltip(false, null)).extracting(Component::getString).containsExactly("接受除沙漠, #c:is_hot之外的群系 [Shift详情]");
        assertThat(line.tooltip(true, null)).extracting(Component::getString).containsExactly("接受以下群系:");
        assertThat(line.names(Stream.of("minecraft:desert", "test:unknown", "test:hot").map(ResourceLocation::parse)
                .filter(id -> biome.accepts(id, tag -> !id.getPath().equals("unknown")))))
                .extracting(Component::getString).containsExactly("test:unknown");
        for (int count : List.of(32, 33, 65)) {
            var names = line.names(IntStream.range(0, count).mapToObj(i -> ResourceLocation.parse("test:biome_" + i))
                    .flatMap(id -> Stream.of(id, id)));
            assertThat(names).hasSize(count == 32 ? 32 : 33);
            assertThat(names.getFirst().getString()).isEqualTo("test:biome_0");
            if (count > 32) assertThat(names.getLast().getString()).isEqualTo("...等" + (count - 32) + "个群系");
        }
    }
}
