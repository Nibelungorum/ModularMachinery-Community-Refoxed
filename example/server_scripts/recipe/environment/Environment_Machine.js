// Load startup_scripts/environment/Environment_Machine.js. Try the two machines in the Overworld plains at Y >= 64.
// Run /time set 4000, then switch between /weather clear and /weather rain.
ServerEvents.recipes(event => {
    event.custom({
        type: 'mmcr:machine_recipe',
        recipe_pool: 'mmcr_kubejs:environment_1',
        tick_time: 100,
        requirements: [
            {
                type: 'minecraft:item',
                io: 'input',
                item: { item: 'minecraft:dirt' },
                count: 1
            },
            {
                type: 'minecraft:item',
                io: 'output',
                stack: {
                    id: 'minecraft:coarse_dirt',
                    count: 1
                }
            },
            {
                type: 'minecraft:dimension',
                dimensions: ['minecraft:overworld']
            },
            {
                type: 'minecraft:biome',
                biomes: ['minecraft:desert', '#minecraft:is_ocean'],
                blacklist: true
            },
            {
                type: 'minecraft:position',
                y: '[64,)'
            },
            {
                type: 'minecraft:weather',
                weather: ['clear']
            },
            {
                type: 'minecraft:time',
                time: ['[18000,24000]', '[0,6000]'] // 00:00–12:00, split at tick 0 (06:00).
            }
        ]
    }).id('mmcr_kubejs:environment/dry_dirt')

    event.custom({
        type: 'mmcr:machine_recipe',
        recipe_pool: 'mmcr_kubejs:environment_2',
        tick_time: 100,
        requirements: [
            {
                type: 'minecraft:item',
                io: 'input',
                item: { item: 'minecraft:dirt' },
                count: 1
            },
            {
                type: 'minecraft:item',
                io: 'output',
                stack: {
                    id: 'minecraft:mud',
                    count: 1
                }
            },
            {
                type: 'minecraft:dimension',
                dimensions: ['minecraft:overworld']
            },
            {
                type: 'minecraft:weather',
                weather: ['rain', 'thunder']
            },
            {
                type: 'minecraft:time',
                time: ['[3000,6000]', '[8000,9000]'] // 09:00–12:00 or 14:00–15:00.
            }
        ]
    }).id('mmcr_kubejs:environment/wet_dirt')
})
