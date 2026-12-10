MMCREvents.client(event => {
    // Use the recipe_pool ID from the server recipe, not an individual recipe ID.
    event.setCategoryForRecipePool("mmcr_kubejs:kubejs_cracker", "small")
    event.setCategoryForRecipePool("mmcr_kubejs:kubejs_purpur_furnace", "medium")
    event.setCategoryForRecipePool("mmcr_kubejs:kubejs_blast_furnace", "big")

    // Big follows GUI scale. Omit a pool to use the player's setting (medium by default).
})
