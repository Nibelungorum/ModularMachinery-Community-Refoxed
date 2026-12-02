ServerEvents.recipes(event => {
    if (!Platform.isLoaded('appmek') || !Platform.isLoaded('appflux') ||
        !Platform.isLoaded('ae2') || !Platform.isLoaded('mekanism')) return

    event.custom({
        type: 'mmcr:machine_recipe', recipe_pool: 'mmcr_kubejs:perf_chemical_1t',
        tick_time: 1, max_threads: 1, parallelized: true,
        requirements: [
            { type: 'mekanism:chemical', io: 'input', kind: 'chemical', id: 'mekanism:oxygen', amount: 1 },
            { type: 'mekanism:chemical', io: 'output', kind: 'chemical', id: 'mekanism:hydrogen', amount: 1 },
            { type: 'neoforge:energy', io: 'output', fe_per_tick: 1 }
        ]
    }).id('mmcr_kubejs:perf_chemical_1t/oxygen_to_hydrogen')
})
