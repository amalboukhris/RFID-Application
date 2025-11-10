package com.spozebra.zebrarfidsledsample.config

import java.net.URL
import java.net.URLEncoder

object ApiConfig {
    const val BASE_URL = "http://10.244.86.189:3000/"
    const val CONNECT_TIMEOUT = 30000
    const val READ_TIMEOUT = 30000

    const val LOGIN_ENDPOINT = "auth/login"
    const val PRODUCT_TAGS_ENDPOINT = "product-tags/list"
    const val INVOICES_ENDPOINT = "invoices"

    const val CONTENT_TYPE = "application/json"
    const val AUTHORIZATION_HEADER = "Authorization"

    fun buildUrl(endpoint: String): String {
        return BASE_URL + endpoint.removePrefix("/")
    }

    fun buildUrlWithQuery(endpoint: String, params: Map<String, String>): String {
        val query = params.entries.joinToString("&") { (key, value) ->
            "$key=${URLEncoder.encode(value, "UTF-8")}"
        }
        return "${buildUrl(endpoint)}?$query"
    }

    fun buildCompleteUrl(endpoint: String): URL {
        return URL(buildUrl(endpoint))
    }

    fun buildCompleteUrlWithQuery(endpoint: String, params: Map<String, String>): URL {
        return URL(buildUrlWithQuery(endpoint, params))
    }
}