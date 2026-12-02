package com.av123.video.data.source

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class LtxJavVideosListResponse(
    val items: List<LtxJavVideoDto> = emptyList(),
    val total: JsonPrimitive? = null,
    val totalPages: Int? = null,
    val title: String = "",
    val page: Int? = null
)

@Serializable
data class LtxJavSearchListResponse(
    val idols: List<LtxJavIdolDto> = emptyList(),
    val videos: List<LtxJavVideoDto> = emptyList()
)

@Serializable
data class LtxJavIdolsListResponse(
    val items: List<LtxJavIdolDto> = emptyList(),
    val idols: List<LtxJavIdolDto> = emptyList(),
    val total: JsonPrimitive? = null,
    val totalPages: Int? = null,
    val page: Int? = null
)

@Serializable
data class LtxJavIdolMediaResponse(
    val items: List<LtxJavVideoDto> = emptyList(),
    val total: JsonPrimitive? = null,
    val totalPages: Int? = null,
    val page: Int? = null
)

@Serializable
data class LtxJavVideoDto(
    val slug: String = "",
    val title: String = "",
    val thumbnail: String = "",
    val player: String = "",
    val dur: String = "",
    val views: JsonPrimitive? = null,
    @SerialName("views_label") val viewsLabel: String = "",
    @SerialName("published_iso") val publishedIso: String = "",
    val ago: String = "",
    @SerialName("idol_name") val idolName: String = "",
    @SerialName("user_name") val userName: String = "",
    val avatar: String = "",
    val category: String = "",
    val code: String = ""
)

@Serializable
data class LtxJavIdolDto(
    @SerialName("user_name") val userName: String = "",
    val slug: String = "",
    val name: String = "",
    @SerialName("display_name") val displayName: String = "",
    @SerialName("idol_name") val idolName: String = "",
    val avatar: String = "",
    val videos: JsonPrimitive? = null,
    @SerialName("video_count") val videoCount: JsonPrimitive? = null,
    val views: JsonPrimitive? = null,
    @SerialName("views_label") val viewsLabel: String = "",
    val alias: String = "",
    @SerialName("alias_of") val aliasOf: String = "",
    @SerialName("japanese_name") val japaneseName: String = ""
)

@Serializable
internal data class LtxJavJsFilterOptionDto(
    val slug: String = "",
    val code: String = "",
    val value: String = "",
    val name: String = "",
    val label: String = ""
) {
    fun resolvedValue(): String = slug.ifBlank { code }.ifBlank { value }.trim()
    fun resolvedLabel(): String = name.ifBlank { label }.ifBlank { resolvedValue() }.trim()
}
