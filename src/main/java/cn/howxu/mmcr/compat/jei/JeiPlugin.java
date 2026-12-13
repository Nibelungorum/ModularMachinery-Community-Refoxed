package cn.howxu.mmcr.compat.jei;

import cn.howxu.mmcr.MMCR;
import cn.howxu.mmcr.compat.ae2lt.client.LightningJeiDisplay;
import cn.howxu.mmcr.compat.mekanism.loaded.jei.ChemicalJeiAdapter;
import net.neoforged.fml.ModList;
import cn.howxu.mmcr.api.machine.MachineRegistry;
import cn.howxu.mmcr.api.machine.MachineDefinitions;
import cn.howxu.mmcr.publicapi.event.RegisterJeiRecipeInformationEvent;
import cn.howxu.mmcr.publicapi.event.RegisterJeiWorkstationsEvent;
import cn.howxu.mmcr.internal.api.facade.client.ClientRegistrationAdapters;
import cn.howxu.mmcr.api.jei.JeiWorkstationRegistration;
import cn.howxu.mmcr.compat.jei.screen.JeiScreenHandlers;
import cn.howxu.mmcr.compat.jei.recipe.EnvironmentRecipeLine;
import net.neoforged.neoforge.client.event.ClientResourceLoadFinishedEvent;
import net.neoforged.neoforge.event.TagsUpdatedEvent;
import cn.howxu.mmcr.internal.client.JeiRecipeLayouts;
import cn.howxu.mmcr.internal.client.JeiWorkstationRegistry;
import cn.howxu.mmcr.internal.client.RecipeInformationRegistry;
import cn.howxu.mmcr.registry.ModBlocks;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.recipe.types.IRecipeType;
import mezz.jei.api.registration.IRecipeCatalystRegistration;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import mezz.jei.api.registration.IRecipeTransferRegistration;
import mezz.jei.api.registration.IGuiHandlerRegistration;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.common.NeoForge;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * JEI plugin entrypoint for MMCR.
 *
 * @author howxu <dev@howxu.cn>
 */
@mezz.jei.api.JeiPlugin
public final class JeiPlugin implements IModPlugin {
    static {
        NeoForge.EVENT_BUS.addListener((TagsUpdatedEvent.ClientPacketReceived event) -> EnvironmentRecipeLine.tagsUpdated());
        NeoForge.EVENT_BUS.addListener((ClientResourceLoadFinishedEvent event) -> EnvironmentRecipeLine.resourcesReloaded());
    }


    @Override
    public Identifier getPluginUid() {
        return MMCR.id("jei");
    }

    @Override
    public void registerCategories(IRecipeCategoryRegistration registration) {
        RegisterJeiRecipeInformationEvent event = new RegisterJeiRecipeInformationEvent();
        NeoForge.EVENT_BUS.post(event);
        ClientRegistrationAdapters.freeze(event);
        RecipeInformationRegistry.replacePublic(ClientRegistrationAdapters.coreEntries(event));
        JeiIngredientAdapterRegistry.registerBuiltIns();
        if (ModList.get().isLoaded("ae2lt")) LightningJeiDisplay.register();
        if (ModList.get().isLoaded("mekanism")) {
            JeiIngredientAdapterRegistry.register(ChemicalJeiAdapter.INSTANCE);
        }
        var guiHelper = registration.getJeiHelpers().getGuiHelper();
        registration.addRecipeCategories(new MachineStructureCategory(guiHelper,
                registration.getJeiHelpers().getIngredientManager()));
        JeiRecipeLayouts.collect();
        Map<Identifier, List<Identifier>> machinesByPool = machineIdsByPool();
        JeiRuntimeReloader.markRegisteredRecipePoolCategories(machinesByPool.keySet());
        machinesByPool.forEach((poolId, machineIds) -> registration.addRecipeCategories(
                new MachineRecipeCategory(guiHelper, poolId, machineIds.getFirst(), registration.getJeiHelpers().getIngredientManager())));
    }

    @Override
    public void onRuntimeAvailable(IJeiRuntime runtime) {
        JeiRuntimeReloader.setRuntime(runtime);
    }

    @Override
    public void onRuntimeUnavailable() {
        JeiRuntimeReloader.setRuntime(null);
    }

    @Override
    public void registerRecipes(IRecipeRegistration registration) {
        List<MachineStructureDisplay> structures = MachineRegistry.getAll().values().stream()
                .map(MachineStructureDisplay::from)
                .toList();
        JeiRuntimeReloader.captureInitialStructures(structures);
        registration.addRecipes(JeiMachineRecipeTypes.STRUCTURE, structures);
        var displaysByPool = MachineRecipeDisplays.byPool();
        Set<Identifier> poolIds = machineIdsByPool().keySet();
        Map<Identifier, List<MachineRecipeDisplay>> registeredDisplays = displaysByPool.entrySet().stream()
                .filter(entry -> poolIds.contains(entry.getKey()))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue,
                        (first, ignored) -> first, LinkedHashMap::new));
        JeiRuntimeReloader.captureInitialDisplays(registeredDisplays);
        displaysByPool.forEach((poolId, displays) -> {
            if (!poolIds.contains(poolId)) {
                displays.forEach(display -> MMCR.LOG.warn("Skipping JEI recipe {} for unknown recipe pool {}", display.recipeId(), poolId));
            }
        });
        poolIds.forEach(poolId -> registration.addRecipes(
                JeiMachineRecipeTypes.forPool(poolId),
                displaysByPool.getOrDefault(poolId, List.of())));
    }

    @Override
    public void registerRecipeCatalysts(IRecipeCatalystRegistration registration) {
        Map<Identifier, List<Identifier>> machinesByPool = machineIdsByPool();
        Map<IRecipeType<?>, List<ItemStack>> workstations = new LinkedHashMap<>();
        machinesByPool.forEach((poolId, machineIds) -> machineIds.forEach(machineId ->
                addWorkstation(workstations, JeiMachineRecipeTypes.forPool(poolId), controllerFor(machineId))));

        RegisterJeiWorkstationsEvent event = new RegisterJeiWorkstationsEvent();
        NeoForge.EVENT_BUS.post(event);
        ClientRegistrationAdapters.freeze(event);
        List<JeiWorkstationRegistration> manualEntries = new ArrayList<>(ClientRegistrationAdapters.coreEntries(event));
        manualEntries.addAll(JeiWorkstationRegistry.kubeJSEntries());

        manualEntries.forEach(entry -> {
            switch (entry) {
                case JeiWorkstationRegistration.RecipePoolItem poolItem -> {
                    if (!machinesByPool.containsKey(poolItem.recipePoolId())) {
                        MMCR.LOG.warn("Skipping JEI workstation {} for unknown recipe pool {}",
                                poolItem.itemId(), poolItem.recipePoolId());
                    } else if (!BuiltInRegistries.ITEM.containsKey(poolItem.itemId())) {
                        MMCR.LOG.warn("Skipping unknown JEI workstation item {}", poolItem.itemId());
                    } else {
                        ItemStack workstation = new ItemStack(BuiltInRegistries.ITEM.getValue(poolItem.itemId()));
                        if (workstation.isEmpty()) {
                            MMCR.LOG.warn("Skipping empty JEI workstation item {} for recipe pool {}",
                                    poolItem.itemId(), poolItem.recipePoolId());
                        } else {
                            addWorkstation(workstations, JeiMachineRecipeTypes.forPool(poolItem.recipePoolId()),
                                    workstation);
                        }
                    }
                }
                case JeiWorkstationRegistration.RecipePoolStack poolStack -> {
                    if (!machinesByPool.containsKey(poolStack.recipePoolId())) {
                        MMCR.LOG.warn("Skipping JEI workstation for unknown recipe pool {}", poolStack.recipePoolId());
                    } else {
                        addWorkstation(workstations, JeiMachineRecipeTypes.forPool(poolStack.recipePoolId()),
                                poolStack.workstation());
                    }
                }
                case JeiWorkstationRegistration.Machine machine -> {
                    if (!ModBlocks.hasControllerFor(machine.machineId())) {
                        MMCR.LOG.warn("Skipping JEI workstation for unknown machine {}", machine.machineId());
                        return;
                    }
                    registration.getJeiHelpers().getRecipeType(machine.recipeTypeId()).ifPresentOrElse(
                            recipeType -> addWorkstation(workstations, recipeType, controllerFor(machine.machineId())),
                            () -> MMCR.LOG.warn("Skipping machine {} workstation for unknown JEI recipe type {}",
                                    machine.machineId(), machine.recipeTypeId()));
                }
            }
        });

        workstations.forEach((recipeType, stacks) ->
                registration.addCraftingStation(recipeType, stacks.toArray(ItemStack[]::new)));
    }

    @Override
    public void registerRecipeTransferHandlers(IRecipeTransferRegistration registration) {
        var helper = registration.getTransferHelper();
        machineIdsByPool().keySet().forEach(poolId -> {
            var type = JeiMachineRecipeTypes.forPool(poolId);
            registration.addRecipeTransferHandler(new MachineRecipeTransferHandler(helper, type,
                    registration.getJeiHelpers().getIngredientManager()), type);
        });
    }

    @Override
    public void registerGuiHandlers(IGuiHandlerRegistration registration) {
        JeiScreenHandlers.register(registration);
    }

    static Set<Identifier> machineIds() {
        Set<Identifier> ids = new LinkedHashSet<>(MachineRegistry.getAll().keySet());
        ids.addAll(MachineDefinitions.effectiveSnapshot().keySet());
        return ids;
    }

    static Map<Identifier, List<Identifier>> machineIdsByPool() {
        Map<Identifier, List<Identifier>> machinesByPool = new LinkedHashMap<>();
        machineIds().stream().sorted().forEach(machineId ->
                MachineRegistry.recipePoolsForMachine(machineId).forEach(poolId ->
                        machinesByPool.computeIfAbsent(poolId, ignored -> new java.util.ArrayList<>()).add(machineId)));
        machinesByPool.replaceAll((ignored, machineIds) -> List.copyOf(machineIds));
        return machinesByPool;
    }

    private static ItemStack controllerFor(Identifier machineId) {
        return new ItemStack(ModBlocks.controllerFor(machineId).get());
    }

    private static void addWorkstation(Map<IRecipeType<?>, List<ItemStack>> workstations,
                                       IRecipeType<?> recipeType, ItemStack workstation) {
        List<ItemStack> stacks = workstations.computeIfAbsent(recipeType, ignored -> new ArrayList<>());
        if (stacks.stream().noneMatch(existing -> ItemStack.isSameItemSameComponents(existing, workstation))) {
            stacks.add(workstation.copyWithCount(1));
        }
    }

}
