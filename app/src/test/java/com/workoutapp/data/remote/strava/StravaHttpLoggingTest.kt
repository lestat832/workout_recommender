package com.workoutapp.data.remote.strava

import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.logging.HttpLoggingInterceptor
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StravaHttpLoggingTest {

    private fun logged(debug: Boolean): String {
        val lines = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor(stravaHttpLogging(debug, HttpLoggingInterceptor.Logger { lines += it }))
            // Answers in place of the network, so nothing leaves the machine.
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("""{"access_token":"SECRET-response"}""".toResponseBody())
                    .build()
            }
            .build()
        val request = Request.Builder()
            .url("https://strava.invalid/oauth/token")
            .header("Authorization", "Bearer SECRET-header")
            .post(FormBody.Builder().add("refresh_token", "SECRET-form").build())
            .build()
        client.newCall(request).execute().close()
        return lines.joinToString("\n")
    }

    @Test
    fun `debug builds log the request line without tokens`() {
        val log = logged(debug = true)
        assertTrue(log.contains("/oauth/token"))
        assertFalse(log.contains("SECRET"))
    }

    @Test
    fun `release builds log nothing`() {
        assertTrue(logged(debug = false).isEmpty())
    }
}
