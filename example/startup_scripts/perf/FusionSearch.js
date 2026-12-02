MMCREvents.startup(event => {
    const machine = 'mmcr_kubejs:perf_fusion'
    event.createMachine(machine)
        .displayNameKey('machine.mmcr_kubejs.perf_fusion')
        .recipePool(machine)
        .appearance('minecraft:smooth_quartz')
        // 1024 factory lanes, not 1024 operations per lane. The original machine limit is unknown.
        .allowMultithreading().factoryThreads(1024)
        .allowParallelism().maxParallelAmount(1024)
        .register()

    const coil = 'mmcr_kubejs:perf_fusion_coil'
    event.createLevelType(coil).displayNameKey('level.mmcr_kubejs.perf_fusion_coil').register()
    const blocks = ['iron_block', 'gold_block', 'diamond_block', 'netherite_block']
    blocks.forEach((block, tier) => {
        event.createLevel(coil + '_' + tier).type(coil).priority(tier).state('minecraft:' + block).register()
    })
})
