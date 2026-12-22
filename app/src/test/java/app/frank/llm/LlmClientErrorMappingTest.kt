package app.frank.llm

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** How an HTTP error body becomes a typed provider error. */
class LlmClientErrorMappingTest : LlmSseHarness() {

    @Test
    fun `400 OpenAI json surfaces provider message`() {
        val err = streamErrorMock(
            """{"error":{"message":"Invalid model: nope","type":"invalid_request_error","code":"model_not_found"}}""",
            HttpStatusCode.BadRequest,
            ContentType.Application.Json,
        )
        assertEquals(400, err.httpCode)
        assertEquals(ProviderErrorKind.PROVIDER, err.kind)
        assertTrue(err.detail.contains("Invalid model: nope"))
    }

    @Test
    fun `400 context-length rejection classifies as too large`() {
        val err = streamErrorMock(
            """{"error":{"message":"maximum context length is 8192 tokens","type":"invalid_request_error"}}""",
            HttpStatusCode.BadRequest,
            ContentType.Application.Json,
        )
        assertEquals(400, err.httpCode)
        assertEquals(ProviderErrorKind.TOO_LARGE, err.kind)
    }

    @Test
    fun `400 HTML CloudFront body becomes readable edge error`() {
        val err = streamErrorMock(
            """<!DOCTYPE HTML PUBLIC "-//W3C//DTD HTML 4.01 Transitional//EN">""" +
                """<HTML><HEAD><TITLE>ERROR</TITLE></HEAD><BODY><H1>400 ERROR</H1>""" +
                """<H2>The request could not be satisfied.</H2></BODY></HTML>""",
            HttpStatusCode.BadRequest,
            ContentType.Text.Html,
        )
        assertEquals(400, err.httpCode)
        assertEquals(ProviderErrorKind.NON_STREAMING, err.kind)
        assertTrue(err.detail.contains("HTTP 400"))
        assertTrue(err.detail.contains("CDN/WAF"))
    }

    @Test
    fun `403 lowercase html body becomes readable edge error`() {
        val err = streamErrorMock(
            "<html><head><title>403</title></head><body>blocked</body></html>",
            HttpStatusCode.Forbidden,
            ContentType.Text.Html,
        )
        assertEquals(403, err.httpCode)
        assertEquals(ProviderErrorKind.NON_STREAMING, err.kind)
        assertTrue(err.detail.contains("HTTP 403"))
        assertTrue(err.detail.contains("CDN/WAF"))
    }

    @Test
    fun `400 plain text surfaces raw body`() {
        val err = streamErrorMock(
            "tools schema rejected: bad function",
            HttpStatusCode.BadRequest,
            ContentType.Text.Plain,
        )
        assertEquals(400, err.httpCode)
        assertEquals(ProviderErrorKind.PROVIDER, err.kind)
        assertTrue(err.detail.contains("tools schema rejected"))
    }

    @Test
    fun `401 OpenAI json same path`() {
        val err = streamErrorMock(
            """{"error":{"message":"Incorrect API key provided"}}""",
            HttpStatusCode.Unauthorized,
            ContentType.Application.Json,
        )
        assertEquals(401, err.httpCode)
        assertEquals(ProviderErrorKind.AUTH, err.kind)
        assertTrue(err.detail.contains("Incorrect API key"))
    }
}
