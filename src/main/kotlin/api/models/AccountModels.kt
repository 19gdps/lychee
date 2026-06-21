package dev.xyze.lychee.api.models

import dev.xyze.lychee.managers.AccountsManager.RegistrationResult
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@Serializable
data class ApiDevice(
    @OptIn(ExperimentalUuidApi::class)
    val id: Uuid,
    val originIp: String,
    val created: Instant,
    val device: String? = null,
)

@Serializable
data class ApiMinimalAccountPair(
    val username: String,
    val id: Int,
)

@Serializable
data class ApiMinimalAccount(
    val username: String,
    val id: Int,
    val userId: Int?,
    val created: Instant,
)

@Serializable
@SerialName("invalid_registration")
data class ApiInvalidRegistrationError(val errorCode: RegistrationResult) : ApiError()

@Serializable
@SerialName("invalid_email")
class ApiInvalidEmailError : ApiError()