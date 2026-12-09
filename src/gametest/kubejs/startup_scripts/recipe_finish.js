MMCREvents.startup(event => {
    event.createMachine('mmcr_test:finish_callback')
        .recipeBehavior(behavior => behavior.beforeFinish(ctx => {
            const storage = ctx.machineContext().dataStorage()
            const output = ctx.outputs().get(0)
            storage.set('finish_marker', storage.contains('finish_marker') ? 'repeated' : 'once')
            if (output.stack().getCount() !== 1) throw new Error('Expected the per-craft output')
            output.stack().grow(2)
        })).register()
})
