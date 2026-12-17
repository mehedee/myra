package com.mehedee.myra.tv.data

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json

@OptIn(ExperimentalSerializationApi::class)
internal val dataJson = Json {
  ignoreUnknownKeys = true
  explicitNulls = false
}
