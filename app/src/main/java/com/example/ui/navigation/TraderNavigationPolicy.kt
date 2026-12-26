package com.example.ui.navigation

import com.example.model.TraderScreen
import com.example.model.UserSession

object TraderNavigationPolicy {
    val roots = setOf(TraderScreen.HOME, TraderScreen.INVOICES_HISTORY, TraderScreen.PRODUCTS_CATALOG, TraderScreen.PEOPLE)
    fun allows(user: UserSession, screen: TraderScreen): Boolean = when (screen) {
        TraderScreen.CUSTOMERS, TraderScreen.CUSTOMER_DETAIL -> user.canReadCustomers()
        TraderScreen.SUPPLIERS, TraderScreen.SUPPLIER_DETAIL, TraderScreen.PURCHASES -> user.canManageSuppliers()
        TraderScreen.EXPENSES -> user.canManageExpenses()
        TraderScreen.FINANCIAL_REPORTS -> user.canViewReports()
        else -> true
    }
}

internal fun UserSession.canVerifyPayment(supplier: Boolean): Boolean {
    val grants = permissions.orEmpty()
    return if (supplier) canManageSuppliers() && (MerchantAction.PAY.allowed(this) ||
        ("purchasing.purchase.view" in grants && "purchasing.cost.view" in grants))
    else "customers.view" in grants && (MerchantAction.COLLECT.allowed(this) || "money.receipt.view" in grants)
}

enum class MerchantAction { SALE, PURCHASE, COLLECT, PAY, PRODUCT, CUSTOMER, SUPPLIER, EXPENSE }
fun MerchantAction.allowed(user: UserSession): Boolean {
    user.permissions?.let { permissions ->
        val permission = when (this) {
            MerchantAction.SALE -> "sales.invoice.create"
            MerchantAction.PURCHASE -> return user.canRecordPurchase()
            MerchantAction.COLLECT -> "money.receipt.create"
            MerchantAction.PAY -> return user.canReadVendorBalances() && "money.vendor_payment.create" in permissions
            MerchantAction.PRODUCT -> "inventory.product.manage"
            MerchantAction.CUSTOMER -> "customers.manage"
            MerchantAction.SUPPLIER -> "vendors.manage"
            MerchantAction.EXPENSE -> return user.canRecordExpense()
        }
        return permission in permissions
    }
    return when (this) {
    MerchantAction.SALE -> user.isDemoSession
    MerchantAction.PURCHASE -> user.canRecordPurchase()
    MerchantAction.PAY, MerchantAction.SUPPLIER -> user.canManageSuppliers()
    MerchantAction.PRODUCT -> user.canManageInventory()
    MerchantAction.EXPENSE -> user.canRecordExpense()
    else -> true
}

}
