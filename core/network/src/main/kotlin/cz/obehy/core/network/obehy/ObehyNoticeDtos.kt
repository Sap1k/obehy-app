package cz.obehy.core.network.obehy

import kotlinx.serialization.Serializable

@Serializable
data class ObehyNoticeAnswer(
    val notice: ObehyNotice? = null,
)

/** A message for those whose build is too old for something. */
@Serializable
data class ObehyNotice(
    val id: String,
    val title: Label,
    val text: Label,
)
