package com.zarf.mail.data.remote.api

import com.zarf.mail.data.remote.model.graph.GraphFolderCollectionResponse
import com.zarf.mail.data.remote.model.graph.GraphAttachment
import com.zarf.mail.data.remote.model.graph.GraphAttachmentCollectionResponse
import com.zarf.mail.data.remote.model.graph.GraphMessage
import com.zarf.mail.data.remote.model.graph.GraphMessageCollectionResponse
import com.zarf.mail.data.remote.model.graph.GraphSendMailRequest
import com.zarf.mail.data.remote.model.graph.GraphMoveRequest
import com.zarf.mail.data.remote.model.graph.GraphUpdateRequest
import retrofit2.http.*

interface MicrosoftGraphApi {
    @GET("me/mailFolders/{folderId}/messages")
    suspend fun listMessages(
        @Path("folderId") folderId: String,
        @Header("Authorization") auth: String,
        @Header("X-Account-Email") accountEmail: String,
        @Header("Prefer") prefer: String = "outlook.body-content-type=\"html\"",
        @Query("\$top") top: Int = 20,
        @Query("\$skip") skip: Int? = null, // Graph uses skip, or nextLink (odata)
        @Query("\$filter") filter: String? = null,
        @Query("\$select") select: String? =
            "id,subject,body,bodyPreview,receivedDateTime,isRead,hasAttachments,from,toRecipients,internetMessageId,internetMessageHeaders,conversationId,flag"
    ): GraphMessageCollectionResponse
    
    // For pagination using the @odata.nextLink, we might need a generic GET Url
    @GET
    suspend fun listMessagesByUrl(
        @Url url: String,
        @Header("Authorization") auth: String,
        @Header("X-Account-Email") accountEmail: String,
        @Header("Prefer") prefer: String = "outlook.body-content-type=\"html\""
    ): GraphMessageCollectionResponse

    @GET("me/mailFolders/{folderId}/messages/delta")
    suspend fun listMessagesDelta(
        @Path("folderId") folderId: String,
        @Header("Authorization") auth: String,
        @Header("X-Account-Email") accountEmail: String,
        @Header("Prefer") prefer: String = "outlook.body-content-type=\"html\"",
        @Query("\$top") top: Int = 100,
        @Query("\$select") select: String? =
            "id,subject,body,bodyPreview,receivedDateTime,isRead,hasAttachments,from,toRecipients,internetMessageId,internetMessageHeaders,conversationId,flag"
    ): GraphMessageCollectionResponse

    @GET("me/messages/{id}")
    suspend fun getMessage(
        @Path("id") id: String,
        @Header("Authorization") auth: String,
        @Header("X-Account-Email") accountEmail: String,
        @Header("Prefer") prefer: String = "outlook.body-content-type=\"html\"",
        @Query("\$select") select: String? =
            "id,subject,body,from,toRecipients,receivedDateTime,isRead,hasAttachments,internetMessageId,internetMessageHeaders,conversationId,flag"
    ): GraphMessage

    @GET("me/messages/{id}/attachments")
    suspend fun listAttachments(
        @Path("id") id: String,
        @Header("Authorization") auth: String,
        @Header("X-Account-Email") accountEmail: String,
        @Query("\$top") top: Int = 50
    ): GraphAttachmentCollectionResponse

    @GET("me/messages/{messageId}/attachments/{attachmentId}")
    suspend fun getAttachment(
        @Path("messageId") messageId: String,
        @Path("attachmentId") attachmentId: String,
        @Header("Authorization") auth: String,
        @Header("X-Account-Email") accountEmail: String
    ): GraphAttachment

    @GET("me/mailFolders")
    suspend fun listFolders(
        @Header("Authorization") auth: String,
        @Header("X-Account-Email") accountEmail: String,
        @Query("\$top") top: Int = 50
    ): GraphFolderCollectionResponse

    @POST("me/sendMail")
    suspend fun sendMail(
        @Header("Authorization") auth: String,
        @Header("X-Account-Email") accountEmail: String,
        @Body body: GraphSendMailRequest
    )

    @POST("me/messages/{id}/move")
    suspend fun moveMessage(
        @Path("id") id: String,
        @Header("Authorization") auth: String,
        @Header("X-Account-Email") accountEmail: String,
        @Body body: GraphMoveRequest
    ): GraphMessage

    @DELETE("me/messages/{id}")
    suspend fun deleteMessage(
        @Path("id") id: String,
        @Header("Authorization") auth: String,
        @Header("X-Account-Email") accountEmail: String
    ) // 204 No Content

    @PATCH("me/messages/{id}")
    suspend fun updateMessage(
        @Path("id") id: String,
        @Header("Authorization") auth: String,
        @Header("X-Account-Email") accountEmail: String,
        @Body body: GraphUpdateRequest
    ): GraphMessage
}
