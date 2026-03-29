package com.zarf.mail.data.remote.model.gmail

import com.google.gson.annotations.SerializedName

data class GmailMessageListResponse(
    val messages: List<GmailMessageSummary>?,
    val nextPageToken: String?,
    val resultSizeEstimate: Int?
)

data class GmailMessageSummary(
    val id: String,
    val threadId: String
)

data class GmailMessage(
    val id: String,
    val threadId: String?,
    val labelIds: List<String>?,
    val snippet: String?,
    val historyId: String?,
    @SerializedName("internalDate") val internalDate: String?,
    val payload: GmailMessagePart?
)

data class GmailMessagePart(
    val partId: String?,
    val mimeType: String?,
    val filename: String?,
    val headers: List<GmailHeader>?,
    val body: GmailMessageBody?,
    val parts: List<GmailMessagePart>?
)

data class GmailHeader(val name: String, val value: String)

data class GmailMessageBody(
    val size: Int?,
    val data: String?,
    val attachmentId: String?
)

data class GmailAttachmentDataResponse(
    val attachmentId: String?,
    val size: Int?,
    val data: String?
)

data class GmailLabelListResponse(val labels: List<GmailLabel>?)

data class GmailLabel(
    val id: String,
    val name: String,
    val type: String // system or user
)

data class GmailMessageRequest(val raw: String)

data class GmailModifyRequest(
    val addLabelIds: List<String>? = null,
    val removeLabelIds: List<String>? = null
)

data class GmailHistoryListResponse(
    val history: List<GmailHistory>?,
    val nextPageToken: String?,
    val historyId: String?
)

data class GmailHistory(
    val id: String?,
    val messagesAdded: List<GmailHistoryAdded>?,
    val labelsAdded: List<GmailHistoryLabelChange>?,
    val labelsRemoved: List<GmailHistoryLabelChange>?,
    val messagesDeleted: List<GmailHistoryDeleted>?,
    val messages: List<GmailMessageSummary>?
)

data class GmailHistoryAdded(
    val message: GmailMessageSummary?
)

data class GmailHistoryLabelChange(
    val message: GmailMessageSummary?
)

data class GmailHistoryDeleted(
    val message: GmailMessageSummary?
)
