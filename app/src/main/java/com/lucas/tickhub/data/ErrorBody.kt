package com.lucas.tickhub.data

/**
 * GitHub error response body. Lives in `data` so the R8 keep rule
 * `-keep class com.lucas.tickhub.data.** { *; }` also covers its generated
 * serializer on the error path.
 */
@kotlinx.serialization.Serializable
data class ErrorBody(val message: String? = null)
