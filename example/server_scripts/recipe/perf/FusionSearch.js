ServerEvents.recipes(event => {
    event.shaped('mmcr:perf_fusion_controller', ['BDB', 'CAC', 'BDB'], {
        A: 'minecraft:ender_eye', B: 'minecraft:diamond', C: 'minecraft:nether_star', D: 'mmcr:basic_casing'
    }).id('mmcr_kubejs:perf_fusion/controller')

    const pool = 'mmcr_kubejs:perf_fusion'
    const materials = ['iron_ingot', 'gold_ingot', 'copper_ingot', 'redstone',
        'lapis_lazuli', 'quartz', 'coal', 'amethyst_shard']

    function input(material, count) {
        return { type: 'minecraft:item', io: 'input', item: { item: 'minecraft:' + material }, count: count }
    }
    function recipe(id, tier, requirements, output) {
        requirements.push({ type: 'neoforge:energy', io: 'input', fe_per_tick: 1 })
        requirements.push({ type: 'mmcr:level', io: 'input', level_type: 'mmcr_kubejs:perf_fusion_coil',
            level: 'mmcr_kubejs:perf_fusion_coil_' + tier })
        requirements.push({ type: 'minecraft:item', io: 'output', stack: { id: 'minecraft:' + output, count: 1 } })
        event.custom({ type: 'mmcr:machine_recipe', recipe_pool: pool, tick_time: 20,
            parallelized: true, max_threads: 65535, requirements: requirements }).id(pool + '/' + id)
    }

    // On iron coils only this recipe runs. AE2 processing pattern: one of EACH material -> one echo shard.
    // On a fresh copy for each run: /mmcr searchtrace X Y Z small | bulk | pattern (controller coordinates).
    // small/bulk: load 64 / 100000 of EACH into mmcr:extended_item_input_bus_ultimate.
    // pattern: replace that input with mmcr:ae2_me_pattern_interface and actually order echo shards.
    // Keep power, output space, factory lanes and the parallel controller setting identical.
    recipe('echo_shard', 0, materials.map(material => input(material, 1)), 'echo_shard')

    // Synthetic stand-ins for converted DE recipes. Repeated item requirements represent separate
    // injectors. Larger candidates sort before the target; their higher coil gate keeps it craftable.
    for (var start = 0; start < materials.length; start++) {
        for (var slots = 4; slots <= 11; slots++) {
            var inputs = []
            for (var i = 0; i < slots; i++) {
                inputs.push(input(materials[(start + i) % materials.length], i === 0 ? 2 : 1))
            }
            recipe('injectors_' + slots + '_' + start, 1 + start % 3, inputs, 'glowstone_dust')
        }
    }
})
