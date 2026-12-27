package com.av123.video.data.tpdb

import androidx.compose.runtime.Immutable
import java.io.IOException

/**
 * TPDB 创作者候选资料（已清洗并完成英制→公制单位换算）。
 * 所有字段均遵循「无内容为空串/空列表，不为占位虚构值」。
 */
@Immutable
data class TpdbPerformerCandidate(
    val id: String,
    val slug: String = "",
    val name: String,
    val japaneseName: String = "",
    val avatarUrl: String = "",
    val birthday: String = "",
    val age: String = "",
    val height: String = "",
    val measurements: String = "",
    val cup: String = "",
    val debut: String = "",
    val nationality: String = "",
    val aliases: List<String> = emptyList(),
    val bio: String = "",
    val gender: String = ""
) {
    /** 用于候选列表展示的紧凑摘要行（仅拼接非空维度；生日与周岁并列展示） */
    val summaryLine: String
        get() {
            val birthAge = when {
                birthday.isNotBlank() && age.isNotBlank() -> "$birthday ($age)"
                birthday.isNotBlank() -> birthday
                age.isNotBlank() -> age
                else -> null
            }
            return listOf(
                nationality.takeIf { it.isNotBlank() },
                birthAge,
                height.takeIf { it.isNotBlank() },
                measurements.takeIf { it.isNotBlank() },
                cup.takeIf { it.isNotBlank() },
                debut.takeIf { it.isNotBlank() }?.let { "${it}出道" }
            ).filterNotNull().joinToString(" · ")
        }
}

/** 创作者性别归类（供 Guru 创作者排序与进度条头像防闪使用） */
enum class TpdbGender {
    NON_MALE,
    MALE,
    UNKNOWN
}

/** 将 TPDB 原始 gender/sex 文本归一化为排序分类 */
fun classifyTpdbGender(rawGender: String): TpdbGender {
    val clean = rawGender.trim().lowercase()
    if (clean.isBlank()) return TpdbGender.UNKNOWN
    return when {
        clean == "male" || clean == "man" || clean == "m" || clean == "boy" || clean == "guy" ->
            TpdbGender.MALE
        clean.contains("trans") ||
            clean.contains("female") ||
            clean.contains("woman") ||
            clean.contains("non-binary") ||
            clean.contains("nonbinary") ||
            clean == "f" ||
            clean == "girl" -> TpdbGender.NON_MALE
        clean.contains("male") -> TpdbGender.MALE
        else -> TpdbGender.UNKNOWN
    }
}

/** 带限流响应头的 TPDB 搜索结果 */
data class TpdbSearchResult(
    val candidates: List<TpdbPerformerCandidate>,
    val rateLimitRemaining: Int? = null,
    val retryAfterSeconds: Long? = null
)

/** TPDB 接口异常归一化 */
sealed class TpdbApiException(
    val statusCode: Int?,
    override val message: String,
    cause: Throwable? = null
) : IOException(message, cause) {
    class Unauthorized(code: Int, message: String = "TPDB API Token 无效或已过期，请核对设置") :
        TpdbApiException(code, message)

    class RateLimited(
        code: Int,
        val retryAfterSeconds: Long? = null,
        message: String = "TPDB 请求过于频繁，请稍后再试"
    ) : TpdbApiException(code, message)

    class HttpError(code: Int, message: String = "TPDB 请求失败（HTTP $code）") :
        TpdbApiException(code, message)

    class NetworkError(cause: Throwable, message: String = "TPDB 网络请求失败：${cause.message ?: "请检查网络"}") :
        TpdbApiException(null, message, cause)
}
