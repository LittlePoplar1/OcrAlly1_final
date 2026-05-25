package com.example.ocrally1.network

import com.google.gson.annotations.SerializedName
import retrofit2.http.Body
import retrofit2.http.Field
import retrofit2.http.FormUrlEncoded
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Query

interface BaiduOcrApi {

    @POST("oauth/2.0/token")
    suspend fun getAccessToken(
        @Query("grant_type") grantType: String = "client_credentials",
        @Query("client_id") clientId: String,
        @Query("client_secret") clientSecret: String
    ): TokenResponse

    @FormUrlEncoded
    @POST("rest/2.0/ocr/v1/general_basic")
    suspend fun recognizeText(
        @Query("access_token") accessToken: String,
        @Field("image") imageBase64: String,
        @Field("language_type") languageType: String = "CHN_ENG"
    ): OcrResponse

    @FormUrlEncoded
    @POST("rest/2.0/image-classify/v2/advanced_general")
    suspend fun describeImage(
        @Query("access_token") accessToken: String,
        @Field("image") imageBase64: String,
        @Field("baike_num") baikeNum: Int = 0
    ): ImageDescriptionResponse

    @POST("rpc/2.0/ai_custom/v1/wenxinworkshop/chat/ernie_speed")
    suspend fun chatCompletion(
        @Query("access_token") accessToken: String,
        @Body request: ChatRequest
    ): ChatResponse
    
    @POST("https://qianfan.baidubce.com/v2/chat/completions")
    suspend fun chatCompletionOpenAI(
        @Header("Authorization") authorization: String,
        @Body request: OpenAIRequest
    ): OpenAIResponse

    @POST("https://vop.baidu.com/server_api")
    suspend fun recognizeSpeech(
        @Body request: BaiduSpeechRequest
    ): BaiduSpeechResponse
}

data class TokenResponse(
    @SerializedName("access_token") val accessToken: String,
    @SerializedName("expires_in") val expiresIn: Int
)

data class OcrResponse(
    @SerializedName("words_result") val wordsResult: List<WordResult>?,
    @SerializedName("error_code") val errorCode: Int?,
    @SerializedName("error_msg") val errorMsg: String?
)

data class WordResult(
    @SerializedName("words") val words: String
)

data class ImageDescriptionResponse(
    @SerializedName("result") val result: List<ImageResult>?,
    @SerializedName("error_code") val errorCode: Int?,
    @SerializedName("error_msg") val errorMsg: String?
)

data class ImageResult(
    @SerializedName("keyword") val keyword: String,
    @SerializedName("score") val score: Double,
    @SerializedName("root") val rootCategory: String
)

data class ChatRequest(
    @SerializedName("messages") val messages: List<ChatMessage>,
    @SerializedName("temperature") val temperature: Float = 0.7f
)

data class ChatMessage(
    @SerializedName("role") val role: String,
    @SerializedName("content") val content: String
)

data class ChatResponse(
    @SerializedName("result") val result: String?,
    @SerializedName("error_code") val errorCode: Int?,
    @SerializedName("error_msg") val errorMsg: String?
)

data class OpenAIRequest(
    @SerializedName("model") val model: String = "ernie-speed-pro-128k",
    @SerializedName("messages") val messages: List<ChatMessage>,
    @SerializedName("stream") val stream: Boolean = false,
    @SerializedName("temperature") val temperature: Float = 0.95f,
    @SerializedName("top_p") val topP: Float = 0.7f,
    @SerializedName("penalty_score") val penaltyScore: Float = 1.0f
)

data class OpenAIResponse(
    @SerializedName("choices") val choices: List<OpenAIChoice>?,
    @SerializedName("error") val error: OpenAIError?
)

data class OpenAIChoice(
    @SerializedName("message") val message: ChatMessage
)

data class OpenAIError(
    @SerializedName("message") val message: String,
    @SerializedName("code") val code: String?
)

data class BaiduSpeechRequest(
    @SerializedName("format") val format: String,
    @SerializedName("rate") val rate: Int,
    @SerializedName("channel") val channel: Int,
    @SerializedName("cuid") val cuid: String,
    @SerializedName("token") val token: String,
    @SerializedName("speech") val speech: String,
    @SerializedName("len") val len: Int,
    @SerializedName("dev_pid") val devPid: Int
)

data class BaiduSpeechResponse(
    @SerializedName("corpus_no") val corpusNo: String?,
    @SerializedName("err_no") val errorNo: Int?,
    @SerializedName("err_msg") val errorMsg: String?,
    @SerializedName("result") val result: List<String>?,
    @SerializedName("sn") val sn: String?
)
