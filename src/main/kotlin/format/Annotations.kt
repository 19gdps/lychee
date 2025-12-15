package dev.xyze.lychee.format

import kotlinx.serialization.SerialInfo
import kotlinx.serialization.ExperimentalSerializationApi

/**
 * Defines the index for a value. Subsequent values are based on this index.
 */
@ExperimentalSerializationApi
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
annotation class GJIndex(val value: Int)

/**
 * Defines the separator used when encoding/decoding a class. This value will be stripped during encoding.
 */
@ExperimentalSerializationApi
@SerialInfo
@Target(AnnotationTarget.CLASS)
annotation class GJSeparator(val value: String)
