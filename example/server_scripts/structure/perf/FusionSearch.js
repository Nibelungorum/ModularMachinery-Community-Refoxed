MMCREvents.server(event => {
    const api = event.getAPI()
    // Keep the original shell and port positions. For all three runs use iron coils,
    // a factory controller, an energy input and an item output with room for the products.
    event.createStructure('mmcr_kubejs:perf_fusion')
        .pattern(['XXX', 'AAA', 'AAA', 'XXX'])
        .pattern(['XXX', 'A A', 'A A', 'XXX'])
        .pattern(['XCX', 'AAA', 'AAA', 'XXX'])
        .set('X', api.anyOf(api.block('minecraft:smooth_quartz'), api.anyOfItemPorts(),
            api.parallelControllers(), api.factoryController(), api.anyOfEnergyPorts(), api.anyOfUpgradeBus()))
        .set('A', api.levelSlot('mmcr_kubejs:perf_fusion_coil'))
        .controller('C').build()
})
