package com.moreader

fun createPluginScreenRegistry(): PluginScreenRegistry = PluginScreenRegistry().apply {
    register(
        routeId = "opds",
        menuTitleKey = "menu_opds",
        titleResId = R.string.menu_opds
    ) { ctx ->
        OpdsScreen(ctx)
    }
}
