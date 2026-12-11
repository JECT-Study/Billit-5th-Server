package com.ject.support

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Expo Push Service 대신 응답하는 로컬 서버입니다. 실제 Expo를 호출하지 않습니다.
 *
 * 받은 요청을 [requests]에 순서대로 기록하고, [respond]로 넣은 응답을 차례로 돌려줍니다. 넣은 응답을 다 쓰면 마지막 응답을 반복합니다.
 * 사용 후 [close]로 서버를 닫습니다.
 */
class ExpoPushServerFixture : AutoCloseable {
    data class Request(
        val path: String,
        val authorization: String?,
        val body: String,
    )

    private data class Response(
        val status: Int,
        val body: String,
    )

    val requests = ConcurrentLinkedQueue<Request>()
    private val responses = ConcurrentLinkedQueue<Response>()

    @Volatile
    private var last = Response(200, """{"data":[]}""")

    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                requests.add(
                    Request(
                        path = exchange.requestURI.path,
                        authorization = exchange.requestHeaders.getFirst("Authorization"),
                        body = exchange.requestBody.use { String(it.readAllBytes()) },
                    ),
                )
                val response = responses.poll()?.also { last = it } ?: last
                val bytes = response.body.toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(response.status, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            start()
        }

    val baseUrl: String = "http://127.0.0.1:${server.address.port}"

    fun respond(
        status: Int,
        body: String,
    ) {
        responses.add(Response(status, body))
    }

    override fun close() {
        server.stop(0)
    }
}
