ServerEvents.recipes(event => {
    const api = MMCR.getAPI()
    const recipe = () => event.custom({
        type: 'mmcr:machine_recipe', recipe_pool: 'mmcr_test:identifier_other_pool', tick_time: 20,
        requirements: [{type: 'minecraft:item', item: {item: 'minecraft:iron_ingot'}, count: 1}]
    })
    recipe().dimensionRequirement('minecraft:overworld')
        .biomeRequirement(['minecraft:desert', '#c:is_hot'], true)
        .positionRequirement({y: '[4,)'})
        .weatherRequirement(['rain', 'thunder'])
        .timeRequirement(['[18000,24000]', '[0,6000]'])
        .id('mmcr_test:environment_builder')
    recipe().addRequirement(api.dimensionRequirement('minecraft:overworld'))
        .addRequirement(api.biomeRequirement(['minecraft:desert', '#c:is_hot'], true))
        .addRequirement(api.positionRequirement({y: '[4,)'}))
        .addRequirement(api.weatherRequirement(['rain', 'thunder']))
        .addRequirement(api.timeRequirement(['[18000,24000]', '[0,6000]']))
        .id('mmcr_test:environment_factory')
    recipe().requirements([api.timeRequirement('[0,6000]')]).id('mmcr_test:environment_replace')
})
