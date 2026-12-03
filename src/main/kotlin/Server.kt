import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpExchange
import org.json.JSONObject
import org.json.JSONArray
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLDecoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.sql.DriverManager
import java.sql.Connection
import java.util.UUID
import java.util.concurrent.Executors
import java.time.Duration

object Database {
    private val rawUrl = System.getenv("DATABASE_URL")
        ?: error("DATABASE_URL environment variable missing")

    private fun connection(): Connection {
        val uri = URI(rawUrl.replace("postgres://", "postgresql://"))
        val user = URLDecoder.decode(uri.userInfo.substringBefore(":"), "UTF-8")
        val pass = URLDecoder.decode(uri.userInfo.substringAfter(":", ""), "UTF-8")
        val jdbcUrl = "jdbc:postgresql://${uri.host}:${uri.port}${uri.path}?sslmode=require"
        return DriverManager.getConnection(jdbcUrl, user, pass)
    }

    fun init() {
        connection().use { conn ->
            conn.createStatement().use { st ->
                st.execute("""
                    CREATE TABLE IF NOT EXISTS posts (
                        id TEXT PRIMARY KEY,
                        username TEXT NOT NULL,
                        content TEXT NOT NULL,
                        created_at BIGINT NOT NULL
                    )
                """.trimIndent())
            }
        }
        println("PostgreSQL database ready")
    }

    fun getPosts(): JSONArray {
        val result = JSONArray()
        connection().use { conn ->
            conn.prepareStatement(
                "SELECT id, username, content, created_at FROM posts ORDER BY created_at DESC"
            ).use { st ->
                st.executeQuery().use { rs ->
                    while (rs.next()) {
                        result.put(JSONObject()
                            .put("id", rs.getString("id"))
                            .put("user", rs.getString("username"))
                            .put("text", rs.getString("content"))
                            .put("createdAt", rs.getLong("created_at")))
                    }
                }
            }
        }
        return result
    }

    fun addPost(user: String, text: String): JSONObject {
        val id = UUID.randomUUID().toString()
        val time = System.currentTimeMillis()

        connection().use { conn ->
            conn.prepareStatement(
                "INSERT INTO posts (id, username, content, created_at) VALUES (?, ?, ?, ?)"
            ).use { st ->
                st.setString(1, id)
                st.setString(2, user)
                st.setString(3, text)
                st.setLong(4, time)
                st.executeUpdate()
            }
        }

        return JSONObject()
            .put("id", id)
            .put("user", user)
            .put("text", text)
            .put("createdAt", time)
    }
}

object RemAI {
    private val client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(20))
        .build()

    fun chat(message: String, language: String): String {
        val apiKey = System.getenv("GEMINI_API_KEY")
            ?: throw IllegalStateException("GEMINI_API_KEY_NOT_CONFIGURED")

        val lang = if (language == "ru") "Russian" else "Uzbek"

        val requestBody = JSONObject()
            .put("systemInstruction", JSONObject()
                .put("parts", JSONArray().put(JSONObject()
                    .put("text", """
                        You are REM, a friendly and intelligent female AI assistant.
                        You are part of the REM Android application.
                        Reply in $lang.
                        Be helpful, warm, clear and natural.
                        Do not claim to perform actions you cannot perform.
                        Keep answers concise unless the user asks for detail.
                    """.trimIndent()))))
            .put("contents", JSONArray().put(JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(JSONObject()
                    .put("text", message)))))

        val request = HttpRequest.newBuilder()
            .uri(URI.create(
                "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"
            ))
            .timeout(Duration.ofSeconds(90))
            .header("Content-Type", "application/json")
            .header("x-goog-api-key", apiKey)
            .POST(HttpRequest.BodyPublishers.ofString(requestBody.toString()))
            .build()

        val response = client.send(
            request,
            HttpResponse.BodyHandlers.ofString()
        )

        if (response.statusCode() !in 200..299) {
            throw RuntimeException("Gemini API error: HTTP ${response.statusCode()}")
        }

        val json = JSONObject(response.body())
        val candidates = json.optJSONArray("candidates")
            ?: throw RuntimeException("Gemini returned no response")

        val content = candidates.optJSONObject(0)
            ?.optJSONObject("content")
            ?: throw RuntimeException("Empty Gemini response")

        val parts = content.optJSONArray("parts")
            ?: throw RuntimeException("Empty Gemini response")

        val answer = StringBuilder()
        for (i in 0 until parts.length()) {
            answer.append(parts.optJSONObject(i)?.optString("text", "") ?: "")
        }

        return answer.toString().trim().ifEmpty {
            throw RuntimeException("Empty Gemini answer")
        }
    }
}

fun send(exchange: HttpExchange, code: Int, body: String) {
    exchange.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
    exchange.responseHeaders.set("Access-Control-Allow-Origin", "*")
    exchange.responseHeaders.set("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
    exchange.responseHeaders.set("Access-Control-Allow-Headers", "Content-Type")

    val bytes = body.toByteArray(StandardCharsets.UTF_8)

    if (code == 204) {
        exchange.sendResponseHeaders(code, -1)
        exchange.close()
        return
    }

    exchange.sendResponseHeaders(code, bytes.size.toLong())
    exchange.responseBody.use { it.write(bytes) }
}

fun main() {
    Database.init()

    val port = System.getenv("PORT")?.toIntOrNull() ?: 8080
    val server = HttpServer.create(InetSocketAddress("0.0.0.0", port), 0)
    server.executor = Executors.newFixedThreadPool(8)

    server.createContext("/") { exchange ->
        try {
            if (exchange.requestMethod == "OPTIONS") {
                send(exchange, 204, "")
                return@createContext
            }

            when (exchange.requestURI.path) {
                "/health" -> {
                    send(exchange, 200,
                        JSONObject()
                            .put("status", "online")
                            .put("project", "SRANDAM")
                            .toString())
                }

                "/posts" -> {
                    if (exchange.requestMethod == "GET") {
                        val posts = Database.getPosts()
                        send(exchange, 200, JSONObject()
                            .put("count", posts.length())
                            .put("posts", posts).toString())
                    } else if (exchange.requestMethod == "POST") {
                        val body = exchange.requestBody.bufferedReader().readText()
                        val json = JSONObject(body)
                        val user = json.optString("user", "user").trim()
                        val text = json.optString("text", "").trim()

                        if (text.isEmpty()) {
                            send(exchange, 400,
                                JSONObject().put("error", "Post text is empty").toString())
                        } else {
                            val post = Database.addPost(user, text)
                            send(exchange, 201, JSONObject()
                                .put("success", true)
                                .put("post", post).toString())
                        }
                    } else {
                        send(exchange, 405,
                            JSONObject().put("error", "Method not allowed").toString())
                    }
                }

                "/rem/chat" -> {
                    if (exchange.requestMethod != "POST") {
                        send(exchange, 405,
                            JSONObject().put("error", "POST required").toString())
                    } else {
                        val body = exchange.requestBody.bufferedReader().readText()
                        val json = JSONObject(body)

                        val message = json.optString("message", "").trim()
                        val language = json.optString("language", "uz")

                        if (message.isEmpty()) {
                            send(exchange, 400,
                                JSONObject().put("error", "Message is empty").toString())
                        } else if (message.length > 4000) {
                            send(exchange, 413,
                                JSONObject().put("error", "Message is too long").toString())
                        } else {
                            try {
                                val answer = RemAI.chat(message, language)
                                send(exchange, 200, JSONObject()
                                    .put("success", true)
                                    .put("answer", answer).toString())
                            } catch (e: IllegalStateException) {
                                send(exchange, 503, JSONObject()
                                    .put("error", "AI key is not configured on server")
                                    .toString())
                            } catch (e: Exception) {
                                e.printStackTrace()
                                send(exchange, 502, JSONObject()
                                    .put("error", "AI service temporarily unavailable")
                                    .toString())
                            }
                        }
                    }
                }

                else -> send(exchange, 404,
                    JSONObject().put("error", "Not found").toString())
            }
        } catch (e: Exception) {
            e.printStackTrace()
            send(exchange, 500,
                JSONObject().put("error", "Server error").toString())
        }
    }

    server.start()
    println("SRANDAM backend started on port $port")
}
