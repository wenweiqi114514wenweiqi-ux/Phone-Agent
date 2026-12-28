package com.phoneagent.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class EndpointGuardTest {

    @Test
    fun `没写协议时补 http 并去掉末尾斜杠`() {
        assertEquals("http://192.168.124.3:9090/v1", EndpointGuard.normalize("192.168.124.3:9090/v1"))
        assertEquals("http://192.168.124.3:9090/v1", EndpointGuard.normalize("http://192.168.124.3:9090/v1/"))
        assertEquals("https://api.deepseek.com/v1", EndpointGuard.normalize(" https://api.deepseek.com/v1/ "))
    }

    @Test
    fun `误粘完整端点时退回 base`() {
        assertEquals("http://192.168.1.5:9090/v1", EndpointGuard.normalize("http://192.168.1.5:9090/v1/chat/completions"))
        assertEquals("http://192.168.1.5:9090/v1", EndpointGuard.normalize("http://192.168.1.5:9090/v1/models"))
    }

    @Test
    fun `私有网段识别`() {
        assertTrue(EndpointGuard.isPrivateHost("192.168.1.5"))
        assertTrue(EndpointGuard.isPrivateHost("10.0.0.2"))
        assertTrue(EndpointGuard.isPrivateHost("172.16.3.4"))
        assertTrue(EndpointGuard.isPrivateHost("172.31.255.1"))
        assertTrue(EndpointGuard.isPrivateHost("127.0.0.1"))
        assertTrue(EndpointGuard.isPrivateHost("localhost"))
        assertTrue(EndpointGuard.isPrivateHost("nas.local"))
        assertTrue(EndpointGuard.isPrivateHost("::1"))
        assertTrue(EndpointGuard.isPrivateHost("100.101.102.103")) // Tailscale

        assertFalse(EndpointGuard.isPrivateHost("172.32.0.1"))
        assertFalse(EndpointGuard.isPrivateHost("8.8.8.8"))
        assertFalse(EndpointGuard.isPrivateHost("api.deepseek.com"))
    }

    @Test
    fun `公网 http 被拒绝 公网 https 与内网 http 放行`() {
        val rejected = runCatching { EndpointGuard.requireAllowed("http://8.8.8.8/v1") }
        assertTrue(rejected.isFailure)
        assertTrue(rejected.exceptionOrNull()?.message.orEmpty().contains("https"))

        assertEquals(
            "http://192.168.124.3:9090/v1",
            EndpointGuard.requireAllowed("192.168.124.3:9090/v1"),
        )
        assertEquals(
            "https://api.deepseek.com/v1",
            EndpointGuard.requireAllowed("https://api.deepseek.com/v1"),
        )
    }

    @Test
    fun `格式错误给出示例`() {
        val e = runCatching { EndpointGuard.requireAllowed("http://") }.exceptionOrNull()
        assertTrue(e?.message.orEmpty().contains("示例"))
    }

    @Test
    fun `异常翻译成可执行提示`() {
        val cleartext = IllegalStateException("CLEARTEXT communication to 192.168.1.5 not permitted by network security policy")
        assertTrue(EndpointGuard.describe(cleartext, "http://192.168.1.5:9090/v1").contains("明文"))

        val timeout = SocketTimeoutException("timeout")
        assertTrue(EndpointGuard.describe(timeout, "http://192.168.1.5:9090/v1").contains("0.0.0.0"))

        val refused = ConnectException("Connection refused")
        assertTrue(EndpointGuard.describe(refused, "http://192.168.1.5:9090/v1").contains("确认服务"))

        val dns = UnknownHostException("foo")
        assertTrue(EndpointGuard.describe(dns, "http://foo:9090/v1").contains("解析不到"))
    }

    @Test
    fun `HTTP 状态码翻译`() {
        assertTrue(EndpointGuard.describeHttpError(404, "", "http://x/v1").contains("/v1"))
        assertTrue(EndpointGuard.describeHttpError(401, "", "http://x/v1").contains("API Key"))
        assertTrue(
            EndpointGuard.describeHttpError(
                400,
                """{"error":"The input exceeds the maximum context length"}""",
                "http://x/v1",
            ).contains("上下文")
        )
    }
}
