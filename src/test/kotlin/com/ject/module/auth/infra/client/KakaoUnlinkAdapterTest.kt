package com.ject.module.auth.infra.client

import com.ject.global.error.BusinessException
import com.ject.module.auth.domain.AuthErrorCode
import com.ject.module.auth.infra.SocialLoginProperties
import com.sun.net.httpserver.HttpServer
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

class KakaoUnlinkAdapterTest :
    FunSpec({
        val requests = CopyOnWriteArrayList<Pair<String?, String>>()
        var status = 200
        var responseBody = """{"id":12345}"""
        lateinit var server: HttpServer

        fun adapter(adminKey: String) =
            KakaoUnlinkAdapter(
                SocialLoginProperties(
                    google = SocialLoginProperties.Google(clientId = "google", jwkSetUri = "http://127.0.0.1/google"),
                    kakao =
                        SocialLoginProperties.Kakao(
                            nativeAppKey = "kakao",
                            jwkSetUri = "http://127.0.0.1/kakao",
                            adminKey = adminKey,
                            unlinkUri = "http://127.0.0.1:${server.address.port}/v1/user/unlink",
                        ),
                    apple =
                        SocialLoginProperties.Apple(
                            clientId = "apple",
                            teamId = "team",
                            keyId = "key",
                            privateKeyBase64 = "",
                            privateKeyRequired = false,
                            jwkSetUri = "http://127.0.0.1/apple",
                            tokenUri = "http://127.0.0.1/apple/token",
                            revokeUri = "http://127.0.0.1/apple/revoke",
                            appleEndpointRequired = false,
                        ),
                ),
            )

        beforeTest {
            requests.clear()
            status = 200
            responseBody = """{"id":12345}"""
            server =
                HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                    createContext("/v1/user/unlink") { exchange ->
                        val body = exchange.requestBody.use { String(it.readAllBytes()) }
                        requests.add(exchange.requestHeaders.getFirst("Authorization") to body)
                        val bytes = responseBody.toByteArray()
                        exchange.responseHeaders.add("Content-Type", "application/json;charset=UTF-8")
                        exchange.sendResponseHeaders(status, bytes.size.toLong())
                        exchange.responseBody.use { it.write(bytes) }
                    }
                    start()
                }
        }

        afterTest { server.stop(0) }

        test("어드민 키로 카카오 회원번호의 연결 끊기를 요청한다") {
            // when
            adapter("test-admin-key").unlink("12345")

            // then
            requests.single() shouldBe ("KakaoAK test-admin-key" to "target_id_type=user_id&target_id=12345")
        }

        test("카카오가 거절하면 제공자 장애로 실패한다") {
            // given
            status = 401
            responseBody = """{"msg":"InvalidAdminKey","code":-401}"""

            // when
            val exception = shouldThrow<BusinessException> { adapter("test-admin-key").unlink("12345") }

            // then
            assertSoftly {
                exception.errorCode shouldBe AuthErrorCode.SOCIAL_PROVIDER_UNAVAILABLE
                requests.size shouldBe 1
            }
        }

        test("이미 연결이 끊긴 회원이라 카카오가 -101로 응답하면 성공으로 끝낸다") {
            // given
            status = 400
            responseBody = """{"msg":"NotRegisteredUserException","code":-101}"""

            // when
            adapter("test-admin-key").unlink("12345")

            // then
            requests.size shouldBe 1
        }

        test("어드민 키가 비어 있으면 카카오를 호출하지 않는다") {
            // when
            adapter("").unlink("12345")

            // then
            requests.shouldBeEmpty()
        }
    })
