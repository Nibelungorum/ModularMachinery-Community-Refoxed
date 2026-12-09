MMCREvents.server(event => {
    const api = event.getAPI()
    event.createStructure('mmcr_test:finish_callback').pattern('ICOD')
        .set('I', api.block('mmcr:item_input_bus')).set('O', api.block('mmcr:item_output_bus'))
        .set('D', api.block('mmcr:data_storage')).controller('C').build()
})
