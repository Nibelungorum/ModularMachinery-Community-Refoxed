package org.nibelungorum.builtin;

import cn.howxu.mmcr.publicapi.Recipes;
import cn.howxu.mmcr.publicapi.event.RegisterMachineRecipesEvent;
import cn.howxu.mmcr.publicapi.recipe.requirement.Requirements;
import cn.howxu.mmcr.publicapi.recipe.requirement.WeatherRequirementSpec;
import cn.howxu.mmcr.publicapi.recipe.requirement.WeatherType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biomes;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

import static cn.howxu.mmcr.publicapi.ApiIds.id;

/** @author HowXu {@literal <dev@howxu.cn>} */
@EventBusSubscriber
public final class ENVIRONMENT_RECIPES {
    private static final ResourceLocation POOL = id("blast_furnace");

    private ENVIRONMENT_RECIPES() {}

    @SubscribeEvent
    public static void registerRecipes(RegisterMachineRecipesEvent event) {
        event.registerRecipe(Recipes.recipe(id("environment/dry_dirt"))
                .recipePool(POOL)
                .duration(100)
                .inputItem(Items.DIRT, 1)
                .outputItem(Items.COARSE_DIRT, 1)
                .dimensionRequirement(Level.OVERWORLD)
                .biomeRequirement(b -> b.biome(Biomes.DESERT).tag(BiomeTags.IS_OCEAN).blacklist())
                .positionRequirement(p -> p.y("[64,)"))
                .weatherRequirement(WeatherType.CLEAR)
                .timeRequirement("[18000,24000]", "[0,6000]")
                .build());

        WeatherRequirementSpec wetWeather = Requirements.weather(WeatherType.RAIN, WeatherType.THUNDER);
        event.registerRecipe(Recipes.recipe(id("environment/wet_dirt"))
                .recipePool(POOL)
                .duration(100)
                .inputItem(Items.DIRT, 1)
                .outputItem(Items.MUD, 1)
                .requirement(Requirements.dimension(Level.OVERWORLD))
                .requirement(wetWeather)
                .requirement(Requirements.time("[3000,6000]", "[8000,9000]"))
                .build());
    }
}
