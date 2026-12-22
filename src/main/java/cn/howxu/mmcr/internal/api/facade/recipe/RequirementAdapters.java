package cn.howxu.mmcr.internal.api.facade.recipe;

import cn.howxu.mmcr.api.compat.mekanism.ChemicalIngredient;
import cn.howxu.mmcr.api.compat.mekanism.HeatRequirement;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.ItemRequirement;
import cn.howxu.mmcr.api.recipe.requirement.FluidRequirement;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.api.recipe.requirement.LevelRequirement;
import cn.howxu.mmcr.api.recipe.requirement.StageRequirement;
import cn.howxu.mmcr.api.recipe.requirement.DimensionRequirement;
import cn.howxu.mmcr.api.recipe.requirement.BiomeRequirement;
import cn.howxu.mmcr.api.recipe.requirement.PositionRequirement;
import cn.howxu.mmcr.api.recipe.requirement.WeatherRequirement;
import cn.howxu.mmcr.api.recipe.requirement.TimeRequirement;
import cn.howxu.mmcr.api.recipe.requirement.SmartInterfaceRequirement;
import cn.howxu.mmcr.compat.create.StressRequirement;
import cn.howxu.mmcr.compat.pneumaticcraft.AirRequirement;
import cn.howxu.mmcr.compat.ars_nouveau.SourceRequirement;
import cn.howxu.mmcr.compat.botania.ManaRequirement;
import cn.howxu.mmcr.publicapi.recipe.IoDirection;
import cn.howxu.mmcr.publicapi.recipe.component.ComponentConstraints;
import cn.howxu.mmcr.publicapi.recipe.requirement.*;
import com.mojang.serialization.DynamicOps;
import java.util.List;
import java.util.Optional;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.crafting.FluidIngredient;

/** Typed requirement adapters, including unknown registered kind metadata.
 * @author howxu <dev@howxu.cn> */
public final class RequirementAdapters {
    private RequirementAdapters() {}
    public static RequirementSpec wrap(MachineRequirement value) {
        return value.publicView();
    }
    public static RequirementSpec view(MachineRequirement value) { return new View(value); }
    public static ItemRequirementSpec view(ItemRequirement value) { return new ItemView(value); }
    public static FluidRequirementSpec view(FluidRequirement value) { return new FluidView(value); }
    public static EnergyRequirementSpec view(EnergyRequirement value) { return new EnergyView(value); }
    public static LevelRequirementSpec view(LevelRequirement value) { return new LevelView(value); }
    public static StageRequirementSpec view(StageRequirement value) { return new StageView(value); }
    public static DimensionRequirementSpec view(DimensionRequirement value) { return new DimensionView(value); }
    public static BiomeRequirementSpec view(BiomeRequirement value) { return new BiomeView(value); }
    public static PositionRequirementSpec view(PositionRequirement value) { return new PositionView(value); }
    public static WeatherRequirementSpec view(WeatherRequirement value) { return new WeatherView(value); }
    public static TimeRequirementSpec view(TimeRequirement value) { return new TimeView(value); }
    public static SmartInterfaceRequirementSpec view(SmartInterfaceRequirement value) { return new SmartView(value); }
    public static StressRequirementSpec view(StressRequirement value) { return new StressView(value); }
    public static AirRequirementSpec view(AirRequirement value) { return new AirView(value); }
    public static SourceRequirementSpec view(SourceRequirement value) { return new SourceView(value); }
    public static ManaRequirementSpec view(ManaRequirement value) { return new ManaView(value); }
    public static HeatRequirementSpec view(MachineRequirement value, HeatRequirement heat) {
        return new HeatView(value, heat);
    }
    public static ChemicalRequirementSpec view(MachineRequirement value, ChemicalIngredient ingredient,
                                                float chance, float consumeChance) {
        return new ChemicalView(value, ingredient, chance, consumeChance);
    }
    public static MachineRequirement unwrap(RequirementSpec value) {
        if (value instanceof View view) return view.delegate;
        throw new IllegalArgumentException("Requirement must be library-produced");
    }
    public static List<RequirementSpec> wrap(List<MachineRequirement> values) { return values.stream().map(RequirementAdapters::wrap).toList(); }
    public static List<MachineRequirement> unwrap(List<RequirementSpec> values) { return values.stream().map(RequirementAdapters::unwrap).toList(); }
    private static class View implements RequirementSpec {
        final MachineRequirement delegate;
        View(MachineRequirement value) { delegate = value; }
        public ResourceLocation kindId() { return delegate.type().id(); }
        public IoDirection io() { return ModifierAdapters.io(delegate.io()); }
        public List<String> tags() { return List.copyOf(delegate.tags()); }
        public RequirementSpec copy() { return wrap(MachineRequirement.copyOf(delegate)); }
    }
    private static final class ItemView extends View implements ItemRequirementSpec {
        private final ItemRequirement value;
        ItemView(ItemRequirement value) { super(value); this.value = value; }
        public Ingredient item() { return value.item(); }
        public Ingredient ingredient() { return value.ingredient(); }
        public int count() { return value.count(); }
        public ItemStack stack() { return value.stack(); }
        public float chance() { return value.chance(); }
        public ComponentConstraints components() { return ComponentAdapters.wrap(value.components()); }
        public float consumeChance() { return value.consumeChance(); }
        public ItemStack resolvedStack() { return value.resolvedStack(); }
        public ItemStack stack(DynamicOps<?> ops) { return value.stack(ops); }
    }
    private static final class FluidView extends View implements FluidRequirementSpec {
        private final FluidRequirement value;
        FluidView(FluidRequirement value) { super(value); this.value = value; }
        public FluidIngredient fluid() { return value.fluid(); }
        public FluidIngredient ingredient() { return value.ingredient(); }
        public int amount() { return value.amount(); }
        public FluidStack stack() { return value.stack(); }
        public float chance() { return value.chance(); }
        public float consumeChance() { return value.consumeChance(); }
    }
    private static final class HeatView extends View implements HeatRequirementSpec {
        private final HeatRequirement heat;
        HeatView(MachineRequirement value, HeatRequirement heat) { super(value); this.heat = heat; }
        public double value() { return heat.value(); }
        public boolean minimumTemperature() { return heat.kind() == HeatRequirement.Kind.MINIMUM_TEMPERATURE; }
    }
    private static final class ChemicalView extends View implements ChemicalRequirementSpec {
        private final ChemicalIngredient ingredient;
        private final float chance;
        private final float consumeChance;
        ChemicalView(MachineRequirement value, ChemicalIngredient ingredient, float chance, float consumeChance) {
            super(value);
            this.ingredient = ingredient;
            this.chance = chance;
            this.consumeChance = consumeChance;
        }
        public Optional<ResourceLocation> chemicalId() {
            return ingredient.kind() == ChemicalIngredient.Kind.CHEMICAL ? Optional.of(ingredient.id()) : Optional.empty();
        }
        public Optional<ResourceLocation> chemicalTagId() {
            return ingredient.kind() == ChemicalIngredient.Kind.TAG ? Optional.of(ingredient.id()) : Optional.empty();
        }
        public long amount() { return ingredient.amount(); }
        public float chance() { return chance; }
        public float consumeChance() { return consumeChance; }
    }
    private static final class EnergyView extends View implements EnergyRequirementSpec {
        EnergyView(EnergyRequirement value) { super(value); }
        public long fePerTick() { return ((EnergyRequirement) delegate).fePerTick(); }
    }
    private static final class AirView extends View implements AirRequirementSpec {
        AirView(AirRequirement value) { super(value); }
        public long airPerTick() { return ((AirRequirement) delegate).airPerTick(); }
        public float minPressure() { return ((AirRequirement) delegate).minPressure(); }
        public float chance() { return ((AirRequirement) delegate).chance(); }
        public float consumeChance() { return ((AirRequirement) delegate).consumeChance(); }
    }
    private static final class StressView extends View implements StressRequirementSpec {
        StressView(StressRequirement value) { super(value); }
        public double stress() { return ((StressRequirement) delegate).stress(); }
        public double minRpm() { return ((StressRequirement) delegate).minRpm(); }
        public double rpm() { return ((StressRequirement) delegate).rpm(); }
    }
    /** Typed source view retaining the canonical requirement.
     * @author howxu <dev@howxu.cn>
     */
    private static final class SourceView extends View implements SourceRequirementSpec {
        SourceView(SourceRequirement value) { super(value); }
        public long amount() { return ((SourceRequirement) delegate).amount(); }
        public float chance() { return ((SourceRequirement) delegate).chance(); }
        public float consumeChance() { return ((SourceRequirement) delegate).consumeChance(); }
    }
    /** Typed mana view retaining the canonical requirement.
     * @author howxu <dev@howxu.cn>
     */
    private static final class ManaView extends View implements ManaRequirementSpec {
        ManaView(ManaRequirement value) { super(value); }
        public long amount() { return ((ManaRequirement) delegate).amount(); }
        public float chance() { return ((ManaRequirement) delegate).chance(); }
        public float consumeChance() { return ((ManaRequirement) delegate).consumeChance(); }
    }
    private static final class LevelView extends View implements LevelRequirementSpec {
        LevelView(LevelRequirement value) { super(value); }
        public ResourceLocation typeId() { return ((LevelRequirement) delegate).typeId(); }
        public ResourceLocation levelId() { return ((LevelRequirement) delegate).levelId(); }
    }
    private static final class StageView extends View implements StageRequirementSpec {
        StageView(StageRequirement value) { super(value); }
        public int minStage() { return ((StageRequirement) delegate).minStage(); }
    }
    private static final class DimensionView extends View implements DimensionRequirementSpec {
        DimensionView(DimensionRequirement value) { super(value); }
        public List<ResourceLocation> dimensions() { return ((DimensionRequirement) delegate).dimensions(); }
        public boolean blacklist() { return ((DimensionRequirement) delegate).blacklist(); }
    }
    private static final class BiomeView extends View implements BiomeRequirementSpec {
        BiomeView(BiomeRequirement value) { super(value); }
        public List<ResourceLocation> biomes() { return ((BiomeRequirement) delegate).biomes(); }
        public List<ResourceLocation> biomeTags() { return ((BiomeRequirement) delegate).biomeTags(); }
        public boolean blacklist() { return ((BiomeRequirement) delegate).blacklist(); }
    }
    private static final class PositionView extends View implements PositionRequirementSpec {
        PositionView(PositionRequirement value) { super(value); }
        public Optional<String> x() { return Optional.ofNullable(((PositionRequirement) delegate).x()).map(Object::toString); }
        public Optional<String> y() { return Optional.ofNullable(((PositionRequirement) delegate).y()).map(Object::toString); }
        public Optional<String> z() { return Optional.ofNullable(((PositionRequirement) delegate).z()).map(Object::toString); }
    }
    private static final class WeatherView extends View implements WeatherRequirementSpec {
        WeatherView(WeatherRequirement value) { super(value); }
        public List<WeatherType> weather() {
            return ((WeatherRequirement) delegate).weather().stream().map(w -> WeatherType.valueOf(w.name())).toList();
        }
        public boolean blacklist() { return ((WeatherRequirement) delegate).blacklist(); }
    }
    private static final class TimeView extends View implements TimeRequirementSpec {
        TimeView(TimeRequirement value) { super(value); }
        public List<String> time() { return ((TimeRequirement) delegate).time(); }
    }
    private static final class SmartView extends View implements SmartInterfaceRequirementSpec {
        SmartView(SmartInterfaceRequirement value) { super(value); }
        public String interfaceType() { return ((SmartInterfaceRequirement) delegate).interfaceType(); }
        public float minValue() { return ((SmartInterfaceRequirement) delegate).minValue(); }
        public float maxValue() { return ((SmartInterfaceRequirement) delegate).maxValue(); }
    }
}
