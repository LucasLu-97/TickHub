package com.luxxcas.tickhub.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Plain holiday DTOs — no network/DataStore logic lives here. */
@Serializable
data class HolidayDay(
    val name: String,
    val date: String,
    @SerialName("isOffDay") val isOffDay: Boolean
)

@Serializable
data class HolidayYearData(
    val year: Int,
    val days: List<HolidayDay>
)
