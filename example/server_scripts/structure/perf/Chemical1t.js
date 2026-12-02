MMCREvents.server(event => {
    if (!Platform.isLoaded('appmek') || !Platform.isLoaded('appflux') ||
        !Platform.isLoaded('ae2') || !Platform.isLoaded('mekanism')) return

    const api = event.getAPI()
    event.createStructure('mmcr_kubejs:perf_chemical_1t')
        .pattern(['XXX', 'XXX', 'XXX'])
        .pattern(['ICR', 'X X', 'PFE'])
        .pattern(['XXX', 'XXX', 'XXX'])
        .set('X', api.block('minecraft:iron_block'))
        .set('I', api.block('mmcr:ae2_me_stocking_input_interface'))
        .set('R', api.block('mmcr:ae2_me_pattern_interface'))
        .set('E', api.block('mmcr:appflux_me_flux_output_interface'))
        .set('P', api.block('mmcr:parallel_controller_elite'))
        .set('F', api.block('mmcr:factory_controller'))
        .controller('C').build()
})
