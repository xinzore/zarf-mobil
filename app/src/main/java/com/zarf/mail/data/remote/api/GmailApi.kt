package com.zarf.mail.data.remote.api

import com.zarf.mail.data.remote.model.gmail.GmailLabelListResponse
import com.zarf.mail.data.remote.model.gmail.GmailAttachmentDataResponse
import com.zarf.mail.data.remote.model.gmail.GmailHistoryListResponse
import com.zarf.mail.data.remote.model.gmail.GmailMessage
import com.zarf.mail.data.remote.model.gmail.GmailMessageListResponse
import com.zarf.mail.data.remote.model.gmail.GmailMessageRequest
import com.zarf.mail.data.remote.model.gmail.GmailModifyRequest
import retrofit2.http.*

interface GmailApi {
    @GET("gmail/v1/users/{userId}/messages")
    suspend fun listMessages(
        @Path("userId") userId: String = "me",
        @Header("Authorization") auth: String,
        @Header("X-Account-Email") accountEmail: String,
        @Query("q") query: String? = null,
        @Query("maxResults") maxResults: Int? = 20,
        @Query("pageToken") pageToken: String? = null,
        @Query("labelIds") labelIds: List<String>? = null
    ): GmailMessageListResponse

    @GET("gmail/v1/users/{userId}/messages/{id}")
    suspend fun getMessage(
        @Path("userId") userId: String = "me",
        @Path("id") id: String,
        @Header("Authorization") auth: String,
        @Header("X-Account-Email") accountEmail: String,
        @Query("format") format: String = "full"
    ): GmailMessage

    @GET("gmail/v1/users/{userId}/messages/{messageId}/attachments/{id}")
    suspend fun getAttachment(
        @Path("userId") userId: String = "me",
        @Path("messageId") messageId: String,
        @Path("id") id: String,
        @Header("Authorization") auth: String,
        @Header("X-Account-Email") accountEmail: String
    ): GmailAttachmentDataResponse

    @GET("gmail/v1/users/{userId}/labels")
    suspend fun listLabels(
        @Path("userId") userId: String = "me",
        @Header("Authorization") auth: String,
        @Header("X-Account-Email") accountEmail: String
    ): GmailLabelListResponse

    @GET("gmail/v1/users/{userId}/history")
    suspend fun listHistory(
        @Path("userId") userId: String = "me",
        @Header("Authorization") auth: String,
        @Header("X-Account-Email") accountEmail: String,
        @Query("startHistoryId") startHistoryId: String,
        @Query("labelId") labelId: String? = null,
        @Query("maxResults") maxResults: Int = 100,
        @Query("pageToken") pageToken: String? = null,
        @Query("historyTypes") historyTypes: List<String>? = listOf("messageAdded", "labelAdded", "labelRemoved", "messageDeleted")
    ): GmailHistoryListResponse

    @POST("gmail/v1/users/{userId}/messages/send")
    suspend fun sendMessage(
        @Path("userId") userId: String = "me",
        @Header("Authorization") auth: String,
        @Header("X-Account-Email") accountEmail: String,
        @Body body: GmailMessageRequest
    ): GmailMessage

    @POST("gmail/v1/users/{userId}/messages/{id}/modify")
    suspend fun modifyMessage(
        @Path("userId") userId: String = "me",
        @Path("id") id: String,
        @Header("Authorization") auth: String,
        @Header("X-Account-Email") accountEmail: String,
        @Body body: GmailModifyRequest
    ): GmailMessage

    @DELETE("gmail/v1/users/{userId}/messages/{id}")
    suspend fun deleteMessage(
        @Path("userId") userId: String = "me",
        @Path("id") id: String,
        @Header("Authorization") auth: String,
        @Header("X-Account-Email") accountEmail: String
    )
}
