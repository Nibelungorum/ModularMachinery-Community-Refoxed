MMCREvents.startup(event => {

    const m1 = event
        .createMachine("mmcr_kubejs:environment_1")
        .displayNameKey("machine.mmcr_kubejs.environment_1")
        .recipePool("mmcr_kubejs:environment_1")
        .appearance("minecraft:bricks")

    m1.register()

    const m2 = event
        .createMachine("mmcr_kubejs:environment_2")
        .displayNameKey("machine.mmcr_kubejs.environment_2")
        .recipePool("mmcr_kubejs:environment_2")
        .appearance("minecraft:bricks")

    m2.register()
})
