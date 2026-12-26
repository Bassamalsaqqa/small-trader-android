package com.example.viewmodel

import com.example.model.AppLanguage
import com.example.model.UserSession
import com.example.ui.navigation.MerchantAction
import com.example.ui.navigation.allowed

/** A supplier action belongs to its original party or bill even if navigation changes while it runs. */
data class SupplierFeedback(
    val action: Action,
    val ar: String,
    val en: String,
    val supplierId: String? = null,
    val billId: String? = null,
    val isError: Boolean = false,
    val includesBalance: Boolean = false
) {
    enum class Action { CONTACT, PURCHASE, PAYMENT, RECEIPT }

    fun text(lang: AppLanguage) = if (lang == AppLanguage.AR) ar else en

    fun visibleTo(user: UserSession): Boolean = when (action) {
        Action.CONTACT -> user.canManageSuppliers() && MerchantAction.SUPPLIER.allowed(user)
        Action.PURCHASE -> user.canRecordPurchase()
        Action.PAYMENT -> user.canReadVendorBalances()
        Action.RECEIPT -> user.canReceiveBills()
    }
}

internal fun TraderUiState.supplierNotice(partyId: String? = null): SupplierFeedback? =
    supplierFeedback?.takeIf {
        !isScopeInvalidated && it.action != SupplierFeedback.Action.RECEIPT &&
            (partyId == null || it.supplierId == partyId) && it.visibleTo(currentSession)
    }

internal fun TraderUiState.purchaseNotice(billId: String? = null): SupplierFeedback? =
    supplierFeedback?.takeIf {
        !isScopeInvalidated && it.visibleTo(currentSession) &&
            (it.action == SupplierFeedback.Action.PURCHASE ||
                (billId != null && it.action == SupplierFeedback.Action.RECEIPT)) &&
            (billId == null || it.billId == billId)
    }
