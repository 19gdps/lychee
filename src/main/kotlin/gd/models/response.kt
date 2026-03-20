package dev.xyze.lychee.gd.models

open class GJError(var errorCode: Int) : Exception("GJError: $errorCode")

class InvalidGJRequestException : GJError(-1)

