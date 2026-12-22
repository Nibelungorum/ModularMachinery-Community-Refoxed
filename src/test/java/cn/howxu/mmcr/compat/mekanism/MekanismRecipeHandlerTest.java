package cn.howxu.mmcr.compat.mekanism;

import cn.howxu.mmcr.api.machine.Machine;
import cn.howxu.mmcr.api.capability.facet.AsyncPlanningFacet;
import cn.howxu.mmcr.api.capability.facet.InputRoutingFacet;
import net.minecraft.core.BlockPos;
import cn.howxu.mmcr.api.capability.facet.ResourceFacet;
import cn.howxu.mmcr.api.capability.facet.CapabilityFacet;
import java.util.Optional;
import cn.howxu.mmcr.api.machine.BlockArray;
import cn.howxu.mmcr.api.machine.MachineControllerSpec;
import cn.howxu.mmcr.api.recipe.CraftingContext;
import cn.howxu.mmcr.api.recipe.MachineRecipe;
import cn.howxu.mmcr.internal.multiblock.ModuleConnectionStatus;
import cn.howxu.mmcr.internal.recipe.AsyncRequirementPlanner;
import cn.howxu.mmcr.internal.recipe.EffectiveRecipeSet;
import cn.howxu.mmcr.internal.runtime.ControllerRuntimeSnapshot;
import cn.howxu.mmcr.internal.runtime.StructureSnapshot;
import cn.howxu.mmcr.test.ServerThreadTestScope;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.api.capability.CapabilityRequest;
import cn.howxu.mmcr.api.capability.CapabilityDirections;
import cn.howxu.mmcr.api.capability.CapabilityType;
import cn.howxu.mmcr.api.capability.CapabilityView;
import cn.howxu.mmcr.api.capability.MachineCapability;
import cn.howxu.mmcr.api.capability.CapabilitySnapshot;
import cn.howxu.mmcr.api.capability.storage.LongValueStorage;
import cn.howxu.mmcr.api.recipe.requirement.EnergyRequirement;
import cn.howxu.mmcr.internal.capability.EnergyHatchCapability;
import cn.howxu.mmcr.api.machine.definition.MachineIoPlan;
import cn.howxu.mmcr.api.recipe.MachineRecipeBuilder;
import cn.howxu.mmcr.api.compat.mekanism.ChemicalOutput;
import cn.howxu.mmcr.compat.kubejs.KubeJSApi;
import dev.latvian.mods.rhino.ContextFactory;
import dev.latvian.mods.rhino.ScriptableObject;
import cn.howxu.mmcr.api.capability.plan.CapabilityRequests;
import cn.howxu.mmcr.api.capability.plan.CapabilityOperation;
import cn.howxu.mmcr.api.capability.plan.CapabilityResult;
import cn.howxu.mmcr.api.capability.plan.PlanningContext;
import cn.howxu.mmcr.api.capability.plan.PlanningReservations;
import cn.howxu.mmcr.api.capability.plan.PlanningResult;
import cn.howxu.mmcr.api.capability.plan.RequirementPlan;
import cn.howxu.mmcr.api.capability.plan.OutputSimulation;
import cn.howxu.mmcr.api.capability.plan.OutputFit;
import cn.howxu.mmcr.api.capability.status.BuiltinFailureReasons;
import cn.howxu.mmcr.api.capability.status.FailureReason;
import cn.howxu.mmcr.api.capability.status.FailurePhase;
import cn.howxu.mmcr.api.compat.mekanism.ChemicalIngredient;
import cn.howxu.mmcr.api.compat.mekanism.MekanismFailureReasons;
import cn.howxu.mmcr.api.recipe.MachineOutput;
import cn.howxu.mmcr.api.recipe.modifier.RecipeModifier;
import cn.howxu.mmcr.api.recipe.OutputRegistry;
import cn.howxu.mmcr.api.recipe.requirement.MachineRequirement;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandler;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandler.ResourceWakeup;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerRegistry;
import cn.howxu.mmcr.api.recipe.requirement.RequirementHandlerSupport;
import cn.howxu.mmcr.api.recipe.requirement.RequirementType;
import cn.howxu.mmcr.compat.mekanism.loaded.LoadedChemicalRequirement;
import cn.howxu.mmcr.compat.mekanism.loaded.LoadedChemicalOutput;
import cn.howxu.mmcr.compat.mekanism.loaded.LoadedHeatRequirement;
import cn.howxu.mmcr.compat.mekanism.loaded.LoadedHeatOutput;
import cn.howxu.mmcr.compat.mekanism.loaded.LoadedMekanismBridge;
import cn.howxu.mmcr.compat.mekanism.loaded.ChemicalPortCapability;
import cn.howxu.mmcr.compat.mekanism.loaded.HeatPortCapability;
import cn.howxu.mmcr.api.capability.transfer.TransferContext;
import cn.howxu.mmcr.api.capability.transfer.TransferPolicy;
import cn.howxu.mmcr.api.capability.transfer.TransferResult;
import cn.howxu.mmcr.api.capability.transfer.TransferStrategyRegistry;
import cn.howxu.mmcr.internal.recipe.RequirementPlanner;
import cn.howxu.mmcr.internal.api.facade.behavior.BehaviorAdapters;
import cn.howxu.mmcr.publicapi.recipe.IoDirection;
import cn.howxu.mmcr.publicapi.recipe.requirement.ChemicalRequirementSpec;
import cn.howxu.mmcr.publicapi.recipe.requirement.HeatRequirementSpec;
import cn.howxu.mmcr.test.RecipeTestSupport;
import cn.howxu.mmcr.test.TestBootstrap;
import cn.howxu.mmcr.util.IOType;
import mekanism.api.AutomationType;
import mekanism.api.MekanismAPI;
import mekanism.api.chemical.Chemical;
import mekanism.api.chemical.ChemicalBuilder;
import mekanism.api.chemical.ChemicalResource;
import mekanism.api.chemical.IChemicalTank;
import mekanism.api.chemical.attribute.ChemicalAttributeValidator;
import mekanism.api.datamaps.chemical.attribute.IChemicalAttribute;
import mekanism.api.heat.IHeatHandler;
import mekanism.api.resource.LargeResourceStack;
import mekanism.common.capabilities.heat.BasicHeatCapacitor;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Verifies optional Mekanism recipe handler planning behavior.
 *
 * @author howxu <dev@howxu.cn>
 */
class MekanismRecipeHandlerTest {
    private RequirementHandlerRegistry.TestScope requirementScope;
    private OutputRegistry.TestScope outputScope;

    @BeforeAll
    static void bootstrapMinecraft() throws Exception {
        TestBootstrap.bootstrapCapabilities();
        BuiltinFailureReasons.register();
        MekanismBridgeBootstrap.bootstrap();
    }

    @BeforeEach
    void openRegistryScope() {
        requirementScope = RequirementHandlerRegistry.openTestScope();
        outputScope = OutputRegistry.openTestScope();
    }

    @AfterEach
    void resetBridge() {
        outputScope.close();
        requirementScope.close();
        MekanismBridgeBootstrap.resetForTesting();
    }

    @Test
    void public_start_view_distinguishes_modified_requirements_from_recipe_declarations() {
        MekanismBridgeBootstrap.installForTesting(MekanismBridgeBootstrap.selectForTesting(true));
        MekanismRecipeTypes.register();
        var id = Identifier.parse("test:distillation");
        var tag = Identifier.parse("test:coolants");
        var coolant = new LoadedChemicalRequirement(RecipeModifier.IOType.INPUT,
                ChemicalIngredient.tag(tag, 500L), 1F, List.of("cold"), 0.25F);
        var recipe = RecipeTestSupport.create(id, id, 20,
                List.of(LoadedHeatRequirement.minimumTemperature(1200D), coolant), List.of(),
                List.of(new RecipeModifier("heat", RecipeModifier.IOType.INPUT, 2F, RecipeModifier.Operation.MULTIPLY, false),
                        new RecipeModifier("chemical", RecipeModifier.IOType.INPUT, 0.5F, RecipeModifier.Operation.MULTIPLY, false)),
                0, 1);
        var start = BehaviorAdapters.wrap(new cn.howxu.mmcr.api.machine.definition.RecipeStartContext(recipe, 4, 3));
        var declared = start.recipe().requirements();
        var runtime = start.requirements();
        assertThat(((HeatRequirementSpec) declared.getFirst()).value()).isEqualTo(1200D);
        assertThat(((ChemicalRequirementSpec) declared.get(1)).amount()).isEqualTo(500L);
        var heat = (HeatRequirementSpec) runtime.getFirst().copy();
        assertThat(heat.kindId()).isEqualTo(MekanismRecipeTypes.HEAT_TEMPERATURE);
        assertThat(heat.io()).isEqualTo(IoDirection.INPUT);
        assertThat(heat.minimumTemperature()).isTrue();
        assertThat(heat.value()).isEqualTo(2400D);
        var chemical = (ChemicalRequirementSpec) runtime.get(1).copy();
        assertThat(chemical.chemicalId()).isEmpty();
        assertThat(chemical.chemicalTagId()).contains(tag);
        assertThat(chemical.tags()).containsExactly("cold");
        assertThat(chemical.io()).isEqualTo(IoDirection.INPUT);
        assertThat(chemical.amount()).isEqualTo(250L);
        assertThat(chemical.consumeChance()).isEqualTo(0.25F);
    }

    @Test
    void public_views_distinguish_exact_chemical_input_and_heat_output() {
        MekanismBridgeBootstrap.installForTesting(MekanismBridgeBootstrap.selectForTesting(true));
        MekanismRecipeTypes.register();
        var id = Identifier.parse("mekanism:oxygen");
        var input = (ChemicalRequirementSpec) LoadedChemicalRequirement.input(ChemicalIngredient.chemical(id, 80L)).publicView().copy();
        assertThat(input.io()).isEqualTo(IoDirection.INPUT);
        assertThat(input.chemicalId()).contains(id);
        assertThat(input.chemicalTagId()).isEmpty();
        var heat = (HeatRequirementSpec) LoadedHeatRequirement.outputHeat(5.5D).publicView().copy();
        assertThat(heat.io()).isEqualTo(IoDirection.OUTPUT);
        assertThat(heat.minimumTemperature()).isFalse();
        assertThat(heat.value()).isEqualTo(5.5D);
    }

    @Test
    void chemical_probability_scales_expected_output_and_reuses_samples_through_commit() {
        MekanismBridgeBootstrap.installForTesting(MekanismBridgeBootstrap.selectForTesting(true));
        MekanismRecipeTypes.register();
        var chemical = registerChemical("expected_output");
        var tank = new FakeChemicalTank(50L, ChemicalAttributeValidator.ALWAYS_ALLOW);
        var sampling = new RequirementHandlerSupport.Sampling();
        var context = new PlanningContext(100L, 0, false, new PlanningReservations(), Map.of(), null, null, sampling);
        var output = LoadedChemicalRequirement.output(chemical.key().identifier(), 2L, 0.7F);
        var result = new RequirementPlanner().plan(List.of(output),
                List.of(new FakeChemicalPort(tank, IOType.OUTPUT)), context);

        assertThat(result.successful()).isTrue();
        var expectation = RequirementHandlerSupport.outputExpectation(0.7F, context);
        long parallelism = result.plan().parallelism();
        assertThat(parallelism).isGreaterThan(25L).isLessThan(100L);
        assertThat(expectation.amount(2L, parallelism + 1L)).isGreaterThan(50L);
        var view = (ChemicalRequirementSpec) output.publicView().copy();
        assertThat(view.io()).isEqualTo(IoDirection.OUTPUT);
        assertThat(view.chemicalId()).contains(chemical.key().identifier());
        assertThat(view.chemicalTagId()).isEmpty();
        assertThat(view.amount()).isEqualTo(2L);
        assertThat(view.chance()).isEqualTo(0.7F);
        assertThat(result.plan().commit()).isTrue();
        assertThat(tank.amount()).isEqualTo(expectation.amount(2L, parallelism));
    }

    @Test
    void rhino_custom_helpers_simulate_then_commit_tick_chemical_and_heat_io() {
        MekanismBridgeBootstrap.installForTesting(MekanismBridgeBootstrap.selectForTesting(true));
        MekanismRecipeTypes.register();
        var chemical = registerChemical("rhino_tick_custom");
        var resource = ChemicalResource.of(chemical);
        var inputTank = new FakeChemicalTank(1000, ChemicalAttributeValidator.ALWAYS_ALLOW);
        var outputTank = new FakeChemicalTank(1000, ChemicalAttributeValidator.ALWAYS_ALLOW);
        inputTank.setContents(resource, 1000, null);
        var temperaturePort = new FakeHeatPort(360);
        var heatOutputPort = new FakeHeatPort(300, IOType.OUTPUT);
        var energy = new LongValueStorage(100, 100, null);
        energy.setAmount(4);
        var plan = new MachineIoPlan(new CapabilitySnapshot(List.of(
                new FakeChemicalPort(inputTank, IOType.INPUT),
                new FakeChemicalPort(outputTank, IOType.OUTPUT), temperaturePort, heatOutputPort,
                new EnergyHatchCapability(energy, IOType.INPUT))));
        var context = new ContextFactory().enter();
        var scope = context.initStandardObjects();
        var outputPayload = MachineRecipeBuilder.chemicalOutputPayload(
                ChemicalOutput.of(chemical.key().identifier(), 200, 1F));
        ScriptableObject.putProperty(scope, "api", new KubeJSApi(), context);
        ScriptableObject.putProperty(scope, "plan", plan, context);
        ScriptableObject.putProperty(scope, "chemicalId", chemical.key().identifier().toString(), context);
        ScriptableObject.putProperty(scope, "output", RecipeModifier.IOType.OUTPUT, context);
        ScriptableObject.putProperty(scope, "input", RecipeModifier.IOType.INPUT, context);
        ScriptableObject.putProperty(scope, "payload", outputPayload, context);
        context.evaluateString(scope, """
                plan.addOutput(api.customRecipeIo('mekanism:chemical', output, payload));
                plan.addInput(api.chemicalInput(chemicalId, 400));
                plan.addInput(api.heatTemperatureInput(350));
                plan.addInput(api.energyRequirement(input, 4));
                plan.add(api.heatOutput(5));
                """, "tick-custom-helpers", 1, null);
        assertThat(plan.requirements()).extracting(MachineRequirement::io).containsExactly(
                RecipeModifier.IOType.INPUT, RecipeModifier.IOType.INPUT, RecipeModifier.IOType.INPUT,
                RecipeModifier.IOType.OUTPUT, RecipeModifier.IOType.OUTPUT);
        assertThat(plan.requirements()).extracting(value -> value.type().id()).containsExactly(
                MekanismRecipeTypes.CHEMICAL, MekanismRecipeTypes.HEAT_TEMPERATURE, EnergyRequirement.TYPE.id(),
                MekanismRecipeTypes.CHEMICAL, MekanismRecipeTypes.HEAT);
        assertThat(((LoadedChemicalRequirement) plan.requirements().getFirst()).ingredient())
                .isEqualTo(ChemicalIngredient.chemical(chemical.key().identifier(), 400));
        assertThat(((LoadedHeatRequirement) plan.requirements().get(1)).heat().value()).isEqualTo(350);
        assertThat(MachineOutput.CODEC.encodeStart(JsonOps.INSTANCE,
                OutputRegistry.fromRequirement(plan.requirements().get(3))).getOrThrow())
                .isEqualTo(MachineOutput.CODEC.encodeStart(JsonOps.INSTANCE,
                        MachineOutput.CODEC.parse(JsonOps.INSTANCE, outputPayload).getOrThrow()).getOrThrow());
        assertThatThrownBy(() -> context.evaluateString(scope,
                "plan.addInput(api.chemicalOutput(chemicalId, 1, 1))", "tick-output-as-input", 1, null))
                .hasMessageContaining("direction must be INPUT");
        assertThatThrownBy(() -> context.evaluateString(scope,
                "plan.addOutput(api.heatTemperatureInput(350))", "tick-input-as-output", 1, null))
                .hasMessageContaining("direction must be OUTPUT");
        assertThat(plan.requirements()).hasSize(5);
        assertThat(plan.simulate()).satisfies(simulation -> {
            assertThat(simulation.failure()).isNull();
            assertThat(simulation.inputsSatisfied()).isTrue();
            assertThat(simulation.energySatisfied()).isTrue();
            assertThat(simulation.outputs()).containsExactly(new OutputSimulation(200, 200, OutputFit.FULL),
                    new OutputSimulation(5, 5, OutputFit.FULL));
        });
        assertThat(inputTank.amount()).isEqualTo(1000);
        assertThat(energy.amount()).isEqualTo(4);
        assertThat(outputTank.amount()).isZero();
        assertThat(temperaturePort.handledHeat()).isZero();
        assertThat(heatOutputPort.handledHeat()).isZero();
        assertThat(plan.commit().successful()).isTrue();
        assertThat(inputTank.amount()).isEqualTo(600);
        assertThat(energy.amount()).isZero();
        assertThat(outputTank.amount()).isEqualTo(200);
        assertThat(outputTank.asStack().resource()).isEqualTo(resource);
        assertThat(temperaturePort.temperature()).isEqualTo(360);
        assertThat(temperaturePort.handledHeat()).isZero();
        assertThat(heatOutputPort.handledHeat()).isEqualTo(5);
        assertThat(plan.commit().successful()).isFalse();
        assertThat(outputTank.amount()).isEqualTo(200);
    }

    @Test
    void recipe_types_only_contains_the_bridge_registration_entry_point() {
        assertThat(Arrays.stream(MekanismRecipeTypes.class.getDeclaredMethods())
                .map(Method::getName))
                .containsExactly("register");
    }

    @Test
    void unavailable_chemical_input_is_blocked_with_registered_reason() {
        MekanismBridgeBootstrap.installForTesting(MekanismBridgeBootstrap.selectForTesting(false));
        LoadedChemicalRequirement.installUnavailableHandler();

        LoadedChemicalRequirement requirement = LoadedChemicalRequirement.input(
                ChemicalIngredient.chemical(Identifier.parse("mekanism:oxygen"), 1_000));
        RequirementPlan result = chemicalHandler().plan(requirement, List.of(), testContext());

        assertThat(result.successful()).isFalse();
        assertThat(result.failure().reason()).isSameAs(MekanismFailureReasons.MEKANISM_UNAVAILABLE);
    }

    @Test
    void unavailable_bridge_registers_without_linking_loaded_classes() throws Exception {
        ClassLoader parent = MekanismRecipeTypes.class.getClassLoader();
        ClassLoader isolated = new ClassLoader(parent) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("cn.howxu.mmcr.compat.mekanism.loaded.")) {
                    throw new ClassNotFoundException(name);
                }
                if (name.equals("cn.howxu.mmcr.compat.mekanism.MekanismRecipeTypes")
                        || name.equals("cn.howxu.mmcr.compat.mekanism.UnavailableMekanismBridge")) {
                    synchronized (getClassLoadingLock(name)) {
                        Class<?> loaded = findLoadedClass(name);
                        if (loaded == null) {
                            byte[] bytes;
                            try (var stream = MekanismRecipeTypes.class.getResourceAsStream(
                                    "/" + name.replace('.', '/') + ".class")) {
                                if (stream == null) throw new ClassNotFoundException(name);
                                bytes = stream.readAllBytes();
                            } catch (java.io.IOException exception) {
                                throw new ClassNotFoundException(name, exception);
                            }
                            loaded = defineClass(name, bytes, 0, bytes.length);
                        }
                        if (resolve) resolveClass(loaded);
                        return loaded;
                    }
                }
                return super.loadClass(name, resolve);
            }
        };

        Class<?> bridgeClass = Class.forName(
                "cn.howxu.mmcr.compat.mekanism.UnavailableMekanismBridge", true, isolated);
        Field instance = bridgeClass.getDeclaredField("INSTANCE");
        instance.setAccessible(true);
        MekanismBridge bridge = (MekanismBridge) instance.get(null);

        bridge.registerRecipeTypes(MekanismRecipeTypes.CHEMICAL, MekanismRecipeTypes.HEAT_TEMPERATURE,
                MekanismRecipeTypes.HEAT);
    }

    @Test
    void unavailable_registration_keeps_identifier_codecs_canonical() {
        MekanismBridgeBootstrap.installForTesting(MekanismBridgeBootstrap.selectForTesting(false));
        MekanismRecipeTypes.register();

        assertThat(RequirementHandlerRegistry.typeFor(MekanismRecipeTypes.CHEMICAL)).isNotNull();
        assertThat(RequirementHandlerRegistry.typeFor(MekanismRecipeTypes.HEAT_TEMPERATURE)).isNotNull();
        assertThat(RequirementHandlerRegistry.typeFor(MekanismRecipeTypes.HEAT)).isNotNull();
        assertThat(OutputRegistry.typeFor(MekanismRecipeTypes.CHEMICAL)).isNotNull();
        assertThat(OutputRegistry.typeFor(MekanismRecipeTypes.HEAT)).isNotNull();

        JsonObject payload = new JsonObject();
        payload.addProperty("type", MekanismRecipeTypes.CHEMICAL.toString());
        payload.addProperty("kind", "chemical");
        payload.addProperty("id", "mekanism:oxygen");
        payload.addProperty("amount", 1_000L);
        payload.addProperty("io", "input");
        MachineRequirement requirement = MachineRequirement.CODEC.parse(JsonOps.INSTANCE, payload).getOrThrow();
        @SuppressWarnings("unchecked")
        RequirementHandler<MachineRequirement> handler = (RequirementHandler<MachineRequirement>)
                RequirementHandlerRegistry.handlerFor(requirement.type());

        RequirementPlan result = handler.plan(requirement, List.of(), testContext());

        assertThat(result.successful()).isFalse();
        assertThat(result.failure().reason()).isSameAs(MekanismFailureReasons.MEKANISM_UNAVAILABLE);
        assertThat(OutputRegistry.fromRequirement(requirement)).isNull();
    }

    @Test
    void loaded_registration_installs_loaded_canonical_requirement_types() {
        MekanismBridgeBootstrap.installForTesting(MekanismBridgeBootstrap.selectForTesting(true));
        MekanismRecipeTypes.register();

        assertThat(RequirementHandlerRegistry.typeFor(MekanismRecipeTypes.CHEMICAL))
                .isSameAs(LoadedChemicalRequirement.TYPE);
        assertThat(RequirementHandlerRegistry.typeFor(MekanismRecipeTypes.HEAT_TEMPERATURE))
                .isSameAs(LoadedHeatRequirement.TEMPERATURE_TYPE);
        assertThat(RequirementHandlerRegistry.typeFor(MekanismRecipeTypes.HEAT))
                .isSameAs(LoadedHeatRequirement.HEAT_TYPE);
        assertThat(OutputRegistry.typeFor(MekanismRecipeTypes.CHEMICAL))
                .isSameAs(LoadedChemicalOutput.TYPE);
        assertThat(OutputRegistry.typeFor(MekanismRecipeTypes.HEAT))
                .isSameAs(LoadedHeatOutput.TYPE);

        JsonObject payload = new JsonObject();
        payload.addProperty("type", MekanismRecipeTypes.CHEMICAL.toString());
        payload.addProperty("id", "mekanism:oxygen");
        payload.addProperty("amount", 1_000L);
        MachineRequirement requirement = MachineRequirement.CODEC.parse(JsonOps.INSTANCE, payload).getOrThrow();
        assertThat(requirement).isInstanceOf(LoadedChemicalRequirement.class);
        assertThat(requirement.type()).isSameAs(LoadedChemicalRequirement.TYPE);

        JsonObject outputPayload = new JsonObject();
        outputPayload.addProperty("type", MekanismRecipeTypes.CHEMICAL.toString());
        outputPayload.addProperty("id", "mekanism:oxygen");
        outputPayload.addProperty("amount", 1_000L);
        MachineOutput output = MachineOutput.CODEC.parse(JsonOps.INSTANCE, outputPayload).getOrThrow();
        assertThat(output.outputType()).isSameAs(LoadedChemicalOutput.TYPE);
    }

    @Test
    void minimum_temperature_input_does_not_mutate_heat() {
        MekanismBridgeBootstrap.installForTesting(MekanismBridgeBootstrap.selectForTesting(true));
        LoadedHeatRequirement.installHandler(LoadedMekanismBridge.heatHandler());
        FakeHeatPort port = new FakeHeatPort(360D);

        LoadedHeatRequirement requirement = LoadedHeatRequirement.minimumTemperature(350D);
        RequirementPlan result = heatHandler().plan(requirement, List.of(port), testContext());

        assertThat(result.successful()).isTrue();
        assertThat(port.temperature()).isEqualTo(360D);
        assertThat(port.handledHeat()).isEqualTo(0D);
    }

    @Test
    void non_radioactive_attribute_rejection_reports_output_blocked() {
        LoadedChemicalRequirement.installHandler(LoadedMekanismBridge.chemicalHandler());
        Holder.Reference<Chemical> chemical = registerChemical("attribute_rejected");
        ChemicalAttributeValidator rejectAttributes = new ChemicalAttributeValidator() {
            @Override
            public boolean validate(IChemicalAttribute attribute) {
                return false;
            }

            @Override
            public boolean process(Chemical value) {
                return false;
            }
        };
        FakeChemicalTank tank = new FakeChemicalTank(1_000L, rejectAttributes);
        FakeChemicalPort port = new FakeChemicalPort(tank, IOType.OUTPUT);

        RequirementPlan result = chemicalHandler().plan(
                LoadedChemicalRequirement.output(chemical.key().identifier(), 100L, 1F),
                List.of(port), testContext());

        assertThat(result.successful()).isFalse();
        assertThat(result.failure().reason()).isSameAs(MekanismFailureReasons.CHEMICAL_OUTPUT_BLOCKED);
    }

    @Test
    void exact_chemical_input_is_reserved_and_extracted_transactionally() {
        LoadedChemicalRequirement.installHandler(LoadedMekanismBridge.chemicalHandler());
        Holder.Reference<Chemical> chemical = registerChemical("exact_input");
        FakeChemicalTank tank = new FakeChemicalTank(2_000L, ChemicalAttributeValidator.ALWAYS_ALLOW);
        ChemicalResource resource = ChemicalResource.of(chemical);
        tank.setContents(resource, 1_000L, null);
        FakeChemicalPort port = new FakeChemicalPort(tank, IOType.INPUT);

        RequirementPlan planned = chemicalHandler().plan(
                LoadedChemicalRequirement.input(
                        ChemicalIngredient.chemical(chemical.key().identifier(), 1_000L)),
                List.of(port), testContext());
        RequirementPlan materialized = planned.materialize(1, new PlanningReservations(), null);

        assertThat(materialized.successful()).isTrue();
        try (Transaction transaction = Transaction.open(null)) {
            CapabilityResult result = materialized.operations().getFirst().commit(transaction);
            assertThat(result.success()).isTrue();
            transaction.commit();
        }
        assertThat(tank.amount()).isZero();
    }

    @Test
    void unknown_exact_chemical_is_a_type_mismatch() {
        LoadedChemicalRequirement.installHandler(LoadedMekanismBridge.chemicalHandler());

        RequirementPlan result = chemicalHandler().plan(
                LoadedChemicalRequirement.input(
                        ChemicalIngredient.chemical(Identifier.parse("mekanism:not_registered"), 1L)),
                List.of(), testContext());

        assertThat(result.successful()).isFalse();
        assertThat(result.failure().reason()).isSameAs(MekanismFailureReasons.CHEMICAL_TYPE_MISMATCH);
    }

    @Test
    void registered_exact_chemical_input_without_matching_ports_reports_insufficient_resource() {
        LoadedChemicalRequirement.installHandler(LoadedMekanismBridge.chemicalHandler());
        Holder.Reference<Chemical> chemical = registerChemical("missing_input");

        RequirementPlan result = chemicalHandler().plan(
                LoadedChemicalRequirement.input(
                        ChemicalIngredient.chemical(chemical.key().identifier(), 1L)),
                List.of(), testContext());

        assertThat(result.successful()).isFalse();
        assertThat(result.failure().reason()).isSameAs(BuiltinFailureReasons.MISSING_INPUT);
    }

    @Test
    void chemical_input_with_only_output_direction_ports_reports_insufficient_resource() {
        LoadedChemicalRequirement.installHandler(LoadedMekanismBridge.chemicalHandler());
        Holder.Reference<Chemical> chemical = registerChemical("output_only");
        FakeChemicalTank tank = new FakeChemicalTank(2_000L, ChemicalAttributeValidator.ALWAYS_ALLOW);
        tank.setContents(ChemicalResource.of(chemical), 1_000L, null);

        RequirementPlan result = chemicalHandler().plan(
                LoadedChemicalRequirement.input(ChemicalIngredient.chemical(chemical.key().identifier(), 1L)),
                List.of(new FakeChemicalPort(tank, IOType.OUTPUT)), testContext());

        assertThat(result.successful()).isFalse();
        assertThat(result.failure().reason()).isSameAs(BuiltinFailureReasons.MISSING_INPUT);
    }

    @Test
    void radioactive_chemical_rejection_reports_radioactivity() {
        LoadedChemicalRequirement.installHandler(LoadedMekanismBridge.chemicalHandler());
        Holder.Reference<Chemical> chemical = registerChemical("radioactive", true);
        ChemicalAttributeValidator rejectAttributes = new ChemicalAttributeValidator() {
            @Override
            public boolean validate(IChemicalAttribute attribute) {
                return false;
            }

            @Override
            public boolean process(Chemical value) {
                return false;
            }
        };
        FakeChemicalPort port = new FakeChemicalPort(
                new FakeChemicalTank(1_000L, rejectAttributes), IOType.OUTPUT, true);

        RequirementPlan result = chemicalHandler().plan(
                LoadedChemicalRequirement.output(chemical.key().identifier(), 1L, 1F),
                List.of(port), testContext());

        assertThat(result.successful()).isFalse();
        assertThat(result.failure().reason()).isSameAs(MekanismFailureReasons.CHEMICAL_RADIOACTIVITY_REJECTED);
    }

    @Test
    void chemical_port_default_radioactive_flag_is_false() {
        FakeChemicalPort port = new FakeChemicalPort(
                new FakeChemicalTank(1_000L, ChemicalAttributeValidator.ALWAYS_ALLOW), IOType.OUTPUT);

        assertThat(port.radioactive()).isFalse();
    }

    @Test
    void radioactive_chemical_output_with_only_normal_ports_reports_missing_output() {
        LoadedChemicalRequirement.installHandler(LoadedMekanismBridge.chemicalHandler());
        Holder.Reference<Chemical> chemical = registerChemical("missing_radioactive_output", true);
        FakeChemicalPort port = new FakeChemicalPort(
                new FakeChemicalTank(1_000L, ChemicalAttributeValidator.ALWAYS_ALLOW), IOType.OUTPUT, false);

        RequirementPlan result = chemicalHandler().plan(
                LoadedChemicalRequirement.output(chemical.key().identifier(), 1L, 1F),
                List.of(port), testContext());

        assertThat(result.successful()).isFalse();
        assertThat(result.failure().reason()).isSameAs(BuiltinFailureReasons.MISSING_OUTPUT);
    }

    @Test
    void normal_chemical_output_with_only_radioactive_ports_reports_missing_output() {
        LoadedChemicalRequirement.installHandler(LoadedMekanismBridge.chemicalHandler());
        Holder.Reference<Chemical> chemical = registerChemical("missing_normal_output", false);
        FakeChemicalPort port = new FakeChemicalPort(
                new FakeChemicalTank(1_000L, ChemicalAttributeValidator.ALWAYS_ALLOW), IOType.OUTPUT, true);

        RequirementPlan result = chemicalHandler().plan(
                LoadedChemicalRequirement.output(chemical.key().identifier(), 1L, 1F),
                List.of(port), testContext());

        assertThat(result.successful()).isFalse();
        assertThat(result.failure().reason()).isSameAs(BuiltinFailureReasons.MISSING_OUTPUT);
    }

    @Test
    void radioactive_chemical_input_with_only_normal_ports_reports_insufficient_resource() {
        LoadedChemicalRequirement.installHandler(LoadedMekanismBridge.chemicalHandler());
        Holder.Reference<Chemical> chemical = registerChemical("missing_radioactive_input", true);
        FakeChemicalPort port = new FakeChemicalPort(
                new FakeChemicalTank(1_000L, ChemicalAttributeValidator.ALWAYS_ALLOW), IOType.INPUT, false);

        RequirementPlan result = chemicalHandler().plan(
                LoadedChemicalRequirement.input(ChemicalIngredient.chemical(chemical.key().identifier(), 1L)),
                List.of(port), testContext());

        assertThat(result.successful()).isFalse();
        assertThat(result.failure().reason()).isSameAs(BuiltinFailureReasons.MISSING_INPUT);
    }

    @Test
    void normal_chemical_input_with_only_radioactive_ports_reports_insufficient_resource() {
        LoadedChemicalRequirement.installHandler(LoadedMekanismBridge.chemicalHandler());
        Holder.Reference<Chemical> chemical = registerChemical("missing_normal_input", false);
        FakeChemicalPort port = new FakeChemicalPort(
                new FakeChemicalTank(1_000L, ChemicalAttributeValidator.ALWAYS_ALLOW), IOType.INPUT, true);

        RequirementPlan result = chemicalHandler().plan(
                LoadedChemicalRequirement.input(ChemicalIngredient.chemical(chemical.key().identifier(), 1L)),
                List.of(port), testContext());

        assertThat(result.successful()).isFalse();
        assertThat(result.failure().reason()).isSameAs(BuiltinFailureReasons.MISSING_INPUT);
    }

    @Test
    void insufficient_temperature_reports_registered_reason() {
        LoadedHeatRequirement.installHandler(LoadedMekanismBridge.heatHandler());

        RequirementPlan result = heatHandler().plan(
                LoadedHeatRequirement.minimumTemperature(350D), List.of(new FakeHeatPort(300D)), testContext());

        assertThat(result.successful()).isFalse();
        assertThat(result.failure().reason()).isSameAs(MekanismFailureReasons.HEAT_TEMPERATURE_INSUFFICIENT);
        assertThat(result.failure().details())
                .containsEntry("required_temperature", "350.0")
                .containsEntry("available_temperature", "300.0");
    }

    @Test
    void minimum_temperature_requirement_uses_heat_input_capability() {
        LoadedHeatRequirement.installHandler(LoadedMekanismBridge.heatHandler());
        RequirementHandlerRegistry.register(LoadedHeatRequirement.TEMPERATURE_TYPE);

        PlanningResult result = new RequirementPlanner().plan(
                List.of(LoadedHeatRequirement.minimumTemperature(350D)), List.of(new FakeHeatPort(360D)), testContext());

        assertThat(result.successful()).isTrue();
    }

    @Test
    void minimum_temperature_ignores_output_only_ports() {
        LoadedHeatRequirement.installHandler(LoadedMekanismBridge.heatHandler());

        RequirementPlan result = heatHandler().plan(
                LoadedHeatRequirement.minimumTemperature(350D), List.of(new FakeHeatPort(360D, IOType.OUTPUT)),
                testContext());

        assertThat(result.successful()).isFalse();
        assertThat(result.failure().reason()).isSameAs(MekanismFailureReasons.HEAT_TEMPERATURE_INSUFFICIENT);
    }

    @Test
    void heat_output_without_a_port_is_blocked() {
        LoadedHeatRequirement.installHandler(LoadedMekanismBridge.heatHandler());

        RequirementPlan result = heatHandler().plan(
                LoadedHeatRequirement.outputHeat(5D), List.of(), testContext());

        assertThat(result.successful()).isFalse();
        assertThat(result.failure().reason()).isSameAs(MekanismFailureReasons.HEAT_OUTPUT_BLOCKED);
        assertThat(result.failure().details()).containsEntry("requested_heat", "5");
    }

    @Test
    void heat_capability_extraction_shortfall_reports_typed_commit_failure() {
        BasicHeatCapacitor capacitor = BasicHeatCapacitor.create(300D, () -> 300D, () -> {
        });
        HeatPortCapability capability = new HeatPortCapability(capacitor, IOType.INPUT);
        CapabilityRequests.ValueRequest request = new CapabilityRequests.ValueRequest(
                new CapabilityType(MekanismRecipeTypes.HEAT), IOType.INPUT, 1L, Long.MAX_VALUE, false);

        try (Transaction transaction = Transaction.openRoot()) {
            CapabilityResult result = capability.prepare(request).commit(transaction);

            assertThat(result.success()).isFalse();
            assertThat(result.status().reason()).isSameAs(MekanismFailureReasons.HEAT_INPUT_MISSING);
            assertThat(result.status().failure().trace().frames().getFirst().phase())
                    .isEqualTo(FailurePhase.CAPABILITY_COMMIT);
        }
    }

    @Test
    void chemical_capability_extraction_shortfall_reports_typed_commit_failure() {
        Holder.Reference<Chemical> chemical = registerChemical("chemical_commit_shortfall");
        ChemicalResource resource = ChemicalResource.of(chemical);
        FakeChemicalTank tank = new FakeChemicalTank(1_000L, ChemicalAttributeValidator.ALWAYS_ALLOW);
        tank.setContents(resource, 1L, null);
        ChemicalPortCapability capability = new ChemicalPortCapability(tank, IOType.INPUT);
        CapabilityRequests.ResourceRequest<ChemicalResource> request = new CapabilityRequests.ResourceRequest<>(
                new CapabilityType(MekanismRecipeTypes.CHEMICAL), IOType.INPUT, 1L,
                List.of(new CapabilityRequests.ResourceAction<>(0, resource, 2L, false)));

        try (Transaction transaction = Transaction.openRoot()) {
            CapabilityResult result = capability.prepare(request).commit(transaction);

            assertThat(result.success()).isFalse();
            assertThat(result.status().reason()).isSameAs(MekanismFailureReasons.CHEMICAL_INPUT_MISSING);
            assertThat(result.status().failure().trace().frames().getFirst().phase())
                    .isEqualTo(FailurePhase.CAPABILITY_COMMIT);
        }
    }

    @Test
    void chemical_automatic_io_failures_use_typed_capability_commit_reasons() {
        try (TransferStrategyRegistry.TestScope ignored = TransferStrategyRegistry.openTestScope()) {
            new LoadedMekanismBridge().registerTransferPolicies();
            TransferPolicy policy = TransferStrategyRegistry.policyFor(
                    new CapabilityType(MekanismRecipeTypes.CHEMICAL)).orElseThrow();

            TransferResult unsupported = policy.transfer(TransferContext.simulate(
                    new FakeChemicalPort(new FakeChemicalTank(1_000L, ChemicalAttributeValidator.ALWAYS_ALLOW), IOType.INPUT),
                    IOType.INPUT, Direction.NORTH, 1L));
            assertAutomaticIoFailure(unsupported, BuiltinFailureReasons.UNSUPPORTED_REQUEST);

            ChemicalPortCapability capability = new ChemicalPortCapability(
                    new FakeChemicalTank(1_000L, ChemicalAttributeValidator.ALWAYS_ALLOW), IOType.INPUT);
            TransferContext context = TransferContext.simulate(capability, IOType.INPUT, Direction.NORTH, 1L);
            assertAutomaticIoFailure(policy.eject(context), BuiltinFailureReasons.NO_WORK);
            assertAutomaticIoFailure(policy.transfer(context), BuiltinFailureReasons.NO_TARGET);
        }
    }

    @Test
    void mekanism_requirement_wakeups_use_typed_failure_ids_and_matchers() {
        LoadedChemicalRequirement.installHandler(LoadedMekanismBridge.chemicalHandler());
        LoadedHeatRequirement.installHandler(LoadedMekanismBridge.heatHandler());
        Holder.Reference<Chemical> chemical = registerChemical("wakeup");
        ChemicalResource resource = ChemicalResource.of(chemical);

        ResourceWakeup chemicalInput = chemicalHandler().resourceWakeups(
                LoadedChemicalRequirement.input(ChemicalIngredient.chemical(chemical.key().identifier(), 1L))).getFirst();
        assertThat(chemicalInput.failureReasonIds()).contains(
                BuiltinFailureReasons.MISSING_INPUT.id(), BuiltinFailureReasons.PER_TICK.id(),
                MekanismFailureReasons.CHEMICAL_INPUT_MISSING.id());
        assertThat(chemicalInput.reason()).isEqualTo(RequirementHandler.WakeupReason.INPUT_AVAILABLE);
        assertThat(chemicalInput.matcher().test(resource)).isTrue();
        assertThat(chemicalInput.matcher().test(ChemicalResource.EMPTY)).isFalse();

        ResourceWakeup chemicalOutput = chemicalHandler().resourceWakeups(
                LoadedChemicalRequirement.output(chemical.key().identifier(), 1L, 1F)).getFirst();
        assertThat(chemicalOutput.failureReasonIds()).contains(
                BuiltinFailureReasons.MISSING_OUTPUT.id(), BuiltinFailureReasons.FINISH.id(),
                MekanismFailureReasons.CHEMICAL_OUTPUT_BLOCKED.id(),
                MekanismFailureReasons.CHEMICAL_RADIOACTIVITY_REJECTED.id());
        assertThat(chemicalOutput.reason()).isEqualTo(RequirementHandler.WakeupReason.OUTPUT_CAPACITY);
        assertThat(chemicalOutput.matcher().test(resource)).isTrue();

        ResourceWakeup heatInput = heatHandler().resourceWakeups(
                LoadedHeatRequirement.minimumTemperature(350D)).getFirst();
        assertThat(heatInput.failureReasonIds()).contains(
                MekanismFailureReasons.HEAT_INPUT_MISSING.id(),
                MekanismFailureReasons.HEAT_TEMPERATURE_INSUFFICIENT.id());
        assertThat(heatInput.reason()).isEqualTo(RequirementHandler.WakeupReason.INPUT_AVAILABLE);
        assertThat(heatInput.matcher().test(new CapabilityType(MekanismRecipeTypes.HEAT))).isTrue();
        assertThat(heatInput.matcher().test(new CapabilityType(MekanismRecipeTypes.HEAT_TEMPERATURE))).isFalse();

        ResourceWakeup heatOutput = heatHandler().resourceWakeups(
                LoadedHeatRequirement.outputHeat(5D)).getFirst();
        assertThat(heatOutput.failureReasonIds()).contains(
                BuiltinFailureReasons.MISSING_OUTPUT.id(), BuiltinFailureReasons.FINISH.id(),
                MekanismFailureReasons.HEAT_OUTPUT_BLOCKED.id());
        assertThat(heatOutput.reason()).isEqualTo(RequirementHandler.WakeupReason.OUTPUT_CAPACITY);
        assertThat(heatOutput.matcher().test(new CapabilityType(MekanismRecipeTypes.HEAT))).isTrue();
    }

    @Test
    void heat_output_uses_transactional_handle_heat() {
        LoadedHeatRequirement.installHandler(LoadedMekanismBridge.heatHandler());
        FakeHeatPort port = new FakeHeatPort(360D, IOType.OUTPUT);

        RequirementPlan planned = heatHandler().plan(LoadedHeatRequirement.outputHeat(5D), List.of(port), testContext());
        RequirementPlan materialized = planned.materialize(1, new PlanningReservations(), null);

        assertThat(materialized.successful()).isTrue();
        try (Transaction transaction = Transaction.open(null)) {
            CapabilityResult result = materialized.operations().getFirst().commit(transaction);
            assertThat(result.success()).isTrue();
            transaction.commit();
        }
        assertThat(port.handledHeat()).isEqualTo(5D);
    }

    @Test
    void heat_output_saturates_at_double_maximum_for_long_parallelism() {
        LoadedHeatRequirement.installHandler(LoadedMekanismBridge.heatHandler());
        FakeHeatPort port = new FakeHeatPort(360D, IOType.OUTPUT);

        RequirementPlan planned = heatHandler().plan(LoadedHeatRequirement.outputHeat(Double.MAX_VALUE),
                List.of(port), testContext());
        RequirementPlan materialized = planned.materialize(Long.MAX_VALUE, new PlanningReservations(), null);

        assertThat(materialized.successful()).isTrue();
        try (Transaction transaction = Transaction.open(null)) {
            CapabilityResult result = materialized.operations().getFirst().commit(transaction);
            assertThat(result.success()).isTrue();
            transaction.commit();
        }
        assertThat(port.handledHeat()).isEqualTo(Double.MAX_VALUE);
    }

    @Test
    void chemical_declarations_cap_long_amounts_at_the_native_stack_limit() {
        Identifier id = Identifier.parse("mekanism:oxygen");

        assertThat(ChemicalIngredient.chemical(id, Long.MAX_VALUE).amount()).isEqualTo((long) Integer.MAX_VALUE);
        assertThat(cn.howxu.mmcr.api.compat.mekanism.ChemicalOutput.of(id, Long.MAX_VALUE, 1F).amount())
                .isEqualTo((long) Integer.MAX_VALUE);
    }

    @SuppressWarnings("unchecked")
    private static RequirementHandler<LoadedChemicalRequirement> chemicalHandler() {
        RequirementType<LoadedChemicalRequirement> type = LoadedChemicalRequirement.TYPE;
        return (RequirementHandler<LoadedChemicalRequirement>) type.handler();
    }

    @SuppressWarnings("unchecked")
    private static RequirementHandler<LoadedHeatRequirement> heatHandler() {
        return (RequirementHandler<LoadedHeatRequirement>) LoadedHeatRequirement.TEMPERATURE_TYPE.handler();
    }

    @Test
    void native_search_freezes_chemical_internal_admission_and_missing_port_reasons() throws Exception {
        if (RequirementHandlerRegistry.typeFor(LoadedChemicalRequirement.TYPE.id()) == null) RequirementHandlerRegistry.register(LoadedChemicalRequirement.TYPE);
        LoadedChemicalRequirement.installHandler(LoadedMekanismBridge.chemicalHandler());
        var holder = registerChemical("search_admission");
        var tank = new FakeChemicalTank(1_000L, ChemicalAttributeValidator.ALWAYS_ALLOW);
        tank.setContents(ChemicalResource.of(holder), 600L, null);
        var input = LoadedChemicalRequirement.input(ChemicalIngredient.chemical(holder.key().identifier(), 100L));
        var output = LoadedChemicalRequirement.output(holder.key().identifier(), 100L, 1F);
        assertNativeSearch(input, List.of(new FakeChemicalPort(tank, IOType.INPUT)));
        tank.extractionAllowed = false;
        assertNativeSearch(input, List.of(new FakeChemicalPort(tank, IOType.INPUT)));
        tank.insertionAllowed = false;
        assertNativeSearch(output, List.of(new FakeChemicalPort(tank, IOType.OUTPUT)));
        assertNativeSearch(input, List.of());
        assertNativeSearch(output, List.of());
        ChemicalAttributeValidator rejectAttributes = new ChemicalAttributeValidator() {
            @Override public boolean validate(IChemicalAttribute attribute) { return false; }
            @Override public boolean process(Chemical chemical) { return false; }
        };
        assertNativeSearch(output, List.of(new FakeChemicalPort(new FakeChemicalTank(1_000L, rejectAttributes), IOType.OUTPUT)));
        var radioactive = registerChemical("search_rejected_radiation", true);
        assertNativeSearch(LoadedChemicalRequirement.output(radioactive.key().identifier(), 100L, 1F),
                List.of(new FakeChemicalPort(new FakeChemicalTank(1_000L, rejectAttributes), IOType.OUTPUT, true)));
        var a = new BlockPos(2, 0, 0);
        var empty = new BlockPos(1, 0, 0);
        tank.extractionAllowed = true;
        var scoped = new CapabilitySnapshot(List.of(new FakeChemicalPort(tank, IOType.INPUT)), List.of(
                new InputRoutingFacet(1L, List.of(new InputRoutingFacet.Source(0, a)),
                        List.of(new InputRoutingFacet.Port(a, true), new InputRoutingFacet.Port(empty, true)))));
        assertNativeSearch(LoadedChemicalRequirement.input(ChemicalIngredient.chemical(holder.key().identifier(), 700L)), scoped);
        assertThat(tank.amount()).isEqualTo(600L);
    }

    private static void assertNativeSearch(LoadedChemicalRequirement requirement, List<MachineCapability> capabilities) throws Exception {
        assertNativeSearch(requirement, new CapabilitySnapshot(capabilities));
    }

    private static void assertNativeSearch(LoadedChemicalRequirement requirement, CapabilitySnapshot snapshot) throws Exception {
        Machine machine = new Machine() {
            @Override public Identifier registryName() { return MMCR.id("chemical_search_oracle"); }
            @Override public BlockArray pattern() { return null; }
            @Override public MachineControllerSpec controller() { return MachineControllerSpec.defaultsFor(registryName()); }
        };
        var recipe = MachineRecipe.fromCanonical(MMCR.id("chemical_search_oracle"), machine.registryName(), 20,
                List.of(requirement), List.of(), List.of(), 0, 1, false, true, false, Set.of());
        var structure = new StructureSnapshot(machine, machine, null, null, Direction.NORTH, Direction.SOUTH,
                1, true, 1L, null, null, null, false, true, Set.of());
        var runtime = new ControllerRuntimeSnapshot(structure, 0L, 0L, 0L, Map.of(), Map.of(), Set.of(),
                ModuleConnectionStatus.notRequired(), 0, null, null, List.of(), List.of(), List.of(), "", "", 0,
                false, false, 0, 0, 16L);
        var expected = new CraftingContext(snapshot).planStartResult(recipe, 16L);
        AsyncRequirementPlanner.RecipeSearchRequest request;
        try (var ignored = ServerThreadTestScope.open()) {
            request = AsyncRequirementPlanner.captureRecipeSearch(runtime, List.of(recipe), 16L, snapshot,
                    List.of(), 0L, new EffectiveRecipeSet.Cache());
        }
        var actual = CompletableFuture.supplyAsync(() -> request.search(1)).join();
        assertThat(actual.requiresMainThreadReplan()).isFalse();
        assertThat(actual.failure()).isNull();
        if (expected.successful() || !requirement.io().isInput()) assertThat(actual.matches())
                .extracting(match -> match.recipe()).containsExactly(recipe);
        else assertThat(actual.missed().failure().reason()).isEqualTo(expected.failure().reason());
    }

    private static cn.howxu.mmcr.api.capability.plan.PlanningContext testContext() {
        return new PlanningContext(1, 0);
    }

    private static void assertAutomaticIoFailure(TransferResult result, FailureReason reason) {
        assertThat(result.successful()).isFalse();
        assertThat(result.failure()).isNotNull();
        assertThat(result.failure().id()).isEqualTo(MMCR.id("auto_io"));
        assertThat(result.failure().source()).isEqualTo(MMCR.id("auto_io"));
        assertThat(result.failure().reason()).isSameAs(reason);
        assertThat(result.failure().failure().trace().frames().getFirst().phase())
                .isEqualTo(FailurePhase.CAPABILITY_COMMIT);
    }

    private static Holder.Reference<Chemical> registerChemical(String path) {
        return registerChemical(path, false);
    }

    private static Holder.Reference<Chemical> registerChemical(String path, boolean radioactive) {
        ResourceKey<Chemical> key = ResourceKey.create(MekanismAPI.CHEMICAL_REGISTRY_NAME,
                Identifier.fromNamespaceAndPath("mmcr_test", path));
        MappedRegistry<Chemical> registry = (MappedRegistry<Chemical>) MekanismAPI.CHEMICAL_REGISTRY;
        return registry.get(key).orElseGet(() -> {
            registry.unfreeze(true);
            Chemical value = new Chemical(ChemicalBuilder.builder()) {
                @Override
                public boolean isRadioactive() {
                    return radioactive;
                }
            };
            Registry.register(registry, key.identifier(), value);
            registry.freeze();
            return registry.get(key).orElseThrow();
        });
    }

    private static final class FakeChemicalPort implements LoadedMekanismBridge.ChemicalPort {
        private final IChemicalTank tank;
        private final ChemicalPortCapability nativePort;
        private final boolean radioactive;
        private final CapabilityView view;

        private FakeChemicalPort(IChemicalTank tank, cn.howxu.mmcr.util.IOType ioType) {
            this(tank, ioType, false);
        }

        private FakeChemicalPort(IChemicalTank tank, cn.howxu.mmcr.util.IOType ioType, boolean radioactive) {
            this.tank = tank;
            this.nativePort = new ChemicalPortCapability(tank, ioType);
            this.radioactive = radioactive;
            this.view = new CapabilityView() {
                @Override
                public CapabilityType type() {
                    return new CapabilityType(MekanismRecipeTypes.CHEMICAL);
                }

                @Override
                public CapabilityDirections directions() {
                    return CapabilityDirections.of(ioType);
                }
            };
        }

        @Override
        public <F extends CapabilityFacet> Optional<F> facet(Class<F> type) {
            if (type == ResourceFacet.class || type == AsyncPlanningFacet.class) return nativePort.facet(type);
            return LoadedMekanismBridge.ChemicalPort.super.facet(type);
        }

        @Override
        public IChemicalTank chemicalTank() {
            return tank;
        }

        @Override
        public boolean radioactive() {
            return radioactive;
        }

        @Override
        public CapabilityType type() {
            return view.type();
        }

        @Override
        public CapabilityDirections directions() {
            return view.directions();
        }

        @Override
        public CapabilityView view() {
            return view;
        }
    }

    private static final class FakeChemicalTank implements IChemicalTank {
        private final long capacity;
        private final ChemicalAttributeValidator attributeValidator;
        private boolean extractionAllowed = true;
        private boolean insertionAllowed = true;
        private ChemicalResource resource = ChemicalResource.EMPTY;
        private long amount;

        private FakeChemicalTank(long capacity, ChemicalAttributeValidator attributeValidator) {
            this.capacity = capacity;
            this.attributeValidator = attributeValidator;
        }

        @Override
        public LargeResourceStack<ChemicalResource> asStack() {
            return new LargeResourceStack<>(resource, amount);
        }

        @Override
        public int insert(ChemicalResource resource, int amount, TransactionContext transaction,
                          AutomationType automationType) {
            long moved = Math.min(amount, Math.max(0L, capacity - this.amount));
            if (moved <= 0L || !isValid(resource)) return 0;
            setContents(resource, this.amount + moved, transaction);
            return (int) moved;
        }

        @Override
        public int extract(ChemicalResource resource, int amount, TransactionContext transaction,
                           AutomationType automationType) {
            if (!this.resource.equals(resource)) return 0;
            long moved = Math.min(amount, this.amount);
            setContents(this.resource, this.amount - moved, transaction);
            return (int) moved;
        }

        @Override
        public long capacityAsLong(ChemicalResource resource) {
            return capacity;
        }

        @Override
        public boolean isValid(ChemicalResource resource) {
            return !resource.isEmpty();
        }

        @Override
        public boolean isCurrentValidForExtraction(AutomationType automationType) { return extractionAllowed; }

        @Override
        public boolean isValidForInsertion(ChemicalResource resource, AutomationType automationType) {
            return insertionAllowed && isValid(resource);
        }

        @Override
        public void setContents(LargeResourceStack<ChemicalResource> contents, TransactionContext transaction) {
            resource = contents.resource();
            amount = contents.amount();
        }

        @Override
        public LargeResourceStack.StackHelper<ChemicalResource> stackHelper() {
            return LargeResourceStack.CHEMICAL_HELPER;
        }

        @Override
        public ChemicalAttributeValidator getAttributeValidator() {
            return attributeValidator;
        }

        private long amount() {
            return amount;
        }
    }

    private static final class FakeHeatPort implements LoadedMekanismBridge.HeatPort {
        private final FakeHeatHandler handler;
        private final IOType ioType;
        private final CapabilityView view = new CapabilityView() {
            @Override
            public CapabilityType type() {
                return new CapabilityType(MekanismRecipeTypes.HEAT);
            }

            @Override
            public CapabilityDirections directions() {
                return CapabilityDirections.of(ioType);
            }
        };

        private FakeHeatPort(double temperature) {
            this(temperature, IOType.INPUT);
        }

        private FakeHeatPort(double temperature, IOType ioType) {
            handler = new FakeHeatHandler(temperature);
            this.ioType = ioType;
        }

        @Override
        public IHeatHandler heatHandler() {
            return handler;
        }

        @Override
        public CapabilityType type() {
            return view.type();
        }

        @Override
        public CapabilityView view() {
            return view;
        }

        @Override
        public CapabilityOperation prepare(CapabilityRequest request) {
            throw new UnsupportedOperationException();
        }

        private double temperature() {
            return handler.getTemperature();
        }

        private double handledHeat() {
            return handler.handledHeat;
        }
    }

    private static final class FakeHeatHandler implements IHeatHandler {
        private final double temperature;
        private double handledHeat;

        private FakeHeatHandler(double temperature) {
            this.temperature = temperature;
        }

        @Override
        public double getTemperature() {
            return temperature;
        }

        @Override
        public double getInverseConduction() {
            return 1D;
        }

        @Override
        public double getHeatCapacity() {
            return 1D;
        }

        @Override
        public void handleHeat(double transfer, TransactionContext transaction) {
            handledHeat += transfer;
        }
    }
}
