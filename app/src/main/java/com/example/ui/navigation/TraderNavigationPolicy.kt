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
internal fun MerchantAction.canOpen(user: UserSession): Boolean {
    val destination = when (this) {
        MerchantAction.SALE -> TraderScreen.NEW_SALE
        MerchantAction.PURCHASE -> TraderScreen.PURCHASES
        MerchantAction.COLLECT -> TraderScreen.CUSTOMERS
        // Creating a customer uses a standalone form and requires no directory read.
        MerchantAction.CUSTOMER -> return allowed(user)
        MerchantAction.PAY, MerchantAction.SUPPLIER -> TraderScreen.SUPPLIERS
        MerchantAction.PRODUCT -> TraderScreen.PRODUCTS_CATALOG
        MerchantAction.EXPENSE -> TraderScreen.EXPENSES
    }
    return allowed(user) && TraderNavigationPolicy.allows(user, destination)
}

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
    MerchantAction.SALE, MerchantAction.CUSTOMER -> user.isDemoSession
    MerchantAction.PURCHASE -> user.canRecordPurchase()
    MerchantAction.PAY, MerchantAction.SUPPLIER -> user.canManageSuppliers()
    MerchantAction.PRODUCT -> user.canManageInventory()
    MerchantAction.EXPENSE -> user.canRecordExpense()
    else -> true
}

}
