package com.arch.util

import java.io.File
import java.io.FileInputStream
import java.util.Properties

/**
 * Reads local.properties file for configuration
 */
object PropertiesReader {
    private val properties = Properties()
    private var initialized = false
    
    fun init(projectDir: File = File(".")) {
        if (initialized) return
        
        val localProps = projectDir.resolve("local.properties")
        if (localProps.exists()) {
            FileInputStream(localProps).use { stream ->
                properties.load(stream)
            }
        }
        initialized = true
    }
    
    fun get(key: String, default: String = ""): String {
        if (!initialized) init()
        return properties.getProperty(key, default)
    }
    
    fun getBoolean(key: String, default: Boolean = false): Boolean {
        return get(key, default.toString()).toBoolean()
    }
    
    fun getInt(key: String, default: Int = 0): Int {
        return get(key, default.toString()).toIntOrNull() ?: default
    }
    
    fun getFloat(key: String, default: Float = 0f): Float {
        return get(key, default.toString()).toFloatOrNull() ?: default
    }
}