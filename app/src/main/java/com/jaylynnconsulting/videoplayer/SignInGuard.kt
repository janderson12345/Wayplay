package com.jaylynnconsulting.videoplayer

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

/**
 * For the player's requests, as a network interceptor: that way it sees every step of a redirect. A redirect is
 * followed wherever it goes, but the sign-in only goes along to the server it is for. [own]: that server's addresses.
 */
class SignInGuard(private val own: () -> List<String>) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val to = request.url
        if (to.sameServer(chain.call().request().url) || own().any { it.toHttpUrlOrNull()?.sameServer(to) == true }) {
            return chain.proceed(request)
        }
        val bare = request.newBuilder()
        request.headers.names().filter { it.equals("Authorization", true) || it.startsWith("X-Plex-", true) }.forEach(bare::removeHeader)
        return chain.proceed(bare.build())
    }

    private fun HttpUrl.sameServer(other: HttpUrl) = scheme == other.scheme && host == other.host && port == other.port
}
