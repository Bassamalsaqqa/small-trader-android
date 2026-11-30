package com.example.ui.staff

import com.example.data.mobile.readclient.ReadClientErrorResponse
import com.example.data.mobile.readclient.ReadClientResult
import com.example.data.mobile.session.AuthenticationFailure
import com.example.model.AppLanguage
import org.junit.Assert.*
import org.junit.Test

class AuthenticationFailureTest {
    @Test fun transportCategoriesAreAllowlistedAndMessagesNeverEchoUntrustedData() {
        val privateDetail = "private-token-password-nonce"
        val cases = listOf(
            ReadClientResult.NetworkUnknown(privateDetail) to AuthenticationFailure.NETWORK,
            ReadClientResult.ParseFailure(privateDetail) to AuthenticationFailure.CONTRACT,
            ReadClientResult.Conflict409(ReadClientErrorResponse("BOOTSTRAP_CONFIG_UNSUPPORTED", privateDetail)) to AuthenticationFailure.COMPANY_CONFIGURATION,
            ReadClientResult.Conflict409(ReadClientErrorResponse("CONTRACT_INCOMPATIBLE", privateDetail)) to AuthenticationFailure.CONTRACT,
            ReadClientResult.HttpError(404, null) to AuthenticationFailure.CONTRACT,
            ReadClientResult.HttpError(404, ReadClientErrorResponse("NOT_FOUND", privateDetail)) to AuthenticationFailure.CONTRACT,
            ReadClientResult.HttpError(404, ReadClientErrorResponse("MOBILE_API_DISABLED", privateDetail)) to AuthenticationFailure.SERVICE_DISABLED,
            ReadClientResult.HttpError(404, ReadClientErrorResponse("MOBILE_MERCHANT_DISABLED", privateDetail)) to AuthenticationFailure.SERVICE_DISABLED,
            ReadClientResult.HttpError(429, null) to AuthenticationFailure.RATE_LIMIT,
            ReadClientResult.HttpError(503, null) to AuthenticationFailure.SERVER,
            ReadClientResult.HttpError(422, ReadClientErrorResponse(privateDetail, privateDetail)) to AuthenticationFailure.UNKNOWN
        )
        for ((result, expected) in cases) {
            val category = AuthenticationFailure.classify(result)
            assertEquals(expected, category)
            val en = authenticationErrorMessage(category, AppLanguage.EN)
            val ar = authenticationErrorMessage(category, AppLanguage.AR)
            assertNotEquals(en, ar)
            assertFalse(en.contains(privateDetail))
            assertFalse(ar.contains(privateDetail))
        }
        // Unknown categories, including untrusted text, always use the fixed fallback.
        assertEquals(authenticationErrorMessage(AuthenticationFailure.UNKNOWN, AppLanguage.EN),
            authenticationErrorMessage(privateDetail, AppLanguage.EN))
    }
}
