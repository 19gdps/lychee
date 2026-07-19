package dev.xyze.lychee.api.models

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
data class Paginated<T>(
    val items: List<T>,
    val count: Int,
)

// yes this has to be sealed, or otherwise it breaks. i forgot
@Serializable
sealed class ApiError

@Serializable(with = ApiResponseSerializer::class)
sealed class ApiResponse<out T> {
    abstract val success: Boolean
}

@Serializable
data class SuccessResponse<T> (
    val data: T,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault
    override val success: Boolean = true,
) : ApiResponse<T>()

@Serializable
data class FailureResponse (
    val error: ApiError,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault
    override val success: Boolean = false,
) : ApiResponse<Nothing>()

object ApiResponseSerializer : JsonContentPolymorphicSerializer<ApiResponse<*>>(ApiResponse::class) {
    override fun selectDeserializer(element: JsonElement): DeserializationStrategy<ApiResponse<*>> {
        val jsonObject = element.jsonObject
        return if (jsonObject["success"]?.jsonPrimitive?.boolean == true) {
            SuccessResponse.serializer(JsonElement.serializer())
        } else {
            FailureResponse.serializer()
        }
    }
}

// some base errors to use

@Serializable
@SerialName("invalid_request")
class ApiInvalidRequestError : ApiError()

@Serializable
@SerialName("invalid_credentials")
class ApiInvalidCredentialsError : ApiError()

@Serializable
@SerialName("activation_required")
class ApiActivationRequiredError : ApiError()

@Serializable
@SerialName("unauthorized")
class ApiUnauthorizedError : ApiError()

@Serializable
@SerialName("ratelimited")
class ApiRatelimitedError : ApiError()

@Serializable
@SerialName("not_found")
class ApiNotFoundError : ApiError()

@Serializable
@SerialName("server_error")
class ApiInternalServerError(val cause: String? = null) : ApiError()

