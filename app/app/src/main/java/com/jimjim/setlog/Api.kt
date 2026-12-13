package com.jimjim.setlog

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class ApiException(val code: String, message: String) : Exception(message)

data class Room(
    val id: String, val name: String, val inviteCode: String, val inviteToken: String, val isOwner: Boolean,
    val nickname: String, val notify: Boolean, val memberCount: Int, val postedNow: Int,
)
data class Member(val publicId: String, val nickname: String, val isOwner: Boolean)
data class Reaction(val emoji: String, val count: Int, val mine: Boolean)
data class Post(
    val id: String, val hour: Int, val type: String, val publicId: String, val nickname: String?,
    val mine: Boolean, val commentCount: Int, val reactions: List<Reaction>,
) {
    val isVideo get() = type == "video/mp4"
}
data class DayInfo(val day: String, val count: Int, val finished: Boolean, val daysLeft: Int)
data class Comment(val id: String, val text: String, val nickname: String?, val mine: Boolean)
data class Message(val id: String, val publicId: String, val nickname: String?, val text: String, val createdAt: Long)

private val errorMessages = mapOf(
    "login_required" to "다시 로그인해 주세요",
    "challenge_expired" to "시간이 지났어요. 다시 시도해 주세요",
    "invalid_signature" to "기기 키를 확인하지 못했어요",
    "invalid_recovery_code" to "복구 코드가 맞지 않거나 만료됐어요",
    "device_in_use" to "이 기기는 이미 다른 계정에 등록돼 있어요",
    "device_already_bound" to "이 계정은 다른 기기에 등록돼 있어요",
    "invalid_public_id" to "영문 소문자, 숫자, _ 로 4~20자를 입력해 주세요",
    "public_id_taken" to "이미 사용 중인 ID예요",
    "public_id_changed_recently" to "ID는 30일에 한 번만 바꿀 수 있어요",
    "invalid_room_name" to "방 이름은 1~30자로 입력해 주세요",
    "invalid_nickname" to "닉네임은 1~12자로 입력해 주세요",
    "nickname_taken" to "이 방에서 이미 쓰는 닉네임이에요",
    "invite_not_found" to "초대 코드를 찾지 못했어요",
    "room_not_found" to "방을 찾지 못했어요",
    "post_not_found" to "삭제되었거나 볼 수 없는 게시물이에요",
    "owner_only" to "방장만 할 수 있어요",
    "file_too_large" to "10MB를 넘어 업로드할 수 없어요",
    "video_too_long" to "영상은 10초까지 올릴 수 있어요",
    "video_must_be_h264" to "H.264 영상만 올릴 수 있어요",
    "video_too_large" to "영상 해상도가 FHD를 넘어요",
    "image_too_large" to "사진이 너무 커요",
    "invalid_comment" to "댓글은 300자까지 쓸 수 있어요",
)

fun JSONObject.stringOrNull(key: String): String? = if (isNull(key)) null else getString(key)

private fun <T> JSONArray.map(transform: (JSONObject) -> T): List<T> = List(length()) { transform(getJSONObject(it)) }

private fun room(o: JSONObject) = Room(
    o.getString("id"), o.getString("name"), o.getString("inviteCode"), o.getString("inviteToken"), o.getBoolean("isOwner"),
    o.getString("nickname"), o.getBoolean("notify"), o.optInt("memberCount"), o.optInt("postedNow"),
)

fun message(o: JSONObject) = Message(
    o.getString("id"), o.getString("publicId"), o.stringOrNull("nickname"), o.getString("text"), o.getLong("createdAt"),
)

object Api {
    private val base = "https://${BuildConfig.SERVER_HOST}"
    private val client = OkHttpClient.Builder()
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
    private val socketClient = client.newBuilder().pingInterval(30, TimeUnit.SECONDS).build()
    private lateinit var context: Context

    /** 서버가 로그인을 거부하면 호출 */
    var onSignedOut: () -> Unit = {}

    fun init(appContext: Context) {
        context = appContext
    }

    private val prefs get() = context.getSharedPreferences("session", Context.MODE_PRIVATE)
    var token: String?
        get() = prefs.getString("token", null)
        set(value) = prefs.edit().putString("token", value).apply()

    private fun request(path: String) = Request.Builder().url(base + path).apply {
        token?.let { header("Authorization", "Bearer $it") }
    }

    private fun check(response: Response) {
        if (response.isSuccessful) return
        val body = runCatching { JSONObject(response.body.string()) }.getOrNull()
        val code = body?.optString("error").orEmpty()
        if (code == "login_required") {
            token = null
            onSignedOut()
        }
        // 서버가 보여 줄 문구를 보내면 그대로 사용 (예: 인원 제한 안내)
        val message = body?.stringOrNull("message") ?: errorMessages[code] ?: "서버 오류가 났어요 (${response.code})"
        throw ApiException(code, message)
    }

    private suspend fun <T> execute(request: Request, read: (Response) -> T): T = withContext(Dispatchers.IO) {
        try {
            client.newCall(request).execute().use {
                check(it)
                read(it)
            }
        } catch (e: IOException) {
            throw ApiException("network", "인터넷 연결을 확인해 주세요")
        }
    }

    private suspend fun call(method: String, path: String, body: RequestBody? = null): JSONObject =
        execute(request(path).method(method, body).build()) { JSONObject(it.body.string()) }

    private fun json(vararg pairs: Pair<String, Any?>): RequestBody =
        JSONObject().apply { pairs.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } }
            .toString().toRequestBody("application/json".toMediaType())

    private suspend fun signed(purpose: String, invite: String? = null): RequestBody {
        val challenge = call("POST", "/auth/challenge", json()).getString("challenge")
        val (publicKey, signature) = withContext(Dispatchers.Default) { DeviceKey.sign("setlog-$purpose\n$challenge") }
        return json("publicKey" to publicKey, "challenge" to challenge, "signature" to signature, "invite" to invite)
    }

    /** 기기 키로 가입하거나 로그인. invite는 처음 가입이나 계정 복구에만 필요 */
    suspend fun login(invite: String?) {
        token = null
        token = call("POST", "/auth/device", signed("login", invite)).getString("token")
    }

    /** 표시 ID. 예전 방식으로 가입한 계정이면 이 기기의 키를 등록한다 */
    suspend fun me(): String? {
        val me = call("GET", "/me")
        if (!me.getBoolean("deviceBound")) call("POST", "/me/device-key", signed("bind"))
        return me.stringOrNull("publicId")
    }

    suspend fun publicId(): String? = call("GET", "/me").stringOrNull("publicId")
    suspend fun setPublicId(id: String) {
        call("PUT", "/me/public-id", json("publicId" to id))
    }

    suspend fun rooms(): List<Room> = call("GET", "/rooms").getJSONArray("rooms").map(::room)
    suspend fun createRoom(name: String, nickname: String) =
        room(call("POST", "/rooms", json("name" to name, "nickname" to nickname)))
    suspend fun joinRoom(code: String, nickname: String) =
        room(call("POST", "/rooms/join", json("code" to code, "nickname" to nickname)))
    suspend fun invite(code: String): Pair<String, Int> =
        call("GET", "/invites/$code").let { it.getString("name") to it.getInt("memberCount") }
    suspend fun members(roomId: String) = call("GET", "/rooms/$roomId/members").getJSONArray("members")
        .map { Member(it.getString("publicId"), it.getString("nickname"), it.getBoolean("isOwner")) }
    suspend fun updateMe(roomId: String, nickname: String? = null, notify: Boolean? = null): Room {
        val body = JSONObject()
        nickname?.let { body.put("nickname", it) }
        notify?.let { body.put("notify", it) }
        return room(call("PATCH", "/rooms/$roomId/me", body.toString().toRequestBody("application/json".toMediaType())))
    }
    /** 새 코드와 링크 값 */
    suspend fun reissueInvite(roomId: String): Pair<String, String> = call("POST", "/rooms/$roomId/invite", json())
        .let { it.getString("inviteCode") to it.getString("inviteToken") }
    suspend fun leave(roomId: String) {
        call("DELETE", "/rooms/$roomId/me")
    }

    suspend fun posts(roomId: String, day: String): List<Post> =
        call("GET", "/rooms/$roomId/posts?day=$day").getJSONArray("posts").map { p ->
            Post(
                p.getString("id"), p.getInt("hour"), p.getString("type"), p.getString("publicId"),
                p.stringOrNull("nickname"), p.getBoolean("mine"), p.getInt("commentCount"),
                p.getJSONArray("reactions").map { Reaction(it.getString("emoji"), it.getInt("count"), it.getBoolean("mine")) },
            )
        }
    suspend fun days(roomId: String): List<DayInfo> = call("GET", "/rooms/$roomId/days").getJSONArray("days")
        .map { DayInfo(it.getString("day"), it.getInt("count"), it.getBoolean("finished"), it.optInt("daysLeft")) }
    suspend fun upload(roomId: String, file: File, type: String) {
        call("PUT", "/rooms/$roomId/posts", file.asRequestBody(type.toMediaType()))
    }
    suspend fun download(postId: String, target: File) {
        execute(request("/posts/$postId/file").build()) { response ->
            val part = File(target.path + ".${System.nanoTime()}.part")
            try {
                part.outputStream().use { response.body.byteStream().copyTo(it) }
                if (!part.renameTo(target) && !target.exists()) throw IOException("저장 실패")
            } finally {
                part.delete()
            }
        }
    }
    suspend fun deletePost(postId: String) {
        call("DELETE", "/posts/$postId")
    }
    suspend fun comments(postId: String) = call("GET", "/posts/$postId/comments").getJSONArray("comments")
        .map { Comment(it.getString("id"), it.getString("text"), it.stringOrNull("nickname"), it.getBoolean("mine")) }
    suspend fun addComment(postId: String, text: String) {
        call("POST", "/posts/$postId/comments", json("text" to text))
    }
    suspend fun deleteComment(id: String) {
        call("DELETE", "/comments/$id")
    }
    suspend fun react(postId: String, emoji: String, on: Boolean) {
        call(if (on) "PUT" else "DELETE", "/posts/$postId/reactions", json("emoji" to emoji))
    }

    suspend fun messages(roomId: String, before: String? = null): List<Message> =
        call("GET", "/rooms/$roomId/messages" + (before?.let { "?before=$it" } ?: "")).getJSONArray("messages").map(::message)

    fun chat(roomId: String, listener: WebSocketListener): WebSocket =
        socketClient.newWebSocket(request("/rooms/$roomId/ws").build(), listener)
}
