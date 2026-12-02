MMCREvents.startup(event => {
    if (!Platform.isLoaded('appmek') || !Platform.isLoaded('appflux') ||
        !Platform.isLoaded('ae2') || !Platform.isLoaded('mekanism')) return

    event.createMachine('mmcr_kubejs:perf_chemical_1t')
        .displayNameKey('machine.mmcr_kubejs.perf_chemical_1t')
        .recipePool('mmcr_kubejs:perf_chemical_1t')
        .appearance('minecraft:iron_block')
        .allowMultithreading().factoryThreads(1)
        .allowParallelism().maxParallelAmount(1024)
        .register()
})
