package com.zarf.mail.di

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.zarf.mail.data.remote.TokenAuthenticator
import com.zarf.mail.data.remote.api.GmailApi
import com.zarf.mail.data.remote.api.MicrosoftGraphApi
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit
import javax.inject.Named
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides
    @Singleton
    fun provideGson(): Gson = GsonBuilder()
        .setLenient()
        .create()

    @Provides
    @Singleton
    fun provideOkHttpClient(authenticator: TokenAuthenticator): OkHttpClient {
        val logging = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
        }
        return OkHttpClient.Builder()
            .authenticator(authenticator)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .addInterceptor(logging)
            .build()
    }

    @Provides
    @Singleton
    @Named("graphClient")
    fun provideGraphOkHttpClient(authenticator: TokenAuthenticator): OkHttpClient {
        val logging = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
        }
        return OkHttpClient.Builder()
            .authenticator(authenticator)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .connectionSpecs(
                listOf(
                    ConnectionSpec.COMPATIBLE_TLS,
                    ConnectionSpec.MODERN_TLS
                )
            )
            .protocols(listOf(Protocol.HTTP_1_1))
            .addInterceptor(logging)
            .build()
    }

    @Provides
    @Singleton
    fun provideGmailApi(client: OkHttpClient, gson: Gson): GmailApi {
        return Retrofit.Builder()
            .baseUrl("https://gmail.googleapis.com/")
            .client(client)
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
            .create(GmailApi::class.java)
    }

    @Provides
    @Singleton
    fun provideMicrosoftGraphApi(@Named("graphClient") client: OkHttpClient, gson: Gson): MicrosoftGraphApi {
        return Retrofit.Builder()
            .baseUrl("https://graph.microsoft.com/v1.0/")
            .client(client)
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
            .create(MicrosoftGraphApi::class.java)
    }
}
