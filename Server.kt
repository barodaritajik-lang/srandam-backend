
import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpExchange
import java.net.InetSocketAddress
import java.io.File
import java.util.Base64
import java.util.UUID
import java.util.concurrent.Executors

data class Post(
    val id: String,
    val user: String,
    val text: String,
    val createdAt: Long
)

object PostStorage {
    private val file = File("backend/posts.db")

    @Synchronized
    fun getAll(): List<Post> {
        if (!file.exists()) return emptyList()

        return file.readLines().mapNotNull { line ->
            try {
                val parts = line.split("|")
                if (parts.size != 4) return@mapNotNull null

                fun decode(value: String): String {
                    return String(
                        Base64.getUrlDecoder().decode(value),
                        Charsets.UTF_8
                    )
                }

                Post(
                    decode(parts[0]),
                    decode(parts[1]),
                    decode(parts[2]),
                    parts[3].toLong()
                )
            } catch (_: Exception) {
                null
            }
        }.sortedByDescending { it.createdAt }
    }

    @Synchronized
    fun add(post: Post) {
        file.parentFile?.mkdirs()

        fun encode(value: String): String {
            return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(value.toByteArray(Charsets.UTF_8))
        }

        file.appendText(
            "${encode(post.id)}|" +
            "${encode(post.user)}|" +
            "${encode(post.text)}|" +
            "${post.createdAt}\n"
        )
    }
}

fun jsonEscape(value: String): String {
    return buildString {
        for (char in value) {
            when (char) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> {
                    if (char.code < 32) {
                        append("\\u%04x".format(char.code))
                    } else {
                        append(char)
                    }
                }
            }
        }
    }
}

fun getJsonString(json: String, key: String): String? {
    val keyPosition = json.indexOf("\"$key\"")
    if (keyPosition < 0) return null

    var position = json.indexOf(':', keyPosition)
    if (position < 0) return null
    position++

    while (position < json.length && json[position].isWhitespace()) {
        position++
    }

    if (position >= json.length || json[position] != '"') return null
    position++

    val result = StringBuilder()

    while (position < json.length) {
        val char = json[position++]

        when (char) {
            '"' -> return result.toString()

            '\\' -> {
                if (position >= json.length) return null

                when (val escaped = json[position++]) {
                    '"' -> result.append('"')
                    '\\' -> result.append('\\')
                    '/' -> result.append('/')
                    'n' -> result.append('\n')
                    'r' -> result.append('\r')
                    't' -> result.append('\t')
                    'b' -> result.append('\b')
                    'f' -> result.append('\u000C')
                    'u' -> {
                        if (position + 4 > json.length) return null
                        val code = json.substring(position, position + 4)
                            .toIntOrNull(16) ?: return null
                        result.append(code.toChar())
                        position += 4
                    }
                    else -> result.append(escaped)
                }
            }

            else -> result.append(char)
        }
    }

    return null
}

fun send(
    exchange: HttpExchange,
    status: Int,
    body: String
) {
    val bytes = body.toByteArray(Charsets.UTF_8)

    exchange.responseHeaders.set(
        "Content-Type",
        "application/json; charset=utf-8"
    )
    exchange.responseHeaders.set("Access-Control-Allow-Origin", "*")
    exchange.responseHeaders.set(
        "Access-Control-Allow-Methods",
        "GET, POST, OPTIONS"
    )
    exchange.responseHeaders.set(
        "Access-Control-Allow-Headers",
        "Content-Type"
    )

    exchange.sendResponseHeaders(status, bytes.size.toLong())
    exchange.responseBody.use { it.write(bytes) }
}

fun postToJson(post: Post): String {
    return """
        {
          "id":"${jsonEscape(post.id)}",
          "user":"${jsonEscape(post.user)}",
          "text":"${jsonEscape(post.text)}",
          "createdAt":${post.createdAt}
        }
    """.trimIndent()
}

fun main() {
    val server = HttpServer.create(
        InetSocketAddress("0.0.0.0", System.getenv("PORT")?.toIntOrNull() ?: 8080),
        0
    )

    server.executor = Executors.newCachedThreadPool()

    server.createContext("/") { exchange ->
        try {
            val path = exchange.requestURI.path
            val method = exchange.requestMethod

            if (method == "OPTIONS") {
                send(exchange, 200, """{"ok":true}""")
                return@createContext
            }

            when {
                path == "/health" && method == "GET" -> {
                    send(
                        exchange,
                        200,
                        """{"status":"online","project":"SRANDAM"}"""
                    )
                }

                path == "/posts" && method == "GET" -> {
                    val posts = PostStorage.getAll()
                    val result = posts.joinToString(",") {
                        postToJson(it)
                    }

                    send(
                        exchange,
                        200,
                        """{"posts":[$result],"count":${posts.size}}"""
                    )
                }

                path == "/posts" && method == "POST" -> {
                    val body = exchange.requestBody
                        .bufferedReader(Charsets.UTF_8)
                        .use { it.readText() }

                    val user = getJsonString(body, "user")
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?: "Guest"

                    val content = getJsonString(body, "text")
                        ?.trim()

                    if (content.isNullOrEmpty()) {
                        send(
                            exchange,
                            400,
                            """{"error":"Post matni bo'sh"}"""
                        )
                        return@createContext
                    }

                    if (content.length > 5000) {
                        send(
                            exchange,
                            400,
                            """{"error":"Post 5000 belgidan oshmasin"}"""
                        )
                        return@createContext
                    }

                    val post = Post(
                        id = UUID.randomUUID().toString(),
                        user = user,
                        text = content,
                        createdAt = System.currentTimeMillis()
                    )

                    PostStorage.add(post)

                    send(
                        exchange,
                        201,
                        """{"success":true,"post":${postToJson(post)}}"""
                    )
                }

                else -> {
                    send(
                        exchange,
                        404,
                        """{"error":"Endpoint topilmadi"}"""
                    )
                }
            }
        } catch (error: Exception) {
            send(
                exchange,
                500,
                """{"error":"Server xatosi"}"""
            )
            println("Xatolik: ${error.message}")
        }
    }

    server.start()

    println("================================")
    println("       SRANDAM SERVER")
    println("================================")
    println("Holat: ONLINE")
    println("Port: 8080")
    println("Health: http://127.0.0.1:8080/health")
    println("Posts:  http://127.0.0.1:8080/posts")
    println("Server ishlayapti...")
}

