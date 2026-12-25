package com.moreader.core

interface ReaderPlugin {
    val id: String
    val name: String
    val version: String

    fun onLoad(context: PluginContext)
    fun onUnload() {}
}
