package com.pistacium.modcheck.util

import kotlinx.serialization.Serializable
import java.nio.file.*

@Serializable
data class Config(val filepath: String, val language: String? = null) {
    fun getDirectory(): Path? = filepath.takeIf { it.isNotBlank() }?.let { Paths.get(it) }
}
