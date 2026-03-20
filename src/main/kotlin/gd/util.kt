package dev.xyze.lychee.gd

import dev.xyze.lychee.gd.models.InvalidGJRequestException

fun <T> assertGJNonNull(value: T?) : T = value ?: throw InvalidGJRequestException()

