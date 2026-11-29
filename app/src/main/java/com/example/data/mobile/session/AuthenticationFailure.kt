package com.example.data.mobile.session

import com.example.data.mobile.readclient.ReadClientResult

/** Allowlisted categories only: never expose server messages, credentials, or payloads. */
internal object AuthenticationFailure {
    const val NETWORK = "AUTH_NETWORK"
    const val SERVICE_DISABLED = "AUTH_SERVICE_DISABLED"
    const val CONTRACT = "AUTH_CONTRACT"
    const val COMPANY_CONFIGURATION = "AUTH_COMPANY_CONFIGURATION"
    const val SERVER = "AUTH_SERVER"
    const val RATE_LIMIT = "AUTH_RATE_LIMIT"
    const val EXPIRED = "AUTH_EXPIRED"
    const val STORAGE = "AUTH_STORAGE"
    const val UNKNOWN = "COORDINATOR_ERROR"

    fun classify(result: ReadClientResult<*>): String = when (result) {
        is ReadClientResult.NetworkUnknown -> NETWORK
        is ReadClientResult.ParseFailure -> CONTRACT
        is ReadClientResult.Conflict409 -> when (result.error.code) {
            "BOOTSTRAP_CONFIG_UNSUPPORTED" -> COMPANY_CONFIGURATION
            "CONTRACT_INCOMPATIBLE" -> CONTRACT
            else -> UNKNOWN
        }
        is ReadClientResult.HttpError -> when {
            result.error?.code in setOf("MOBILE_API_DISABLED", "MOBILE_MERCHANT_DISABLED") -> SERVICE_DISABLED
            result.statusCode == 429 -> RATE_LIMIT
            result.statusCode >= 500 -> SERVER
            result.statusCode == 404 -> SERVICE_DISABLED
            else -> UNKNOWN
        }
        else -> UNKNOWN
    }
}
