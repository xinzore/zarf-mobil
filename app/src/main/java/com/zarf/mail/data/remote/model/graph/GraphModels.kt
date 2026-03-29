package com.zarf.mail.data.remote.model.graph

import com.google.gson.annotations.SerializedName

data class GraphMessageCollectionResponse(
    @SerializedName("@odata.nextLink") val nextLink: String?,
    @SerializedName("@odata.deltaLink") val deltaLink: String?,
    val value: List<GraphMessage>?
)

data class GraphMessage(
    val id: String,
    val subject: String?,
    val bodyPreview: String?,
    val body: GraphBody?,
    val from: GraphRecipient?,
    val toRecipients: List<GraphRecipient>?,
    val receivedDateTime: String?, // ISO 8601
    val isRead: Boolean?,
    val hasAttachments: Boolean?,
    val webLink: String?,
    val internetMessageId: String?,
    val internetMessageHeaders: List<GraphInternetMessageHeader>?,
    val conversationId: String?,
    val flag: GraphFlag?,
    @SerializedName("@removed") val removed: GraphRemoved?
)

data class GraphRemoved(
    val reason: String?
)

data class GraphBody(
    val content: String?,
    val contentType: String? // "html" or "text"
)

data class GraphRecipient(
    val emailAddress: GraphEmailAddress?
)

data class GraphEmailAddress(
    val name: String?,
    val address: String?
)

data class GraphFolderCollectionResponse(
    val value: List<GraphFolder>?
)

data class GraphAttachmentCollectionResponse(
    val value: List<GraphAttachment>?
)

data class GraphAttachment(
    val id: String?,
    val name: String?,
    val contentType: String?,
    val size: Int?,
    val contentBytes: String?,
    val isInline: Boolean?,
    val contentId: String?,
    @SerializedName("@odata.type") val odataType: String?
)

data class GraphFolder(
    val id: String,
    val displayName: String,
    val totalItemCount: Int?,
    val unreadItemCount: Int?
)

data class GraphSendMailRequest(
    val message: GraphMessageInput,
    val saveToSentItems: Boolean = true
)

data class GraphMessageInput(
    val subject: String,
    val body: GraphBody,
    val toRecipients: List<GraphRecipient>,
    val ccRecipients: List<GraphRecipient>? = null,
    val bccRecipients: List<GraphRecipient>? = null,
    val attachments: List<GraphFileAttachment>? = null,
    val internetMessageHeaders: List<GraphInternetMessageHeader>? = null
)

data class GraphMoveRequest(val destinationId: String)
data class GraphUpdateRequest(
    val isRead: Boolean? = null,
    val flag: GraphFlag? = null
)
data class GraphFlag(val flagStatus: String) // "flagged" or "notFlagged"

data class GraphInternetMessageHeader(
    val name: String,
    val value: String
)

data class GraphFileAttachment(
    @SerializedName("@odata.type")
    val odataType: String = "#microsoft.graph.fileAttachment",
    val name: String,
    val contentType: String,
    val contentBytes: String
)
