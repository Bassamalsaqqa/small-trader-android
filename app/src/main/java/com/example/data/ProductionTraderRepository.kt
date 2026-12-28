package com.example.data

import com.example.model.ProductEditSnapshot
import com.example.data.mobile.client.MobileMerchantApiClient
import com.example.data.mobile.contract.CanonicalJsonSerializer
import com.example.data.mobile.contract.ClientUuid
import com.example.data.mobile.contract.ContractConstants
import com.example.data.mobile.contract.MoneyAmount
import com.example.data.mobile.contract.PositiveDecimalQuantity
import com.example.data.mobile.outbox.receiptsForLine
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.contract.TaxPercentage
import com.example.data.mobile.contract.v2.OfflineSaleEventV2
import com.example.data.mobile.contract.v2.OfflineSaleLease
import com.example.data.mobile.contract.v2.OfflineSaleLineV2
import com.example.data.mobile.contract.v2.OfflineSalePaymentV2
import com.example.data.mobile.contract.v2.OnlineSaleContext
import com.example.data.mobile.offline.InMemoryOfflineLeaseStore
import com.example.data.mobile.offline.OfflineLeaseStore
import com.example.data.mobile.sync.SyncBatchResult
import com.example.data.mobile.contract.v2.OnlineSaleIntentLine
import com.example.data.mobile.contract.StrictJsonArray
import com.example.data.mobile.contract.StrictJsonBoolean
import com.example.data.mobile.contract.StrictJsonElement
import com.example.data.mobile.contract.StrictJsonNumber
import com.example.data.mobile.contract.StrictJsonObject
import com.example.data.mobile.contract.StrictJsonParser
import com.example.data.mobile.contract.StrictJsonNull
import com.example.data.mobile.contract.StrictJsonString
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import com.example.data.mobile.contract.toNullableString
import com.example.data.mobile.contract.toNullableBigDecimal
import com.example.data.mobile.contract.v2.OnlineSaleIntentPayment
import com.example.data.mobile.contract.v2.OnlineSaleIntentProfile
import com.example.data.mobile.contract.v2.PaymentDecimalConsistency
import com.example.data.mobile.outbox.CaptureResult
import com.example.data.mobile.outbox.CommandStatus
import com.example.data.mobile.outbox.InMemoryMerchantCommandStore
import com.example.data.mobile.outbox.MerchantCommandRecord
import com.example.data.mobile.outbox.MerchantCommandStore
import com.example.data.mobile.outbox.EXACT_CUSTOMER_CREATE
import com.example.data.mobile.outbox.OutboxRepository
import com.example.data.mobile.merchantread.CustomerStatementResponse
import com.example.data.mobile.merchantread.HomeResponse
import com.example.data.mobile.merchantread.LiveShiftSummary
import com.example.data.mobile.merchantread.MerchantReadAdapter
import com.example.data.mobile.merchantread.MerchantReadClient
import com.example.data.mobile.merchantread.MerchantReadResult
import com.example.data.mobile.merchantread.MerchantReadTokenProvider
import com.example.data.mobile.merchantread.MerchantReadValidationUtils
import com.example.data.mobile.merchantread.ProductHistoryResponse
import com.example.data.mobile.merchantread.SalesInvoiceDetailResponse
import com.example.data.mobile.merchantread.SalesInvoiceListItem
import com.example.data.mobile.merchantread.SalesInvoicesQuery
import com.example.data.mobile.merchantread.ShiftCloseResponse
import com.example.data.mobile.merchantread.ShiftSummaryReportResponse
import com.example.data.mobile.merchantread.TreasuryReportResponse
import com.example.data.mobile.readclient.ApprovedCashAccount
import com.example.data.mobile.readclient.BootstrapResponse
import com.example.data.mobile.readclient.BootstrapTax
import com.example.data.mobile.readclient.BootstrapUnit
import com.example.data.mobile.readclient.CustomerDirectoryItem
import com.example.data.mobile.readclient.DefaultWarehouse
import com.example.data.mobile.readclient.ProductCatalogItem
import com.example.data.mobile.readclient.ProductLookupBatchResult
import com.example.data.mobile.readclient.ProductLookupQuery
import com.example.data.mobile.readclient.ReadClientTransport
import com.example.data.mobile.readclient.http.HttpTransportException
import com.example.data.mobile.session.StaffAuthState
import com.example.data.mobile.session.StaffSessionCoordinator
import com.example.data.mobile.sync.HttpSaleSyncGateway
import com.example.data.mobile.sync.SaleSyncCoordinator
import com.example.data.mobile.sync.SaleSyncCoordinatorImpl
import com.example.data.mobile.sync.ServerSaleAck
import com.example.data.mobile.sync.SaleSyncGateway
import com.example.data.mobile.sync.SyncStatusOutcome
import com.example.data.mobile.sync.SyncSubmitOutcome
import com.example.model.AppLanguage
import com.example.model.BasketItem
import com.example.model.BusinessInfo
import com.example.model.Customer
import com.example.model.CustomerTransaction
import com.example.model.PaymentAllocationInput
import com.example.model.SettlementCurrencyTotal
import com.example.model.SettlementTarget
import com.example.model.SettlementTargetsResponse
import com.example.model.ExpenseCategory
import com.example.model.ExpenseEntry
import com.example.model.InvoiceRecord
import com.example.model.Product
import com.example.model.ProductCategory
import com.example.model.PurchaseBill
import com.example.model.PurchaseLineItem
import com.example.model.structuredTotal
import com.example.model.purchaseMoneyMax
import com.example.model.ServerExpenseCategory
import com.example.model.StockMovement
import com.example.model.Supplier
import com.example.model.SupplierBalance
import com.example.model.SupplierPayment
import com.example.model.UserRole
import com.example.model.UserSession
import com.example.model.WesternFormatters
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import com.example.model.CatalogDraft
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.data.mobile.outbox.OutboxStatus
import com.example.data.mobile.offline.OfflineQueueSummary
import com.example.data.mobile.offline.PendingCashSale
import com.example.data.mobile.outbox.OutboxRecord
import com.example.data.mobile.contract.PayloadDigest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.nio.charset.StandardCharsets
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** A one-use UI choice. The repository retains the actual authorization and delivery snapshot. */
class HeldSaleRetry internal constructor(val eventId: String, val digest: String)

internal data class SaleCheckout(val held: InvoiceRecord?, val queueLocked: Boolean)

internal data class HeldSaleCheck(val invoice: InvoiceRecord, val retry: HeldSaleRetry? = null)

enum class PurchaseHistoryStatus { LOADING, INCOMPLETE, FAILED, COMPLETE }

data class CurrentAuthScope(
    val companyId: ServerUlid,
    val actorId: ServerUlid,
    val deviceId: ClientUuid,
    val token: String,
    val generation: Long,
    val expiresAtEpochMs: Long? = null
) {
    override fun toString(): String = "CurrentAuthScope(companyId=$companyId, actorId=$actorId, deviceId=$deviceId, generation=$generation, token=[REDACTED])"
}

/**
 * Authoritative, non-stubbed production implementation of [TraderRepository].
 *
 * Grounded in:
 * 1. Verified native V2 online-cash sale capture with pre-network encrypted Room outbox,
 *    canonical JCS serialization, and authoritative server status reconciliation.
 * 2. Real server bootstrap metadata (companyId, defaultWarehouse, approvedCashAccount,
 *    walkInCustomerId, staff actor, units, taxes).
 * 3. Exact BigDecimal economics end-to-end without Double conversion or Int truncation.
 * 4. Reactive StateFlow-backed collections without exception swallowing.
 */
class ProductionTraderRepository(
    val companyId: ServerUlid,
    val companyName: String,
    val actorId: ServerUlid,
    val actorName: String,
    val role: UserRole,
    private val permissions: Set<String> = emptySet(),
    val deviceId: ClientUuid,
    val baseCurrency: String,
    val currencyMinorUnits: Int,
    val defaultWarehouse: DefaultWarehouse,
    val approvedCashAccount: ApprovedCashAccount,
    val walkInCustomerId: ServerUlid,
    val bootstrapUnits: List<BootstrapUnit>,
    val bootstrapTaxes: List<BootstrapTax>,
    private val apiClient: MobileMerchantApiClient,
    private val outboxRepository: OutboxRepository? = null,
    private val saleSyncGateway: SaleSyncGateway? = null,
    private val syncCoordinator: SaleSyncCoordinator? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val authScopeProvider: (() -> CurrentAuthScope?)? = null,
    private val onClose: (() -> Unit)? = null,
    initialBusinessInfo: BusinessInfo? = null,
    val commandStore: MerchantCommandStore,
    private val merchantReadClient: MerchantReadClient? = null,
    private val autoRefresh: Boolean = true,
    val offlineLeaseStore: OfflineLeaseStore,
    private val offlineScopeValidator: (() -> Unit)? = null,
    private val partialPaymentOnline: () -> Boolean = { true }
) : TraderRepository {

    private val repositoryJob = SupervisorJob()
    private val scope = CoroutineScope(repositoryJob + ioDispatcher)
    private val retainedGeneration = authScopeProvider?.invoke()?.generation

    @Volatile var isOfflineSalesCapabilityEnabled: Boolean = false
    @Volatile var isNetworkOffline: Boolean = false
    var clock: () -> Long = { System.currentTimeMillis() }

    private val _activeOfflineLeaseFlow = kotlinx.coroutines.flow.MutableStateFlow<OfflineSaleLease?>(null)
    val activeOfflineLeaseFlow: kotlinx.coroutines.flow.StateFlow<OfflineSaleLease?> = _activeOfflineLeaseFlow.asStateFlow()

    init {
        require(currencyMinorUnits in 0..6) { "Missing or invalid business currency precision" }
        require(ContractConstants.CURRENCY_CODE_REGEX.matches(baseCurrency)) { "Missing or invalid business currency" }
        // Cancellation cannot interrupt a synchronous Room read. Close only after children exit.
        repositoryJob.invokeOnCompletion { onClose?.invoke() }
        scope.launch { _activeOfflineLeaseFlow.value = offlineLeaseStore.getLease(companyId, actorId, deviceId) }
    }

    internal fun verifyOfflineBootstrapSource(lease: OfflineSaleLease) {
        requireActiveScope()
        require(isOfflineSalesCapabilityEnabled && lease.companyId == companyId && lease.actorId == actorId && lease.deviceId == deviceId)
        require(getActiveOfflineSaleLease() == lease)
    }

    private fun requireOfflineScope() {
        if (offlineScopeValidator != null) offlineScopeValidator.invoke() else requireActiveScope()
    }

    private fun matchesWorkspace(current: CurrentAuthScope): Boolean =
        current.companyId == companyId && current.actorId == actorId &&
            current.deviceId == deviceId && current.generation == retainedGeneration

    override fun isScopeActive(): Boolean {
        val provider = authScopeProvider ?: return true
        return matchesWorkspace(provider() ?: return false)
    }

    // Local preflight and final expiry check. A live handoff also needs a fresh authorized read.
    internal fun canExportDocument(): Boolean {
        val current = authScopeProvider?.invoke() ?: return false
        val expiry = current.expiresAtEpochMs ?: return false
        return matchesWorkspace(current) && clock() < expiry
    }

    // A quotation contains draft prices. Check its identities without refreshing or repricing the draft.
    internal suspend fun verifyQuotation(
        scope: CurrentAuthScope, lines: List<BasketItem>, customer: Customer?, language: AppLanguage
    ): Boolean = withContext(ioDispatcher) {
        val access = customerDirectoryAccess.value
        suspend fun checkScope() {
            currentCoroutineContext().ensureActive()
            check(!isNetworkOffline && canExportDocument() && requireActiveScope() == scope)
            if (customer != null) check(!access.denied && customerDirectoryAccess.value == access)
        }
        // ProductPolicy.viewAny and WarehousePolicy.view accept the same two grants.
        fun permitted(grants: Collection<String>) =
            "sales.invoice.create" in grants &&
                ("inventory.stock.view" in grants || "inventory.product.manage" in grants) &&
                (customer == null || "customers.view" in grants)

        checkScope()
        if (!permitted(permissions)) return@withContext false
        val products = lookupProductsByIds(lines.map { it.product.id }, defaultWarehouse.id.value)
            .getOrThrow().productsById
        for (line in lines) {
            val product = line.product
            val fresh = products[product.id] ?: return@withContext false
            val unit = fresh.units.singleOrNull { it.productUnitId.value == product.productUnitId }
                ?: return@withContext false
            if (fresh.name != product.name(language) || unit.name != product.unitAr || unit.code != product.unitEn ||
                unit.conversionToBase.value.compareTo(product.conversionToBaseExact) != 0) return@withContext false
        }
        if (customer != null) {
            checkScope()
            val detail = customerReads.check(apiClient.getCustomer(companyId, ServerUlid.parse(customer.id)))
                .getOrThrow().also { it.requirePartyScope() }.properties
            val name = detail.getValue("name").asString()
            // Directory rows use the display name for both languages. Detail rows can be localized.
            val expected = if (customer.isDetailLoaded || customer.nameAr != customer.nameEn) {
                detail[language.tr("name_ar", "name_en")]?.asStringOrNull() ?: name
            } else name
            if (detail.getValue("id").asString() != customer.id || detail.getValue("status").asString() != "active" ||
                (detail["is_walk_in"] as? StrictJsonBoolean)?.value != customer.isWalkIn ||
                customer.name(language) != expected) {
                return@withContext false
            }
        }
        checkScope()
        val settings = apiClient.getBusinessSettings(companyId).getOrThrow().properties
        if (settings.getValue("company_id").asString() != companyId.value ||
            settings.getValue("default_currency").asString() != baseCurrency ||
            settings.getValue("default_currency_minor_units").asInt() != currencyMinorUnits ||
            settings.getValue("phone").asString() != businessInfo.phone ||
            settings.getValue(language.tr("city_ar", "city_en")).asString() != businessInfo.city(language)) {
            return@withContext false
        }
        checkScope()
        val fresh = apiClient.readQuotationBootstrap(companyId)
        checkScope()
        if (fresh.staff.id != actorId) return@withContext false
        // Even a walk-in review can coexist with linked drafts. Retire the lost grant once,
        // so a fresh walk-in review can still be copied without directory access.
        if (!access.denied && "customers.view" in permissions && "customers.view" !in fresh.staff.permissions) {
            customerReads.deny(access)
            return@withContext false
        }
        permitted(fresh.staff.permissions) &&
            fresh.companyName == businessInfo.name(language) && fresh.baseCurrency == baseCurrency &&
            fresh.defaultWarehouse.id == defaultWarehouse.id && fresh.walkInCustomerId == walkInCustomerId
    }

    private fun requireActiveScope(): CurrentAuthScope {
        val current = authScopeProvider?.invoke() ?: throw SecurityException("Authenticated scope is not active")
        if (!matchesWorkspace(current)) {
            throw SecurityException("Authenticated scope has changed")
        }
        return current
    }

    internal class PurchaseRejected(val operationId: String, cause: Throwable) :
        RuntimeException(cause.message, cause)

    internal class ExpenseRejected(val operationId: String, cause: Throwable) :
        RuntimeException(cause.message, cause)

    @Volatile
    internal var customerCreationDenied = false
        private set

    internal class CustomerCreationRejected(val operationId: String, cause: Throwable) :
        RuntimeException(cause.message, cause)

    internal class PaymentRejected(val operationId: String, cause: Throwable) :
        RuntimeException(cause.message, cause)

    private suspend fun executeDurableCommand(
        commandType: String,
        commandId: String,
        idempotencyKey: String,
        canonicalPayloadBytes: ByteArray,
        isReceiptStatusChecked: Boolean = false,
        reviewedReceipts: Set<String> = emptySet(),
        validateResponse: ((StrictJsonObject) -> Result<StrictJsonObject>)? = null,
        onLocalReplay: (() -> Unit)? = null,
        reviewedProduct: MerchantCommandRecord? = null,
        postAction: suspend (key: String) -> Result<StrictJsonObject>
    ): Result<StrictJsonObject> {
        val scopeBefore = requireActiveScope()
        val admissionKey = "${scopeBefore.companyId.value}:${scopeBefore.actorId.value}:${scopeBefore.deviceId.value}:$commandId"
        if (!inFlightCommands.add(admissionKey)) {
            return Result.failure(IllegalStateException("Command is already being submitted"))
        }
        val singleGroup = com.example.data.mobile.outbox.singleDraftFormGroup(commandType)
        val formAdmissionKey = singleGroup?.let {
            "${scopeBefore.companyId.value}:${scopeBefore.actorId.value}:${scopeBefore.deviceId.value}:$it"
        }
        if (formAdmissionKey != null && !inFlightFormTypes.add(formAdmissionKey)) {
            inFlightCommands.remove(admissionKey)
            return Result.failure(IllegalStateException("Resolve the existing $singleGroup operation before starting another"))
        }

        try {
            val payloadDigest = com.example.data.mobile.contract.PayloadDigest("sha256:" + java.security.MessageDigest.getInstance("SHA-256").digest(canonicalPayloadBytes).joinToString("") { "%02x".format(it) })

            val record = commandStore.recordPendingCommand(
                companyId = scopeBefore.companyId.value,
                commandId = commandId,
                actorId = scopeBefore.actorId.value,
                deviceId = scopeBefore.deviceId.value,
                commandType = commandType,
                idempotencyKey = idempotencyKey,
                payloadDigest = payloadDigest.value,
                canonicalPayloadBytes = canonicalPayloadBytes,
                reviewedReceipts = reviewedReceipts
            )

            if (singleGroup == "shift_close" || singleGroup == "customer_create") {
                check(record.commandType == commandType && record.status != CommandStatus.FAILED)
            }
            if (commandType == CatalogCreation.TYPE) {
                check(record.commandType == commandType && record.status != CommandStatus.FAILED)
                if (reviewedProduct == null) check(record.status == CommandStatus.PENDING)
                else check(reviewedProduct == record && reviewedProduct.updatedAt == record.updatedAt)
            }
            // A retired purchase must never be claimed by a stale submitter.
            if ((singleGroup == "purchase" || commandType == "purchase.grn") && record.status == CommandStatus.FAILED) {
                return Result.failure(IllegalStateException("Purchase operation is closed"))
            }
            val receiptForm = receiptFormType(commandType)
            if (record.status == CommandStatus.COMPLETED) {
                val activeScope = requireActiveScope()
                if (record.companyId != activeScope.companyId.value ||
                    record.actorId != activeScope.actorId.value ||
                    record.deviceId != activeScope.deviceId.value
                ) {
                    throw SecurityException("Cached command belongs to different authenticated scope")
                }
                val parsed = runCatching { readCachedCommandResponse(record) }
                val validation = parsed.fold(
                    onSuccess = { validateResponse?.invoke(it) ?: Result.success(it) },
                    onFailure = { Result.failure(it) }
                )
                val error = validation.exceptionOrNull() ?: return validation.also { onLocalReplay?.invoke() }
                if (receiptForm != null) {
                    commandStore.reopenInvalidCompletedCommand(
                        receiptForm, record, error.message ?: "Invalid cached receipt"
                    )
                } else if (parsed.isFailure && isReceiptStatusChecked && record.responseSnapshot != null) {
                    return checkReceiptStatusOnServer(scopeBefore.companyId, idempotencyKey, commandId, receiptForm, validateResponse = validateResponse)
                        ?: validation
                }
                return validation
            }

            if (isReceiptStatusChecked && (record.status == CommandStatus.UNKNOWN_ACK || record.status == CommandStatus.SUBMITTED)) {
                val statusCheck = checkReceiptStatusOnServer(scopeBefore.companyId, idempotencyKey, commandId, receiptForm, validateResponse = validateResponse)
                if (statusCheck != null) {
                    // Only an explicit customer retry may replay after loss of directory access.
                    val denial = statusCheck.exceptionOrNull() as? HttpTransportException
                    val canReplay = singleGroup == "customer_create" && "customers.manage" in permissions &&
                        denial?.httpStatusCode == 403 && denial.authoritativeErrorCode == "FORBIDDEN" &&
                        isValidatedAuthoritativeRejection(denial, scopeBefore.companyId.value, idempotencyKey, commandType)
                    if (!canReplay) return statusCheck
                }
            }

            val previouslySubmitted = record.status == CommandStatus.UNKNOWN_ACK || record.status == CommandStatus.SUBMITTED
            if (previouslySubmitted && singleGroup == "customer_create") {
                check(!customerCreationDenied && requireActiveScope() == scopeBefore)
                check(record.idempotencyKey == idempotencyKey && record.payloadDigest == payloadDigest.value)
            }
            val productClaim = if (commandType == CatalogCreation.TYPE && previouslySubmitted) {
                checkNotNull(commandStore.transitionProductRecovery(record, CommandStatus.SUBMITTED))
            } else {
                val claimed = if (record.status == CommandStatus.SUBMITTED) {
                    commandStore.claimSubmittedCommand(scopeBefore.companyId.value, commandId, record.updatedAt)
                } else {
                    commandStore.transitionStatus(scopeBefore.companyId.value, commandId, record.status, CommandStatus.SUBMITTED)
                }
                if (!claimed) return Result.failure(IllegalStateException("Command is already being submitted"))
                null
            }

            val postResult = try {
                postAction(record.idempotencyKey)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                runCatching {
                    commandStore.markUnknownAck(
                        scopeBefore.companyId.value,
                        commandId,
                        ce.message ?: "Command submission interrupted"
                    )
                }
                throw ce
            }

            val scopeAfter = requireActiveScope()
            if (scopeAfter != scopeBefore) {
                throw SecurityException("Authenticated scope changed during command execution")
            }

            if (postResult.isSuccess) {
                val snapshot = postResult.getOrThrow()
                if (validateResponse != null) {
                    val valRes = validateResponse(snapshot)
                    if (valRes.isFailure) {
                        val valErr = valRes.exceptionOrNull() ?: IllegalStateException("Authoritative response validation failed")
                        if (singleGroup == "shift_close" && valErr is CountNotRecorded) {
                            check(commandStore.transitionStatus(scopeAfter.companyId.value, commandId,
                                CommandStatus.SUBMITTED, CommandStatus.FAILED, "COUNT_NOT_RECORDED"))
                            return Result.failure(valErr)
                        }
                        val valErrMsg = valErr.message ?: "Authoritative response validation failed"
                        commandStore.markUnknownAck(scopeAfter.companyId.value, commandId, valErrMsg)
                        return Result.failure(valErr)
                    }
                }
                val snapBytes = CanonicalJsonSerializer.serialize(snapshot).toByteArray(StandardCharsets.UTF_8)
                val persisted = commandStore.markCompleted(scopeAfter.companyId.value, commandId, snapBytes)
                if (!persisted && (receiptForm != null || singleGroup == "shift_close")) {
                    return Result.failure(IllegalStateException("Could not confirm receipt locally"))
                }
                return Result.success(snapshot)
            }

            val err = postResult.exceptionOrNull()
            val errMsg = err?.message ?: "Command execution failed"
            val httpErr = err as? com.example.data.mobile.readclient.http.HttpTransportException
            if (productClaim != null && err is MobileMerchantApiClient.ProductCreationRejected) {
                checkNotNull(commandStore.transitionProductRecovery(productClaim, CommandStatus.FAILED))
                return Result.failure(err)
            }
            // An ordinary rejection of this retry cannot disprove an earlier committed attempt.
            val authoritativeRejection = singleGroup != "shift_close" && isValidatedAuthoritativeRejection(
                err = httpErr,
                expectedCompanyId = scopeAfter.companyId.value,
                expectedIdempotencyKey = idempotencyKey,
                commandType = commandType
            )

            if (singleGroup == "customer_create" && authoritativeRejection && httpErr?.httpStatusCode == 403) {
                customerCreationDenied = true
                if (previouslySubmitted) {
                    commandStore.markUnknownAck(scopeAfter.companyId.value, commandId, errMsg)
                    return Result.failure(httpErr)
                }
            }
            val isDefinitiveFailure = !previouslySubmitted && authoritativeRejection
            if (!isDefinitiveFailure && isReceiptStatusChecked) {
                val statusAfterError = checkReceiptStatusOnServer(scopeAfter.companyId, idempotencyKey, commandId, receiptForm, validateResponse = validateResponse)
                if (statusAfterError != null) {
                    if (statusAfterError.isFailure) {
                        val lookupErr = statusAfterError.exceptionOrNull()?.message ?: errMsg
                        commandStore.markUnknownAck(scopeAfter.companyId.value, commandId, lookupErr)
                    }
                    return statusAfterError
                }
            }

            // Keep a denied expense bound to its original intent across a new session.
            val expenseDenied = commandType == "expense.create" && httpErr?.httpStatusCode == 403
            if (isDefinitiveFailure && !expenseDenied) {
                val failed = commandStore.markFailed(scopeAfter.companyId.value, commandId, errMsg)
                if (failed && singleGroup == "customer_create") {
                    return Result.failure(CustomerCreationRejected(commandId, checkNotNull(err)))
                }
                if (failed && paymentFormType(commandType) != null) {
                    return Result.failure(PaymentRejected(commandId, checkNotNull(err)))
                }
                if (failed && commandType == "expense.create") {
                    return Result.failure(ExpenseRejected(commandId, checkNotNull(err)))
                }
                if (failed && commandType == "purchase.bill") {
                    return Result.failure(PurchaseRejected(commandId, checkNotNull(err)))
                }
            } else {
                commandStore.markUnknownAck(scopeAfter.companyId.value, commandId, errMsg)
            }

            return Result.failure(err ?: RuntimeException(errMsg))
        } finally {
            if (formAdmissionKey != null) {
                inFlightFormTypes.remove(formAdmissionKey)
            }
            inFlightCommands.remove(admissionKey)
        }
    }

    private fun isValidatedAuthoritativeRejection(
        err: com.example.data.mobile.readclient.http.HttpTransportException?,
        expectedCompanyId: String,
        expectedIdempotencyKey: String,
        commandType: String
    ): Boolean {
        if (err == null) return false
        if (err.category != com.example.data.mobile.readclient.http.HttpTransportException.CATEGORY_SERVER_ERROR) {
            return false
        }
        val status = err.httpStatusCode ?: return false
        val code = err.authoritativeErrorCode ?: return false
        if (err.companyId != expectedCompanyId || err.idempotencyKey != expectedIdempotencyKey) {
            return false
        }
        val allowedCodes = when (status) {
            400 -> setOf("BAD_REQUEST", "INVALID_JSON", "MISSING_IDEMPOTENCY_KEY")
            403 -> setOf("FORBIDDEN", "FORBIDDEN_TENANT_MISMATCH", "MOBILE_MERCHANT_DISABLED")
            404 -> setOf("NOT_FOUND")
            409 -> if (commandType.startsWith("product.edit.")) setOf("CATALOG_CHANGED") else emptySet()
            422 -> setOf("VALIDATION_FAILED", "INVALID_JSON", "MISSING_IDEMPOTENCY_KEY")
            else -> emptySet()
        }
        return code in allowedCodes
    }

    private fun checkReceiptStatusOnServer(
        companyId: ServerUlid,
        idempotencyKey: String,
        commandId: String,
        receiptForm: String?,
        submitted: Boolean = true,
        validateResponse: ((StrictJsonObject) -> Result<StrictJsonObject>)?
    ): Result<StrictJsonObject>? {
        val paymentForm = receiptForm?.let(::paymentFormType)
        val before = requireActiveScope()
        val status = apiClient.getReceiptStatus(companyId, idempotencyKey)
        if (requireActiveScope() != before) throw SecurityException("Authenticated scope changed during status lookup")
        return when (status) {
            is MobileMerchantApiClient.ReceiptStatusResult.Found -> {
                val snapshot = runCatching {
                    if (paymentForm != null) {
                        status.snapshot.paymentResult(paymentForm, idempotencyKey, companyId.value)
                    } else if (receiptForm == "expense") {
                        status.snapshot.expenseResult(idempotencyKey, companyId.value)
                    } else {
                        val fields = status.snapshot.properties
                        val company = fields["company_id"]?.asString()
                        if (company != null && company != companyId.value) throw SecurityException("Receipt status company mismatch")
                        val key = fields["idempotency_key"]?.asString()
                        if (key != null && key != idempotencyKey) throw SecurityException("Receipt status idempotency key mismatch")
                        fields["response_snapshot"]?.asObject() ?: fields["result"]?.asObject()
                            ?: error("Receipt status omitted its authoritative result")
                    }
                }.getOrElse { error ->
                    if (submitted) commandStore.markUnknownAck(companyId.value, commandId, error.message ?: "Invalid receipt status")
                    return Result.failure(error)
                }
                if (validateResponse != null) {
                    val valRes = validateResponse(snapshot)
                    if (valRes.isFailure) {
                        val valErr = valRes.exceptionOrNull() ?: IllegalStateException("Authoritative response validation failed")
                        val valErrMsg = valErr.message ?: "Authoritative response validation failed"
                        if (submitted) commandStore.markUnknownAck(companyId.value, commandId, valErrMsg)
                        return Result.failure(valErr)
                    }
                }
                val snapBytes = CanonicalJsonSerializer.serialize(snapshot).toByteArray(StandardCharsets.UTF_8)
                val persisted = commandStore.markCompleted(companyId.value, commandId, snapBytes)
                if (!persisted && receiptForm != null) {
                    return Result.failure(IllegalStateException("Could not confirm receipt locally"))
                }
                Result.success(snapshot)
            }
            is MobileMerchantApiClient.ReceiptStatusResult.NotFound -> {
                null
            }
            is MobileMerchantApiClient.ReceiptStatusResult.Error -> {
                val error = status.exception
                if (submitted && receiptForm == "expense") {
                    commandStore.markUnknownAck(companyId.value, commandId, error.message ?: "Expense status unknown")
                }
                if (paymentForm != null && (error as? com.example.data.mobile.readclient.http.HttpTransportException)?.httpStatusCode == 403)
                    Result.failure(IllegalStateException(PAYMENT_VERIFICATION_DENIED))
                else Result.failure(error)
            }
        }
    }

    internal fun parseAuthoritativePurchaseBill(obj: StrictJsonObject, staged: Boolean = false): PurchaseBill {
        val publicId = obj.properties["id"]?.asString()
            ?: throw IllegalArgumentException("Authoritative purchase bill ID is required")
        if (!ServerUlid.isValid(publicId)) {
            throw IllegalArgumentException("Authoritative purchase bill ID must be a valid ULID: $publicId")
        }
        val billNum = obj.properties["bill_number"]?.asString()
            ?: obj.properties["purchase_number"]?.asString()
            ?: throw IllegalArgumentException("Authoritative bill number is required")
        if (billNum.isBlank()) {
            throw IllegalArgumentException("Authoritative bill number cannot be blank")
        }
        val supplierId = obj.properties["supplier_id"]?.asString()
            ?: throw IllegalArgumentException("Authoritative supplier ID is required")
        if (!ServerUlid.isValid(supplierId)) {
            throw IllegalArgumentException("Authoritative supplier ID must be a valid ULID: $supplierId")
        }
        val date = obj.properties["date"]?.asString()
            ?: obj.properties["purchase_date"]?.asString()
            ?: obj.properties["posted_at"]?.asString()
            ?: obj.properties["created_at"]?.asString()
            ?: throw IllegalArgumentException("Authoritative purchase date is required")
        val currency = obj.properties["currency"]?.asString()
            ?: obj.properties["currency_code"]?.asString()
            ?: if (staged) baseCurrency else "ILS"
        val currencyMinorUnits = (obj.properties["currency_minor_units"] as? StrictJsonNumber)?.rawString?.toIntOrNull()
            ?: (obj.properties["currency_minor"] as? StrictJsonNumber)?.rawString?.toIntOrNull()
            ?: (obj.properties["minor_units"] as? StrictJsonNumber)?.rawString?.toIntOrNull()
            ?: (obj.properties["currency_minor_units"]?.asString()?.toIntOrNull())
            ?: (obj.properties["currency_minor"]?.asString()?.toIntOrNull())
            ?: (obj.properties["minor_units"]?.asString()?.toIntOrNull())
            ?: (if (staged) this.currencyMinorUnits else if (currency.equals("JOD", ignoreCase = true)) 3 else 2)

        val totalExact = obj.properties["total_exact"]?.asString()?.let { BigDecimal(it) }
            ?: obj.properties["total"]?.asString()?.let { BigDecimal(it) }
            ?: obj.properties["total_amount"]?.asString()?.let { BigDecimal(it) }
            ?: obj.properties["total_ils"]?.asString()?.let { BigDecimal(it) }
            ?: throw IllegalArgumentException("Authoritative purchase total is required")
        val paidExact = obj.properties["paid_exact"]?.asString()?.let { BigDecimal(it) }
            ?: obj.properties["paid"]?.asString()?.let { BigDecimal(it) }
            ?: obj.properties["paid_amount"]?.asString()?.let { BigDecimal(it) }
            ?: obj.properties["paid_ils"]?.asString()?.let { BigDecimal(it) }
            ?: BigDecimal.ZERO
        fun position(field: String) = obj.properties[field]?.asString()?.toBigDecimal()?.also {
            require(it.signum() >= 0) { "Invalid purchase position" }
        }
        val isReceived = (obj.properties["is_received"] as? StrictJsonBoolean)?.value
            ?: (obj.properties["receiving_status"]?.asString() == "received")
        val itemsSummary = obj.properties["items_summary"]?.asString() ?: ""

        val linesList = mutableListOf<PurchaseLineItem>()
        val linesRaw = obj.properties["lines"]
        if (linesRaw is StrictJsonArray) {
            for (elem in linesRaw.elements) {
                if (elem is StrictJsonObject) {
                    val lineId = elem.properties["id"]?.asString()
                        ?: elem.properties["purchase_line_id"]?.asString()
                        ?: throw IllegalArgumentException("Authoritative purchase line ULID is required")
                    if (!ServerUlid.isValid(lineId)) {
                        throw IllegalArgumentException("Authoritative purchase line ID must be a valid ULID: $lineId")
                    }
                    val prodId = elem.properties["product_id"]?.asString()
                        ?: throw IllegalArgumentException("Authoritative product ULID is required")
                    if (!ServerUlid.isValid(prodId)) {
                        throw IllegalArgumentException("Authoritative product ID must be a valid ULID: $prodId")
                    }
                    val prodName = elem.properties["product_name"]?.asString()
                        ?: elem.properties["product_name_ar"]?.asString()
                        ?: elem.properties["product_name_en"]?.asString()
                        ?: ""
                    val orderedQty = elem.properties["ordered_quantity"]?.asString()?.let { BigDecimal(it) }
                        ?: elem.properties["quantity"]?.asString()?.let { BigDecimal(it) }
                        ?: throw IllegalArgumentException("Authoritative line quantity is required")
                    val prevRecQty = elem.properties["previously_received_quantity"]?.asString()?.let { BigDecimal(it) }
                        ?: elem.properties["received_quantity"]?.asString()?.let { BigDecimal(it) }
                        ?: BigDecimal.ZERO
                    val remaining = elem.properties["remaining_quantity"]?.takeUnless { it is StrictJsonNull }
                        ?.asString()?.toBigDecimal()
                    val complete = (elem.properties["is_received"] as? StrictJsonBoolean)?.value == true
                    val unitCostExact = (elem.properties["unit_cost_exact"] ?: elem.properties["unit_cost_ils"]
                        ?: elem.properties["unit_cost"])?.asString()?.toBigDecimal()

                    linesList.add(
                        PurchaseLineItem(
                            id = lineId,
                            productId = prodId,
                            productNameAr = prodName,
                            productNameEn = prodName,
                            quantityExact = orderedQty,
                            receivedQuantityExact = prevRecQty,
                            unitCostExact = unitCostExact
                        ).copy(
                            remainingQuantityExact = remaining,
                            documentUnitName = elem.properties["unit_name"]?.asStringOrNull()?.takeIf { it.isNotBlank() },
                            receiptComplete = isReceived || complete
                        )
                    )
                }
            }
        }

        return PurchaseBill(
            id = publicId,
            billNumber = billNum,
            supplierId = supplierId,
            date = date,
            totalExact = totalExact,
            paidExact = paidExact,
            itemsSummary = itemsSummary.ifBlank { linesList.joinToString(" • ") { "${it.quantityExact.stripTrailingZeros().toPlainString()}x ${it.productNameAr}" } },
            isReceived = isReceived || (linesList.isNotEmpty() && linesList.all { it.isReceived }),
            lines = linesList,
            serverOutstandingExact = position("remaining_exact"),
            returnedExact = position("returned_exact") ?: BigDecimal.ZERO,
            status = obj.properties["status"]?.let { it.asStringOrNull().orEmpty() } ?: "posted",
            summaryOnly = linesRaw !is StrictJsonArray,
            currency = currency,
            currencyMinorUnits = currencyMinorUnits
        )
    }


    private val currentSession = UserSession(
        id = actorId.value,
        name = actorName,
        username = actorName,
        role = role,
        branchNameAr = companyName,
        branchNameEn = companyName,
        isDemoSession = false,
        deviceSessionName = "POS Terminal (${deviceId.value.take(8)})",
        permissions = permissions
    )

    private val businessInfo = initialBusinessInfo?.copy(
        defaultCurrency = baseCurrency,
        defaultCurrencyMinorUnits = currencyMinorUnits
    ) ?: BusinessInfo(
        nameAr = companyName,
        nameEn = companyName,
        cityAr = "",
        cityEn = "",
        phone = "",
        taxNumber = "",
        defaultCurrency = baseCurrency,
        defaultCurrencyMinorUnits = currencyMinorUnits,
        defaultTaxPercent = 0.0,
        laravelSyncStatus = "متصل بالخادم (Laravel Mobile API v1/v2)"
    )

    override fun close() {
        scope.cancel()
    }

    // Reactive StateFlows for all domain entities
    private val _productsFlow = MutableStateFlow<List<Product>>(emptyList())
    private val catalogVersion = java.util.concurrent.atomic.AtomicLong()
    override val productsFlow: StateFlow<List<Product>> = _productsFlow.asStateFlow()

    private val _customersFlow = MutableStateFlow<List<Customer>>(emptyList())
    override val customersFlow: StateFlow<List<Customer>> = _customersFlow.asStateFlow()

    private val _suppliersFlow = MutableStateFlow<List<Supplier>>(emptyList())
    override val suppliersFlow: StateFlow<List<Supplier>> = _suppliersFlow.asStateFlow()

    private val _purchasesFlow = MutableStateFlow<List<PurchaseBill>>(emptyList())
    override val purchasesFlow: StateFlow<List<PurchaseBill>> = _purchasesFlow.asStateFlow()

    // History and categories can load independently. A denial invalidates both reads
    // and closes the receipt window until a fresh history response is authorized.
    private class ExpenseRead {
        var generation = 0L
        var lastPublished = 0L
    }
    private val expenseLock = Any()
    private val expenseHistoryRead = ExpenseRead()
    private val expenseCategoriesRead = ExpenseRead()
    private var expenseReceiptWindow: Any? = Any()
    private val expenseHistoryLimit = 50
    private val _expenseShopToday = MutableStateFlow<String?>(null)
    val expenseShopToday: StateFlow<String?> = _expenseShopToday.asStateFlow()
    private val _expenseDenialRevision = MutableStateFlow(0L)
    val expenseDenialRevision: StateFlow<Long> = _expenseDenialRevision.asStateFlow()

    private val _expensesFlow = MutableStateFlow<List<ExpenseEntry>>(emptyList())
    override val expensesFlow: StateFlow<List<ExpenseEntry>> = _expensesFlow.asStateFlow()

    private val _invoicesFlow = MutableStateFlow<List<InvoiceRecord>>(emptyList())
    override val invoicesFlow: StateFlow<List<InvoiceRecord>> = _invoicesFlow.asStateFlow()

    private val _stockMovementsFlow = MutableStateFlow<List<StockMovement>>(emptyList())
    override val stockMovementsFlow: StateFlow<List<StockMovement>> = _stockMovementsFlow.asStateFlow()

    private val _customerTransactionsFlow = MutableStateFlow<List<CustomerTransaction>>(emptyList())
    override val customerTransactionsFlow: StateFlow<List<CustomerTransaction>> = _customerTransactionsFlow.asStateFlow()

    private val _supplierPaymentsFlow = MutableStateFlow<List<SupplierPayment>>(emptyList())
    override val supplierPaymentsFlow: StateFlow<List<SupplierPayment>> = _supplierPaymentsFlow.asStateFlow()

    private val _lastRefreshError = MutableStateFlow<String?>(null)
    private val customerRevisions = ConcurrentHashMap<String, AtomicLong>()
    private val customerCreditLimitRevisions = ConcurrentHashMap<String, AtomicLong>()
    private fun getCreditLimitRevision(id: String): Long = customerCreditLimitRevisions.computeIfAbsent(id) { AtomicLong(0L) }.get()
    private val customerLocks = ConcurrentHashMap<String, Any>()
    private fun getCustomerLock(customerId: String): Any = customerLocks.computeIfAbsent(customerId) { Any() }
    private val customerInFlightPayments = ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()
    private fun getCustomerRevision(customerId: String): Long = customerRevisions.computeIfAbsent(customerId) { AtomicLong(0L) }.get()
    private fun incrementCustomerRevision(customerId: String): Long = customerRevisions.computeIfAbsent(customerId) { AtomicLong(0L) }.incrementAndGet()
    val lastRefreshError: StateFlow<String?> = _lastRefreshError.asStateFlow()

    private val _expenseCategoriesFlow = MutableStateFlow<List<ServerExpenseCategory>>(emptyList())
    override fun getServerExpenseCategories(): List<ServerExpenseCategory> = _expenseCategoriesFlow.value

    private val _homeMetricsFlow = MutableStateFlow<HomeResponse?>(null)
    override val homeMetricsFlow: StateFlow<HomeResponse?> = _homeMetricsFlow.asStateFlow()

    private val _shiftSummaryFlow = MutableStateFlow<ShiftSummaryReportResponse?>(null)
    override val shiftSummaryFlow: StateFlow<ShiftSummaryReportResponse?> = _shiftSummaryFlow.asStateFlow()

    private val _shiftCloseSuccessFlow = MutableStateFlow<ShiftCloseResponse?>(null)
    override val shiftCloseSuccessFlow: StateFlow<ShiftCloseResponse?> = _shiftCloseSuccessFlow.asStateFlow()
    private val shiftCloseAdmissionLock = java.util.concurrent.atomic.AtomicBoolean(false)

    private val _treasuryReportFlow = MutableStateFlow<TreasuryReportResponse?>(null)
    override val treasuryReportFlow: StateFlow<TreasuryReportResponse?> = _treasuryReportFlow.asStateFlow()

    // Shift and treasury share reports.financial.view. Only a fresh shift read can
    // restore count details after denial. Keep durable commands intact for recovery.
    private val reportReads = DirectoryAccess {
        _shiftSummaryFlow.value = null
        _treasuryReportFlow.value = null
        _shiftCloseSuccessFlow.value = null
    }
    internal val reportAccess = reportReads.state

    private val _serverInvoicesFlow = MutableStateFlow<List<SalesInvoiceListItem>>(emptyList())
    override val serverInvoicesFlow: StateFlow<List<SalesInvoiceListItem>> = _serverInvoicesFlow.asStateFlow()

    private val _invoicesHasMoreFlow = MutableStateFlow<Boolean>(false)
    override val invoicesHasMoreFlow: StateFlow<Boolean> = _invoicesHasMoreFlow.asStateFlow()

    private val _invoicesNextCursorFlow = MutableStateFlow<String?>(null)
    override val invoicesNextCursorFlow: StateFlow<String?> = _invoicesNextCursorFlow.asStateFlow()

    private val _isInvoicesLoadingFlow = MutableStateFlow<Boolean>(false)
    override val isInvoicesLoadingFlow: StateFlow<Boolean> = _isInvoicesLoadingFlow.asStateFlow()

    private val _suppliersHasMoreFlow = MutableStateFlow<Boolean>(false)
    override val suppliersHasMoreFlow: StateFlow<Boolean> = _suppliersHasMoreFlow.asStateFlow()

    private val _productsHasMoreFlow = MutableStateFlow<Boolean>(false)
    override val productsHasMoreFlow: StateFlow<Boolean> = _productsHasMoreFlow.asStateFlow()

    private val _customersHasMoreFlow = MutableStateFlow<Boolean>(false)
    override val customersHasMoreFlow: StateFlow<Boolean> = _customersHasMoreFlow.asStateFlow()
    // A late page can omit a walk-in or report a previous designation. Remember only
    // positive IDs from accepted reads, even when their rows leave the directory.
    private val directoryWalkInIds = ConcurrentHashMap.newKeySet<String>()

    private fun Customer.resolveWalkIn(): Customer {
        if (isWalkIn) directoryWalkInIds.add(id)
        return if (!isWalkIn && id in directoryWalkInIds) copy(isWalkIn = true) else this
    }

    private val customerReads = DirectoryAccess {
        directoryWalkInIds.clear()
        _customersFlow.value = emptyList()
        _customersHasMoreFlow.value = true
    }
    private val supplierReads = DirectoryAccess {
        _suppliersFlow.value = emptyList()
        _suppliersHasMoreFlow.value = true
    }
    internal val customerDirectoryAccess = customerReads.state
    internal val supplierDirectoryAccess = supplierReads.state

    private val supplierBalanceReads = BalanceReads<Supplier, SupplierBalance>(
        supplierReads, Supplier::id, { SupplierBalance(it.balanceOwedExact, it.advancesExact) }, Supplier::withBalance
    )
    private val customerBalanceReads = BalanceReads<Customer, BigDecimal>(
        customerReads, Customer::id, Customer::balanceExact, { row, balance -> row.copy(balanceExact = balance) }
    )
    private val supplierRevisions = ConcurrentHashMap<String, AtomicLong>()
    private val supplierLocks = ConcurrentHashMap<String, Any>()
    private fun getSupplierLock(supplierId: String): Any = supplierLocks.computeIfAbsent(supplierId) { Any() }
    private val supplierInFlightPayments = ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()
    private fun getSupplierRevision(supplierId: String): Long = supplierRevisions.computeIfAbsent(supplierId) { AtomicLong(0L) }.get()
    private fun incrementSupplierRevision(supplierId: String): Long = supplierRevisions.computeIfAbsent(supplierId) { AtomicLong(0L) }.incrementAndGet()


    private var activeInvoicesQuery: SalesInvoicesQuery = SalesInvoicesQuery()
    private var activeInvoicesGeneration: Long? = null
    private var activeInvoicesCompanyId: ServerUlid = companyId

    init {
        rehydrateCompletedShiftClose()
        scope.launch {
            try {
                val pages = offlineLeaseStore.getCatalogPages(companyId, actorId, deviceId)
                if (pages.isNotEmpty()) {
                    val products = pages.flatMap { bytes ->
                        val page = com.example.data.mobile.readclient.ProductCatalogResponse.fromStrictJson(
                            StrictJsonParser.parseObject(String(bytes, Charsets.UTF_8))
                        )
                        require(page.companyId == companyId)
                        page.products
                    }
                    requireOfflineScope()
                    val edited = commandStore.editedProductIds(companyId.value, actorId.value, deviceId.value)
                    val cached = products.map {
                        val row = mapProductFromCatalog(it)
                        if (row.id in edited) row.copy(barcode = "", catalogBarcodeHint = null) else row
                    }
                    _productsFlow.update { if (catalogVersion.get() == 0L) cached else it }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { /* Never erase a newer online refresh. */ }
        }
        if (autoRefresh) refreshFromBackend()
    }

    private fun rehydrateCompletedShiftClose() {
        try {
            val completed = getLatestCompletedShiftClose()
            _shiftCloseSuccessFlow.value = completed
        } catch (_: Exception) {}
    }

    fun refreshFromBackend() {
        scope.launch {
            refreshProducts()
            if (currentSession.canReadCustomers()) refreshCustomers()
            refreshSuppliers()
            refreshPurchases()
            refreshExpenses()
            loadExpenseCategories()
            if (currentSession.canReadInvoices()) refreshInvoices()
            // Home and financial reports refresh on entry under the current grants.
        }
    }

    // Called under expenseLock. Durable command and draft state is independent.
    private fun clearDeniedExpenses(error: Throwable?) {
        when ((error as? HttpTransportException)?.httpStatusCode) {
            401, 403 -> Unit
            else -> return
        }
        expenseHistoryRead.generation++
        expenseCategoriesRead.generation++
        expenseReceiptWindow = null
        _expenseShopToday.value = null
        _expenseCategoriesFlow.value = emptyList()
        _expensesFlow.value = emptyList()
        _expenseDenialRevision.value++
    }

    private suspend fun <T> readExpenseData(
        source: ExpenseRead,
        admit: (CurrentAuthScope) -> Boolean = { true },
        request: () -> Result<StrictJsonObject>,
        decode: (StrictJsonObject) -> T,
        publish: (T, List<ExpenseEntry>) -> Unit
    ): Result<T> = withContext(ioDispatcher) {
        runCatching {
            val active = requireActiveScope()
            val (generation, prior) = synchronized(expenseLock) {
                check(admit(active)) { "Expense recovery superseded" }
                source.generation++
                source.generation to _expensesFlow.value
            }
            val response = request().mapCatching { root ->
                require(root.properties["company_id"].toNullableString() == companyId.value)
                decode(root)
            }
            val context = currentCoroutineContext()
            synchronized(expenseLock) {
                check(requireActiveScope() == active) { "Expense session changed" }
                // A newer timeout (including a replay refresh) cannot invalidate a denial.
                // Only a newer authorized snapshot supersedes it.
                if (generation > source.lastPublished) clearDeniedExpenses(response.exceptionOrNull())
                context.ensureActive()
                val value = response.getOrThrow()
                check(source.generation == generation) { "Stale expense read" }
                publish(value, prior)
                source.lastPublished = generation
                value
            }
        }
    }

    override suspend fun loadExpenseCategories(): Result<List<ServerExpenseCategory>> = readExpenseData(
        expenseCategoriesRead,
        request = { apiClient.getExpenseCategories(companyId) },
        decode = { root ->
            val rows = (root.properties["categories"] ?: root.properties["data"]) as StrictJsonArray
            rows.elements.map { row ->
                val fields = (row as StrictJsonObject).properties
                val id = requireNotNull(fields["id"]?.asString())
                require(ServerUlid.isValid(id))
                val ar = fields["name_ar"].toNullableString().orEmpty()
                val en = fields["name_en"].toNullableString().orEmpty()
                require(ar.isNotBlank() || en.isNotBlank())
                ServerExpenseCategory(id, ar, en, fields["code"].toNullableString())
            }
        },
        publish = { categories, _ -> _expenseCategoriesFlow.value = categories }
    )

    /** Explicit owner-configured bounds; coroutine cancellation preserves the last complete snapshot. */
    suspend fun prepareOfflineCatalog(maxPages: Int, maxProducts: Int, progress: (Int) -> Unit): Result<Unit> = withContext(ioDispatcher) {
        try {
            requireActiveScope()
            require(isOfflineSalesCapabilityEnabled && !isNetworkOffline)
            require(maxPages > 0 && maxProducts > 0)
            val started = catalogVersion.get()
            val pages = ArrayList<ByteArray>()
            val products = ArrayList<Product>()
            val cursors = HashSet<String>()
            val productIds = HashSet<String>()
            var cursor: String? = null
            var version: String? = null
            do {
                kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.let { if (!it.isActive) throw kotlinx.coroutines.CancellationException() }
                require(pages.size < maxPages) { "Offline preparation page limit reached" }
                val page = apiClient.getProducts(companyId, limit = 50, cursor = cursor, snapshotVersion = version,
                    verifiedBytes = { pages.add(it) }).getOrThrow()
                require(page.companyId == companyId)
                if (version == null) version = page.catalogSnapshotVersion
                require(page.catalogSnapshotVersion == version)
                require(page.products.all { productIds.add(it.id.value) }) { "Catalog contains duplicate product IDs" }
                products.addAll(page.products.map { mapProductFromCatalog(it) })
                require(products.size <= maxProducts) { "Offline preparation product limit reached" }
                progress(products.size)
                cursor = if (page.hasMore) requireNotNull(page.nextCursor) else null
                if (cursor != null) require(cursors.add(cursor)) { "Catalog cursor repeated" }
            } while (cursor != null)
            requireActiveScope()
            check(started == catalogVersion.get())
            offlineLeaseStore.saveCatalogPages(companyId, actorId, deviceId, requireNotNull(version), pages)
            _productsFlow.update { if (started == catalogVersion.get()) products else it }
            Result.success(Unit)
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (error: Exception) { Result.failure(error) }
    }

    override suspend fun refreshProducts(): Result<Unit> = withContext(ioDispatcher) {
        try {
            requireActiveScope()
            val version = catalogVersion.incrementAndGet()
            var verifiedPage: ByteArray? = null
            val page = apiClient.getProducts(companyId, limit = 50, verifiedBytes = { verifiedPage = it }).getOrThrow()
            require(page.companyId == companyId)
            val mapped = page.products.map { item -> mapProductFromCatalog(item) }
            requireActiveScope()
            _productsFlow.update { if (version == catalogVersion.get()) mapped else it }
            if (version != catalogVersion.get()) return@withContext Result.success(Unit)
            _productsHasMoreFlow.value = page.hasMore
            if (!page.hasMore && offlineLeaseStore.getLease(companyId, actorId, deviceId) == null) offlineLeaseStore.saveCatalogPages(companyId, actorId, deviceId,
                page.catalogSnapshotVersion, listOf(requireNotNull(verifiedPage)))
            Result.success(Unit)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    override suspend fun refreshCustomers(): Result<Unit> = withContext(ioDispatcher) {
        try {
            val scope = requireActiveScope()
            val revision = customerReads.start()
            val page = customerReads.check(apiClient.getCustomers(companyId, limit = 50)).getOrThrow()
            check(requireActiveScope() == scope) { "Session changed during customer refresh" }
            require(page.companyId == companyId)
            val mapped = page.customers.map { item ->
                Customer(
                    id = item.id.value,
                    nameAr = item.name,
                    nameEn = item.name,
                    phone = item.phone,
                    addressAr = null,
                    addressEn = null,
                    balanceExact = null,
                    creditLimitExact = null,
                    totalPurchasesExact = null,
                    isWalkIn = item.isWalkIn || item.id == walkInCustomerId,
                    code = item.code
                )
            }
            customerReads.publish(revision) {
                val rows = mapped.map { it.resolveWalkIn() }
                // Directory rows carry metadata only. Merge from the current
                // page at commit time so a redaction or denial cannot be undone.
                _customersFlow.update { current ->
                    val known = current.associateBy(Customer::id)
                    rows.map { it.copy(balanceExact = known[it.id]?.balanceExact) }
                }
                _customersHasMoreFlow.value = page.hasMore
            }
            Result.success(Unit)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    // Keep observing through the Main handoff, including redactions for off-page hits.
    // Use the same balance -> directory lock order as detail and payment publication.
    internal class PartyDelivery<Row, Balance>(
        private val order: BalanceReads<Row, Balance>,
        private val directory: DirectoryAccess
    ) : java.io.Closeable {
        // A denial between opening the observation and starting IO retires it too.
        private val openedAt = directory.start()
        private val observation = order.observeDelivery()

        fun detail(row: Row, update: (Row) -> Unit) = deliver { resolve ->
            update(resolve(listOf(row)).single())
        }

        fun publish(page: PartyPage<Row>, update: ((List<Row>) -> List<Row>) -> Unit) {
            if (page.directoryRevision == openedAt) deliver(update)
        }

        private fun deliver(update: ((List<Row>) -> List<Row>) -> Unit) {
            synchronized(order) {
                directory.ifCurrent(openedAt) {
                    update { rows -> order.resolve(observation, rows) }
                }
            }
        }

        override fun close() = order.finish(observation)
    }

    internal suspend fun collectCustomerBalances(update: (Long, Map<String, BigDecimal?>) -> Unit) =
        customerBalanceReads.collectChanges(update)

    internal suspend fun collectSupplierBalances(update: (Long, Map<String, SupplierBalance?>) -> Unit) =
        supplierBalanceReads.collectChanges(update)

    internal fun customerPartyDelivery() = PartyDelivery(customerBalanceReads, customerReads)
    internal fun supplierPartyDelivery() = PartyDelivery(supplierBalanceReads, supplierReads)

    override suspend fun searchCustomers(query: String, cursor: String?): Result<PartyPage<Customer>> = withContext(ioDispatcher) {
        if (authScopeProvider != null && !isScopeActive()) {
            return@withContext Result.failure(SecurityException("Scope validation failed: current session is superseded or revoked."))
        }
        val before = requireActiveScope()
        val trimmed = query.trim()
        if (trimmed.isBlank()) {
            return@withContext Result.success(PartyPage(_customersFlow.value))
        }
        try {
            val revision = customerReads.start()
            val res = customerReads.check(apiClient.getCustomers(companyId, search = trimmed, limit = 30, cursor = cursor))
            if (res.isSuccess) {
                kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.let { if (!it.isActive) throw kotlinx.coroutines.CancellationException() }
                check(requireActiveScope() == before) { "Session changed during customer search" }
                val page = res.getOrThrow()
                require(page.companyId == companyId) { "Customer directory company mismatch" }
                val next = page.nextCursor.takeIf { page.hasMore && it != cursor }
                customerReads.publish(revision) {
                    val known = _customersFlow.value.associateBy(Customer::id)
                    val list = page.customers.map { item ->
                        val existing = known[item.id.value]
                        Customer(
                            id = item.id.value,
                            nameAr = item.name,
                            nameEn = item.name,
                            phone = item.phone,
                            addressAr = existing?.addressAr,
                            addressEn = existing?.addressEn,
                            balanceExact = existing?.balanceExact,
                            creditLimitExact = existing?.creditLimitExact,
                            totalPurchasesExact = existing?.totalPurchasesExact,
                            isWalkIn = item.isWalkIn || item.id == walkInCustomerId,
                            code = item.code,
                            isDetailLoaded = existing?.isDetailLoaded ?: false
                        ).resolveWalkIn()
                    }
                    val matches = list.associateBy(Customer::id)
                    _customersFlow.update { rows ->
                        rows.map { row ->
                            val fresh = matches[row.id] ?: return@map row
                            row.copy(nameAr = fresh.nameAr, nameEn = fresh.nameEn, phone = fresh.phone,
                                code = fresh.code, isWalkIn = fresh.isWalkIn)
                        }
                    }
                    Result.success(PartyPage(list.distinctBy(Customer::id), page.hasMore, next, revision))
                }
            } else {
                Result.failure(res.exceptionOrNull() ?: RuntimeException("Failed to search customers"))
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Result.failure(e)
        }
    }

    // Preserve the last verified search result even when it is outside the first page.
    @Volatile private var verifiedSearch: Pair<Long, Product>? = null

    private fun verifiesSaleCode(row: Product, code: String, scope: CurrentAuthScope): Boolean {
        val unit = row.productUnitId ?: return false
        val detail = apiClient.getProduct(companyId, ServerUlid.parse(row.id)).getOrNull()?.properties
        check(requireActiveScope() == scope)
        return (detail?.get("id") as? StrictJsonString)?.value == row.id &&
            (detail?.get("sale_unit_id") as? StrictJsonString)?.value == unit &&
            (detail?.get("sale_barcode") as? StrictJsonString)?.value == code
    }

    internal suspend fun resolveSaleBarcode(code: String): Product? = withContext(ioDispatcher) {
        if (code.isBlank() || code != code.trim() || code.length > 128 || !isScopeActive() ||
            "sales.invoice.create" !in permissions ||
            ("inventory.stock.view" !in permissions && "inventory.product.manage" !in permissions)
        ) return@withContext null
        val version = catalogVersion.get()
        val rows = _productsFlow.value
        val candidates = rows.filter { it.barcode == code || it.catalogBarcodeHint == code }
        val row = candidates.singleOrNull()
        if (row == null && candidates.isNotEmpty()) return@withContext null
        if (row != null && rows.count { it.id == row.id } != 1) return@withContext null
        // Only a detail-confirmed mapping in this scoped catalog survives a network outage.
        if (row != null && (row.catalogBarcodeHint != code || row.productUnitId == null)) return@withContext null
        if (row != null && row.barcode == code) return@withContext row
        val previous = verifiedSearch?.takeIf { it.first == version && it.second.barcode == code }?.second
        if (previous != null && (row?.copy(barcode = code) == previous ||
                (row == null && rows.none { it.id == previous.id }))) return@withContext previous
        if (isNetworkOffline) return@withContext null
        val before = requireActiveScope()
        val verified = if (row != null && !_productsHasMoreFlow.value) {
            if (!verifiesSaleCode(row, code, before)) return@withContext null
            row.copy(barcode = code)
        } else {
            // A partial catalog cannot establish uniqueness. Search once, never per row.
            searchProductsOnServer(code).getOrNull()?.singleOrNull { it.barcode == code }
                ?: return@withContext null
        }
        check(requireActiveScope() == before)
        if (version != catalogVersion.get() || rows !== _productsFlow.value) return@withContext null
        if (row != null) {
            if (row.copy(barcode = code) != verified) return@withContext null
            if (!_productsFlow.compareAndSet(rows, rows.map { if (it === row) verified else it })) return@withContext null
        } else if (rows.any { it.id == verified.id }) return@withContext null
        verified
    }

    override suspend fun searchProductsOnServer(query: String, limit: Int): Result<List<Product>> = withContext(ioDispatcher) {
        if (authScopeProvider != null && !isScopeActive()) {
            return@withContext Result.failure(SecurityException("Scope validation failed: current session is superseded or revoked."))
        }
        val before = requireActiveScope()
        val version = catalogVersion.get()
        val trimmed = query.trim()
        if (trimmed.isBlank()) {
            return@withContext Result.success(_productsFlow.value.take(limit))
        }
        try {
            val res = apiClient.getProducts(companyId, limit = limit, search = trimmed)
            if (res.isSuccess) {
                kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.let { if (!it.isActive) throw kotlinx.coroutines.CancellationException() }
                check(requireActiveScope() == before) { "Session changed during product search" }
                val page = res.getOrThrow()
                require(page.companyId == companyId)
                val list = page.products.map { item -> mapProductFromCatalog(item) }
                val exact = page.products.singleOrNull { it.barcode == trimmed }
                val candidate = list.singleOrNull { it.id == exact?.id?.value && it.catalogBarcodeHint == trimmed }
                if (!page.hasMore && candidate != null && list.count { it.id == candidate.id } == 1 &&
                    verifiesSaleCode(candidate, trimmed, before)) {
                    val verified = candidate.copy(barcode = trimmed)
                    if (catalogVersion.get() == version) verifiedSearch = version to verified
                    return@withContext Result.success(list.map { if (it === candidate) verified else it })
                }
                Result.success(list)
            } else {
                Result.failure(res.exceptionOrNull() ?: RuntimeException("Failed to search products"))
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Result.failure(e)
        }
    }

    /**
     * Exact-ID warehouse-scoped product lookup for draft/intent verification.
     *
     * - Enforces active auth scope and cancellation checks before and after every chunk.
     * - Requires a canonical Crockford ULID [warehouseId] matching [defaultWarehouse.id] (never fabricates).
     * - Deduplicates [productIds], bounds total distinct IDs to [ContractConstants.MAX_LINE_ITEMS],
     *   and chunks sequentially by `<= 30` ([ProductLookupQuery.MAX_LOOKUP_IDS]).
     * - Preserves full [ProductCatalogItem] units/conversions without mapping through [mapProductFromCatalog]
     *   and without touching `_productsFlow`, `_productsHasMoreFlow`, or `offlineLeaseStore`.
     */
    override suspend fun lookupProductsByIds(
        productIds: List<String>,
        warehouseId: String?
    ): Result<ProductLookupBatchResult> = withContext(ioDispatcher) {
        if (authScopeProvider != null && !isScopeActive()) {
            return@withContext Result.failure(SecurityException("Scope validation failed: current session is superseded or revoked."))
        }
        if (warehouseId.isNullOrBlank() || !ServerUlid.isValid(warehouseId)) {
            return@withContext Result.failure(IllegalArgumentException("A canonical Crockford ULID warehouse_id is required for exact-ID lookup."))
        }
        val requestedWarehouse = ServerUlid.parse(warehouseId)
        if (requestedWarehouse != defaultWarehouse.id) {
            return@withContext Result.failure(IllegalStateException("Lookup warehouse_id ($requestedWarehouse) does not match active session warehouse (${defaultWarehouse.id})."))
        }
        if (productIds.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("At least one product ID is required for exact-ID lookup."))
        }
        val distinctIds = LinkedHashSet<ServerUlid>(productIds.size)
        for (rawId in productIds) {
            if (!ServerUlid.isValid(rawId)) {
                return@withContext Result.failure(IllegalArgumentException("Invalid product ULID for exact-ID lookup: '$rawId'"))
            }
            distinctIds.add(ServerUlid.parse(rawId))
        }
        val orderedDistinct = distinctIds.toList()
        if (orderedDistinct.size > ContractConstants.MAX_LINE_ITEMS) {
            return@withContext Result.failure(
                IllegalArgumentException("Exact-ID lookup exceeds maximum bounded ${ContractConstants.MAX_LINE_ITEMS} distinct products (got ${orderedDistinct.size}).")
            )
        }

        try {
            val before = requireActiveScope()
            val aggregated = LinkedHashMap<String, ProductCatalogItem>(orderedDistinct.size)
            val chunks = orderedDistinct.chunked(ProductLookupQuery.MAX_LOOKUP_IDS)
            for (chunk in chunks) {
                kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.let {
                    if (!it.isActive) throw kotlinx.coroutines.CancellationException()
                }
                if (authScopeProvider != null && !isScopeActive()) {
                    throw SecurityException("Scope validation failed: current session is superseded or revoked.")
                }
                check(requireActiveScope() == before) { "Session changed during exact-ID product lookup" }

                val query = ProductLookupQuery(ids = chunk, warehouseId = requestedWarehouse)
                val res = apiClient.lookupProducts(companyId, query)
                if (res.isFailure) {
                    val err = res.exceptionOrNull() ?: RuntimeException("Exact-ID product lookup failed")
                    if (err is kotlinx.coroutines.CancellationException) throw err
                    return@withContext Result.failure(err)
                }

                kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.let {
                    if (!it.isActive) throw kotlinx.coroutines.CancellationException()
                }
                if (authScopeProvider != null && !isScopeActive()) {
                    throw SecurityException("Scope validation failed: current session is superseded or revoked.")
                }
                check(requireActiveScope() == before) { "Session changed during exact-ID product lookup" }

                val page = res.getOrThrow()
                check(page.companyId == companyId) { "Tenant mismatch in exact-ID product lookup" }
                check(page.lookupContext.warehouseId == requestedWarehouse) { "Warehouse mismatch in exact-ID product lookup" }
                check(page.lookupContext.requestedIds == chunk) { "Requested IDs mismatch in exact-ID product lookup" }

                for (item in page.products) {
                    if (aggregated.put(item.id.value, item) != null) {
                        throw IllegalStateException("Duplicate product ID returned across lookup chunks: ${item.id.value}")
                    }
                }
            }

            Result.success(
                ProductLookupBatchResult(
                    companyId = companyId,
                    warehouseId = requestedWarehouse,
                    requestedIds = orderedDistinct,
                    productsById = aggregated
                )
            )
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Result.failure(e)
        }
    }

    override suspend fun refreshSuppliers(search: String?): Result<Unit> = withContext(ioDispatcher) {
        if (authScopeProvider != null && !isScopeActive()) {
            return@withContext Result.failure(SecurityException("Scope validation failed: current session is superseded or revoked."))
        }
        val before = requireActiveScope()
        val read = supplierBalanceReads.start()
        try {
            val revision = supplierReads.start()
            val res = supplierReads.check(apiClient.getSuppliers(companyId, search = search))
            if (res.isSuccess) {
                kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.let { if (!it.isActive) throw kotlinx.coroutines.CancellationException() }
                check(requireActiveScope() == before) { "Session changed during supplier refresh" }

                val root = res.getOrThrow().also { it.requirePartyScope() }
                val hasMore = (root.properties["has_more"] as? StrictJsonBoolean)?.value
                    ?: (root.properties["has_more"].toNullableString()?.toBooleanStrictOrNull() ?: false)
                val dataElem = root.properties["suppliers"] ?: root.properties["data"] ?: root.properties["items"]
                if (dataElem is com.example.data.mobile.contract.StrictJsonArray) {
                    val list = (0 until dataElem.size).mapNotNull { i ->
                        val obj = dataElem[i] as? com.example.data.mobile.contract.StrictJsonObject ?: return@mapNotNull null
                        parseSupplier(obj)
                    }
                    if (search.isNullOrBlank()) {
                        supplierBalanceReads.publish(read, list) { current ->
                            supplierReads.publish(revision) {
                                _suppliersHasMoreFlow.value = hasMore
                                _suppliersFlow.value = current
                            }
                        }
                    }
                }
                Result.success(Unit)
            } else {
                _lastRefreshError.value = res.exceptionOrNull()?.message
                Result.failure(res.exceptionOrNull() ?: RuntimeException("Failed to refresh suppliers"))
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            _lastRefreshError.value = e.message
            Result.failure(e)
        } finally {
            supplierBalanceReads.finish(read)
        }
    }

    override suspend fun refreshSuppliers(): Result<Unit> = refreshSuppliers(null)

    override suspend fun searchSuppliers(query: String): Result<PartyPage<Supplier>> = withContext(ioDispatcher) {
        if (authScopeProvider != null && !isScopeActive()) {
            return@withContext Result.failure(SecurityException("Scope validation failed: current session is superseded or revoked."))
        }
        val before = requireActiveScope()
        val trimmed = query.trim()
        if (trimmed.isBlank()) {
            return@withContext Result.success(PartyPage(_suppliersFlow.value))
        }
        val read = supplierBalanceReads.start()
        try {
            val revision = supplierReads.start()
            val res = supplierReads.check(apiClient.getSuppliers(companyId, search = trimmed, limit = 50))
            if (res.isSuccess) {
                kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.let { if (!it.isActive) throw kotlinx.coroutines.CancellationException() }
                check(requireActiveScope() == before) { "Session changed during supplier search" }
                val root = res.getOrThrow().also { it.requirePartyScope() }
                val dataElem = root.properties["suppliers"] ?: root.properties["data"] ?: root.properties["items"]
                val list = if (dataElem is com.example.data.mobile.contract.StrictJsonArray) {
                    (0 until dataElem.size).mapNotNull { i ->
                        val obj = dataElem[i] as? com.example.data.mobile.contract.StrictJsonObject ?: return@mapNotNull null
                        parseSupplier(obj)
                    }
                } else emptyList()
                supplierBalanceReads.publish(read, list) { current ->
                    supplierReads.publish(revision) {
                        val matches = current.associateBy(Supplier::id)
                        _suppliersFlow.update { directory -> directory.map { matches[it.id] ?: it } }
                        val more = (root.properties["has_more"] as? StrictJsonBoolean)?.value == true
                        Result.success(PartyPage(current.distinctBy(Supplier::id), more, directoryRevision = revision))
                    }
                }
            } else {
                Result.failure(res.exceptionOrNull() ?: RuntimeException("Failed to search suppliers"))
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Result.failure(e)
        } finally {
            supplierBalanceReads.finish(read)
        }
    }

    private fun StrictJsonObject.requirePartyScope() {
        if ("currency" in properties) {
            require(properties["currency"].toNullableString() == baseCurrency) { "Directory currency mismatch" }
        }
        if ("company_id" in properties) {
            require(properties["company_id"].toNullableString() == companyId.value) { "Directory company mismatch" }
        }
    }

    private fun parseSupplier(obj: com.example.data.mobile.contract.StrictJsonObject): Supplier? {
        obj.requirePartyScope()
        val id = obj.properties["id"].toNullableString() ?: return null
        val code = obj.properties["code"].toNullableString()
        val name = obj.properties["name"].toNullableString()
            ?: obj.properties["name_ar"].toNullableString()
            ?: obj.properties["name_en"].toNullableString()
            ?: return null
        val company = obj.properties["company_name"].toNullableString() ?: obj.properties["company"].toNullableString()
        val phone = obj.properties["phone"].toNullableString()
        val (balanceExact, advancesExact) = obj.supplierBalance()
        return Supplier(
            id = id,
            code = code,
            nameAr = name,
            nameEn = name,
            companyAr = company,
            companyEn = company,
            phone = phone,
            balanceOwedExact = balanceExact,
            advancesExact = advancesExact
        )
    }

    private val historyMutex = Mutex()
    private val historyStatus = MutableStateFlow(PurchaseHistoryStatus.LOADING)
    val purchaseHistoryStatus: StateFlow<PurchaseHistoryStatus> = historyStatus.asStateFlow()

    internal suspend fun refreshPurchases() {
        if (!currentSession.canReadBills()) return
        withContext(ioDispatcher) {
            historyMutex.withLock { loadPurchasePages() }
        }
    }

    private suspend fun loadPurchasePages() {
        val active = historyScope() ?: return
        val prior = _purchasesFlow.value.associateBy { it.id }
        val bills = mutableListOf<PurchaseBill>()
        historyStatus.value = PurchaseHistoryStatus.LOADING
        try {
            var beforeId: ServerUlid? = null
            do {
                currentCoroutineContext().ensureActive()
                check(requireActiveScope() == active)
                val response = apiClient.getPurchases(companyId, beforeId).getOrThrow()
                currentCoroutineContext().ensureActive()
                check(requireActiveScope() == active)
                val fields = response.properties
                val legacy = beforeId == null && "has_more" !in fields && "next_before_id" !in fields
                if (!legacy || "company_id" in fields) {
                    require(fields["company_id"]?.asString() == companyId.value)
                }
                // Laravel publishes the same ordered rows under both aliases.
                val purchases = fields["purchases"]
                val data = fields["data"]
                require(purchases == null || data == null || purchases == data)
                val rows = requireNotNull(purchases ?: data).asArray()
                fields["count"]?.let { require(it.asInt() == rows.size) }
                // Only a fully validated page can contribute to a partial history.
                val page = ArrayList<PurchaseBill>(rows.size)
                for (row in rows.elements) {
                    val bill = parseAuthoritativePurchaseBill(row.asObject())
                    // The index is strictly descending, including across page boundaries.
                    if (!legacy) {
                        val preceding = page.lastOrNull()?.id ?: beforeId?.value
                        require(preceding == null || bill.id < preceding)
                    }
                    page.add(bill)
                }
                if (legacy) {
                    require(page.distinctBy { it.id }.size == page.size)
                    bills.addAll(page)
                    break
                }
                val more = requireNotNull(fields["has_more"] as? StrictJsonBoolean).value
                val cursor = fields["next_before_id"]
                beforeId = if (more) {
                    require(rows.size > 0)
                    val next = ServerUlid.parse(requireNotNull(cursor).asString())
                    require(next.value == page.last().id)
                    next
                } else {
                    require(cursor == null || cursor == StrictJsonNull)
                    null
                }
                bills.addAll(page)
            } while (beforeId != null)

            if (publishPurchases(active, prior, bills, complete = true)) {
                historyStatus.value = PurchaseHistoryStatus.COMPLETE
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // A known denial takes precedence over cancellation of this refresh. Only
            // invalidate this session's in-memory projection, never durable commands.
            val status = (error as? com.example.data.mobile.readclient.http.HttpTransportException)?.httpStatusCode
            val denied = status == 401 || status == 403
            if (denied && historyScope() == active) _purchasesFlow.value = emptyList()
            currentCoroutineContext().ensureActive()
            if (historyScope() != active) return
            if (!denied && error !is SecurityException) {
                if (!publishPurchases(active, prior, bills, complete = false)) return
            }
            _lastRefreshError.value = error.message
        } finally {
            if (historyStatus.value == PurchaseHistoryStatus.LOADING && isScopeActive()) markHistoryIncomplete()
        }
    }

    private fun historyScope(): CurrentAuthScope? = try {
        requireActiveScope()
    } catch (_: SecurityException) {
        null
    }

    private fun markHistoryIncomplete() {
        historyStatus.value = if (_purchasesFlow.value.isEmpty()) PurchaseHistoryStatus.FAILED
            else PurchaseHistoryStatus.INCOMPLETE
    }

    private suspend fun publishPurchases(
        active: CurrentAuthScope,
        prior: Map<String, PurchaseBill>,
        fetched: List<PurchaseBill>,
        complete: Boolean
    ): Boolean {
        // Recheck the full scope and cancellation on every retry, after the potentially large merge.
        val context = currentCoroutineContext()
        _purchasesFlow.update { current ->
            val merged = linkedMapOf<String, PurchaseBill>()
            for (row in current) if (prior[row.id] != row) merged[row.id] = row
            val result = if (complete && merged.isEmpty()) fetched else {
                for (row in fetched) merged.putIfAbsent(row.id, row)
                if (!complete) for (row in current) merged.putIfAbsent(row.id, row)
                merged.values.sortedByDescending { it.id }
            }
            if (historyScope() != active) return false
            context.ensureActive()
            result
        }
        return true
    }

    private fun expenseDay(value: String?): String? = value?.let {
        runCatching {
            MerchantReadValidationUtils.validateDateString(it, "expense day")
            it
        }.getOrNull()
    }

    private fun receiptDay(snapshot: StrictJsonObject): String {
        expenseDay(snapshot.properties["expense_date"].toNullableString())?.let { return it }
        val posted = snapshot.properties["posted_at"].toNullableString() ?: return ""
        if (posted.length == 10) return expenseDay(posted).orEmpty()
        return runCatching {
            MerchantReadValidationUtils.validateDateTime(posted, "posted_at")
            posted.take(10)
        }.getOrNull().orEmpty()
    }

    override suspend fun refreshExpenses(): Result<Unit> = readExpenseHistory { true }

    private suspend fun readExpenseHistory(admit: (CurrentAuthScope) -> Boolean): Result<Unit> = readExpenseData(
        expenseHistoryRead,
        admit = admit,
        request = { apiClient.getExpenses(companyId) },
        decode = { root ->
            val rows = (root.properties["expenses"] ?: root.properties["data"]) as StrictJsonArray
            val entries = rows.elements.map { row ->
                val fields = (row as StrictJsonObject).properties
                fun field(key: String) = requireNotNull(fields[key]?.asString())
                val id = field("id")
                val currency = field("currency")
                require(ServerUlid.isValid(id) && ContractConstants.CURRENCY_CODE_REGEX.matches(currency))
                val title = field("title")
                ExpenseEntry(
                    id, field("date"), title, title, ExpenseCategory.OTHER,
                    BigDecimal(fields["amount"]?.asString() ?: field("amount_ils")),
                    field("paid_from"), currency, field("category_name"),
                    categoryNameEn = fields["category_name_en"].toNullableString(),
                    voucherNumber = fields["expense_number"].toNullableString(),
                    reversed = fields["status"]?.asString() == "reversed"
                )
            }
            require(entries.distinctBy { it.id }.size == entries.size)
            expenseDay(root.properties["shop_today"].toNullableString()) to entries
        },
        publish = { (today, entries), prior ->
            // Only receipts can have been inserted since this latest GET started.
            // A matching server row always wins, including a subsequent reversal.
            val known = (prior + entries).mapTo(mutableSetOf()) { it.id }
            val concurrent = _expensesFlow.value.filterNot { it.id in known }
            if (expenseReceiptWindow == null) expenseReceiptWindow = Any()
            _expenseShopToday.value = today
            _expensesFlow.value = (concurrent + entries).take(expenseHistoryLimit)
        }
    ).map { Unit }

    private fun mapProductFromCatalog(item: ProductCatalogItem): Product {
        val defaultPackaging = item.units.firstOrNull { it.isDefaultSale }
            ?: item.units.firstOrNull { it.productUnitId == item.defaultUnit.productUnitId }
            ?: item.units.firstOrNull()
        val bootstrapDefaultUnit = if (defaultPackaging == null) {
            bootstrapUnits.firstOrNull { it.id == item.defaultUnit.unitId }
        } else {
            null
        }
        val resolvedUnitAr = when {
            defaultPackaging != null -> defaultPackaging.name
            item.defaultUnit.unitId == item.baseUnit.id -> item.baseUnit.name
            bootstrapDefaultUnit != null -> bootstrapDefaultUnit.name
            else -> ""
        }
        val resolvedUnitEn = when {
            defaultPackaging != null -> defaultPackaging.code
            item.defaultUnit.unitId == item.baseUnit.id -> item.baseUnit.code
            bootstrapDefaultUnit != null -> bootstrapDefaultUnit.code
            else -> ""
        }
        val priceExact = (if (defaultPackaging != null) defaultPackaging.salePrice?.value else item.defaultUnit.salePrice?.value)
            ?: item.unitPrice?.value?.multiply(defaultPackaging?.conversionToBase?.value ?: item.defaultUnit.conversionToBase.value)
        val stockCountExact = item.availableQuantity.value
        val conversionExact = defaultPackaging?.conversionToBase?.value ?: item.defaultUnit.conversionToBase.value
        val productUnitUlid = defaultPackaging?.productUnitId?.value ?: item.defaultUnit.productUnitId.value

        val tax = item.taxRateId?.let { id ->
            bootstrapTaxes.singleOrNull { it.id == id && item.taxRate?.value?.compareTo(it.rate.value) == 0 }
        }
        return Product(
            id = item.id.value,
            nameAr = item.name,
            nameEn = item.name,
            category = ProductCategory.ALL,
            // Lists (including restored pages) may describe a different or unspecified package.
            barcode = "",
            catalogBarcodeHint = item.barcode?.takeIf {
                val unit = item.units.singleOrNull { it.isDefaultSale }
                unit != null && unit.productUnitId == item.defaultUnit.productUnitId &&
                    unit.unitId == item.defaultUnit.unitId && unit.unitId == unit.productUnitId &&
                    unit.conversionToBase.value.compareTo(item.defaultUnit.conversionToBase.value) == 0 &&
                    item.units.count { it.unitId == unit.unitId || it.productUnitId == unit.productUnitId } == 1
            },
            priceExact = priceExact,
            costExact = null,
            unitAr = resolvedUnitAr,
            unitEn = resolvedUnitEn,
            stockCount = stockCountExact.toInt(),
            stockCountExact = stockCountExact,
            stockUnitAr = item.baseUnit.name,
            stockUnitEn = item.baseUnit.code,
            minStockThreshold = null, // Catalog rows do not include a reorder threshold.
            accentHex = 0xFF2E7D32,
            isStockTracked = item.isTracked,
            warehouseName = defaultWarehouse.name,
            lotBatchCode = null,
            expiryDate = null,
            isWeightedDisplayOnly = false,
            productUnitId = productUnitUlid,
            conversionToBaseExact = conversionExact,
            taxRateId = tax?.id?.value,
            taxRateExact = tax?.rate?.value,
            isTaxInclusive = tax?.calculation == "inclusive",
            saleCurrencyMinorUnits = currencyMinorUnits,
            sku = item.sku
        )
    }

    // -------------------------------------------------------------------------
    // Session & Business Info
    // -------------------------------------------------------------------------

    override fun getCurrentSession(): UserSession = currentSession

    override fun getBusinessInfo(): BusinessInfo = businessInfo

    override fun activeWarehouseId(): String? = defaultWarehouse.id.value

    override fun activeWarehouseName(): String? = defaultWarehouse.name

    override fun currentAuthScopeSnapshot(): CurrentAuthScope? = authScopeProvider?.invoke()

    override fun activeCurrencyMinorUnits(): Int = currencyMinorUnits

    // -------------------------------------------------------------------------
    // Product & Inventory
    // -------------------------------------------------------------------------

    override fun getProducts(): List<Product> = _productsFlow.value

    override fun searchProducts(query: String, category: ProductCategory, limit: Int): List<Product> {
        val all = _productsFlow.value
        if (query.isBlank() && category == ProductCategory.ALL) return all.take(limit)
        return all.filter { prod ->
            val matchesCat = category == ProductCategory.ALL || prod.category == category
            val matchesQuery = query.isBlank() || prod.computeSearchScore(query.trim()) > 0
            matchesCat && matchesQuery
        }.take(limit)
    }

    override fun findProductById(id: String): Product? = _productsFlow.value.firstOrNull { it.id == id }

    // Snapshots belong to one authenticated generation. Pending writes survive it.
    private val editScope = Any()

    class EditReview internal constructor(
        internal val id: String, internal val scope: Any, internal val key: String,
        internal val digest: String, internal val changes: Map<String, Pair<String?, String>>
    )

    private fun pendingEdit(id: String) =
        commandStore.getActiveDraftRecord(companyId.value, actorId.value, deviceId.value, "product.edit.$id")

    private suspend fun checkedChanges(id: String, bytes: ByteArray): Map<String, Pair<String?, String>> {
        val detail = loadProductEdit(id)
        val root = StrictJsonParser.parseObject(bytes.decodeToString()).properties
        val price = root["sale_price_change"]?.asObject()?.properties
        val edit = price ?: root.getValue("catalog_edit").asObject().properties
        val unit = edit.getValue("unit_id").asString()
        check(unit == detail.baseUnitId)
        fun change(fields: Map<String, StrictJsonElement>, field: String) =
            fields.getValue("previous").toNullableString() to fields.getValue(field).asString()
        if (price != null) {
            check(detail.supportsPrice(unit))
            return mapOf("price" to change(price, "price"))
        }
        return edit.filterKeys { it != "unit_id" }.mapValues { (field, value) ->
            check(when (field) {
                "cost" -> detail.canEditCost
                "barcode" -> detail.canEditBarcode
                "name_ar", "name_en" -> detail.canEditNames
                else -> false
            })
            change(value.asObject().properties, "value")
        }
    }

    suspend fun reviewProductEdit(id: String): EditReview? = withContext(ioDispatcher) {
        val scope = requireActiveScope()
        check(currentSession.canEditProducts())
        val record = pendingEdit(id) ?: return@withContext null
        val changes = checkedChanges(id, commandStore.decryptPayload(record))
        check(requireActiveScope() == scope)
        EditReview(id, editScope, record.idempotencyKey, record.payloadDigest, changes)
    }

    suspend fun retryProductEdit(review: EditReview) = withContext(ioDispatcher) {
        check(review.scope === editScope && currentSession.canEditProducts())
        submitProductEdit(review.id, null, review)
    }

    private suspend fun submitProductEdit(
        id: String, payload: String?, review: EditReview? = null, beforeNew: suspend () -> Unit = {}
    ) {
        val scope = requireActiveScope()
        val type = "product.edit.$id"
        val pending = pendingEdit(id)
        val requested = payload?.let { CanonicalJsonSerializer.serializeToUtf8Bytes(StrictJsonParser.parseObject(it)) }
        val bytes = if (pending == null) {
            check(review == null)
            requireNotNull(requested)
        } else {
            val stored = commandStore.decryptPayload(pending)
            if (review == null) {
                check(stored.contentEquals(requested)) {
                    "أعد فتح التعديل لمراجعة الطلب السابق | Reopen the editor to review the previous change"
                }
            } else {
                check(review.key == pending.idempotencyKey && review.digest == pending.payloadDigest)
            }
            val changes = checkedChanges(id, stored)
            check(review == null || changes == review.changes)
            stored
        }
        val key = pending?.idempotencyKey ?: UUID.randomUUID().toString()
        val body = bytes.decodeToString()
        val fields = StrictJsonParser.parseObject(body).properties
        val price = fields["sale_price_change"]?.asObject()?.properties?.getValue("price")?.asString()
        val edit = fields["catalog_edit"]?.asObject()?.properties
        val code = edit?.get("barcode")?.asObject()?.properties?.getValue("value")?.asString()
        check(price != null || edit != null)
        check(edit?.containsKey("cost") != true || currentSession.canViewCost())
        if (pending == null) beforeNew()
        check(requireActiveScope() == scope)
        val result = executeDurableCommand(type, pending?.commandId ?: key, key, bytes, validateResponse = { response ->
            runCatching {
                val ack = response.properties
                check(ack["id"]?.asString() == id)
                if (price != null) {
                    check(ack["sale_price"]?.asString()?.toBigDecimal()?.compareTo(price.toBigDecimal()) == 0)
                } else {
                    check((ack["catalog_saved"] as? StrictJsonBoolean)?.value == true)
                    check(code == null || ack["barcode"]?.asString() == code)
                }
                response
            }
        }) { originalKey -> apiClient.putProduct(companyId, ServerUlid.parse(id), body, originalKey) }
        refreshEditedProduct(id, scope)
        result.getOrThrow()
    }

    private suspend fun refreshEditedProduct(id: String, scope: CurrentAuthScope) {
        // An acknowledgement describes the original write, possibly before later edits.
        val version = catalogVersion.incrementAndGet()
        _productsFlow.update { rows ->
            rows.map { if (it.id == id) it.copy(barcode = "", catalogBarcodeHint = null) else it }
        }
        val item = lookupProductsByIds(listOf(id), defaultWarehouse.id.value).getOrNull()?.productsById?.get(id)
        val detail = item?.let {
            try { loadProductEdit(id) }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { null }
        }
        val fresh = item?.let { mapProductFromCatalog(it) }?.let { row ->
            val confirmedCode = row.catalogBarcodeHint?.takeIf {
                detail?.saleUnitId == row.productUnitId && detail?.saleBarcode == it
            }
            row.copy(
                nameAr = detail?.nameAr ?: row.nameAr,
                nameEn = detail?.nameEn ?: row.nameEn,
                costExact = detail?.cost,
                barcode = confirmedCode.orEmpty(),
                catalogBarcodeHint = confirmedCode
            )
        }
        check(requireActiveScope() == scope)
        _productsFlow.update { rows ->
            if (version != catalogVersion.get()) rows
            else if (fresh == null) rows.filterNot { it.id == id }
            else if (rows.none { it.id == id }) rows + fresh
            else rows.map { if (it.id == id) fresh else it }
        }
    }

    override suspend fun updateProductPrice(expected: Product, newPriceIls: BigDecimal, operator: UserSession): Result<Unit> = withContext(ioDispatcher) {
        val currentScope = authScopeProvider?.invoke()
        if (authScopeProvider != null && (currentScope == null || currentScope.companyId != companyId || currentScope.actorId != actorId || currentScope.deviceId != deviceId)) {
            return@withContext Result.failure(SecurityException("Scope validation failed: current session is superseded or revoked."))
        }
        if (!isScopeActive() || operator.id != currentSession.id || operator.isDemoSession || !operator.canEditProducts() || !currentSession.canEditProducts()) {
            return@withContext Result.failure(SecurityException("Session changed"))
        }
        val productId = expected.id
        if (!ServerUlid.isValid(productId)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid product ULID: $productId"))
        }
        val unit = expected.productUnitId
        if (unit == null || !ServerUlid.isValid(unit) || newPriceIls.signum() <= 0 || newPriceIls.stripTrailingZeros().scale() > currencyMinorUnits) {
            return@withContext Result.failure(IllegalArgumentException("راجع الوحدة والسعر | Check the unit and price"))
        }
        val newPriceExact = newPriceIls.setScale(currencyMinorUnits, RoundingMode.UNNECESSARY)
        runCatching {
            submitProductEdit(productId, apiClient.pricePayload(ServerUlid.parse(unit), expected.priceExact, newPriceExact)) {
                val cached = findProductById(productId)
                if (cached != null && !expected.matchesSalePrice(cached)) stalePriceFailure().getOrThrow()
                check(loadProductEdit(productId).supportsPrice(unit)) {
                    "لا يمكن تعديل سعر هذه الوحدة | This unit’s price cannot be edited"
                }
            }
        }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
    }

    override suspend fun adjustProductStock(
        productId: String,
        adjustment: Int,
        reason: String,
        operator: UserSession
    ): Result<StockMovement> = adjustProductStock(productId, adjustment, reason, operator, "")

    override suspend fun adjustProductStock(
        productId: String,
        adjustment: Int,
        reason: String,
        operator: UserSession,
        operationId: String
    ): Result<StockMovement> = adjustProductStockExact(
        productId = productId,
        deltaExact = BigDecimal.valueOf(adjustment.toLong()),
        reason = reason,
        operator = operator,
        operationId = operationId
    )

    suspend fun adjustProductStockExact(
        productId: String,
        deltaExact: BigDecimal,
        reason: String,
        operator: UserSession,
        operationId: String = ""
    ): Result<StockMovement> = withContext(ioDispatcher) {
        requireActiveScope()
        if (!ServerUlid.isValid(productId)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid product ULID: $productId"))
        }
        if (deltaExact.compareTo(BigDecimal.ZERO) == 0) {
            return@withContext Result.failure(IllegalArgumentException("Adjustment delta cannot be zero."))
        }
        if (reason.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Adjustment reason is required."))
        }

        val effectiveOpId = if (operationId.isNotBlank()) operationId else UUID.randomUUID().toString()
        val commandId = effectiveOpId
        val idempotencyKey = if (effectiveOpId.startsWith("adj-")) effectiveOpId else "adj-$effectiveOpId"

        val payloadObj = StrictJsonObject(
            mapOf(
                "product_id" to StrictJsonString(productId),
                "warehouse_id" to StrictJsonString(defaultWarehouse.id.value),
                "delta" to StrictJsonString(deltaExact.setScale(6, RoundingMode.HALF_UP).toPlainString()),
                "reason" to StrictJsonString(reason)
            )
        )
        val payloadBytes = CanonicalJsonSerializer.serializeToUtf8Bytes(payloadObj)

        val postCall: suspend (String) -> Result<StrictJsonObject> = { key ->
            apiClient.adjustStock(
                companyId = companyId,
                productId = ServerUlid.parse(productId),
                warehouseId = defaultWarehouse.id,
                delta = deltaExact,
                reason = reason,
                idempotencyKey = key
            )
        }

        val durableRes = executeDurableCommand(
            commandType = "inventory.adjustment",
            commandId = commandId,
            idempotencyKey = idempotencyKey,
            canonicalPayloadBytes = payloadBytes,
            isReceiptStatusChecked = true,
            postAction = postCall
        )

        if (durableRes.isFailure) {
            return@withContext Result.failure(durableRes.exceptionOrNull() ?: RuntimeException("Stock adjustment failed"))
        }

        val snapshot = durableRes.getOrThrow()
        val officialId = snapshot.properties["id"]?.asString()
            ?: return@withContext Result.failure(IllegalStateException("Server did not return adjustment ID"))
        val officialDelta = snapshot.properties["delta"]?.asString()?.let { BigDecimal(it) } ?: deltaExact
        val officialResultingStock = snapshot.properties["resulting_stock"]?.asString()?.let { BigDecimal(it) }
        val postedAt = snapshot.properties["posted_at"]?.asString() ?: WesternFormatters.currentDate()

        val finalResultingStock: BigDecimal? = if (officialResultingStock != null) {
            _productsFlow.update { list ->
                list.map { p ->
                    if (p.id == productId) {
                        p.copy(stockCountExact = officialResultingStock, stockCount = officialResultingStock.toInt())
                    } else p
                }
            }
            officialResultingStock
        } else {
            apiClient.getProduct(companyId, ServerUlid.parse(productId)).getOrNull()?.let { prodObj ->
                val serverStock = prodObj.properties["available_quantity"]?.asString()?.let { BigDecimal(it) }
                    ?: prodObj.properties["stock_quantity"]?.asString()?.let { BigDecimal(it) }
                if (serverStock != null) {
                    _productsFlow.update { list ->
                        list.map { p ->
                            if (p.id == productId) {
                                p.copy(stockCountExact = serverStock, stockCount = serverStock.toInt())
                            } else p
                        }
                    }
                    serverStock
                } else null
            }
        }

        val movement = StockMovement(
            id = officialId,
            productId = productId,
            date = postedAt,
            deltaExact = officialDelta,
            reasonAr = reason,
            reasonEn = reason,
            resultingStockExact = finalResultingStock
        )
        _stockMovementsFlow.update { list -> listOf(movement) + list }
        Result.success(movement)
    }

    override fun getStockMovements(): List<StockMovement> = _stockMovementsFlow.value

    override suspend fun getProductStockHistory(
        productId: String,
        limit: Int
    ): Result<ProductHistoryResponse> = withContext(ioDispatcher) {
        if (authScopeProvider != null && !isScopeActive()) {
            return@withContext Result.failure(SecurityException("Authenticated scope is superseded or revoked."))
        }
        val client = merchantReadClient ?: return@withContext Result.failure(IllegalStateException("MerchantReadClient not configured"))
        val ulid = try {
            ServerUlid.parse(productId)
        } catch (e: Exception) {
            return@withContext Result.failure(IllegalArgumentException("Invalid productId ULID: '$productId'", e))
        }
        try {
            val res = client.getProductHistory(companyId, ulid, limit, retainedGeneration = retainedGeneration)
            kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.let { if (!it.isActive) throw kotlinx.coroutines.CancellationException() }
            if (authScopeProvider != null && !isScopeActive()) {
                return@withContext Result.failure(SecurityException("Authenticated scope is superseded or revoked."))
            }
            when (res) {
                is MerchantReadResult.Success -> {
                    val history = res.value
                    val mapped = history.movements.map { item ->
                        MerchantReadAdapter.toDomainStockMovement(item, productId)
                    }
                    if (authScopeProvider != null && !isScopeActive()) {
                        throw SecurityException("Authenticated scope changed")
                    }
                    _stockMovementsFlow.update { current ->
                        val others = current.filter { it.productId != productId }
                        mapped + others
                    }
                    Result.success(history)
                }
                is MerchantReadResult.NotFound -> Result.failure(NoSuchElementException("Product '$productId' not found"))
                is MerchantReadResult.Forbidden -> Result.failure(SecurityException("Forbidden: ${res.error?.message ?: "Missing inventory.stock.view permission"}"))
                is MerchantReadResult.AuthDenial -> Result.failure(SecurityException("Authentication denied: ${res.error?.message ?: "UNAUTHENTICATED"}"))
                is MerchantReadResult.NetworkError -> Result.failure(java.io.IOException("Network error fetching product movements: ${res.message}"))
                is MerchantReadResult.SchemaError -> Result.failure(IllegalStateException("Schema error parsing product movements: ${res.message}"))
                else -> Result.failure(RuntimeException("Failed to load product stock history: $res"))
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun addCustomProduct(product: Product): Result<Product> =
        Result.failure(IllegalArgumentException("اختر صنفاً مسجّلاً | Choose a saved catalog product."))

    fun seedProduct(product: Product) {
        _productsFlow.update { listOf(product) + it.filter { p -> p.id != product.id } }
    }

    fun seedPurchaseBill(bill: PurchaseBill) {
        _purchasesFlow.update { listOf(bill) + it.filter { b -> b.id != bill.id } }
    }

    suspend fun loadProductEdit(productId: String): ProductEditSnapshot = withContext(ioDispatcher) {
        check(isScopeActive() && currentSession.canEditProducts())
        val fields = apiClient.getProduct(companyId, ServerUlid.parse(productId)).getOrThrow().properties
        check(isScopeActive() && fields.getValue("id").asString() == productId)
        fun enabled(key: String) = (fields[key] as? StrictJsonBoolean)?.value == true
        fun nullable(key: String) = fields.getValue(key).let { if (it is StrictJsonNull) null else it.asString() }
        val visible = currentSession.canViewCost() && enabled("can_edit_cost")
        val names = enabled("can_edit_names")
        ProductEditSnapshot(
            productId, fields.getValue("base_unit").asObject().properties.getValue("id").asString(),
            nullable("barcode")?.ifEmpty { null }, enabled("can_edit_barcode"),
            if (visible) nullable("cost_ils")?.toBigDecimal() else null, visible,
            if (names) nullable("name_ar") else null, if (names) nullable("name_en") else null,
            names, editScope,
            (fields["sale_unit_id"] as? StrictJsonString)?.value,
            (fields["sale_barcode"] as? StrictJsonString)?.value,
            enabled("can_edit_sale_price")
        )
    }

    suspend fun saveProductEdit(original: ProductEditSnapshot, draft: CatalogDraft) = withContext(ioDispatcher) {
        check(isScopeActive() && original.scope === editScope && currentSession.canEditProducts())
        check(draft.cost == null || (currentSession.canViewCost() && original.canEditCost))
        submitProductEdit(original.productId, apiClient.catalogPayload(original, draft))
    }

    override suspend fun saveProduct(
        productId: String?,
        nameAr: String,
        nameEn: String,
        category: ProductCategory,
        unitAr: String,
        unitEn: String,
        barcode: String,
        priceIls: BigDecimal,
        costIls: BigDecimal?,
        minStockThreshold: Int,
        initialStock: Int,
        warehouseAr: String,
        lotBatchCode: String,
        expiryDate: String?,
        isWeightedDisplayOnly: Boolean,
        operator: UserSession
    ): Result<Product> = Result.failure(IllegalArgumentException(
        "استخدم نموذج الصنف الحالي | Open the current catalog form."
    ))

    internal suspend fun pendingCatalogCreation(): CatalogCreation? = withContext(ioDispatcher) {
        val scope = requireActiveScope()
        check(currentSession.canEditProducts())
        val record = commandStore.getActiveDraftRecord(companyId.value, actorId.value, deviceId.value, CatalogCreation.TYPE)
            ?: return@withContext null
        val draft = CatalogCreation.read(commandStore.decryptPayload(record), currentSession.canViewCost())
            .copy(pendingKey = record.idempotencyKey)
        check(scope == requireActiveScope())
        draft
    }

    internal suspend fun createCatalogProduct(input: CatalogCreation): CreatedCatalogProduct = withContext(ioDispatcher) {
        val scope = requireActiveScope()
        check(currentSession.canEditProducts() && (input.cost == null || currentSession.canViewCost()))
        check(!isNetworkOffline)
        val type = CatalogCreation.TYPE
        val bytes = input.bytes()
        val pending = commandStore.getActiveDraftRecord(companyId.value, actorId.value, deviceId.value, type)
        check(input.pendingKey == pending?.idempotencyKey) { "Product request changed. Review it again." }
        if (pending != null) {
            // Replay the reviewed command even if the unit was later retired.
            check(commandStore.decryptPayload(pending).contentEquals(bytes))
        } else {
            require(bootstrapUnits.any { it.id == input.unitId })
        }
        val key = pending?.idempotencyKey ?: UUID.randomUUID().toString()
        check(scope == requireActiveScope())
        val response = executeDurableCommand(type, pending?.commandId ?: key, key, bytes,
            reviewedProduct = pending, validateResponse = { result -> runCatching { input.validateReceipt(result) } }
        ) { originalKey ->
            check(scope == requireActiveScope())
            apiClient.createProduct(companyId, bytes.decodeToString(), originalKey,
                recovering = pending?.status == CommandStatus.UNKNOWN_ACK || pending?.status == CommandStatus.SUBMITTED)
        }.getOrThrow()
        val id = ServerUlid.parse(response.properties.getValue("id").asString())
        check(scope == requireActiveScope())
        // The receipt proves creation. Only the warehouse read can supply stock and a sale unit.
        refreshEditedProduct(id.value, scope)
        CreatedCatalogProduct(id, findProductById(id.value)?.productUnitId != null)
    }

    // -------------------------------------------------------------------------
    // Sales & Invoices (Native V2 Online-Cash Lifecycle)
    // -------------------------------------------------------------------------

    override fun getInvoices(): List<InvoiceRecord> = _invoicesFlow.value

    val supportsSaleRecovery: Boolean get() = outboxRepository != null
    private val saleMutex = Mutex()

    // Accessed only under saleMutex. No authorization survives process death or workspace replacement.
    private class RetryReview(
        val choice: HeldSaleRetry,
        val scope: CurrentAuthScope,
        val delivery: com.example.data.mobile.outbox.OutboxDeliveryStateEntity,
        val tender: Pair<String, String>
    )
    private var retryReview: RetryReview? = null

    // Bootstrap grants are fixed for this workspace. A successful own-event lookup cannot
    // restore a denied execution grant. A newly authenticated workspace checks its own grants.
    @Volatile
    internal var deniedSaleRetryEventId: String? = null
        private set

    private fun heldOnlineSale(): OutboxRecord? {
        requireActiveScope()
        return checkNotNull(outboxRepository).oldestHeldOnlineSale(companyId, actorId, deviceId)
    }

    private fun retainedSaleIntent(record: OutboxRecord): OnlineSaleIntentProfile {
        val bytes = record.payloadBytes
        val intent = OnlineSaleIntentProfile.fromStrictJson(
            StrictJsonParser.parseObject(String(bytes, StandardCharsets.UTF_8))
        )
        require(record.eventVersion == 2 && record.event.deviceLeaseId == null &&
            intent.companyId == companyId && intent.actorId == actorId && intent.deviceId == deviceId &&
            intent.clientEventId.value == record.clientEventId &&
            PayloadDigest.fromBytes(bytes).value == record.payloadDigest &&
            intent.computePayloadDigest().value == record.payloadDigest
        ) { "Stored sale identity could not be verified" }
        return intent
    }

    private data class RecoveryDisplayContext(
        val catalogById: Map<String, Product>,
        val cachedCatalogById: Map<String, ProductCatalogItem>,
        val displayHintsByKey: Map<Pair<String, String>, com.example.data.mobile.outbox.HeldSaleLineDisplayMetadata>
    )

    private fun loadRecoveryDisplayContext(record: OutboxRecord): RecoveryDisplayContext {
        val catalogById = _productsFlow.value.associateBy { it.id }
        val cachedCatalogById = try {
            offlineLeaseStore.getCatalogPages(companyId, actorId, deviceId)
                .flatMap { bytes ->
                    val page = com.example.data.mobile.readclient.ProductCatalogResponse.fromStrictJson(
                        StrictJsonParser.parseObject(String(bytes, StandardCharsets.UTF_8))
                    )
                    if (page.companyId == companyId) page.products else emptyList()
                }
                .associateBy { it.id.value }
        } catch (_: Exception) {
            emptyMap()
        }
        val displayHintsByKey = try {
            val eventUuid = ClientUuid.parse(record.clientEventId)
            outboxRepository?.loadHeldSaleDisplayMetadata(
                companyId = companyId,
                actorId = actorId,
                deviceId = deviceId,
                clientEventId = eventUuid,
                payloadDigest = record.payloadDigest
            ).orEmpty().associateBy { it.productId to it.productUnitId }
        } catch (_: Exception) {
            emptyMap()
        }
        return RecoveryDisplayContext(
            catalogById = catalogById,
            cachedCatalogById = cachedCatalogById,
            displayHintsByKey = displayHintsByKey
        )
    }

    private fun resolveRecoveredProductForLine(
        productId: String,
        productUnitId: String,
        conversionToBase: BigDecimal,
        unitPrice: BigDecimal,
        currencyMinorUnits: Int?,
        context: RecoveryDisplayContext
    ): Product {
        val hint = context.displayHintsByKey[productId to productUnitId]
        val catalogProduct = context.catalogById[productId]
        val cachedItem = context.cachedCatalogById[productId]

        val resolvedNameAr = hint?.nameAr?.takeIf { it.isNotBlank() }
            ?: catalogProduct?.nameAr?.takeIf { it.isNotBlank() }
            ?: cachedItem?.name?.takeIf { it.isNotBlank() }
            ?: productId
        val resolvedNameEn = hint?.nameEn?.takeIf { it.isNotBlank() }
            ?: catalogProduct?.nameEn?.takeIf { it.isNotBlank() }
            ?: cachedItem?.name?.takeIf { it.isNotBlank() }
            ?: productId

        val cachedUnit = cachedItem?.units?.firstOrNull { it.productUnitId.value == productUnitId }
        val cachedDefaultUnit = cachedItem?.defaultUnit?.takeIf { it.productUnitId.value == productUnitId }
        val cachedBootstrapUnit = if (cachedUnit == null && cachedDefaultUnit != null) {
            if (cachedDefaultUnit.unitId == cachedItem.baseUnit.id) {
                cachedItem.baseUnit.name to cachedItem.baseUnit.code
            } else {
                bootstrapUnits.firstOrNull { it.id == cachedDefaultUnit.unitId }?.let { it.name to it.code }
            }
        } else {
            null
        }

        // Never attach current catalog default unit labels by product ID unless unit identity matches.
        val (resolvedUnitAr, resolvedUnitEn) = when {
            hint != null && (hint.unitAr.isNotBlank() || hint.unitEn.isNotBlank()) ->
                hint.unitAr to hint.unitEn
            cachedUnit != null ->
                cachedUnit.name to cachedUnit.code
            cachedBootstrapUnit != null ->
                cachedBootstrapUnit
            catalogProduct != null &&
                catalogProduct.productUnitId == productUnitId &&
                (catalogProduct.unitAr.isNotBlank() || catalogProduct.unitEn.isNotBlank()) ->
                catalogProduct.unitAr to catalogProduct.unitEn
            else -> {
                val unitSuffix = productUnitId.takeLast(6)
                "وحدة غير معروفة ($unitSuffix)" to "Unknown unit ($unitSuffix)"
            }
        }

        return (catalogProduct ?: Product(
            id = productId,
            nameAr = resolvedNameAr,
            nameEn = resolvedNameEn,
            category = ProductCategory.ALL,
            barcode = cachedItem?.barcode.orEmpty(),
            priceExact = unitPrice,
            unitAr = resolvedUnitAr,
            unitEn = resolvedUnitEn,
            stockCount = cachedItem?.availableQuantity?.value?.toInt() ?: 0,
            stockCountExact = cachedItem?.availableQuantity?.value ?: BigDecimal.ZERO,
            minStockThreshold = null,
            isStockTracked = cachedItem?.isTracked ?: false,
            accentHex = 0xFF2E7D32,
            sku = cachedItem?.sku ?: ""
        )).copy(
            nameAr = resolvedNameAr,
            nameEn = resolvedNameEn,
            unitAr = resolvedUnitAr,
            unitEn = resolvedUnitEn,
            productUnitId = productUnitId,
            conversionToBaseExact = conversionToBase,
            priceExact = unitPrice,
            saleCurrencyMinorUnits = currencyMinorUnits
        )
    }

    private fun saveInvoiceDisplayMetadata(
        outbox: OutboxRepository,
        clientEventId: ClientUuid,
        payloadDigest: String,
        invoice: InvoiceRecord
    ) {
        val hints = invoice.items.map { item ->
            com.example.data.mobile.outbox.HeldSaleLineDisplayMetadata(
                productId = item.product.id,
                productUnitId = item.product.productUnitId.orEmpty(),
                nameAr = item.product.nameAr,
                nameEn = item.product.nameEn,
                unitAr = item.product.unitAr,
                unitEn = item.product.unitEn
            )
        }
        outbox.saveHeldSaleDisplayMetadata(
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            clientEventId = clientEventId,
            payloadDigest = payloadDigest,
            lines = hints
        )
    }

    private fun recoverInvoice(record: OutboxRecord, intent: OnlineSaleIntentProfile): InvoiceRecord {
        val displayContext = loadRecoveryDisplayContext(record)
        var total = BigDecimal.ZERO
        var taxTotal = BigDecimal.ZERO
        val items = intent.lines.map { line ->
            val calc = com.example.data.mobile.contract.SalesLineCalculator.calculate(
                quantity = line.quantity,
                unitPrice = line.unitPrice,
                taxPercentage = line.taxRate,
                taxInclusive = line.taxInclusive,
                minorUnits = intent.currencyMinorUnits
            )
            total = total.add(calc.lineTotal.value)
            taxTotal = taxTotal.add(calc.taxAmount.value)
            val product = resolveRecoveredProductForLine(
                productId = line.productId.value,
                productUnitId = line.productUnitId.value,
                conversionToBase = line.conversionToBase.value,
                unitPrice = line.unitPrice.value,
                currencyMinorUnits = intent.currencyMinorUnits,
                context = displayContext
            )
            BasketItem(
                product = product,
                quantity = line.quantity.value,
                unitPriceExact = line.unitPrice.value,
                taxRateId = line.taxRateId?.value,
                taxRateExact = line.taxRate.value,
                isTaxInclusive = line.taxInclusive,
                precomputedLineTotalExact = calc.lineTotal.value
            )
        }
        val settled = intent.payment.amount.value
        val localTender = checkNotNull(outboxRepository).loadLocalTender(companyId, actorId, deviceId,
            intent.clientEventId, record.payloadDigest)
        return InvoiceRecord(
            id = record.clientEventId,
            invoiceNumber = 0,
            timestamp = record.event.capturedAt,
            items = items,
            subtotalExact = total,
            discountExact = BigDecimal.ZERO,
            netTotalExact = total,
            cashReceivedExact = localTender?.first?.toBigDecimal() ?: settled,
            changeReturnedExact = localTender?.second?.toBigDecimal() ?: BigDecimal.ZERO,
            customerId = intent.customerId.value.takeUnless { it == walkInCustomerId.value },
            customerNote = "",
            cashierNameAr = actorName,
            cashierNameEn = actorName,
            isPaidInFull = intent.payment.settlementMode == "full",
            remainingDebitExact = total - settled,
            hasLocalTenderDetails = localTender != null,
            currency = intent.currency,
            currencyMinorUnits = intent.currencyMinorUnits,
            taxExact = taxTotal
        ).withOutboxState(record)
    }

    fun getActiveOfflineSaleLease(): OfflineSaleLease? {
        val lease = offlineLeaseStore.getLease(companyId, actorId, deviceId) ?: return null
        if (!lease.isTimeValid(offlineLeaseStore.trustedTime(lease) ?: clock())) {
            offlineLeaseStore.clearLease(companyId, actorId, deviceId)
            return null
        }
        return lease
    }

    // A read-only hint for one verified lease. Capture still checks the live outbox transactionally.
    class TenderLease internal constructor(
        val lease: OfflineSaleLease,
        val deadlineElapsed: Long,
        private val usage: Pair<Int, BigDecimal>?
    ) {
        internal fun blockFor(total: BigDecimal, basket: List<BasketItem>): SaleBlock? {
            if (android.os.SystemClock.elapsedRealtime() >= deadlineElapsed) return SaleBlock.OFFLINE_LEASE
            val (count, amount) = usage ?: return SaleBlock.OFFLINE_BUDGET
            return when {
                count < 0 || amount.signum() < 0 -> SaleBlock.OFFLINE_BUDGET
                lease.postedSalesCount.toLong() + count + 1L > lease.maxOfflineSalesCount -> SaleBlock.OFFLINE_COUNT
                lease.postedTotalAmount.add(amount).add(total) > lease.maxOfflineTotalAmount -> SaleBlock.OFFLINE_AMOUNT
                basket.any { !matchesLeaseTax(it) } -> SaleBlock.OFFLINE_TAX
                else -> null
            }
        }

        // Match capture, including previewLine's resolved-tax requirement for explicit no tax.
        private fun matchesLeaseTax(line: BasketItem): Boolean {
            if (!line.hasResolvedTax || line.taxRateId != lease.taxRateId?.value) return false
            if (lease.taxRateId == null) return line.taxRateExact?.signum() == 0 && !line.isTaxInclusive
            return line.taxRateExact?.compareTo(requireNotNull(lease.taxRate).value) == 0 &&
                line.isTaxInclusive == (lease.taxCalculation == "inclusive")
        }
    }

    internal suspend fun tenderLease(): TenderLease? = withContext(ioDispatcher) {
        saleMutex.withLock { readTenderLease() }
    }

    // Snapshot the remaining verified lifetime off the UI thread. Never restart it at refresh.
    private fun readTenderLease(): TenderLease? {
        if (!isOfflineSalesCapabilityEnabled) return null
        requireOfflineScope()
        val outbox = outboxRepository ?: return null
        val lease = offlineLeaseStore.getLease(companyId, actorId, deviceId) ?: return null
        if (lease.companyId != companyId || lease.actorId != actorId || lease.deviceId != deviceId ||
            lease.currency != baseCurrency || lease.currencyMinorUnits != currencyMinorUnits ||
            outbox.isQueueLocked(companyId, actorId, deviceId) ||
            offlineLeaseStore.getVerifiedCatalogSnapshotVersion(companyId, actorId, deviceId) != lease.catalogSnapshotVersion
        ) return null
        // Sample elapsed time first so the read cannot extend the original deadline.
        val elapsed = android.os.SystemClock.elapsedRealtime()
        val now = offlineLeaseStore.trustedTime(lease)
            ?: if (offlineLeaseStore is InMemoryOfflineLeaseStore) clock() else return null
        val issued = OfflineSaleLease.parseRfc3339Millis(lease.issuedAt) ?: return null
        val expires = OfflineSaleLease.parseRfc3339Millis(lease.expiresAt) ?: return null
        if (now !in issued until expires) return null
        val remaining = minOf(expires - now, Math.multiplyExact(lease.maxOfflineHours, 3_600_000L) - (now - issued))
        if (remaining <= 0L) return null
        val deadline = Math.addExact(elapsed, remaining)
        // This is lifetime usage, including confirmed and rejected cash. The delivery queue omits confirmations.
        val usage = try {
            outbox.getPendingOfflineSalesBudget(companyId, actorId, deviceId, lease.leaseId)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null // Keep the separately read delivery queue available for recovery.
        }
        if (!offlineLeaseStore.isCatalogComplete(companyId, actorId, deviceId) ||
            offlineLeaseStore.getLease(companyId, actorId, deviceId) != lease ||
            outbox.isQueueLocked(companyId, actorId, deviceId)
        ) return null
        requireOfflineScope()
        if (!isOfflineSalesCapabilityEnabled || android.os.SystemClock.elapsedRealtime() >= deadline) return null
        return TenderLease(lease, deadline, usage)
    }

    fun hasValidOfflineLease(): Boolean = getActiveOfflineSaleLease() != null

    suspend fun acquireOfflineSaleLease(): Result<OfflineSaleLease> = withContext(ioDispatcher) {
        try {
            requireActiveScope()
            if (!isOfflineSalesCapabilityEnabled) {
                return@withContext Result.failure(IllegalStateException("Offline sales capability is disabled"))
            }
            val snapshotVersion = offlineLeaseStore.getVerifiedCatalogSnapshotVersion(companyId, actorId, deviceId)
            val isComplete = offlineLeaseStore.isCatalogComplete(companyId, actorId, deviceId)
            if (snapshotVersion == null || !isComplete) {
                return@withContext Result.failure(IllegalStateException("Product catalog is incomplete or missing for offline sales"))
            }
            val requestElapsed = android.os.SystemClock.elapsedRealtime()
            val result = apiClient.acquireOfflineSaleLease(companyId, snapshotVersion)
            if (result.isFailure) {
                return@withContext Result.failure(result.exceptionOrNull()!!)
            }
            val lease = result.getOrThrow()
            require(lease.companyId == companyId && lease.actorId == actorId && lease.deviceId == deviceId) {
                "Acquired lease scope mismatch"
            }
            require(lease.catalogSnapshotVersion == snapshotVersion) { "Acquired lease catalog mismatch" }
            requireActiveScope()
            require(lease.currency == baseCurrency && lease.currencyMinorUnits == currencyMinorUnits) {
                "Acquired lease currency mismatch"
            }
            require(offlineLeaseStore.getVerifiedCatalogSnapshotVersion(companyId, actorId, deviceId) == snapshotVersion &&
                offlineLeaseStore.isCatalogComplete(companyId, actorId, deviceId)) { "Catalog changed during lease acquisition" }
            val durableLease = requireNotNull(outboxRepository).reconcileOfflineLease(lease, offlineLeaseStore, requestElapsed)
            _activeOfflineLeaseFlow.value = durableLease
            Result.success(durableLease)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun recoverOfflineInvoice(record: OutboxRecord, event: OfflineSaleEventV2): InvoiceRecord {
        val displayContext = loadRecoveryDisplayContext(record)
        val matchingLeaseMinorUnits = offlineLeaseStore.getLease(event.companyId, event.actorId, event.deviceId)
            ?.takeIf { it.leaseId == event.deviceLeaseId }
            ?.currencyMinorUnits
            ?.takeIf { it in 0..6 }
        val rawRecordMinorUnits = record.event.currencyMinorUnits
        // Plaintext Room column metadata is advisory and bounded to 0..6; tampered out-of-range
        // values fail closed to null instead of crashing or reconstructing stored economic totals.
        val frozenMinorUnits = when {
            rawRecordMinorUnits != null -> rawRecordMinorUnits.takeIf { it in 0..6 }
            else -> matchingLeaseMinorUnits
        }
        var total = BigDecimal.ZERO
        var taxTotal = BigDecimal.ZERO
        val items = event.lines.map { line ->
            total = total.add(line.lineTotal.value)
            taxTotal = taxTotal.add(line.taxAmount.value)
            val product = resolveRecoveredProductForLine(
                productId = line.productId.value,
                productUnitId = line.productUnitId.value,
                conversionToBase = line.conversionToBase.value,
                unitPrice = line.unitPrice.value,
                currencyMinorUnits = frozenMinorUnits,
                context = displayContext
            )
            BasketItem(
                product = product,
                quantity = line.quantity.value,
                unitPriceExact = line.unitPrice.value,
                taxRateId = line.taxRateId?.value,
                taxRateExact = line.taxRate.value,
                isTaxInclusive = line.taxInclusive,
                precomputedLineTotalExact = line.lineTotal.value
            )
        }
        val tendered = event.payment.amountTendered.value
        val change = event.payment.changeReturned.value
        return InvoiceRecord(
            id = record.clientEventId,
            invoiceNumber = 0,
            timestamp = record.event.capturedAt,
            items = items,
            subtotalExact = total,
            discountExact = BigDecimal.ZERO,
            netTotalExact = total,
            cashReceivedExact = tendered,
            changeReturnedExact = change,
            customerId = event.customerId.value.takeUnless { it == walkInCustomerId.value },
            customerNote = "",
            cashierNameAr = actorName,
            cashierNameEn = actorName,
            isPaidInFull = true,
            remainingDebitExact = BigDecimal.ZERO,
            hasLocalTenderDetails = true,
            localReceiptNumber = event.localReceiptNumber,
            currency = event.currency,
            currencyMinorUnits = frozenMinorUnits,
            taxExact = taxTotal
        ).withOutboxState(record)
    }

    private fun InvoiceRecord.withOutboxState(record: OutboxRecord, confirmation: ServerSaleAck? = null): InvoiceRecord {
        val delivery = record.deliveryState
        // The draft's local counter is never an official invoice number. Only project
        // numbers from an acknowledgement bound to this persisted delivery or a
        // previously verified copy of exactly the same event.
        val confirmed = record.status == OutboxStatus.CONFIRMED && delivery.invoiceUlid != null
        val ack = confirmation?.takeIf {
            confirmed && it.companyId == companyId && it.clientEventId.value == record.clientEventId &&
                it.payloadDigest.value == record.payloadDigest && it.invoiceUlid.value == delivery.invoiceUlid &&
                it.paymentUlid?.value == delivery.paymentUlid && it.serverAcknowledgedAt == delivery.serverAcknowledgedAt
        }
        val cached = if (!confirmed || ack != null) null else _invoicesFlow.value.firstOrNull {
            it.clientEventId == record.clientEventId && it.salePayloadDigest == record.payloadDigest &&
                it.serverInvoiceUlid == delivery.invoiceUlid && it.serverPaymentUlid == delivery.paymentUlid
        }
        var resolvedLocalReceipt = localReceiptNumber
        var resolvedCurrency = normalizedCurrency
        val rawRecordMinorUnits = record.event.currencyMinorUnits
        val validatedRecordMinorUnits = rawRecordMinorUnits?.takeIf { it in 0..6 }
        val hasTamperedOutOfRangeMetadata = rawRecordMinorUnits != null && rawRecordMinorUnits !in 0..6
        var resolvedMinorUnits = if (record.event.deviceLeaseId != null && hasTamperedOutOfRangeMetadata) {
            null
        } else {
            currencyMinorUnits?.takeIf { it in 0..6 } ?: validatedRecordMinorUnits
        }
        if (resolvedLocalReceipt == null || resolvedCurrency == null || (record.event.deviceLeaseId == null && resolvedMinorUnits == null)) {
            try {
                val root = StrictJsonParser.parseObject(String(record.payloadBytes, StandardCharsets.UTF_8))
                if (record.event.deviceLeaseId != null) {
                    val ev = OfflineSaleEventV2.fromStrictJson(root)
                    if (resolvedLocalReceipt == null) resolvedLocalReceipt = ev.localReceiptNumber
                    if (resolvedCurrency == null) resolvedCurrency = ev.currency
                } else {
                    val intent = OnlineSaleIntentProfile.fromStrictJson(root)
                    if (resolvedCurrency == null) resolvedCurrency = intent.currency
                    if (resolvedMinorUnits == null) resolvedMinorUnits = intent.currencyMinorUnits.takeIf { it in 0..6 }
                }
            } catch (_: Exception) { }
        }
        return copy(
            id = delivery.invoiceUlid ?: record.clientEventId,
            clientEventId = record.clientEventId,
            salePayloadDigest = record.payloadDigest,
            serverInvoiceUlid = delivery.invoiceUlid,
            serverInvoiceNumber = ack?.invoiceNumber ?: cached?.serverInvoiceNumber,
            serverPaymentUlid = delivery.paymentUlid,
            serverPaymentReceiptNumber = ack?.paymentReceiptNumber ?: cached?.serverPaymentReceiptNumber,
            serverPostedAt = delivery.serverAcknowledgedAt,
            // Confirmed outbox delivery is explicit canonical posting evidence, unlike Home summaries.
            serverLifecycleStatus = if (record.status == OutboxStatus.CONFIRMED) "posted" else serverLifecycleStatus,
            outboxStatus = if (record.status == OutboxStatus.CONFIRMED) "CONFIRMED" else record.status.wireValue,
            localReceiptNumber = resolvedLocalReceipt,
            currency = resolvedCurrency,
            currencyMinorUnits = resolvedMinorUnits
        )
    }

    private fun publishSale(invoice: InvoiceRecord, offline: Boolean = false): InvoiceRecord {
        if (offline) requireOfflineScope() else requireActiveScope()
        // A confirmed sale changes credit capacity, including confirmation after a lost response.
        // Invalidate prior reads rather than estimating a new balance on the device.
        val debtor = invoice.customerId
        if (debtor != null && invoice.outboxStatus == "CONFIRMED" && invoice.remainingDebitExact.signum() > 0) {
            synchronized(getCustomerLock(debtor)) {
                incrementCustomerRevision(debtor)
                customerBalanceReads.payment(debtor, null)
                _customersFlow.update { customers ->
                    customers.map { if (it.id == debtor) it.copy(balanceExact = null, isDetailLoaded = false) else it }
                }
            }
        }
        _invoicesFlow.update { invoices ->
            listOf(invoice) + invoices.filterNot {
                it.clientEventId == invoice.clientEventId || it.id == invoice.id
            }
        }
        return invoice
    }

    private fun heldInvoice(
        record: OutboxRecord,
        onlineIntent: OnlineSaleIntentProfile? = if (record.event.deviceLeaseId == null) retainedSaleIntent(record) else null
    ): InvoiceRecord {
        // A replacement workspace has its own grants. Re-evaluate the retained settlement
        // even before the first status read, without relying on the previous session's flag.
        if (onlineIntent != null && retryable(record) && !hasSaleExecutionGrants(onlineIntent)) {
            deniedSaleRetryEventId = record.clientEventId
        }
        val cached = _invoicesFlow.value.firstOrNull {
            it.clientEventId == record.clientEventId && it.salePayloadDigest == record.payloadDigest
        }
        if (cached != null) return cached

        return if (record.event.deviceLeaseId != null) {
            val root = StrictJsonParser.parseObject(String(record.payloadBytes, StandardCharsets.UTF_8))
            val event = OfflineSaleEventV2.fromStrictJson(root)
            recoverOfflineInvoice(record, event)
        } else {
            recoverInvoice(record, checkNotNull(onlineIntent))
        }
    }

    suspend fun restoreHeldSale(): Result<InvoiceRecord?> = restoreSaleCheckout().map { it.held }

    internal suspend fun restoreSaleCheckout(): Result<SaleCheckout> = withContext(ioDispatcher) {
        saleMutex.withLock {
            runCatching {
                val held = heldOnlineSale()?.let { publishSale(heldInvoice(it).withOutboxState(it)) }
                val locked = checkNotNull(outboxRepository).isQueueLocked(companyId, actorId, deviceId)
                requireActiveScope()
                SaleCheckout(held, locked)
            }
        }
    }

    /** Records only the operator's local cash-handling acknowledgement. No backend command. */
    suspend fun acknowledgeRejectedSale(expectedEventId: String): Result<Unit> = withContext(ioDispatcher) {
        saleMutex.withLock {
            runCatching {
                requireActiveScope()
                val outbox = checkNotNull(outboxRepository)
                val eventId = ClientUuid.parse(expectedEventId)
                val record = checkNotNull(outbox.getRecord(companyId, actorId, deviceId, eventId))
                retainedSaleIntent(record)
                check(outbox.acknowledgeRejectedSale(companyId, actorId, deviceId, eventId))
                _invoicesFlow.update { invoices -> invoices.filterNot { it.clientEventId == eventId.value } }
                requireActiveScope()
                Unit
            }
        }
    }

    suspend fun checkHeldSaleStatus(expectedEventId: String): Result<InvoiceRecord> =
        checkHeldSaleForRecovery(expectedEventId).map { it.invoice }

    private fun retryable(record: OutboxRecord): Boolean {
        val state = record.deliveryState
        if (state.invoiceUlid != null || state.paymentUlid != null || state.serverUlid != null ||
            state.serverAcknowledgedAt != null) return false
        return when (record.status) {
            OutboxStatus.PENDING, OutboxStatus.UNKNOWN_ACK -> state.claimToken == null && state.claimExpiresAt == null
            OutboxStatus.IN_FLIGHT -> state.claimToken != null && state.claimExpiresAt?.let { it < clock() } == true
            else -> false
        }
    }

    private fun hasSaleExecutionGrants(intent: OnlineSaleIntentProfile): Boolean =
        SaleBlock.missingGrant(permissions, paid = intent.payment.settlementMode != "unpaid") == null

    // Own-event status permission alone never authorizes execution. The server checks live grants
    // again under lock on POST. No offline lease, replacement cash account or new intent is used.
    private fun canRetryOnline(scope: CurrentAuthScope, intent: OnlineSaleIntentProfile): Boolean =
        deniedSaleRetryEventId != intent.clientEventId.value &&
            repositoryJob.isActive && requireActiveScope() == scope && scope.expiresAtEpochMs?.let { clock() >= it } != true &&
            !isNetworkOffline && partialPaymentOnline() &&
            intent.currency == baseCurrency && intent.currencyMinorUnits == currencyMinorUnits &&
            intent.warehouseId == defaultWarehouse.id &&
            hasSaleExecutionGrants(intent) &&
            (intent.payment.settlementMode == "unpaid" ||
                (intent.payment.cashAccountId == approvedCashAccount.id && approvedCashAccount.currency == intent.currency))

    internal suspend fun checkHeldSaleForRecovery(expectedEventId: String): Result<HeldSaleCheck> = withContext(ioDispatcher) {
        saleMutex.withLock {
            retryReview = null
            runCatching {
                val scope = requireActiveScope()
                val outbox = checkNotNull(outboxRepository)
                val eventId = ClientUuid.parse(expectedEventId)
                val record = checkNotNull(outbox.getRecord(companyId, actorId, deviceId, eventId))
                val intent = retainedSaleIntent(record)
                val invoice = heldInvoice(record, intent)
                if (outbox.isQueueLocked(companyId, actorId, deviceId))
                    return@runCatching HeldSaleCheck(publishSale(invoice.withOutboxState(record)))
                val coordinator = syncCoordinator ?: SaleSyncCoordinatorImpl(outbox, checkNotNull(saleSyncGateway))
                val outcome = coordinator.reconcileOnlineSaleStatus(record, intent) { check(requireActiveScope() == scope) }
                val current = checkNotNull(outbox.getRecord(companyId, actorId, deviceId, eventId))
                check(current.payloadDigest == record.payloadDigest)
                val receipt = invoice.withOutboxState(current, (outcome as? SyncStatusOutcome.Posted)?.ack)
                // A check can clear a hold only when its own authenticated lookup verifies the result.
                require(outcome is SyncStatusOutcome.Posted || current.status != OutboxStatus.CONFIRMED)
                if (outcome is SyncStatusOutcome.VerifiedOnlineAbsence && retryable(current) &&
                    current.deliveryState == record.deliveryState && heldOnlineSale()?.clientEventId == expectedEventId &&
                    !outbox.isQueueLocked(companyId, actorId, deviceId) && canRetryOnline(scope, intent)
                ) {
                    val tender = outbox.loadLocalTender(companyId, actorId, deviceId, eventId, record.payloadDigest)
                    if (tender != null && invoice.hasLocalTenderDetails &&
                        tender.first.toBigDecimal().compareTo(invoice.cashReceivedExact) == 0 &&
                        tender.second.toBigDecimal().compareTo(invoice.changeReturnedExact) == 0 &&
                        (invoice.cashReceivedExact - invoice.changeReturnedExact).compareTo(intent.payment.amount.value) == 0
                    ) retryReview = RetryReview(HeldSaleRetry(expectedEventId, record.payloadDigest), scope, current.deliveryState, tender)
                }
                HeldSaleCheck(publishSale(receipt), retryReview?.choice)
            }
        }
    }

    internal suspend fun retryHeldSale(choice: HeldSaleRetry): Result<InvoiceRecord> = withContext(ioDispatcher) {
        saleMutex.withLock {
            runCatching {
                val review = checkNotNull(retryReview)
                check(review.choice === choice)
                retryReview = null
                val outbox = checkNotNull(outboxRepository)
                val record = checkNotNull(heldOnlineSale())
                check(record.clientEventId == choice.eventId && record.payloadDigest == choice.digest &&
                    record.deliveryState == review.delivery && retryable(record))
                val intent = retainedSaleIntent(record)
                val eventId = intent.clientEventId
                val context = currentCoroutineContext()
                fun guard() {
                    context.ensureActive()
                    check(!outbox.isQueueLocked(companyId, actorId, deviceId))
                    check(outbox.loadLocalTender(companyId, actorId, deviceId, eventId, choice.digest) == review.tender)
                    check(canRetryOnline(review.scope, intent))
                }
                guard()
                val invoice = recoverInvoice(record, intent)
                val coordinator = syncCoordinator ?: SaleSyncCoordinatorImpl(outbox, checkNotNull(saleSyncGateway))
                var confirmation: ServerSaleAck? = null
                val result = coordinator.synchronizeScope(companyId, actorId, deviceId, batchSize = 1, onlyEventId = eventId,
                    guardOnlineRetry = { claimed ->
                        check(claimed.deliveryState.attemptCount == review.delivery.attemptCount + 1 &&
                            claimed.clientEventId == choice.eventId && claimed.payloadDigest == choice.digest &&
                            claimed.payloadBytes.contentEquals(record.payloadBytes))
                        val live = checkNotNull(heldOnlineSale())
                        check(live.deliveryState == claimed.deliveryState && live.payloadDigest == choice.digest &&
                            live.clientEventId == choice.eventId && live.payloadBytes.contentEquals(record.payloadBytes))
                        guard()
                        check((live.deliveryState.claimExpiresAt ?: 0L) > clock())
                    }
                ) { confirmation = it }
                if (result.salePermissionDenied) deniedSaleRetryEventId = choice.eventId
                check(requireActiveScope() == review.scope)
                val current = checkNotNull(outbox.getRecord(companyId, actorId, deviceId, eventId))
                check(current.payloadDigest == choice.digest)
                if (current.status == OutboxStatus.CONFIRMED) {
                    val ack = checkNotNull(confirmation)
                    check(ack.companyId == companyId && ack.clientEventId == eventId && ack.payloadDigest.value == choice.digest &&
                        ack.invoiceUlid.value == current.deliveryState.invoiceUlid && ack.paymentUlid?.value == current.deliveryState.paymentUlid)
                }
                publishSale(invoice.withOutboxState(current, confirmation))
            }
        }
    }

    suspend fun recordOfflineSale(invoice: InvoiceRecord): Result<InvoiceRecord> = withContext(ioDispatcher) {
        saleMutex.withLock { recordOfflineSaleLocked(invoice) }
    }

    private suspend fun recordOfflineSaleLocked(invoice: InvoiceRecord): Result<InvoiceRecord> = withContext(ioDispatcher) {
        try { requireOfflineScope() } catch (denied: SecurityException) { return@withContext Result.failure(denied) }

        if (!isOfflineSalesCapabilityEnabled) {
            return@withContext Result.failure(IllegalStateException("إمكانية المبيعات غير المتصلة معطلة | Offline sales capability is disabled"))
        }

        val lease = getActiveOfflineSaleLease()
            ?: return@withContext Result.failure(IllegalStateException("لا يوجد إذن نشط صالح للمبيعات غير المتصلة | No active valid offline sale lease"))

        val isCatalogComplete = offlineLeaseStore.isCatalogComplete(companyId, actorId, deviceId)
        val snapshotVersion = offlineLeaseStore.getVerifiedCatalogSnapshotVersion(companyId, actorId, deviceId)
        if (!isCatalogComplete || snapshotVersion != lease.catalogSnapshotVersion) {
            return@withContext Result.failure(IllegalStateException("كتالوج المنتجات غير مكتمل أو لا يطابق إذن المبيعات | Product catalog snapshot is incomplete or mismatches active lease"))
        }

        if (!invoice.isPaidInFull || invoice.remainingDebitExact > BigDecimal.ZERO) {
            return@withContext Result.failure(IllegalArgumentException("المبيعات غير المتصلة تدعم الدفع النقدي الكامل فقط | Offline sales support full cash payment only"))
        }

        if (invoice.discountExact.compareTo(BigDecimal.ZERO) != 0) {
            return@withContext Result.failure(IllegalArgumentException("الخصومات غير مدعومة في المبيعات غير المتصلة | Discounts are not supported in offline sales"))
        }

        if (invoice.items.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Invoice must contain at least one item."))
        }

        for (item in invoice.items) {
            if (item.quantity <= BigDecimal.ZERO) {
                return@withContext Result.failure(IllegalArgumentException("Item quantity must be > 0."))
            }
            if (item.unitPriceExact < BigDecimal.ZERO) {
                return@withContext Result.failure(IllegalArgumentException("Item price cannot be negative."))
            }
        }

        val tenderedExact = invoice.cashReceivedExact
        val netTotalExact = invoice.netTotalExact
        val changeReturnedExact = invoice.changeReturnedExact

        if (netTotalExact <= BigDecimal.ZERO) {
            return@withContext Result.failure(IllegalArgumentException("Grand total must be strictly positive."))
        }

        if (invoice.normalizedCurrency != null && !invoice.normalizedCurrency.equals(lease.currency, ignoreCase = true)) {
            return@withContext Result.failure(
                IllegalArgumentException("Invoice currency (${invoice.normalizedCurrency}) does not match active lease currency (${lease.currency})")
            )
        }

        // The restricted workspace has its own validated lease authority and no online session.
        if (offlineScopeValidator == null) {
            SaleBlock.missingGrant(permissions, paid = true, offline = true)?.let {
                return@withContext Result.failure(it.exception())
            }
        }
        if (!PaymentDecimalConsistency.fitsSaleTotal(netTotalExact, lease.currencyMinorUnits) ||
            tenderedExact > MoneyAmount.MAX_MAGNITUDE
        ) return@withContext Result.failure(SaleBlock.TOTAL.exception())

        val expectedTender = netTotalExact.add(changeReturnedExact)
        if (tenderedExact.compareTo(expectedTender) != 0) {
            return@withContext Result.failure(
                IllegalArgumentException("Cash tender conservation violated: tendered ($tenderedExact) != netTotal ($netTotalExact) + change ($changeReturnedExact)")
            )
        }

        if (tenderedExact < netTotalExact) {
            return@withContext Result.failure(IllegalArgumentException("Tendered cash must be >= settled total"))
        }

        val outbox = outboxRepository ?: return@withContext Result.failure(IllegalStateException("OutboxRepository not configured"))

        val (pendingCount, pendingTotal) = outbox.getPendingOfflineSalesBudget(companyId, actorId, deviceId, lease.leaseId)
        val newCount = lease.postedSalesCount + pendingCount + 1
        val newTotal = lease.postedTotalAmount.add(pendingTotal).add(netTotalExact)

        if (newCount > lease.maxOfflineSalesCount) {
            return@withContext Result.failure(
                IllegalStateException("تجاوز الحد الأقصى لعدد المبيعات غير المتصلة المسموح به (${lease.maxOfflineSalesCount}) | Exceeded max offline sales count limit")
            )
        }
        if (newTotal.compareTo(lease.maxOfflineTotalAmount) > 0) {
            return@withContext Result.failure(
                IllegalStateException("تجاوز الحد الأقصى للمبلغ الإجمالي للمبيعات غير المتصلة المسموح به (${lease.maxOfflineTotalAmount}) | Exceeded max offline total amount limit")
            )
        }

        val targetCustomerId = invoice.customerId?.let {
            if (!ServerUlid.isValid(it)) {
                return@withContext Result.failure(IllegalArgumentException(
                    "اختر الزبون من جديد | Select the customer again."
                ))
            }
            ServerUlid.parse(it)
        } ?: lease.walkInCustomerId

        val leasedProducts = try {
            offlineLeaseStore.getCatalogPages(companyId, actorId, deviceId).flatMap { bytes ->
                val page = com.example.data.mobile.readclient.ProductCatalogResponse.fromStrictJson(StrictJsonParser.parseObject(String(bytes, Charsets.UTF_8)))
                require(page.companyId == companyId && page.catalogSnapshotVersion == lease.catalogSnapshotVersion)
                page.products.map { mapProductFromCatalog(it) }
            }.associateBy { it.id }
        } catch (error: Exception) { return@withContext Result.failure(error) }
        val lines = ArrayList<OfflineSaleLineV2>(invoice.items.size)
        for (basketItem in invoice.items) {
            val verifiedProduct = leasedProducts[basketItem.product.id]
                ?: return@withContext Result.failure(IllegalArgumentException("Product missing from leased catalog"))
            if (verifiedProduct.productUnitId != basketItem.product.productUnitId ||
                verifiedProduct.conversionToBaseExact.compareTo(basketItem.product.conversionToBaseExact) != 0) {
                return@withContext Result.failure(IllegalArgumentException("Product unit differs from leased catalog"))
            }
            val prodUlid = if (ServerUlid.isValid(basketItem.product.id)) {
                ServerUlid.parse(basketItem.product.id)
            } else {
                return@withContext Result.failure(IllegalArgumentException("Cannot record sale: product '${basketItem.product.nameAr}' lacks a valid server ULID."))
            }

            val packagingUnitStr = basketItem.product.productUnitId
            if (packagingUnitStr.isNullOrBlank() || !ServerUlid.isValid(packagingUnitStr)) {
                return@withContext Result.failure(IllegalArgumentException("Cannot record sale: product '${basketItem.product.nameAr}' lacks a valid packaging product_unit_id."))
            }
            val productUnitUlid = ServerUlid.parse(packagingUnitStr)

            val lineTaxRate: TaxPercentage
            val lineTaxRateId: ServerUlid?
            val lineTaxInclusive: Boolean

            if (lease.taxRateId == null) {
                if (basketItem.taxRateId != null || basketItem.taxRateExact?.signum()?.let { it != 0 } == true || basketItem.isTaxInclusive) {
                    return@withContext Result.failure(IllegalArgumentException("Tax selected but offline lease configured for no tax"))
                }
                lineTaxRateId = null
                lineTaxRate = TaxPercentage("0.000000")
                lineTaxInclusive = false
            } else {
                if (!basketItem.hasResolvedTax || basketItem.taxRateId != lease.taxRateId.value ||
                    basketItem.taxRateExact?.compareTo(requireNotNull(lease.taxRate).value) != 0) {
                    return@withContext Result.failure(IllegalArgumentException("Item tax does not match active lease tax rate"))
                }
                val leaseTaxCalc = lease.taxCalculation ?: "exclusive"
                if (basketItem.isTaxInclusive != (leaseTaxCalc == "inclusive")) {
                    return@withContext Result.failure(IllegalArgumentException("Item tax calculation does not match active lease"))
                }
                lineTaxRateId = lease.taxRateId
                lineTaxRate = requireNotNull(lease.taxRate)
                lineTaxInclusive = basketItem.isTaxInclusive
            }

            val lineResult = basketItem.previewLine(lease.currencyMinorUnits)
            if (lineResult.lineTotal > MoneyAmount.MAX_MAGNITUDE) {
                return@withContext Result.failure(SaleBlock.LIMIT.exception())
            }
            lines.add(
                OfflineSaleLineV2(
                    productId = prodUlid,
                    productUnitId = productUnitUlid,
                    unitId = productUnitUlid,
                    conversionToBase = PositiveDecimalQuantity(basketItem.product.conversionToBaseExact.setScale(6, RoundingMode.UNNECESSARY)),
                    quantity = PositiveDecimalQuantity(basketItem.quantity.setScale(6, RoundingMode.UNNECESSARY)),
                    unitPrice = MoneyAmount(basketItem.unitPriceExact.setScale(6, RoundingMode.UNNECESSARY)),
                    taxRateId = lineTaxRateId,
                    taxRate = lineTaxRate,
                    taxInclusive = lineTaxInclusive,
                    taxAmount = MoneyAmount(lineResult.taxAmount),
                    lineTotal = MoneyAmount(lineResult.lineTotal)
                )
            )
        }

        val expectedTotal = lines.fold(BigDecimal.ZERO) { sum, line -> sum.add(line.lineTotal.value) }
        if (netTotalExact.compareTo(expectedTotal) != 0 || invoice.subtotalExact.compareTo(expectedTotal) != 0) {
            return@withContext Result.failure(IllegalArgumentException("Sale amounts do not match the calculated line total"))
        }

        if (!PaymentDecimalConsistency.fitsCashEntry(tenderedExact, lease.currencyMinorUnits) ||
            listOf(netTotalExact, changeReturnedExact).any {
                it < BigDecimal.ZERO || it.stripTrailingZeros().scale() > lease.currencyMinorUnits
            }) {
            return@withContext Result.failure(IllegalArgumentException("Cash amounts do not conform to currency minor units (${lease.currencyMinorUnits})"))
        }

        val payment = OfflineSalePaymentV2(
            mode = "full",
            paymentMethod = "cash",
            cashAccountId = lease.cashAccountId,
            amountTendered = MoneyAmount(tenderedExact.setScale(6, RoundingMode.UNNECESSARY)),
            amountSettled = MoneyAmount(netTotalExact.setScale(6, RoundingMode.UNNECESSARY)),
            changeReturned = MoneyAmount(changeReturnedExact.setScale(6, RoundingMode.UNNECESSARY))
        )

        val clientEventId = if (!invoice.clientEventId.isNullOrBlank() && ClientUuid.isValid(invoice.clientEventId)) {
            ClientUuid.parse(requireNotNull(invoice.clientEventId))
        } else {
            ClientUuid.random()
        }

        val localReceiptNumber = "LOCAL-${pendingCount + 1}"
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }
        val capturedAt = sdf.format(Date(offlineLeaseStore.trustedTime(lease) ?: clock()))

        val event = OfflineSaleEventV2(
            clientEventId = clientEventId,
            eventVersion = 2,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            deviceLeaseId = lease.leaseId,
            capturedAt = capturedAt,
            customerId = targetCustomerId,
            currency = lease.currency,
            warehouseId = lease.warehouseId,
            cashAccountId = lease.cashAccountId,
            catalogSnapshotVersion = lease.catalogSnapshotVersion,
            localReceiptNumber = localReceiptNumber,
            lines = lines,
            payment = payment
        )

        val canonicalBytes = CanonicalJsonSerializer.serialize(event)
        val canonicalByteArray = canonicalBytes.toByteArray(StandardCharsets.UTF_8)
        val digest = event.computePayloadDigest()

        val captureResult = try {
            outbox.captureLeaseSale(lease, event) {
                requireOfflineScope()
                require(getActiveOfflineSaleLease()?.leaseId == lease.leaseId) { "Offline lease expired" }
            }
        } catch (error: Exception) { return@withContext Result.failure(error) }


        when (captureResult) {
            is CaptureResult.Conflict ->
                return@withContext Result.failure(IllegalStateException("Local outbox conflict for event ${clientEventId.value}"))
            is CaptureResult.ScopeRejected ->
                return@withContext Result.failure(SecurityException("Outbox scope rejected: ${captureResult.message}"))
            is CaptureResult.Created, is CaptureResult.Duplicate -> {
                val record = checkNotNull(outbox.getRecord(companyId, actorId, deviceId, clientEventId))
                if (captureResult is CaptureResult.Created) {
                    saveInvoiceDisplayMetadata(outbox, clientEventId, record.payloadDigest, invoice)
                }
                val capturedTaxExact = lines.fold(BigDecimal.ZERO) { sum, line -> sum.add(line.taxAmount.value) }
                val offlineInvoice = invoice.copy(
                    timestamp = record.event.capturedAt,
                    id = clientEventId.value,
                    clientEventId = clientEventId.value,
                    localReceiptNumber = OfflineSaleEventV2.fromStrictJson(StrictJsonParser.parseObject(String(record.payloadBytes, StandardCharsets.UTF_8))).localReceiptNumber,
                    serverInvoiceUlid = null,
                    serverInvoiceNumber = null,
                    serverPaymentUlid = null,
                    serverPaymentReceiptNumber = null,
                    outboxStatus = record.deliveryState.status,
                    salePayloadDigest = record.payloadDigest,
                    hasLocalTenderDetails = true,
                    currency = event.currency,
                    currencyMinorUnits = lease.currencyMinorUnits,
                    taxExact = capturedTaxExact
                )
                Result.success(publishSale(offlineInvoice, offline = true))
            }
        }
    }

    @Volatile private var offlineQueueSummaryCache: Pair<List<OutboxRecord>, OfflineQueueSummary>? = null

    suspend fun offlineQueueSummary(): OfflineQueueSummary = withContext(ioDispatcher) {
        requireOfflineScope()
        val records = outboxRepository?.getOfflineQueueRecords(companyId, actorId, deviceId).orEmpty()
        offlineQueueSummaryCache?.takeIf { it.first === records }?.let { return@withContext it.second }
        val sales = records.map { record ->
            val event = OfflineSaleEventV2.fromStrictJson(
                StrictJsonParser.parseObject(String(record.payloadBytes, StandardCharsets.UTF_8))
            )
            PendingCashSale(event.localReceiptNumber, event.payment.amountSettled.value, event.currency, record.status)
        }
        requireOfflineScope()
        OfflineQueueSummary(sales).also { offlineQueueSummaryCache = records to it }
    }

    fun getPendingOfflineSales(): List<InvoiceRecord> {
        val outbox = outboxRepository ?: return emptyList()
        val records = outbox.getOfflineQueueRecords(companyId, actorId, deviceId)
        return records.filter { it.event.deviceLeaseId != null && it.status != OutboxStatus.CONFIRMED }
            .map { heldInvoice(it).withOutboxState(it) }
    }

    fun getRejectedCashSales(): List<InvoiceRecord> {
        val outbox = outboxRepository ?: return emptyList()
        val records = outbox.getOfflineQueueRecords(companyId, actorId, deviceId)
        return records.filter { it.event.deviceLeaseId != null && it.status == OutboxStatus.CONFLICT }
            .map { heldInvoice(it).withOutboxState(it) }
    }

    fun getPendingOfflineSalesCount(): Int {
        val outbox = outboxRepository ?: return 0
        val records = outbox.getOfflineQueueRecords(companyId, actorId, deviceId)
        return records.count { it.event.deviceLeaseId != null && it.status != OutboxStatus.CONFIRMED }
    }

    suspend fun syncOfflineSales(batchSize: Int = 10): Result<SyncBatchResult> = withContext(ioDispatcher) {
        try {
            requireActiveScope()
            val outbox = outboxRepository ?: return@withContext Result.failure(IllegalStateException("OutboxRepository not configured"))
            val gateway = saleSyncGateway ?: return@withContext Result.failure(IllegalStateException("SaleSyncGateway not configured"))
            val coordinator = syncCoordinator ?: SaleSyncCoordinatorImpl(outbox, gateway)
            // The offline queue never owns a held online checkout, even after a verified absence.
            // Constrain claims before the batch limit and publish only this batch's verified receipts.
            val result = coordinator.synchronizeScope(
                companyId, actorId, deviceId, batchSize = batchSize, offlineOnly = true
            ) { receipt ->
                val record = outbox.getRecord(companyId, actorId, deviceId, receipt.clientEventId)
                if (record != null && record.event.deviceLeaseId != null && record.status == OutboxStatus.CONFIRMED) {
                    publishSale(heldInvoice(record).withOutboxState(record, receipt))
                }
            }
            requireActiveScope()
            // A failed delivery changes the same provisional document the
            // cashier may still be reading. Never touch an online hold here.
            val unresolved = outbox.getOfflineQueueRecords(companyId, actorId, deviceId)
                .filter { it.event.deviceLeaseId != null && it.status != OutboxStatus.CONFIRMED }
                .associateBy { it.clientEventId }
            requireActiveScope()
            _invoicesFlow.update { invoices ->
                invoices.map { invoice ->
                    val entry = unresolved[invoice.clientEventId]
                    if (entry == null || invoice.salePayloadDigest != entry.payloadDigest ||
                        invoice.serverInvoiceUlid != null || invoice.localReceiptNumber == null) invoice
                    else invoice.copy(outboxStatus = entry.status.wireValue)
                }
            }
            Result.success(result)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun recordSale(invoice: InvoiceRecord): Result<InvoiceRecord> = withContext(ioDispatcher) {
        saleMutex.withLock { recordSaleLocked(invoice) }
    }

    private suspend fun recordSaleLocked(invoice: InvoiceRecord): Result<InvoiceRecord> = withContext(ioDispatcher) {
        try { requireActiveScope() } catch (denied: SecurityException) { return@withContext Result.failure(denied) }

        if (invoice.items.any { it.product.priceExact == null }) {
            return@withContext Result.failure(IllegalArgumentException(
                "سعر البيع غير محدد لأحد الأصناف | A sale price is not configured for an item."
            ))
        }

        if (isOfflineSalesCapabilityEnabled && isNetworkOffline) {
            return@withContext recordOfflineSaleLocked(invoice)
        }

        // 1. Line item validation
        if (invoice.items.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Invoice must contain at least one item."))
        }
        for (item in invoice.items) {
            if (item.quantity <= BigDecimal.ZERO) {
                return@withContext Result.failure(IllegalArgumentException("Item quantity must be > 0."))
            }
            if (item.unitPriceExact < BigDecimal.ZERO) {
                return@withContext Result.failure(IllegalArgumentException("Item price cannot be negative."))
            }
        }

        // 2. Exact decimal validation & tender conservation
        val tenderedExact = invoice.cashReceivedExact
        val netTotalExact = invoice.netTotalExact
        val remainingDebitExact = invoice.remainingDebitExact
        val changeReturnedExact = invoice.changeReturnedExact

        if (netTotalExact <= BigDecimal.ZERO) {
            return@withContext Result.failure(IllegalArgumentException("Grand total must be strictly positive."))
        }

        if (invoice.normalizedCurrency != null && !invoice.normalizedCurrency.equals(baseCurrency, ignoreCase = true)) {
            return@withContext Result.failure(
                IllegalArgumentException("Invoice currency (${invoice.normalizedCurrency}) does not match active company currency ($baseCurrency)")
            )
        }

        if (invoice.isPaidInFull) {
            val expectedTender = netTotalExact.add(changeReturnedExact)
            if (tenderedExact.compareTo(expectedTender) != 0) {
                return@withContext Result.failure(
                    IllegalArgumentException(
                        "Cash tender conservation violated: tendered ($tenderedExact) != netTotal ($netTotalExact) + change ($changeReturnedExact)"
                    )
                )
            }
        }

        // 2b. Rejection of unsupported nonzero discounts for production V2 sale dispatch
        if (invoice.discountExact.compareTo(BigDecimal.ZERO) != 0) {
            return@withContext Result.failure(
                IllegalArgumentException(
                    "الخصومات غير مدعومة في إرسال المبيعات الحالي | Unsupported nonzero discount in production V2 sale dispatch: ${invoice.discountExact.toPlainString()}"
                )
            )
        }

        // 3. Construct OnlineSaleIntentProfile
        // Maintain existing clientEventId across retry of same UI sale; never generate a new UUID on retry!
        val clientEventId = if (!invoice.clientEventId.isNullOrBlank() && ClientUuid.isValid(invoice.clientEventId)) {
            ClientUuid.parse(requireNotNull(invoice.clientEventId))
        } else {
            ClientUuid.random()
        }

        val targetCustomerId = invoice.customerId?.let {
            if (!ServerUlid.isValid(it)) {
                return@withContext Result.failure(IllegalArgumentException(
                    "اختر الزبون من جديد | Select the customer again."
                ))
            }
            ServerUlid.parse(it)
        } ?: walkInCustomerId

        val lines = ArrayList<OnlineSaleIntentLine>(invoice.items.size)
        for (basketItem in invoice.items) {
            val prodUlid = if (ServerUlid.isValid(basketItem.product.id)) {
                ServerUlid.parse(basketItem.product.id)
            } else {
                return@withContext Result.failure(IllegalArgumentException("Cannot record sale: product '${basketItem.product.nameAr}' lacks a valid server ULID."))
            }

            // Resolve packaging product unit from product; never fall back to product ULID
            val packagingUnitStr = basketItem.product.productUnitId
            if (packagingUnitStr.isNullOrBlank() || !ServerUlid.isValid(packagingUnitStr)) {
                return@withContext Result.failure(IllegalArgumentException("Cannot record sale: product '${basketItem.product.nameAr}' lacks a valid packaging product_unit_id."))
            }
            val productUnitUlid = ServerUlid.parse(packagingUnitStr)

            if (!basketItem.hasResolvedTax) {
                return@withContext Result.failure(IllegalArgumentException(
                    "اختر ضريبة كل صنف | Select a tax treatment for each item."
                ))
            }
            val rate = requireNotNull(basketItem.taxRateExact)
            val taxRateId = basketItem.taxRateId?.let { id ->
                val tax = bootstrapTaxes.singleOrNull { it.id.value == id }
                if (tax == null || rate.compareTo(tax.rate.value) != 0 ||
                    basketItem.isTaxInclusive != (tax.calculation == "inclusive")
                ) return@withContext Result.failure(IllegalArgumentException("Selected tax does not match company tax settings"))
                tax.id
            }
            lines.add(
                OnlineSaleIntentLine(
                    productId = prodUlid,
                    productUnitId = productUnitUlid,
                    conversionToBase = PositiveDecimalQuantity(basketItem.product.conversionToBaseExact.setScale(6, RoundingMode.UNNECESSARY)),
                    quantity = PositiveDecimalQuantity(basketItem.quantity.setScale(6, RoundingMode.UNNECESSARY)),
                    unitPrice = MoneyAmount(basketItem.unitPriceExact.setScale(6, RoundingMode.UNNECESSARY)),
                    taxRateId = taxRateId,
                    taxRate = TaxPercentage(rate.setScale(6, RoundingMode.UNNECESSARY)),
                    taxInclusive = basketItem.isTaxInclusive
                )
            )
        }

        val expectedTotal = invoice.items.fold(BigDecimal.ZERO) { sum, item ->
            sum + item.previewLine(currencyMinorUnits).lineTotal
        }
        // A full payment would otherwise throw constructing MoneyAmount before returning a Result.
        val totalBlock = SaleBlock.invalidTotal(expectedTotal, currencyMinorUnits)
        val settled = tenderedExact.min(expectedTotal)
        if (settled > MoneyAmount.MAX_MAGNITUDE) return@withContext Result.failure(SaleBlock.LIMIT.exception())
        if (netTotalExact.compareTo(expectedTotal) != 0 || invoice.subtotalExact.compareTo(expectedTotal) != 0 ||
            tenderedExact.signum() < 0 || changeReturnedExact.signum() < 0 ||
            remainingDebitExact.compareTo(expectedTotal - settled) != 0 ||
            (tenderedExact > BigDecimal.ZERO &&
                (approvedCashAccount.currency != baseCurrency ||
                    listOf(tenderedExact, settled, changeReturnedExact).any {
                        !PaymentDecimalConsistency.fitsCashEntry(it, currencyMinorUnits)
                    })) ||
            (!invoice.isPaidInFull && (tenderedExact >= expectedTotal || changeReturnedExact.signum() != 0))
        ) return@withContext Result.failure(IllegalArgumentException("Sale amounts do not match the calculated total or cash precision"))

        val settlementMode = if (invoice.isPaidInFull) "full" else if (tenderedExact > BigDecimal.ZERO) "partial" else "unpaid"
        val paymentAmountExact = settled.setScale(6, RoundingMode.UNNECESSARY).toPlainString()
        val payment = OnlineSaleIntentPayment(
            settlementMode = settlementMode,
            paymentMethod = if (settlementMode != "unpaid") "cash" else null,
            cashAccountId = if (settlementMode != "unpaid") approvedCashAccount.id else null,
            amount = MoneyAmount.fromNonnegativeString(paymentAmountExact)
        )

        val profile = OnlineSaleIntentProfile(
            actorId = actorId,
            clientEventId = clientEventId,
            companyId = companyId,
            currency = baseCurrency,
            currencyMinorUnits = currencyMinorUnits,
            customerId = targetCustomerId,
            deviceId = deviceId,
            lines = lines,
            payment = payment,
            warehouseId = defaultWarehouse.id
        )

        // 4. Canonical JCS serialization & digest calculation BEFORE dispatch
        val canonicalBytes = CanonicalJsonSerializer.serialize(profile)
        val canonicalByteArray = canonicalBytes.toByteArray(StandardCharsets.UTF_8)
        val digest = profile.computePayloadDigest()
        val outbox = outboxRepository ?: return@withContext Result.failure(IllegalStateException("OutboxRepository not configured"))
        val gateway = saleSyncGateway ?: return@withContext Result.failure(IllegalStateException("SaleSyncGateway not configured"))

        val held = heldOnlineSale()
        if (held != null && held.clientEventId != clientEventId.value) {
            return@withContext Result.failure(IllegalStateException("A sale is pending verification"))
        }
        // Re-entering this method is never permission to dispatch an existing held sale.
        val existing = outbox.getRecord(companyId, actorId, deviceId, clientEventId)
        if (existing != null) {
            if (existing.payloadDigest != digest.value) {
                return@withContext Result.failure(IllegalStateException("Sale payload differs from the retained event"))
            }
            if (existing.status == OutboxStatus.REJECTION_ACKNOWLEDGED) {
                return@withContext Result.failure(IllegalStateException("Rejected sale has already been acknowledged; submit a new event"))
            }
            return@withContext Result.success(publishSale(invoice.withOutboxState(existing)))
        }

        // Apply new-sale checks only after recognizing an unchanged retained event.
        if (totalBlock != null) return@withContext Result.failure(totalBlock.exception())
        SaleBlock.missingGrant(permissions, paid = settlementMode != "unpaid")?.let {
            return@withContext Result.failure(it.exception())
        }

        // A retained event above belongs to its original sale. New debt needs a personal account.
        if (settlementMode != "full" && (targetCustomerId == walkInCustomerId ||
                targetCustomerId.value in directoryWalkInIds ||
                _customersFlow.value.any { it.id == targetCustomerId.value && it.isWalkIn })) {
            return@withContext Result.failure(IllegalArgumentException(
                "اختر حساب الزبون لتسجيل الدين | Choose the customer's own account for credit."
            ))
        }

        if (settlementMode == "partial" && (isNetworkOffline || !partialPaymentOnline())) {
            return@withContext Result.failure(IllegalArgumentException(
                "يتطلب السداد الجزئي اتصالاً بالإنترنت وزبوناً مسجلاً | Partial payment requires an online connection and a registered customer."
            ))
        }

        val captureResult = outbox.captureOnlineSaleIntent(
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            currencyMinorUnits = currencyMinorUnits,
            profile = profile,
            rawCanonicalProfileUtf8 = canonicalByteArray,
            requireNoOtherHeldSale = true,
            localTender = tenderedExact.toPlainString() to changeReturnedExact.toPlainString()
        )
        var confirmation: ServerSaleAck? = null
        when (captureResult) {
            is CaptureResult.Conflict ->
                return@withContext Result.failure(IllegalStateException("Local outbox conflict for event ${clientEventId.value}"))
            is CaptureResult.ScopeRejected ->
                return@withContext Result.failure(SecurityException("Outbox scope rejected: ${captureResult.message}"))
            is CaptureResult.Created -> {
                saveInvoiceDisplayMetadata(outbox, clientEventId, digest.value, invoice)
                requireActiveScope()
                val coordinator = syncCoordinator ?: SaleSyncCoordinatorImpl(outbox, gateway)
                val result = coordinator.synchronizeScope(companyId, actorId, deviceId, batchSize = 1, onlyEventId = clientEventId) {
                    if (it.clientEventId == clientEventId) confirmation = it
                }
                if (result.salePermissionDenied) deniedSaleRetryEventId = clientEventId.value
            }
            is CaptureResult.Duplicate -> Unit
        }

        val intentTaxExact = lines.fold(BigDecimal.ZERO) { sum, line ->
            sum.add(
                com.example.data.mobile.contract.SalesLineCalculator.calculate(
                    quantity = line.quantity,
                    unitPrice = line.unitPrice,
                    taxPercentage = line.taxRate,
                    taxInclusive = line.taxInclusive,
                    minorUnits = profile.currencyMinorUnits
                ).taxAmount.value
            )
        }
        val record = checkNotNull(outbox.getRecord(companyId, actorId, deviceId, clientEventId))
        Result.success(
            publishSale(
                invoice.copy(
                    currency = profile.currency,
                    currencyMinorUnits = profile.currencyMinorUnits,
                    taxExact = invoice.taxExact ?: intentTaxExact
                ).withOutboxState(record, confirmation)
            )
        )
    }

    private fun mergeServerInvoices(serverList: List<SalesInvoiceListItem>, locals: List<InvoiceRecord>): List<InvoiceRecord> {
        requireActiveScope()
        val mappings = outboxRepository?.confirmedInvoiceMappings(
            companyId, actorId, deviceId, serverList.map { it.id.value }
        ).orEmpty().associateBy { it.invoiceUlid }
        val cached = locals.filter { it.serverInvoiceUlid != null }.associateBy { it.serverInvoiceUlid }
        requireActiveScope()
        return serverList.map { item ->
            val mapping = mappings[item.id.value]
            val local = cached[item.id.value]?.takeIf { it.clientEventId == mapping?.clientEventId }
            val serverInvoice = MerchantReadAdapter.toDomainInvoiceRecord(item, local)
            if (mapping == null) serverInvoice else serverInvoice.copy(
                clientEventId = mapping.clientEventId,
                serverPaymentUlid = mapping.paymentUlid,
                serverPostedAt = mapping.serverAcknowledgedAt,
                salePayloadDigest = mapping.payloadDigest
            )
        }
    }

    override suspend fun refreshInvoices(query: SalesInvoicesQuery): Result<List<InvoiceRecord>> = withContext(ioDispatcher) {
        val client = merchantReadClient ?: return@withContext Result.failure(IllegalStateException("MerchantReadClient not configured"))
        _isInvoicesLoadingFlow.value = true
        activeInvoicesQuery = query
        activeInvoicesGeneration = retainedGeneration
        activeInvoicesCompanyId = companyId

        val startGen = retainedGeneration
        val startCompanyId = companyId
        val startQuery = query

        try {
            val res = client.getSalesInvoices(companyId, query, retainedGeneration = retainedGeneration)
            if (retainedGeneration != startGen || companyId != startCompanyId || activeInvoicesQuery != startQuery) {
                return@withContext Result.failure(IllegalStateException("Stale invoices refresh completion ignored"))
            }

            when (res) {
                is MerchantReadResult.Success -> {
                    val serverList = res.value.invoices
                    _serverInvoicesFlow.value = serverList
                    _invoicesNextCursorFlow.value = res.value.nextCursor
                    _invoicesHasMoreFlow.value = res.value.hasMore

                    saleMutex.withLock {
                        val currentLocal = _invoicesFlow.value
                        val pending = currentLocal.filter {
                            it.clientEventId != null &&
                                it.outboxStatus != "CONFIRMED" &&
                                it.outboxStatus != OutboxStatus.REJECTED.wireValue &&
                                it.outboxStatus != OutboxStatus.REJECTION_ACKNOWLEDGED.wireValue
                        }
                        val mergedList = pending + mergeServerInvoices(serverList, currentLocal)
                        _invoicesFlow.value = mergedList
                        Result.success(mergedList)
                    }
                }
                is MerchantReadResult.Forbidden -> {
                    Result.failure(SecurityException("Forbidden: ${res.error?.message ?: "Missing sales.invoice.view permission"}"))
                }
                is MerchantReadResult.AuthDenial -> {
                    Result.failure(SecurityException("Authentication denied: ${res.error?.message ?: "UNAUTHENTICATED"}"))
                }
                is MerchantReadResult.NetworkError -> {
                    Result.failure(java.io.IOException("Network error during sales invoices refresh: ${res.message}"))
                }
                is MerchantReadResult.SchemaError -> {
                    Result.failure(IllegalStateException("Schema validation error in sales invoices: ${res.message}"))
                }
                is MerchantReadResult.HttpError -> {
                    Result.failure(RuntimeException("HTTP error ${res.statusCode}: ${res.error?.message}"))
                }
                else -> {
                    Result.failure(RuntimeException("Failed to refresh sales invoices: $res"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            _isInvoicesLoadingFlow.value = false
        }
    }

    override suspend fun loadMoreInvoices(): Result<List<InvoiceRecord>> = withContext(ioDispatcher) {
        val client = merchantReadClient ?: return@withContext Result.failure(IllegalStateException("MerchantReadClient not configured"))
        if (_isInvoicesLoadingFlow.value) {
            return@withContext Result.success(_invoicesFlow.value)
        }
        val nextCursor = _invoicesNextCursorFlow.value
        if (!_invoicesHasMoreFlow.value || nextCursor.isNullOrBlank()) {
            return@withContext Result.success(_invoicesFlow.value)
        }

        _isInvoicesLoadingFlow.value = true
        val startGen = retainedGeneration
        val startCompanyId = companyId
        val startQuery = activeInvoicesQuery
        val loadMoreQuery = startQuery.copy(cursor = nextCursor)

        try {
            val res = client.getSalesInvoices(companyId, loadMoreQuery, retainedGeneration = startGen)
            if (retainedGeneration != startGen || companyId != startCompanyId || activeInvoicesQuery != startQuery) {
                return@withContext Result.failure(IllegalStateException("Stale load more completion ignored due to scope/filter change"))
            }

            when (res) {
                is MerchantReadResult.Success -> {
                    val newServerList = res.value.invoices
                    val existingServerList = _serverInvoicesFlow.value

                    val existingServerIds = existingServerList.map { it.id.value }.toSet()
                    val dedupedNewServerList = newServerList.filter { !existingServerIds.contains(it.id.value) }
                    val combinedServerList = existingServerList + dedupedNewServerList
                    _serverInvoicesFlow.value = combinedServerList

                    _invoicesNextCursorFlow.value = res.value.nextCursor
                    _invoicesHasMoreFlow.value = res.value.hasMore

                    saleMutex.withLock {
                        val currentLocal = _invoicesFlow.value
                        val updatedList = currentLocal + mergeServerInvoices(dedupedNewServerList, currentLocal)
                            .filter { server -> currentLocal.none { it.serverInvoiceUlid == server.serverInvoiceUlid } }
                        _invoicesFlow.value = updatedList
                        Result.success(updatedList)
                    }
                }
                is MerchantReadResult.Forbidden -> {
                    Result.failure(SecurityException("Forbidden: ${res.error?.message ?: "Missing sales.invoice.view permission"}"))
                }
                is MerchantReadResult.AuthDenial -> {
                    Result.failure(SecurityException("Authentication denied: ${res.error?.message ?: "UNAUTHENTICATED"}"))
                }
                is MerchantReadResult.NetworkError -> {
                    Result.failure(java.io.IOException("Network error during load more invoices: ${res.message}"))
                }
                is MerchantReadResult.SchemaError -> {
                    Result.failure(IllegalStateException("Schema validation error in load more invoices: ${res.message}"))
                }
                is MerchantReadResult.HttpError -> {
                    Result.failure(RuntimeException("HTTP error ${res.statusCode}: ${res.error?.message}"))
                }
                else -> {
                    Result.failure(RuntimeException("Failed to load more invoices: $res"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            _isInvoicesLoadingFlow.value = false
        }
    }

    override suspend fun getSalesInvoiceDetail(invoicePublicId: String): Result<SalesInvoiceDetailResponse> = withContext(ioDispatcher) {
        val client = merchantReadClient ?: return@withContext Result.failure(IllegalStateException("MerchantReadClient not configured"))
        val ulid = try {
            ServerUlid.parse(invoicePublicId)
        } catch (e: Exception) {
            return@withContext Result.failure(IllegalArgumentException("Invalid invoice ULID: '$invoicePublicId'", e))
        }
        try {
            val res = client.getSalesInvoiceDetail(companyId, ulid, retainedGeneration = retainedGeneration)
            when (res) {
                is MerchantReadResult.Success -> Result.success(res.value)
                is MerchantReadResult.NotFound -> Result.failure(NoSuchElementException("Invoice '$invoicePublicId' not found on server"))
                is MerchantReadResult.Forbidden -> Result.failure(SecurityException("Forbidden: ${res.error?.message ?: "Missing sales.invoice.view permission"}"))
                is MerchantReadResult.AuthDenial -> Result.failure(SecurityException("Authentication denied: ${res.error?.message ?: "UNAUTHENTICATED"}"))
                is MerchantReadResult.NetworkError -> Result.failure(java.io.IOException("Network error loading invoice detail: ${res.message}"))
                is MerchantReadResult.SchemaError -> Result.failure(IllegalStateException("Schema error in invoice detail: ${res.message}"))
                else -> Result.failure(RuntimeException("Failed to load invoice detail: $res"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // -------------------------------------------------------------------------
    // Customers & Balances
    // -------------------------------------------------------------------------

    override fun getCustomers(): List<Customer> = _customersFlow.value

    override fun getCustomerTransactions(): List<CustomerTransaction> = _customerTransactionsFlow.value

    override suspend fun getCustomerSettlementTargets(
        customerId: String,
        currency: String?,
        limit: Int,
        cursor: String?
    ): Result<SettlementTargetsResponse> = withContext(ioDispatcher) {
        val currentScope = authScopeProvider?.invoke()
        if (authScopeProvider != null && (currentScope == null || currentScope.companyId != companyId || currentScope.actorId != actorId || currentScope.deviceId != deviceId)) {
            return@withContext Result.failure(SecurityException("Scope validation failed: current session is superseded or revoked."))
        }
        val before = requireActiveScope()
        if (!ServerUlid.isValid(customerId)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid customer ULID: $customerId"))
        }
        try {
            val res = apiClient.getCustomerSettlementTargets(
                companyId = companyId,
                customerId = ServerUlid.parse(customerId),
                currency = currency,
                limit = limit,
                cursor = cursor
            )
            if (res.isSuccess) {
                kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.let { if (!it.isActive) throw kotlinx.coroutines.CancellationException() }
                check(requireActiveScope() == before) { "Session changed during customer settlement targets read" }
                Result.success(parseSettlementTargetsResponse(res.getOrThrow(), customerId, currency, isSupplier = false))
            } else {
                val ex = res.exceptionOrNull() ?: RuntimeException("Failed to read customer settlement targets")
                Result.failure(ex)
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Result.failure(e)
        }
    }

    override suspend fun recordCustomerPayment(
        customerId: String,
        amountIls: Double,
        note: String,
        paymentId: String
    ): Result<CustomerTransaction> = recordCustomerPayment(
        customerId = customerId,
        amount = BigDecimal(amountIls.toString()),
        note = note,
        paymentId = paymentId,
        cashAccountId = null,
        paymentDate = null,
        allocations = emptyList()
    )

    override suspend fun recordCustomerPayment(
        customerId: String,
        amount: BigDecimal,
        note: String,
        paymentId: String,
        cashAccountId: String?,
        paymentDate: String?,
        allocations: List<PaymentAllocationInput>
    ): Result<CustomerTransaction> = withContext(ioDispatcher) {
        val currentScope = authScopeProvider?.invoke()
        if (authScopeProvider != null && (currentScope == null || currentScope.companyId != companyId || currentScope.actorId != actorId || currentScope.deviceId != deviceId)) {
            return@withContext Result.failure(SecurityException("Scope validation failed: current session is superseded or revoked."))
        }
        val before = requireActiveScope()
        if (!ServerUlid.isValid(customerId)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid customer ULID: $customerId"))
        }
        val amountExact = validatePaymentAmount(amount, allocations).getOrElse {
            return@withContext Result.failure(it)
        }

        val preparedRes = prepareDurablePaymentSubmission(
            scope = before,
            formType = "customer_payment",
            keyPrefix = "custpay",
            partyFieldName = "customer_id",
            partyId = customerId,
            requestedPaymentId = paymentId,
            amountExact = amountExact,
            note = note,
            cashAccountId = cashAccountId,
            paymentDate = paymentDate,
            allocations = allocations
        )
        if (preparedRes.isFailure) {
            return@withContext Result.failure(preparedRes.exceptionOrNull() ?: IllegalStateException("Payment preparation failed"))
        }
        val prepared = preparedRes.getOrThrow()
        val effectivePaymentDate = prepared.effectivePaymentDate
        val effectiveCashAccount = prepared.effectiveCashAccount

        val access = customerReads.start()
        val observation = PaymentObservation()
        var postPaymentRevision = getCustomerRevision(customerId)
        val inFlightCounter = customerInFlightPayments.computeIfAbsent(customerId) { java.util.concurrent.atomic.AtomicInteger(0) }
        val postCall: suspend (String) -> Result<StrictJsonObject> = { key ->
            var direct = false
            inFlightCounter.incrementAndGet()
            try {
                postPaymentRevision = synchronized(getCustomerLock(customerId)) { incrementCustomerRevision(customerId) }
                apiClient.recordCustomerPayment(
                    companyId = companyId,
                    customerId = ServerUlid.parse(customerId),
                    amount = amountExact,
                    cashAccountId = effectiveCashAccount,
                    note = note,
                    idempotencyKey = key,
                    paymentDate = effectivePaymentDate,
                    allocations = allocations,
                    currency = baseCurrency
                ).onSuccess { direct = prepared.activeDraft == null }
            } finally {
                // Reserve ordering before releasing the POST guard. Validation and
                // durable completion must still succeed before we publish anything.
                synchronized(customerBalanceReads) {
                    if (direct) observation.customer = customerBalanceReads.start(customerId)
                    inFlightCounter.decrementAndGet()
                }
            }
        }

        val submitted = SubmittedPayment(false, customerId, baseCurrency, amountExact, allocations)
        val (parsedFields, authoritativeBalanceExact) = observation.use {
            val fields = executePayment(prepared, submitted, postCall).getOrElse {
                return@withContext Result.failure(it)
            }
            // Local replay adds no balance observation.
            val balance = if (fields.origin == PaymentOrigin.LOCAL_REPLAY) {
                _customersFlow.value.firstOrNull { it.id == customerId }?.balanceExact
            } else {
                val verified = publishVerifiedBalance(
                    customerId, false, before, access, observation, postPaymentRevision,
                    freshReceipt = fields.source.takeIf { fields.origin == PaymentOrigin.NEW }
                )
                (verified as VerifiedPayment.Collection).balance
            }
            fields to balance
        }
        val snapshot = parsedFields.source
        val officialId = parsedFields.id
        val officialAmount = parsedFields.officialAmount
        val postedAt = snapshot.properties["posted_at"].toNullableString() ?: effectivePaymentDate

        val isAdvance = parsedFields.isAdvance
        val allocatedAmount = parsedFields.allocatedAmount
        val unallocatedAmount = parsedFields.unallocatedAmount
        val parsedAllocations = parsedFields.allocations

        val tx = CustomerTransaction(
            id = officialId,
            customerId = customerId,
            date = postedAt,
            typeAr = if (isAdvance) "دفعة مقدمة غير مخصصة" else "دفعة نقدية مقبوضة",
            typeEn = if (isAdvance) "Unallocated Advance Receipt" else "Cash Collection",
            debitExact = BigDecimal.ZERO,
            creditExact = officialAmount,
            runningBalanceExact = authoritativeBalanceExact,
            note = note,
            isAdvance = isAdvance,
            allocatedAmountExact = allocatedAmount,
            unallocatedAmountExact = unallocatedAmount,
            allocations = parsedAllocations,
            currency = snapshot.properties["currency"].toNullableString() ?: baseCurrency
        )
        _customerTransactionsFlow.update { history ->
            if (history.any { it.id == tx.id }) history else listOf(tx) + history
        }
        Result.success(tx)
    }

    override suspend fun createCustomer(
        name: String,
        phone: String,
        address: String,
        creditLimitIls: Double,
        operationId: String
    ): Result<Customer> {
        if (!creditLimitIls.isFinite()) return Result.failure(IllegalArgumentException("Invalid customer limit"))
        val limit = BigDecimal.valueOf(creditLimitIls).takeIf { it.signum() >= 0 }
        return submitCustomer(name, phone, address, limit?.let { StrictJsonString(it.toPlainString()) }, operationId)
    }

    suspend fun createCustomer(
        name: String, phone: String, address: String, creditLimit: BigDecimal?, operationId: String = ""
    ): Result<Customer> = submitCustomer(name, phone, address,
        creditLimit?.let { StrictJsonString(it.toPlainString()) } ?: StrictJsonNull, operationId)

    private suspend fun submitCustomer(
        name: String, phone: String, address: String, requestedLimit: StrictJsonElement?, operationId: String,
        contactOnly: Boolean = false
    ): Result<Customer> = withContext(ioDispatcher) {
        if (customerCreationDenied) return@withContext Result.failure(SecurityException("Customer creation denied"))
        val currentScope = authScopeProvider?.invoke()
        if (authScopeProvider != null && (currentScope == null || currentScope.companyId != companyId || currentScope.actorId != actorId || currentScope.deviceId != deviceId)) {
            return@withContext Result.failure(SecurityException("Scope validation failed: current session is superseded or revoked."))
        }
        val cleanName = name.trim()
        if (cleanName.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Customer name is required | اسم الزبون مطلوب"))
        }
        val cleanPhone = phone.trim().ifBlank { null }
        val cleanAddress = address.trim().ifBlank { null }
        val directoryRevision = customerReads.start()
        val commandId = operationId.ifBlank { getDraftOperationId("customer_create") }
        val idempotencyKey = "custcreate-$commandId"

        try {
            val scope = requireActiveScope()
            val active = commandStore.getActiveDraftRecord(
                scope.companyId.value, scope.actorId.value, scope.deviceId.value, "customer_create"
            )
            check(active == null || active.commandId == commandId)
            val prior = active ?: commandStore.findCommand(companyId.value, actorId.value, deviceId.value, idempotencyKey)
            if (prior?.status == CommandStatus.FAILED) {
                return@withContext Result.failure(CustomerCreationRejected(commandId, IllegalStateException("Request closed")))
            }
            val type = prior?.commandType ?: if (requestedLimit == null) "customer_create" else EXACT_CUSTOMER_CREATE
            check(com.example.data.mobile.outbox.singleDraftFormGroup(type) == "customer_create")
            val original = prior?.let { commandStore.decryptPayload(it) }
            val saved = original?.let { StrictJsonParser.parseObject(String(it, StandardCharsets.UTF_8)).properties }
            val legacy = type != EXACT_CUSTOMER_CREATE
            // Contact-only retries must retain the saved limit, including explicit null or omission.
            val limit = if (contactOnly) saved?.get("credit_limit") else requestedLimit
            val decimal = limit?.takeUnless { it is StrictJsonNull }?.asString()?.let { BigDecimal(it) }
            require(decimal == null || (decimal.signum() >= 0 && decimal.scale() in 0..6))
            val fields = mutableMapOf<String, StrictJsonElement>("name_ar" to StrictJsonString(cleanName))
            if (cleanPhone != null) fields["phone"] = StrictJsonString(cleanPhone)
            if (cleanAddress != null) fields["address_ar"] = StrictJsonString(cleanAddress)
            if (limit != null) {
                val stored = saved?.get("credit_limit") as? StrictJsonString
                // A scale-only difference must not change the original command bytes.
                fields["credit_limit"] = stored?.takeIf { decimal != null && decimal.compareTo(BigDecimal(it.value)) == 0 } ?: limit
            }
            check(saved == null || saved == fields) { "Review the original customer request before retrying" }
            val payloadBytes = original ?: CanonicalJsonSerializer.serializeToUtf8Bytes(StrictJsonObject(fields))
            val durableLimit = fields["credit_limit"].toNullableBigDecimal()
            val wireLimit = if (legacy) durableLimit?.setScale(2, RoundingMode.HALF_UP) else durableLimit

            val validateCustomer: (StrictJsonObject) -> Result<StrictJsonObject> = { obj ->
                val rawId = obj.properties["id"].toNullableString()
                if (rawId == null) {
                    Result.failure(IllegalStateException("Server response missing customer ID"))
                } else if (!ServerUlid.isValid(rawId)) {
                    Result.failure(IllegalStateException("Server returned invalid customer ULID: '$rawId'"))
                } else {
                    Result.success(obj)
                }
            }

            val durableRes = executeDurableCommand(
                commandType = type,
                commandId = commandId,
                idempotencyKey = idempotencyKey,
                canonicalPayloadBytes = payloadBytes,
                // Receipt GET requires customers.view. POST replay requires customers.manage.
                isReceiptStatusChecked = "customers.view" in permissions || "customers.manage" !in permissions,
                validateResponse = validateCustomer,
                postAction = { key ->
                    apiClient.createCustomer(companyId, cleanName, cleanPhone, wireLimit, cleanAddress, key,
                        includeCreditLimit = limit != null)
                }
            )

            if (durableRes.isFailure) {
                return@withContext Result.failure(durableRes.exceptionOrNull() ?: RuntimeException("Customer creation failed"))
            }

            getDraftOperationId("customer_create")

            val responseObj = durableRes.getOrThrow()
            val rawId = responseObj.properties["id"].toNullableString()
                ?: return@withContext Result.failure(IllegalStateException("Server response missing customer ID"))
            if (!ServerUlid.isValid(rawId)) {
                return@withContext Result.failure(IllegalStateException("Server returned invalid customer ULID: '$rawId'"))
            }

            val authName = responseObj.properties["name"].toNullableString()
                ?: responseObj.properties["name_ar"].toNullableString()
                ?: cleanName
            val authCode = responseObj.properties["code"].toNullableString()
            val authPhone = responseObj.properties["phone"].toNullableString()
            val authAddress = responseObj.properties["address"].toNullableString()
                ?: responseObj.properties["address_ar"].toNullableString()
            val authCreditLimit = responseObj.customerCreditLimit(wireLimit)
            val authBalance = responseObj.properties["balance"].toNullableBigDecimal()

            val created = Customer(
                id = rawId,
                code = authCode,
                nameAr = authName,
                nameEn = authName,
                phone = authPhone,
                addressAr = authAddress,
                addressEn = authAddress,
                balanceExact = authBalance,
                creditLimitExact = authCreditLimit,
                totalPurchasesExact = null
            )
            if (currentSession.canReadCustomers()) customerReads.ifCurrent(directoryRevision) {
                _customersFlow.update { rows -> listOf(created) + rows.filterNot { it.id == created.id } }
            }
            Result.success(created)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    override suspend fun createCustomer(name: String, phone: String, address: String, creditLimitIls: Double): Result<Customer> =
        createCustomer(name, phone, address, creditLimitIls, "")

    override suspend fun createCustomer(name: String, phone: String, address: String, operationId: String): Result<Customer> =
        submitCustomer(name, phone, address, null, operationId, contactOnly = true)

    private fun StrictJsonObject.customerCreditLimit(fallback: BigDecimal?): BigDecimal? {
        val key = listOf("credit_limit_exact", "credit_limit_exact6", "credit_limit", "credit_limit_ils")
            .firstOrNull { it in properties } ?: return fallback
        return properties[key].toNullableBigDecimal()
    }

    override suspend fun updateCustomer(
        customerId: String,
        name: String,
        phone: String?,
        address: String?,
        creditLimit: BigDecimal?,
        updatePhone: Boolean,
        updateAddress: Boolean,
        updateCreditLimit: Boolean
    ): Result<Customer> = withContext(ioDispatcher) {
        val currentScope = authScopeProvider?.invoke()
        if (authScopeProvider != null && (currentScope == null || currentScope.companyId != companyId || currentScope.actorId != actorId || currentScope.deviceId != deviceId)) {
            return@withContext Result.failure(SecurityException("Scope validation failed: current session is superseded or revoked."))
        }
        val directoryRevision = customerReads.start()
        val initialRevision = getCustomerRevision(customerId)
        val existing = _customersFlow.value.firstOrNull { it.id == customerId }
            ?: return@withContext Result.failure(IllegalArgumentException("Customer not found: $customerId"))
        val cleanName = name.trim()
        if (cleanName.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Customer name is required | اسم الزبون مطلوب"))
        }

        try {
            val before = requireActiveScope()
            val response = apiClient.updateCustomer(
                companyId = companyId,
                customerId = ServerUlid.parse(customerId),
                name = cleanName,
                phone = if (updatePhone) phone?.trim() else null,
                address = if (updateAddress) address?.trim() else null,
                creditLimit = if (updateCreditLimit) creditLimit else null,
                updatePhone = updatePhone,
                updateAddress = updateAddress,
                updateCreditLimit = updateCreditLimit
            ).getOrThrow()

            kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.let { if (!it.isActive) throw kotlinx.coroutines.CancellationException() }
            check(requireActiveScope() == before) { "Session changed" }

            val id = response.properties["id"].toNullableString() ?: error("Missing customer ID")
            require(ServerUlid.parse(id).value == customerId) { "Customer ID mismatch" }
            val serverName = response.properties["name"].toNullableString()
                ?: response.properties["name_ar"].toNullableString()
                ?: error("Missing customer name")

            val authoritativePhone = if (response.properties.containsKey("phone")) {
                response.properties["phone"].toNullableString()
            } else {
                existing.phone
            }

            val authoritativeAddressAr = if (response.properties.containsKey("address") || response.properties.containsKey("address_ar")) {
                response.properties["address"].toNullableString() ?: response.properties["address_ar"].toNullableString()
            } else {
                existing.addressAr
            }

            val authoritativeCreditLimit = if (updateCreditLimit) response.customerCreditLimit(creditLimit)
                else existing.creditLimitExact

            val updated = synchronized(getCustomerLock(customerId)) {
                val current = _customersFlow.value.firstOrNull { it.id == customerId }
                    ?: if (getCustomerRevision(customerId) == initialRevision) existing
                    else existing.copy(balanceExact = null, isDetailLoaded = false)
                val merged = current.copy(
                    nameAr = serverName,
                    nameEn = serverName,
                    phone = authoritativePhone,
                    code = if ("code" in response.properties) response.properties["code"].toNullableString() else current.code,
                    addressAr = authoritativeAddressAr,
                    addressEn = authoritativeAddressAr,
                    creditLimitExact = if (updateCreditLimit) authoritativeCreditLimit else current.creditLimitExact
                )
                if (updateCreditLimit) {
                    customerCreditLimitRevisions.computeIfAbsent(customerId) { AtomicLong(0L) }.incrementAndGet()
                }
                customerReads.ifCurrent(directoryRevision) {
                    _customersFlow.update { list -> list.map { if (it.id == id) merged else it } }
                }
                merged
            }
            Result.success(updated)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    override suspend fun updateCustomer(
        customerId: String,
        name: String,
        phone: String,
        address: String,
        creditLimitIls: Double
    ): Result<Customer> {
        val existing = _customersFlow.value.firstOrNull { it.id == customerId }
            ?: return Result.failure(IllegalArgumentException("Customer not found: $customerId"))
        val isAddressUnloaded = existing.addressAr == null && existing.addressEn == null
        val shouldUpdateAddress = if (isAddressUnloaded) {
            address.trim().isNotBlank()
        } else {
            true
        }

        val isCreditLimitUnloaded = existing.creditLimitExact == null
        val shouldUpdateCreditLimit = if (creditLimitIls.isNaN()) {
            false
        } else if (isCreditLimitUnloaded) {
            creditLimitIls > 0.0
        } else {
            val newExact = BigDecimal(creditLimitIls.toString()).setScale(currencyMinorUnits, RoundingMode.HALF_UP)
            existing.creditLimitExact.compareTo(newExact) != 0
        }
        val creditLimitExact = if (shouldUpdateCreditLimit && !creditLimitIls.isNaN() && creditLimitIls >= 0.0) {
            BigDecimal(creditLimitIls.toString()).setScale(currencyMinorUnits, RoundingMode.HALF_UP)
        } else null

        return updateCustomer(
            customerId = customerId,
            name = name,
            phone = phone,
            address = address,
            creditLimit = creditLimitExact,
            updatePhone = true,
            updateAddress = shouldUpdateAddress,
            updateCreditLimit = shouldUpdateCreditLimit
        )
    }

    // A payment attempt can make a number stale, but cannot authorize a missing amount.
    // BalanceReads still resolves any newer accepted observation, including a verified receipt.
    private fun detailAmount(observed: BigDecimal?, cached: BigDecimal?, canPublish: Boolean): BigDecimal? =
        if (canPublish || observed == null) observed else cached

    override suspend fun getCustomerDetail(customerId: String): Result<Customer> = withContext(ioDispatcher) {
        val currentScope = authScopeProvider?.invoke()
        if (authScopeProvider != null && (currentScope == null || currentScope.companyId != companyId || currentScope.actorId != actorId || currentScope.deviceId != deviceId)) {
            return@withContext Result.failure(SecurityException("Scope validation failed: current session is superseded or revoked."))
        }
        val before = requireActiveScope()
        val ulid = try {
            ServerUlid.parse(customerId)
        } catch (e: Exception) {
            return@withContext Result.failure(IllegalArgumentException("Invalid customerId ULID: '$customerId'", e))
        }
        val creditLimitRevisionBefore = getCreditLimitRevision(customerId)
        val revisionBefore = getCustomerRevision(customerId)
        val inFlightBefore = customerInFlightPayments[customerId]?.get() ?: 0
        val read = customerBalanceReads.start()
        try {
            val access = customerReads.start()
            val res = customerReads.check(apiClient.getCustomer(companyId, ulid))
            if (res.isFailure) {
                return@withContext Result.failure(res.exceptionOrNull() ?: RuntimeException("Failed to get customer detail"))
            }
            kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.let { if (!it.isActive) throw kotlinx.coroutines.CancellationException() }
            check(requireActiveScope() == before) { "Session changed" }
            val obj = res.getOrThrow().also { it.requirePartyScope() }
            val id = obj.properties["id"].toNullableString() ?: return@withContext Result.failure(IllegalStateException("Missing customer ID"))
            require(id == customerId)
            val name = obj.properties["name"].toNullableString() ?: obj.properties["name_ar"].toNullableString() ?: ""
            val nameAr = obj.properties["name_ar"].toNullableString() ?: name
            val nameEn = obj.properties["name_en"].toNullableString() ?: name
            val phone = obj.properties["phone"].toNullableString()
            val code = obj.properties["code"].toNullableString()
            val address = obj.properties["address"].toNullableString() ?: obj.properties["address_ar"].toNullableString()
            val limitKey = listOf("credit_limit_exact", "credit_limit_exact6", "credit_limit", "credit_limit_ils")
                .firstOrNull { it in obj.properties }
            val hasCreditLimitKey = limitKey != null
            val explicitCreditLimit = limitKey?.let { obj.properties[it].toNullableBigDecimal() }
            val serverBalance = when {
                obj.properties.containsKey("balance") -> obj.properties["balance"].toNullableBigDecimal()
                obj.properties.containsKey("balance_ils") -> obj.properties["balance_ils"].toNullableBigDecimal()
                else -> null
            }

            val detail = synchronized(getCustomerLock(customerId)) {
                val currentRevision = getCustomerRevision(customerId)
                val inFlightNow = customerInFlightPayments[customerId]?.get() ?: 0
                val currentCust = _customersFlow.value.firstOrNull { it.id == customerId }
                val canPublishBalance = (currentRevision == revisionBefore && inFlightBefore == 0 && inFlightNow == 0)
                val resolvedCreditLimit = if (hasCreditLimitKey && getCreditLimitRevision(customerId) == creditLimitRevisionBefore) {
                    explicitCreditLimit
                } else {
                    currentCust?.creditLimitExact
                }
                val built = Customer(
                    id = id,
                    nameAr = nameAr,
                    nameEn = nameEn,
                    phone = if ("phone" in obj.properties) phone else currentCust?.phone,
                    code = if ("code" in obj.properties) code else currentCust?.code,
                    addressAr = address ?: currentCust?.addressAr,
                    addressEn = address ?: currentCust?.addressEn,
                    creditLimitExact = resolvedCreditLimit,
                    balanceExact = detailAmount(serverBalance, currentCust?.balanceExact, canPublishBalance),
                    isWalkIn = (obj.properties["is_walk_in"] as? StrictJsonBoolean)?.value == true ||
                        currentCust?.isWalkIn == true || id == walkInCustomerId.value,
                    isDetailLoaded = canPublishBalance || currentCust?.isDetailLoaded == true
                )
                customerBalanceReads.publish(read, listOf(built)) { rows ->
                    customerReads.publish(access) {
                        val latest = rows.single().resolveWalkIn()
                        _customersFlow.update { list ->
                            if (list.none { it.id == id }) list + latest
                            else list.map { c ->
                                if (c.id == id) {
                                    c.copy(
                                        nameAr = nameAr,
                                        nameEn = nameEn,
                                        phone = if ("phone" in obj.properties) phone else c.phone,
                                        code = if ("code" in obj.properties) code else c.code,
                                        addressAr = address ?: c.addressAr,
                                        addressEn = address ?: c.addressEn,
                                        isWalkIn = latest.isWalkIn || c.isWalkIn,
                                        creditLimitExact = resolvedCreditLimit,
                                        balanceExact = latest.balanceExact,
                                        isDetailLoaded = canPublishBalance || currentCust?.isDetailLoaded == true
                                    )
                                } else c
                            }
                        }
                        latest
                    }
                }
            }
            Result.success(detail)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            customerBalanceReads.finish(read)
        }
    }

    override suspend fun getSupplierDetail(supplierId: String): Result<Supplier> = withContext(ioDispatcher) {
        val currentScope = authScopeProvider?.invoke()
        if (authScopeProvider != null && (currentScope == null || currentScope.companyId != companyId || currentScope.actorId != actorId || currentScope.deviceId != deviceId)) {
            return@withContext Result.failure(SecurityException("Scope validation failed: current session is superseded or revoked."))
        }
        val before = requireActiveScope()
        val ulid = try {
            ServerUlid.parse(supplierId)
        } catch (e: Exception) {
            return@withContext Result.failure(IllegalArgumentException("Invalid supplierId ULID: '$supplierId'", e))
        }
        val revisionBefore = getSupplierRevision(supplierId)
        val inFlightBefore = supplierInFlightPayments[supplierId]?.get() ?: 0
        val read = supplierBalanceReads.start()
        try {
            val access = supplierReads.start()
            val res = supplierReads.check(apiClient.getSupplier(companyId, ulid))
            if (res.isFailure) {
                return@withContext Result.failure(res.exceptionOrNull() ?: RuntimeException("Failed to get supplier detail"))
            }
            kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.let { if (!it.isActive) throw kotlinx.coroutines.CancellationException() }
            check(requireActiveScope() == before) { "Session changed" }
            val obj = res.getOrThrow().also { it.requirePartyScope() }
            val id = obj.properties["id"].toNullableString() ?: return@withContext Result.failure(IllegalStateException("Missing supplier ID"))
            require(id == supplierId)
            val name = obj.properties["name"].toNullableString()
                ?: obj.properties["name_ar"].toNullableString()
                ?: obj.properties["name_en"].toNullableString()
                ?: ""
            val nameAr = obj.properties["name_ar"].toNullableString() ?: name
            val nameEn = obj.properties["name_en"].toNullableString() ?: name
            val company = obj.properties["company_name"].toNullableString() ?: obj.properties["company"].toNullableString()
            val phone = obj.properties["phone"].toNullableString()
            val code = obj.properties["code"].toNullableString()
            val (serverBalanceOwed, serverAdvances) = obj.supplierBalance()

            val detail = synchronized(getSupplierLock(supplierId)) {
                val currentRevision = getSupplierRevision(supplierId)
                val inFlightNow = supplierInFlightPayments[supplierId]?.get() ?: 0
                val currentSup = _suppliersFlow.value.firstOrNull { it.id == supplierId }
                val canPublishBalance = (currentRevision == revisionBefore && inFlightBefore == 0 && inFlightNow == 0)
                val built = Supplier(
                    id = id,
                    code = if ("code" in obj.properties) code else currentSup?.code,
                    nameAr = nameAr,
                    nameEn = nameEn,
                    companyAr = company ?: currentSup?.companyAr,
                    companyEn = company ?: currentSup?.companyEn,
                    phone = if ("phone" in obj.properties) phone else currentSup?.phone,
                    balanceOwedExact = detailAmount(serverBalanceOwed, currentSup?.balanceOwedExact, canPublishBalance),
                    advancesExact = detailAmount(serverAdvances, currentSup?.advancesExact, canPublishBalance)
                )
                supplierBalanceReads.publish(read, listOf(built)) { rows ->
                    val current = rows.single()
                    supplierReads.publish(access) {
                        _suppliersFlow.update { list ->
                            if (list.none { it.id == id }) list + current else list.map { if (it.id == id) current else it }
                        }
                    }
                    current
                }
            }
            Result.success(detail)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            supplierBalanceReads.finish(read)
        }
    }

    override suspend fun getCustomerStatement(
        customerId: String,
        fromDate: String?,
        toDate: String?
    ): Result<CustomerStatementResponse> = withContext(ioDispatcher) {
        val access = customerDirectoryAccess.value
        if (!currentSession.canReadCustomerStatement() || access.denied) {
            return@withContext Result.failure(SecurityException("Forbidden: customer statement"))
        }
        val scope = currentAuthScopeSnapshot()
        if (scope == null || !matchesWorkspace(scope)) {
            return@withContext Result.failure(SecurityException("Authenticated scope has changed"))
        }
        val client = merchantReadClient ?: return@withContext Result.failure(IllegalStateException("MerchantReadClient not configured"))
        val ulid = try {
            ServerUlid.parse(customerId)
        } catch (e: Exception) {
            return@withContext Result.failure(IllegalArgumentException("Invalid customerId ULID: '$customerId'", e))
        }
        try {
            val res = client.getCustomerStatement(companyId, ulid, fromDate, toDate, retainedGeneration = retainedGeneration)
            kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.let { if (!it.isActive) throw kotlinx.coroutines.CancellationException() }
            if (scope != currentAuthScopeSnapshot() || customerDirectoryAccess.value != access ||
                !currentSession.canReadCustomerStatement()) {
                return@withContext Result.failure(SecurityException("Customer statement access changed"))
            }
            when (res) {
                // Keep ledger rows in the selected detail only. The shift flow owns confirmed payments.
                is MerchantReadResult.Success -> Result.success(res.value)
                is MerchantReadResult.NotFound -> Result.failure(NoSuchElementException("Customer '$customerId' not found"))
                is MerchantReadResult.Forbidden -> Result.failure(SecurityException("Forbidden: ${res.error?.message ?: "Missing customer statement permission"}"))
                is MerchantReadResult.AuthDenial -> Result.failure(SecurityException("Authentication denied: ${res.error?.message ?: "UNAUTHENTICATED"}"))
                is MerchantReadResult.NetworkError -> Result.failure(java.io.IOException("Network error loading customer statement: ${res.message}"))
                is MerchantReadResult.SchemaError -> Result.failure(IllegalStateException("Schema error in customer statement: ${res.message}"))
                else -> Result.failure(RuntimeException("Failed to load customer statement: $res"))
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // -------------------------------------------------------------------------
    // Suppliers & Purchases
    // -------------------------------------------------------------------------

    override fun getSuppliers(): List<Supplier> = _suppliersFlow.value

    override fun getPurchaseBills(): List<PurchaseBill> = _purchasesFlow.value

    override fun getSupplierPayments(): List<SupplierPayment> = _supplierPaymentsFlow.value

    override suspend fun createSupplier(
        name: String,
        phone: String,
        company: String,
        operationId: String
    ): Result<Supplier> = withContext(ioDispatcher) {
        val currentScope = authScopeProvider?.invoke()
        if (authScopeProvider != null && (currentScope == null || currentScope.companyId != companyId || currentScope.actorId != actorId || currentScope.deviceId != deviceId)) {
            return@withContext Result.failure(SecurityException("Scope validation failed: current session is superseded or revoked."))
        }
        val cleanName = name.trim()
        if (cleanName.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Supplier name is required | اسم المورد مطلوب"))
        }
        val cleanPhone = phone.trim().ifBlank { null }
        val cleanCompany = company.trim().ifBlank { null }

        val directoryRevision = supplierReads.start()
        val commandId = if (operationId.isNotBlank()) operationId else getDraftOperationId("supplier_create")
        val idempotencyKey = "suppcreate-$commandId"

        val payloadMap = mutableMapOf<String, com.example.data.mobile.contract.StrictJsonElement>(
            "name_ar" to com.example.data.mobile.contract.StrictJsonString(cleanName)
        )
        if (cleanCompany != null) payloadMap["company_name"] = com.example.data.mobile.contract.StrictJsonString(cleanCompany)
        if (cleanPhone != null) payloadMap["phone"] = com.example.data.mobile.contract.StrictJsonString(cleanPhone)
        val payloadObj = com.example.data.mobile.contract.StrictJsonObject(payloadMap)
        val payloadBytes = com.example.data.mobile.contract.CanonicalJsonSerializer.serializeToUtf8Bytes(payloadObj)

        val scope = requireActiveScope()
        val activeDraft = commandStore.getActiveDraftRecord(scope.companyId.value, scope.actorId.value, scope.deviceId.value, "supplier_create")
        val effectivePayloadBytes = if (activeDraft != null && activeDraft.commandId == commandId) {
            commandStore.decryptPayload(activeDraft)
        } else {
            payloadBytes
        }

        val validateSupplier: (StrictJsonObject) -> Result<StrictJsonObject> = { obj ->
            val rawId = obj.properties["id"].toNullableString()
            if (rawId == null) {
                Result.failure(IllegalStateException("Server response missing supplier ID"))
            } else if (!ServerUlid.isValid(rawId)) {
                Result.failure(IllegalStateException("Server returned invalid supplier ULID: '$rawId'"))
            } else {
                Result.success(obj)
            }
        }

        val postCall: suspend (String) -> Result<com.example.data.mobile.contract.StrictJsonObject> = { key ->
            val effectiveObj = if (activeDraft != null && activeDraft.commandId == commandId) {
                try {
                    StrictJsonParser.parse(String(effectivePayloadBytes, StandardCharsets.UTF_8)).asObject()
                } catch (_: Exception) { payloadObj }
            } else payloadObj
            val effName = effectiveObj.properties["name_ar"]?.asString() ?: cleanName
            val effCompany = effectiveObj.properties["company_name"]?.asString() ?: cleanCompany
            val effPhone = effectiveObj.properties["phone"]?.asString() ?: cleanPhone
            apiClient.createSupplier(
                companyId = companyId,
                nameAr = effName,
                company = effCompany,
                phone = effPhone,
                idempotencyKey = key
            )
        }

        try {
            val durableRes = executeDurableCommand(
                commandType = "supplier_create",
                commandId = commandId,
                idempotencyKey = idempotencyKey,
                canonicalPayloadBytes = effectivePayloadBytes,
                isReceiptStatusChecked = true,
                validateResponse = validateSupplier,
                postAction = postCall
            )

            if (durableRes.isFailure) {
                return@withContext Result.failure(durableRes.exceptionOrNull() ?: RuntimeException("Supplier creation failed"))
            }

            rotateDraftOperationId("supplier_create")

            val responseObj = durableRes.getOrThrow()
            val rawId = responseObj.properties["id"].toNullableString()
                ?: return@withContext Result.failure(IllegalStateException("Server response missing supplier ID"))
            if (!ServerUlid.isValid(rawId)) {
                return@withContext Result.failure(IllegalStateException("Server returned invalid supplier ULID: '$rawId'"))
            }

            val authName = responseObj.properties["name"].toNullableString()
                ?: responseObj.properties["name_ar"].toNullableString()
                ?: cleanName
            val authCompany = responseObj.properties["company_name"].toNullableString()
                ?: responseObj.properties["company"].toNullableString()
                ?: cleanCompany
            val authPhone = responseObj.properties["phone"].toNullableString() ?: cleanPhone
            val authBalanceOwed = responseObj.properties["balance_owed"].toNullableBigDecimal()
                ?: responseObj.properties["owed"].toNullableBigDecimal()
                ?: responseObj.properties["balance"].toNullableBigDecimal()
            val authAdvances = responseObj.properties["advances"].toNullableBigDecimal()

            val created = Supplier(
                id = rawId,
                nameAr = authName,
                nameEn = authName,
                companyAr = authCompany,
                companyEn = authCompany,
                phone = authPhone,
                balanceOwedExact = authBalanceOwed,
                advancesExact = authAdvances
            )
            supplierReads.ifCurrent(directoryRevision) {
                _suppliersFlow.update { rows -> listOf(created) + rows.filterNot { it.id == created.id } }
            }
            Result.success(created)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    override suspend fun saveSupplier(
        supplierId: String?,
        name: String,
        company: String,
        phone: String,
        operator: UserSession
    ): Result<Supplier> = saveSupplier(supplierId, name, company, phone, operator, "")

    override suspend fun saveSupplier(
        supplierId: String?,
        name: String,
        company: String,
        phone: String,
        operator: UserSession,
        operationId: String
    ): Result<Supplier> = withContext(ioDispatcher) {
        val currentScope = authScopeProvider?.invoke()
        if (authScopeProvider != null && (currentScope == null || currentScope.companyId != companyId || currentScope.actorId != actorId || currentScope.deviceId != deviceId)) {
            return@withContext Result.failure(SecurityException("Scope validation failed: current session is superseded or revoked."))
        }
        val cleanName = name.trim()
        if (cleanName.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Supplier name is required | اسم المورد مطلوب"))
        }
        if (company.isNotBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Supplier company name is not persisted on server | اسم الشركة للمورد غير مدعوم على الخادم"))
        }
        if (supplierId == null) {
            return@withContext createSupplier(cleanName, phone, "", operationId)
        }
        try {
            val before = requireActiveScope()
            val directoryRevision = supplierReads.start()
            val response = apiClient.updateSupplier(companyId, ServerUlid.parse(supplierId), cleanName, phone.ifBlank { null }).getOrThrow()
            kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.let { if (!it.isActive) throw kotlinx.coroutines.CancellationException() }
            check(requireActiveScope() == before) { "Session changed" }
            val id = response.properties["id"].toNullableString() ?: error("Missing supplier ID")
            ServerUlid.parse(id)
            require(supplierId == id) { "Supplier ID mismatch" }
            response.requirePartyScope()
            val serverName = response.properties["name"].toNullableString()
                ?: response.properties["name_ar"].toNullableString()
                ?: error("Missing supplier name")
            val code = response.properties["code"].toNullableString()
            val updatedPhone = if ("phone" in response.properties) response.properties["phone"].toNullableString()
                else phone.ifBlank { null }
            fun contact(row: Supplier) = row.copy(
                nameAr = serverName, nameEn = serverName, phone = updatedPhone,
                code = if ("code" in response.properties) code else row.code
            )
            // Never turn an off-page contact response into a new balance observation.
            supplierReads.ifCurrent(directoryRevision) {
                _suppliersFlow.update { rows ->
                    rows.map { if (it.id == id) contact(it) else it }
                }
            }
            Result.success(_suppliersFlow.value.firstOrNull { it.id == id }
                ?: contact(Supplier(id, serverName, serverName)))
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled
        } catch (error: Exception) { Result.failure(error) }
    }

    override suspend fun recordPurchaseBill(
        supplierId: String,
        itemsSummary: String,
        totalIls: Double,
        paidNowIls: Double,
        operator: UserSession,
        expectedProductId: String?,
        expectedQuantity: Int
    ): Result<PurchaseBill> = Result.failure(
        UnsupportedOperationException("Production purchases require itemized stock lines")
    )

    override suspend fun recordStructuredPurchaseBill(
        supplierId: String,
        lines: List<PurchaseLineItem>,
        paidNowIls: BigDecimal,
        operator: UserSession,
        note: String
    ): Result<PurchaseBill> = recordStructuredPurchaseBill(
        supplierId = supplierId,
        lines = lines,
        paidNowIls = paidNowIls,
        operator = operator,
        note = note,
        operationId = ""
    )

    override suspend fun recordStructuredPurchaseBill(
        supplierId: String,
        lines: List<PurchaseLineItem>,
        paidNowIls: BigDecimal,
        operator: UserSession,
        note: String,
        operationId: String
    ): Result<PurchaseBill> = withContext(ioDispatcher) {
        requireActiveScope()
        if (!ServerUlid.isValid(supplierId)) {
            return@withContext Result.failure(IllegalArgumentException("Valid supplier ULID is required: $supplierId"))
        }
        if (lines.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Purchase bill requires at least one line item."))
        }
        for (line in lines) {
            if (!ServerUlid.isValid(line.productId)) {
                return@withContext Result.failure(IllegalArgumentException("Line requires valid product ULID: ${line.productId}"))
            }
            if (line.quantityExact <= BigDecimal.ZERO) {
                return@withContext Result.failure(IllegalArgumentException("Line quantity must be strictly positive: ${line.quantityExact}"))
            }
        }

        val totalExact = lines.structuredTotal(currencyMinorUnits)
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid purchase quantity, cost or total"))
        if (paidNowIls.signum() < 0 || paidNowIls > purchaseMoneyMax || !PaymentDecimalConsistency.fitsCashEntry(paidNowIls, currencyMinorUnits)) {
            return@withContext Result.failure(IllegalArgumentException("مبلغ غير صالح | Invalid payment amount or currency precision"))
        }
        if (paidNowIls > totalExact) {
            return@withContext Result.failure(IllegalArgumentException("المدفوع يتجاوز الإجمالي | Payment exceeds bill total"))
        }
        val paidExact = paidNowIls.setScale(6, RoundingMode.UNNECESSARY)
        val effectiveOpId = if (operationId.isNotBlank()) operationId else UUID.randomUUID().toString()
        val commandId = effectiveOpId
        if (!currentSession.canRecordPurchase()) return@withContext Result.failure(SecurityException("Purchase permission required"))
        if (getActiveDraftRecord("purchase") != null ||
            completedPurchase()?.commandId?.let { it != commandId } == true) {
            return@withContext Result.failure(IllegalStateException("Review the previous purchase first"))
        }
        val idempotencyKey = if (effectiveOpId.startsWith("purch-")) effectiveOpId else "purch-$effectiveOpId"

        val linesArray = lines.map { line ->
            StrictJsonObject(
                mapOf(
                    "product_id" to StrictJsonString(line.productId),
                    "quantity" to StrictJsonString(line.quantityExact.setScale(6, RoundingMode.UNNECESSARY).toPlainString()),
                    "unit_cost_ils" to StrictJsonString((line.unitCostExact ?: throw IllegalArgumentException("Explicit unit cost required")).setScale(6, RoundingMode.UNNECESSARY).toPlainString())
                )
            )
        }
        // Bind the durable digest and the POST to exactly the same purchase.
        // Legacy line-only records cannot prove the original supplier or payment.
        val payload = apiClient.purchasePayload(
            supplierId = ServerUlid.parse(supplierId),
            lines = StrictJsonArray(linesArray),
            paidNow = paidExact,
            accountId = if (paidExact > BigDecimal.ZERO) approvedCashAccount.id else null
        )
        val payloadBytes = payload.toByteArray(StandardCharsets.UTF_8)

        val postCall: suspend (String) -> Result<StrictJsonObject> = { key ->
            apiClient.postPurchasePayload(companyId, payload, key)
        }

        val durableRes = try {
            executeDurableCommand(
                commandType = "purchase.bill",
                commandId = commandId,
                idempotencyKey = idempotencyKey,
                canonicalPayloadBytes = payloadBytes,
                isReceiptStatusChecked = false,
                validateResponse = ::validatePurchaseReceipt,
                postAction = postCall
            )
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (conflict: IllegalStateException) {
            // A conflicting retry must leave the original command intact.
            return@withContext Result.failure(conflict)
        }

        if (durableRes.isFailure) {
            return@withContext Result.failure(durableRes.exceptionOrNull() ?: RuntimeException("Purchase bill creation failed"))
        }

        loadPurchaseDetail(durableRes.getOrThrow(), supplierId, StrictJsonArray(linesArray))
    }

    private fun validatePurchaseLines(bill: PurchaseBill, raw: StrictJsonArray, submitted: StrictJsonArray) {
        val remaining = submitted.elements.map {
            val fields = (it as StrictJsonObject).properties
            PurchaseLineItem(
                productId = fields.getValue("product_id").asString(),
                quantityExact = fields.getValue("quantity").asString().toBigDecimal(),
                unitCostExact = fields.getValue("unit_cost_ils").asString().toBigDecimal()
            )
        }.toMutableList()
        require(remaining.isNotEmpty() && remaining.size == bill.lines.size && remaining.size == raw.elements.size)
        require(bill.lines.distinctBy { it.id }.size == remaining.size)
        // Staged mobile bills submit base units without tax or discounts. Round per line, in bill currency.
        val expected = requireNotNull(remaining.structuredTotal(bill.currencyMinorUnits))
        require(expected.compareTo(bill.totalExact) == 0)

        // Match exact rows first so a legacy display price cannot consume a more specific match.
        val fields = raw.elements.map { (it as StrictJsonObject).properties }
        fun displayOnly(i: Int) = "unit_cost_exact" !in fields[i] && "unit_cost_ils" in fields[i]
        for (index in bill.lines.indices.sortedBy { displayOnly(it) }) {
            val line = bill.lines[index]
            val cost = requireNotNull(line.unitCostExact)
            val match = remaining.indexOfFirst {
                val submittedCost = requireNotNull(it.unitCostExact)
                it.productId == line.productId && it.quantityExact.compareTo(line.quantityExact) == 0 &&
                    cost.compareTo(if (displayOnly(index)) submittedCost.setScale(2, RoundingMode.HALF_UP) else submittedCost) == 0
            }
            require(match >= 0)
            remaining.removeAt(match)
        }
    }

    // The list endpoint omits lines. Keep the authorized GET local to the caller.
    internal class BillNoLongerPosted(val status: String) : IllegalStateException()

    internal suspend fun readBillDetail(summary: PurchaseBill): PurchaseBill = withContext(ioDispatcher) {
        val scope = requireActiveScope()
        check(currentSession.canReadBills() && summary.isPosted)
        val raw = apiClient.getPurchase(companyId, ServerUlid.parse(summary.id)).getOrThrow()
        check(scope == requireActiveScope())
        val status = raw.require("status").asString()
        if (status != "posted") {
            check(raw.require("id").asString() == summary.id &&
                raw.require("supplier_id").asString() == summary.supplierId &&
                raw.require("bill_number").asString() == summary.billNumber &&
                raw.require("currency").asString() == summary.currency)
            // Invalidate only the unchanged list row. Never publish detail lines.
            _purchasesFlow.update { bills ->
                check(scope == requireActiveScope())
                bills.map { if (it == summary) it.copy(status = status) else it }
            }
            throw BillNoLongerPosted(status)
        }
        val rows = raw.require("lines").asArray().elements
        raw.require("total_exact").asString()
        raw.require("paid_exact").asString()
        check(raw.require("receiving_status").asString() in setOf("received", "partial", "pending"))
        rows.forEach {
            val row = it.asObject()
            row.require("previously_received_quantity").asString()
            row.require("remaining_quantity").asString()
            check(row.require("is_received") is StrictJsonBoolean)
        }
        val bill = parseAuthoritativePurchaseBill(raw)
        check(bill.id == summary.id && bill.supplierId == summary.supplierId &&
            bill.billNumber == summary.billNumber && raw.require("currency").asString() == summary.currency)
        check(bill.lines.size == rows.size && bill.lines.distinctBy { it.id }.size == rows.size)
        check(bill.lines.all {
            it.quantityExact.signum() > 0 && it.receivedQuantityExact.signum() >= 0 &&
                checkNotNull(it.remainingQuantityExact).signum() >= 0 &&
                it.receivedQuantityExact + checkNotNull(it.remainingQuantityExact) <= it.quantityExact
        })
        check(scope == requireActiveScope())
        bill
    }

    private suspend fun loadPurchaseDetail(
        receipt: StrictJsonObject,
        supplier: String?,
        submitted: StrictJsonArray
    ): Result<PurchaseBill> = try {
        val scope = requireActiveScope()
        val id = ServerUlid.parse(receipt.properties.getValue("id").asString())
        val detail = apiClient.getPurchase(companyId, id).getOrThrow()
        detail.properties["status"]?.let { require(it.asString() == "posted") }
        require(listOf("paid_exact", "paid", "paid_amount", "paid_ils").any { it in detail.properties })
        val lines = detail.properties.getValue("lines") as StrictJsonArray
        val bill = parseAuthoritativePurchaseBill(detail, staged = true)
        require(bill.id == id.value && bill.billNumber == receipt.properties.getValue("bill_number").asString())
        require(supplier == null || bill.supplierId == supplier)
        require(bill.totalExact.setScale(2, RoundingMode.HALF_UP).compareTo(receipt.properties.getValue("total_ils").asString().toBigDecimal()) == 0)
        require(bill.paidExact.signum() >= 0 && bill.paidExact <= bill.totalExact)
        require(bill.currency == baseCurrency && bill.currencyMinorUnits == currencyMinorUnits)
        validatePurchaseLines(bill, lines, submitted)
        check(scope == requireActiveScope())
        _purchasesFlow.update { listOf(bill) + it.filterNot { row -> row.id == bill.id } }
        // The bill is confirmed. A denied or unavailable balance must not invite a second submission.
        getSupplierDetail(bill.supplierId)
        check(scope == requireActiveScope())
        Result.success(bill)
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    internal data class ReceiptDraft(
        val operation: String,
        val quantity: BigDecimal,
        val note: String,
        val date: String,
        val warehouse: String
    )

    internal data class ReceiptHistory(
        val pending: ReceiptDraft? = null,
        val completed: Map<String, ReceiptDraft> = emptyMap()
    )

    internal suspend fun receiptProduct(id: String): Product? {
        val batch = lookupProductsByIds(listOf(id), defaultWarehouse.id.value).getOrThrow()
        // The scoped endpoint omits inactive and inaccessible products.
        return batch.productsById[id]?.takeIf { it.isTracked }?.let(::mapProductFromCatalog)
    }

    internal suspend fun receiptHistory(bill: String, line: String): ReceiptHistory = withContext(ioDispatcher) {
        requireActiveScope()
        val matches = commandStore.receiptsForLine(companyId.value, actorId.value, deviceId.value, line)
        fun terms(record: MerchantCommandRecord, confirmed: StrictJsonObject? = null): ReceiptDraft {
            check(record.commandType == "purchase.grn" && record.idempotencyKey == "grn-${record.commandId}")
            val payload = StrictJsonParser.parse(commandStore.decryptPayload(record).decodeToString(throwOnInvalidSequence = true))
            // Code 15 stored document quantities only. A frozen GRN supplies display metadata,
            // never the missing request terms for a replay. received_now uses base units.
            if (payload is StrictJsonArray) {
                check(record.status == CommandStatus.COMPLETED)
                val receipt = checkNotNull(confirmed)
                check(receipt.require("purchase_id").asString() == bill)
                val issued = receipt.require("lines").asArray().elements.single().asObject()
                check(issued.require("line_id").asString() == line)
                val item = payload.elements.single().asObject()
                check(item.require("purchase_line_id").asString() == line)
                val quantity = item.require("quantity").asString().toBigDecimal()
                val date = receipt.require("receipt_date").asString()
                val warehouse = receipt.require("destination_warehouse").asString()
                check(quantity.signum() > 0 && date.isNotBlank() && warehouse.isNotBlank())
                return ReceiptDraft(record.commandId, quantity, "", date, warehouse)
            }
            val body = payload.asObject()
            check(body.require("purchase_id").asString() == bill)
            val item = body.require("lines").asArray().elements.single().asObject()
            check(item.require("purchase_line_id").asString() == line)
            return ReceiptDraft(record.commandId, item.require("quantity").asString().toBigDecimal(),
                body.properties["notes"]?.asString().orEmpty(), body.require("receipt_date").asString(),
                body.require("destination_warehouse_id").asString())
        }
        val (completed, unresolved) = matches.partition { it.status == CommandStatus.COMPLETED }
        // Never turn an unresolved attempt into a fresh receipt.
        val history = if (unresolved.isNotEmpty()) ReceiptHistory(pending = terms(unresolved.single()))
        else ReceiptHistory(completed = completed.sortedByDescending { it.updatedAt }.associate { record ->
            val receipt = readCachedCommandResponse(record)
            val id = receipt.require("id").asString()
            check(id.isNotBlank())
            id to terms(record, receipt)
        }.also { check(it.size == completed.size) })
        requireActiveScope()
        history
    }

    override suspend fun confirmPhysicalGoodsReceipt(
        billId: String,
        productId: String,
        receivedQty: Int,
        batchNote: String,
        operator: UserSession,
        operationId: String,
        lineId: String?
    ): Result<StockMovement> = confirmPhysicalGoodsReceipt(
        billId = billId,
        productId = productId,
        receivedQty = BigDecimal.valueOf(receivedQty.toLong()),
        batchNote = batchNote,
        operator = operator,
        operationId = operationId,
        lineId = lineId
    )

    override suspend fun confirmPhysicalGoodsReceipt(
        billId: String,
        productId: String,
        receivedQty: BigDecimal,
        batchNote: String,
        operator: UserSession,
        operationId: String,
        lineId: String?
    ): Result<StockMovement> = submitReceipt(billId, productId, receivedQty, batchNote, operationId, lineId)

    internal suspend fun submitReceipt(
        billId: String, productId: String, receivedQty: BigDecimal, batchNote: String,
        operationId: String, lineId: String?, recovering: Boolean = false,
        reviewedReceipts: Set<String> = emptySet()
    ): Result<StockMovement> = withContext(ioDispatcher) {
        requireActiveScope()
        if (!ServerUlid.isValid(billId)) {
            return@withContext Result.failure(IllegalArgumentException("Valid purchase bill ULID is required: $billId"))
        }
        if (!ServerUlid.isValid(productId)) {
            return@withContext Result.failure(IllegalArgumentException("Valid product ULID is required: $productId"))
        }
        if (receivedQty <= BigDecimal.ZERO) {
            return@withContext Result.failure(IllegalArgumentException("Received quantity must be strictly positive: $receivedQty"))
        }

        val cached = _purchasesFlow.value.firstOrNull { it.id == billId }
        val existingBill = if (cached != null && cached.lines.isEmpty()) {
            try {
                readBillDetail(cached)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                return@withContext Result.failure(error)
            }
        } else cached
            ?: run {
                val fetch = apiClient.getPurchase(companyId, ServerUlid.parse(billId)).getOrNull()
                if (fetch != null) parseAuthoritativePurchaseBill(fetch) else null
            }
            ?: return@withContext Result.failure(IllegalArgumentException("Purchase bill not found: $billId"))

        val candidateLines = existingBill.effectiveLines.filter { it.productId == productId }
        if (candidateLines.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Product [$productId] is not part of purchase bill [$billId]"))
        }

        // Multi-line same SKU resolution: bind exact line ID
        val targetLine = if (!lineId.isNullOrBlank()) {
            candidateLines.firstOrNull { it.id == lineId }
                ?: return@withContext Result.failure(IllegalArgumentException("Line [$lineId] does not belong to purchase bill [$billId] for product [$productId]"))
        } else {
            if (candidateLines.size > 1) {
                return@withContext Result.failure(IllegalArgumentException("Ambiguous line resolution: bill has ${candidateLines.size} lines with product [$productId]. Explicit lineId is required."))
            }
            candidateLines.first()
        }

        if (!recovering && (existingBill.isReceived || targetLine.pendingQuantityExact <= BigDecimal.ZERO)) {
            return@withContext Result.failure(IllegalStateException("Line [${targetLine.id}] has already been fully received."))
        }

        if (!recovering && receivedQty > targetLine.pendingQuantityExact) {
            return@withContext Result.failure(IllegalArgumentException("Requested quantity ($receivedQty) exceeds pending line quantity (${targetLine.pendingQuantityExact})"))
        }

        val commandId = if (operationId.isNotBlank()) operationId else UUID.randomUUID().toString()
        val idempotencyKey = "grn-$commandId"

        val quantity = try {
            receivedQty.setScale(6, RoundingMode.UNNECESSARY).toPlainString()
        } catch (e: ArithmeticException) {
            return@withContext Result.failure(IllegalArgumentException("GRN quantity exceeds six decimal places", e))
        }
        val lines = StrictJsonArray(listOf(StrictJsonObject(mapOf(
            "purchase_line_id" to StrictJsonString(targetLine.id),
            "quantity" to StrictJsonString(quantity)
        ))))
        val notes = batchNote.ifBlank { null }
        val durableRes = try {
            val existing = commandStore.findCommand(companyId.value, actorId.value, deviceId.value, idempotencyKey)
            val original = existing?.let { commandStore.decryptPayload(it) }
            check(existing?.status != CommandStatus.FAILED)
            val warehouse = if (recovering) {
                val saved = StrictJsonParser.parseObject(checkNotNull(original).decodeToString())
                ServerUlid.parse(saved.require("destination_warehouse_id").asString())
            } else defaultWarehouse.id
            // Legacy line arrays cannot establish the original date, warehouse or notes.
            val receiptDate = if (original == null) WesternFormatters.currentDate() else {
                val date = runCatching {
                    val saved = StrictJsonParser.parseObject(String(original, StandardCharsets.UTF_8))
                    val value = saved.require("receipt_date").asString()
                    val format = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
                    require(format.format(checkNotNull(format.parse(value))) == value)
                    value
                }.getOrNull()
                if (date == null || existing?.commandType != "purchase.grn" || existing.commandId != commandId) {
                    return@withContext Result.failure(IllegalStateException("Original GRN terms unavailable. Reconcile before retrying."))
                }
                date
            }
            val payload = StrictJsonObject(buildMap {
                put("purchase_id", StrictJsonString(billId))
                put("lines", lines)
                put("destination_warehouse_id", StrictJsonString(warehouse.value))
                put("receipt_date", StrictJsonString(receiptDate))
                if (notes != null) put("notes", StrictJsonString(notes))
            })
            val payloadBytes = CanonicalJsonSerializer.serializeToUtf8Bytes(payload)
            if (original != null && !original.contentEquals(payloadBytes)) {
                return@withContext Result.failure(IllegalStateException("GRN terms differ from the original operation"))
            }

            val postCall: suspend (String) -> Result<StrictJsonObject> = { key ->
                apiClient.receiveGoods(
                    companyId = companyId,
                    purchaseId = ServerUlid.parse(billId),
                    linesJson = CanonicalJsonSerializer.serialize(lines),
                    destinationWarehouseId = warehouse,
                    receiptDate = receiptDate,
                    notes = notes,
                    idempotencyKey = key
                )
            }

            executeDurableCommand(
                commandType = "purchase.grn",
                reviewedReceipts = reviewedReceipts,
                validateResponse = { response ->
                    runCatching {
                        require(response.require("id").asString().isNotBlank())
                        response
                    }
                },
                commandId = commandId,
                idempotencyKey = idempotencyKey,
                canonicalPayloadBytes = payloadBytes,
                isReceiptStatusChecked = false,
                postAction = postCall
            )
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return@withContext Result.failure(IllegalStateException("Unable to access the original GRN. Reconcile before retrying.", error))
        }

        if (durableRes.isFailure) {
            val error = durableRes.exceptionOrNull()
            if (error is kotlinx.coroutines.CancellationException) throw error
            return@withContext Result.failure(error ?: RuntimeException("GRN stock receipt failed"))
        }

        val snapshot = durableRes.getOrThrow()
        val grnPublicId = snapshot.properties["id"]?.asString()
            ?: return@withContext Result.failure(IllegalStateException("Server did not return official GRN public ID"))

        // The durable acknowledgement is final. Refreshes are independent and optional.
        suspend fun <T> refresh(fetch: suspend () -> T): T? {
            requireActiveScope()
            val result = try {
                fetch()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            requireActiveScope()
            return result
        }
        val authoritativeStockExact = refresh {
            val product = apiClient.getProduct(companyId, ServerUlid.parse(productId)).getOrThrow()
            (product.properties["available_quantity"] ?: product.properties["stock_quantity"])
                ?.asString()?.toBigDecimal()
        }
        if (authoritativeStockExact != null) {
            _productsFlow.update { list ->
                list.map { p ->
                    if (p.id == productId) p.copy(stockCountExact = authoritativeStockExact,
                        stockCount = authoritativeStockExact.toInt()) else p
                }
            }
        }
        refresh {
            parseAuthoritativePurchaseBill(apiClient.getPurchase(companyId, ServerUlid.parse(billId)).getOrThrow())
                .also { check(it.id == billId) }
        }?.let { updatedBill ->
            _purchasesFlow.update { list -> list.map { if (it.id == billId) updatedBill else it } }
        }

        // Detail and request quantities are document units. Only the posted GRN supplies base units.
        val receiptLine = (snapshot.properties["lines"] as? StrictJsonArray)?.elements
            ?.filterIsInstance<StrictJsonObject>()?.singleOrNull { line ->
                val fields = line.properties
                val id = fields["line_id"] ?: fields["purchase_line_id"]
                (id as? StrictJsonString)?.value == targetLine.id &&
                    (fields["product_id"] == null || fields["product_id"] == StrictJsonString(productId))
            }
        val baseDelta = (receiptLine?.properties?.get("received_now") as? StrictJsonString)
            ?.value?.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
        val movement = StockMovement(
            id = grnPublicId,
            productId = productId,
            date = (snapshot.properties["posted_at"] as? StrictJsonString)?.value ?: WesternFormatters.currentDate(),
            deltaExact = baseDelta ?: BigDecimal.ZERO,
            reasonAr = "سند استلام بضاعة: $batchNote",
            reasonEn = "Goods Receipt: $batchNote",
            resultingStockExact = authoritativeStockExact
        )
        // A legacy acknowledgement without a delta still confirms posting, but adds no local history.
        if (baseDelta != null) {
            _stockMovementsFlow.update { rows -> listOf(movement) + rows.filterNot { it.id == grnPublicId } }
        }

        Result.success(movement)
    }

    override suspend fun getSupplierSettlementTargets(
        supplierId: String,
        currency: String?,
        limit: Int,
        cursor: String?
    ): Result<SettlementTargetsResponse> = withContext(ioDispatcher) {
        val currentScope = authScopeProvider?.invoke()
        if (authScopeProvider != null && (currentScope == null || currentScope.companyId != companyId || currentScope.actorId != actorId || currentScope.deviceId != deviceId)) {
            return@withContext Result.failure(SecurityException("Scope validation failed: current session is superseded or revoked."))
        }
        val before = requireActiveScope()
        if (!ServerUlid.isValid(supplierId)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid supplier ULID: $supplierId"))
        }
        try {
            val res = apiClient.getSupplierSettlementTargets(
                companyId = companyId,
                supplierId = ServerUlid.parse(supplierId),
                currency = currency,
                limit = limit,
                cursor = cursor
            )
            if (res.isSuccess) {
                kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.let { if (!it.isActive) throw kotlinx.coroutines.CancellationException() }
                check(requireActiveScope() == before) { "Session changed during supplier settlement targets read" }
                Result.success(parseSettlementTargetsResponse(res.getOrThrow(), supplierId, currency, isSupplier = true))
            } else {
                val ex = res.exceptionOrNull() ?: RuntimeException("Failed to read supplier settlement targets")
                val msg = ex.message ?: ""
                if (msg.contains("403") || msg.contains("FORBIDDEN") || msg.contains("purchasing cost")) {
                    Result.failure(SecurityException("Viewing supplier financial settlement targets requires purchasing cost permission."))
                } else {
                    Result.failure(ex)
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Result.failure(e)
        }
    }

    override suspend fun recordSupplierPayment(
        supplierId: String,
        amountIls: Double,
        note: String,
        operator: UserSession,
        paymentId: String
    ): Result<SupplierPayment> = recordSupplierPayment(
        supplierId = supplierId,
        amount = BigDecimal(amountIls.toString()),
        note = note,
        operator = operator,
        paymentId = paymentId,
        cashAccountId = null,
        paymentDate = null,
        allocations = emptyList()
    )

    override suspend fun recordSupplierPayment(
        supplierId: String,
        amount: BigDecimal,
        note: String,
        operator: UserSession,
        paymentId: String,
        cashAccountId: String?,
        paymentDate: String?,
        allocations: List<PaymentAllocationInput>
    ): Result<SupplierPayment> = withContext(ioDispatcher) {
        val currentScope = authScopeProvider?.invoke()
        if (authScopeProvider != null && (currentScope == null || currentScope.companyId != companyId || currentScope.actorId != actorId || currentScope.deviceId != deviceId)) {
            return@withContext Result.failure(SecurityException("Scope validation failed: current session is superseded or revoked."))
        }
        val before = requireActiveScope()
        if (!ServerUlid.isValid(supplierId)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid supplier ULID: $supplierId"))
        }
        val amountExact = validatePaymentAmount(amount, allocations).getOrElse {
            return@withContext Result.failure(it)
        }

        val preparedRes = prepareDurablePaymentSubmission(
            scope = before,
            formType = "supplier_payment",
            keyPrefix = "suppay",
            partyFieldName = "supplier_id",
            partyId = supplierId,
            requestedPaymentId = paymentId,
            amountExact = amountExact,
            note = note,
            cashAccountId = cashAccountId,
            paymentDate = paymentDate,
            allocations = allocations
        )
        if (preparedRes.isFailure) {
            return@withContext Result.failure(preparedRes.exceptionOrNull() ?: IllegalStateException("Payment preparation failed"))
        }
        val prepared = preparedRes.getOrThrow()
        val effectivePaymentDate = prepared.effectivePaymentDate
        val effectiveCashAccount = prepared.effectiveCashAccount

        val access = supplierReads.start()
        val observation = PaymentObservation()
        var postPaymentRevision = getSupplierRevision(supplierId)
        val inFlightCounter = supplierInFlightPayments.computeIfAbsent(supplierId) { java.util.concurrent.atomic.AtomicInteger(0) }
        val postCall: suspend (String) -> Result<StrictJsonObject> = { key ->
            var direct = false
            inFlightCounter.incrementAndGet()
            try {
                postPaymentRevision = synchronized(getSupplierLock(supplierId)) { incrementSupplierRevision(supplierId) }
                apiClient.recordSupplierPayment(
                    companyId = companyId,
                    supplierId = ServerUlid.parse(supplierId),
                    amount = amountExact,
                    cashAccountId = effectiveCashAccount,
                    note = note,
                    idempotencyKey = key,
                    paymentDate = effectivePaymentDate,
                    allocations = allocations,
                    currency = baseCurrency
                ).onSuccess { direct = prepared.activeDraft == null }
            } finally {
                // Reserve ordering before releasing the POST guard. Validation and
                // durable completion must still succeed before we publish anything.
                synchronized(supplierBalanceReads) {
                    if (direct) observation.supplier = supplierBalanceReads.start(supplierId)
                    inFlightCounter.decrementAndGet()
                }
            }
        }

        val submitted = SubmittedPayment(true, supplierId, baseCurrency, amountExact, allocations)
        val (parsedFields, refreshed) = observation.use {
            val fields = executePayment(prepared, submitted, postCall).getOrElse {
                return@withContext Result.failure(it)
            }
            // Local replay adds no balance observation.
            val balance = if (fields.origin == PaymentOrigin.LOCAL_REPLAY) {
                null
            } else {
                val verified = publishVerifiedBalance(
                    supplierId, true, before, access, observation, postPaymentRevision,
                    freshReceipt = fields.source.takeIf { fields.origin == PaymentOrigin.NEW }
                )
                (verified as VerifiedPayment.Disbursement).balance
            }
            fields to balance
        }
        val snapshot = parsedFields.source
        val officialId = parsedFields.id
        val officialAmount = parsedFields.officialAmount
        val postedAt = snapshot.properties["posted_at"].toNullableString() ?: effectivePaymentDate

        val isAdvance = parsedFields.isAdvance
        val allocatedAmount = parsedFields.allocatedAmount
        val unallocatedAmount = parsedFields.unallocatedAmount
        val parsedAllocations = parsedFields.allocations

        val payment = SupplierPayment(
            id = officialId,
            supplierId = supplierId,
            date = postedAt,
            amountExact = officialAmount,
            note = note,
            isAdvance = isAdvance,
            allocatedAmountExact = allocatedAmount,
            unallocatedAmountExact = unallocatedAmount,
            allocations = parsedAllocations,
            currency = snapshot.properties["currency"].toNullableString() ?: baseCurrency
        )
        _supplierPaymentsFlow.update { history ->
            if (history.any { it.id == payment.id }) history else listOf(payment) + history
        }
        // A search can return a party outside the loaded page. Only the caller
        // needs this fresh observation. Keep the immutable history entry as-is.
        Result.success(payment.copy(refreshedBalance = refreshed))
    }

    private fun readCachedCommandResponse(record: MerchantCommandRecord): StrictJsonObject {
        val bytes = checkNotNull(commandStore.decryptSnapshot(record)) { "Cached command missing response snapshot" }
        return StrictJsonParser.parse(String(bytes, StandardCharsets.UTF_8)).asObject()
    }

    private fun paymentFormType(type: String): String? = when (type) {
        "customer.payment", "customer_payment" -> "customer_payment"
        "supplier.payment", "supplier_payment" -> "supplier_payment"
        else -> null
    }

    private fun receiptFormType(type: String): String? = when (type) {
        "expense", "expense.create" -> "expense"
        else -> paymentFormType(type)
    }

    private fun cachedReceiptValidation(formType: String): ((MerchantCommandRecord) -> String?)? {
        val form = receiptFormType(formType) ?: return null
        return { record ->
            runCatching {
                val payload = checkNotNull(decryptDraftPayloadObject(record)) { "Invalid cached receipt request" }
                val snapshot = readCachedCommandResponse(record)
                if (form == "expense") {
                    // The original draft does not store the shop's currency. It may have changed since posting.
                    validateExpenseReceipt(snapshot, payload, record.idempotencyKey, expectedCurrency = null)
                } else {
                    SubmittedPayment.fromDraft(form == "supplier_payment", payload).read(snapshot, record.idempotencyKey, companyId.value)
                }
            }.exceptionOrNull()?.let { it.message ?: "Invalid cached receipt" }
        }
    }

    private fun ensureCachedReceiptValidated(scope: CurrentAuthScope, formType: String) {
        val validate = cachedReceiptValidation(formType) ?: return
        requireActiveScope()
        val completed = commandStore.peekCompletedCommandForDraft(
            scope.companyId.value, scope.actorId.value, scope.deviceId.value, formType
        ) ?: return
        val error = validate(completed) ?: return
        commandStore.reopenInvalidCompletedCommand(formType, completed, error)
    }

    private fun parseSettlementTargetsResponse(
        root: StrictJsonObject,
        partyId: String,
        currency: String?,
        isSupplier: Boolean
    ): SettlementTargetsResponse {
        val parsed = SettlementTargetsResponse.fromStrictJson(root, isSupplier, currencyMinorUnits)
        require(parsed.partyId == partyId) { "Settlement account changed" }
        val requested = currency?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        if (requested != null) {
            require(parsed.currency == requested && parsed.targets.all { it.currency == requested })
        }
        if (requested == baseCurrency) {
            require(parsed.currencyMinorUnits == currencyMinorUnits && parsed.targets.all { it.currencyMinorUnits == currencyMinorUnits })
        }
        return parsed
    }

    // -------------------------------------------------------------------------
    // Expenses
    // -------------------------------------------------------------------------

    override fun getExpenses(): List<ExpenseEntry> = _expensesFlow.value

    private fun validateExpenseReceipt(
        snapshot: StrictJsonObject,
        request: StrictJsonObject,
        key: String,
        expectedCurrency: String?
    ): StrictJsonObject {
        val fields = snapshot.properties
        val id = fields.getValue("id").asString()
        require(ServerUlid.isValid(id))
        val amount = request.properties.getValue("amount").asString().toBigDecimal()
        val category = request.properties.getValue("expense_category_id").asString()
        fun checkAmount(raw: String) {
            require(ContractConstants.POSITIVE_DECIMAL_REGEX.matches(raw) && raw.toBigDecimal().compareTo(amount) == 0)
        }
        checkAmount(fields.getValue("amount").asString())
        fields["amount_ils"]?.let { checkAmount(it.asString()) }
        fields["currency"]?.asString()?.let {
            require(ContractConstants.CURRENCY_CODE_REGEX.matches(it) && (expectedCurrency == null || it == expectedCurrency))
        }
        fields["company_id"]?.let { require(it.asString() == companyId.value) }
        fields["idempotency_key"]?.let { require(it.asString() == key) }
        fields["command_type"]?.let { require(it.asString() == "expense") }
        fields["entity_type"]?.let { require(it.asString() == "expense") }
        fields["entity_public_id"]?.let { require(it.asString() == id) }
        fields["expense_id"]?.let { require(it.asString() == id) }
        fields["expense_category_id"]?.let { require(it.asString() == category) }
        fields["category_id"]?.let { require(it.asString() == category) }
        fields["success"]?.let { require(it.asBoolean()) }
        return snapshot
    }

    internal fun pendingExpenseRequest(operationId: String): StrictJsonObject {
        val active = requireActiveScope()
        val record = checkNotNull(getActiveDraftRecord("expense"))
        check(record.commandId == operationId && record.companyId == active.companyId.value &&
            record.actorId == active.actorId.value && record.deviceId == active.deviceId.value)
        return checkNotNull(decryptDraftPayloadObject(record)).also { check(requireActiveScope() == active) }
    }

    /** A cold start can confirm the saved voucher even if its category no longer exists. */
    internal suspend fun verifyPendingExpense(operationId: String): Result<Boolean> = withContext(ioDispatcher) {
        runCatching {
            val active = requireActiveScope()
            val lock = "${active.companyId.value}:${active.actorId.value}:${active.deviceId.value}:expense"
            check(inFlightFormTypes.add(lock)) { "Expense in progress" }
            try {
                val record = checkNotNull(getActiveDraftRecord("expense")) { "No expense to verify" }
                check(record.commandId == operationId && receiptFormType(record.commandType) == "expense" &&
                    record.companyId == active.companyId.value && record.actorId == active.actorId.value &&
                    record.deviceId == active.deviceId.value && requireActiveScope() == active)
                val request = checkNotNull(decryptDraftPayloadObject(record))
                val (window, generation) = synchronized(expenseLock) {
                    expenseReceiptWindow to expenseHistoryRead.generation
                }
                val status = checkReceiptStatusOnServer(
                    active.companyId, record.idempotencyKey, operationId, "expense",
                    submitted = record.status != CommandStatus.PENDING
                ) { snapshot ->
                    runCatching {
                        validateExpenseReceipt(snapshot, request, record.idempotencyKey, expectedCurrency = null)
                        if (record.status == CommandStatus.PENDING) {
                            check(commandStore.transitionStatus(record.companyId, operationId, CommandStatus.PENDING, CommandStatus.SUBMITTED))
                        }
                        snapshot
                    }
                } ?: return@runCatching false
                status.onFailure { error ->
                    synchronized(expenseLock) {
                        if (historyScope() == active && window === expenseReceiptWindow) clearDeniedExpenses(error)
                    }
                }.getOrThrow()
                check(requireActiveScope() == active)
                getDraftOperationId("expense")
                readExpenseHistory { scope ->
                    scope == active && window === expenseReceiptWindow && generation == expenseHistoryRead.generation
                }
                check(requireActiveScope() == active)
                true
            } finally {
                inFlightFormTypes.remove(lock)
            }
        }
    }

    override suspend fun recordExpense(
        title: String,
        category: ExpenseCategory,
        amountIls: BigDecimal,
        operator: UserSession,
        categoryId: String?,
        operationId: String
    ): Result<ExpenseEntry> = withContext(ioDispatcher) {
        val active = requireActiveScope()
        val (window, historyGeneration) = synchronized(expenseLock) {
            expenseReceiptWindow to expenseHistoryRead.generation
        }
        val amountExact = amountIls.setScale(currencyMinorUnits, RoundingMode.HALF_UP)
        if (amountExact <= BigDecimal.ZERO) {
            return@withContext Result.failure(IllegalArgumentException("Expense amount must be strictly positive"))
        }
        if (title.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Expense description is required"))
        }

        // Must use real server ULID from GET /expenses/categories, no null or enum guessing
        val resolvedCategoryId: ServerUlid = if (!categoryId.isNullOrBlank() && ServerUlid.isValid(categoryId)) {
            ServerUlid.parse(categoryId)
        } else {
            return@withContext Result.failure(IllegalArgumentException("Explicit server expense category is required"))
        }

        val effectiveOpId = if (operationId.isNotBlank()) operationId else UUID.randomUUID().toString()
        val commandId = effectiveOpId
        val idempotencyKey = if (effectiveOpId.startsWith("exp-")) effectiveOpId else "exp-$effectiveOpId"
        // Older builds can have already staged this request. Keep its status check and first submission available.
        if (ExpenseEntry.descriptionTooLong(title) && getActiveDraftRecord("expense")?.commandId != commandId) {
            return@withContext Result.failure(IllegalArgumentException("Expense description exceeds 2,000 characters"))
        }

        val payloadObject = StrictJsonObject(
            mapOf(
                "amount" to StrictJsonString(amountExact.setScale(6, RoundingMode.HALF_UP).toPlainString()),
                "expense_category_id" to StrictJsonString(resolvedCategoryId.value),
                "description" to StrictJsonString(title)
            )
        )
        val canonicalPayloadBytes = CanonicalJsonSerializer.serializeToUtf8Bytes(payloadObject)

        fun clearIfDenied(error: Throwable): Unit = synchronized(expenseLock) {
            if (historyScope() == active && window === expenseReceiptWindow) clearDeniedExpenses(error)
        }

        var created = false
        val postCall: suspend (String) -> Result<StrictJsonObject> = { key ->
            apiClient.createExpense(
                companyId = companyId,
                amount = amountExact,
                categoryId = resolvedCategoryId,
                description = title,
                idempotencyKey = key,
                onCreated = { created = true }
            ).onFailure(::clearIfDenied)
        }

        var localReplay = false
        val durableRes = executeDurableCommand(
            commandType = "expense.create",
            onLocalReplay = { localReplay = true },
            commandId = commandId,
            idempotencyKey = idempotencyKey,
            canonicalPayloadBytes = canonicalPayloadBytes,
            isReceiptStatusChecked = true,
            validateResponse = { receipt ->
                runCatching { validateExpenseReceipt(receipt, payloadObject, idempotencyKey, baseCurrency) }
            },
            postAction = postCall
        ).onFailure(::clearIfDenied)

        val snapshot = durableRes.getOrElse { return@withContext Result.failure(it) }
        val entry = ExpenseEntry(
            id = snapshot.properties.getValue("id").asString(),
            date = receiptDay(snapshot),
            titleAr = title,
            titleEn = title,
            category = category,
            amountExact = snapshot.properties.getValue("amount").asString().toBigDecimal(),
            currency = snapshot.properties["currency"]?.asString() ?: baseCurrency,
            categoryName = snapshot.properties["category_name"].toNullableString(),
            categoryNameEn = snapshot.properties["category_name_en"].toNullableString(),
            voucherNumber = snapshot.properties["expense_number"].toNullableString()
        )
        // A status lookup or HTTP 200 can confirm a voucher older than the latest page.
        // History is best effort and cannot turn a confirmed receipt into a failed post.
        if (!created && !localReplay && window != null) {
            readExpenseHistory { scope ->
                scope == active && window === expenseReceiptWindow && historyGeneration == expenseHistoryRead.generation
            }
        }
        synchronized(expenseLock) {
            if (historyScope() != active) {
                return@withContext Result.failure(SecurityException("Expense session changed"))
            }
            val rows = _expensesFlow.value
            if (created && window != null && window === expenseReceiptWindow && rows.none { it.id == entry.id }) {
                _expensesFlow.value = (listOf(entry) + rows).take(expenseHistoryLimit)
            }
        }
        Result.success(entry)
    }

    private fun validatePurchaseReceipt(receipt: StrictJsonObject) = runCatching {
        fun field(name: String) = receipt.properties.getValue(name).asString()
        ServerUlid.parse(field("id"))
        require(field("bill_number").isNotBlank() && field("status") == "posted")
        require(field("total_ils").matches(Regex("[0-9]+[.][0-9]{2}")))
        com.example.data.mobile.contract.Rfc3339Validator.requireValid(field("posted_at"), "posted_at")
        receipt
    }

    private fun completedPurchase(): MerchantCommandRecord? {
        val scope = requireActiveScope()
        return commandStore.peekCompletedCommandForDraft(
            scope.companyId.value, scope.actorId.value, scope.deviceId.value, "purchase"
        )
    }

    override fun needsPurchaseRecovery(): Boolean =
        getActiveDraftRecord("purchase") != null || completedPurchase() != null

    override fun setAsideUnsentPurchase(review: PurchaseReview): Boolean {
        val scope = requireActiveScope()
        if (!review.requiresReentry || review != purchaseReview(review.operationId) ||
            scope != requireActiveScope()) return false
        // Both clients claim SUBMITTED before dispatch. Only PENDING can be retired
        // locally. A concurrent dispatch wins or loses this same status comparison.
        return commandStore.transitionStatus(scope.companyId.value, review.operationId,
            CommandStatus.PENDING, CommandStatus.FAILED, "Unsent legacy purchase set aside by user")
    }

    private fun canReadPurchaseTerms() =
        "purchasing.purchase.view" in permissions && "purchasing.cost.view" in permissions

    override fun purchaseReview(operationId: String): PurchaseReview? {
        val scope = requireActiveScope()
        if (!currentSession.canRecordPurchase()) return null
        val record = getActiveDraftRecord("purchase") ?: return null
        if (record.commandId != operationId || record.commandType !in setOf("purchase", "purchase.bill")) return null
        val body = StrictJsonParser.parse(commandStore.decryptPayload(record).decodeToString(throwOnInvalidSequence = true))
        val fields = (body as? StrictJsonObject)?.properties
        val rawLines = when {
            fields != null -> fields.getValue("lines").asArray()
            body is StrictJsonArray && record.status == CommandStatus.PENDING -> body
            else -> return null
        }
        require(rawLines.elements.isNotEmpty())
        val lines = rawLines.elements.map {
            val line = (it as StrictJsonObject).properties
            PurchaseReviewLine(line.getValue("product_id").asString(), line.getValue("quantity").asString(),
                line.getValue("unit_cost_ils").asString())
        }
        return PurchaseReview(operationId, record.payloadDigest, scope.companyId.value, scope.actorId.value,
            scope.deviceId.value, scope.generation, fields?.getValue("supplier_id")?.asString(),
            fields?.get("account_id")?.asString(), fields?.getValue("paid_now")?.asString(), lines)
    }

    override suspend fun recoverPurchase(operationId: String, confirmed: PurchaseReview?): Result<PurchaseBill> = withContext(ioDispatcher) {
        try {
            val scope = requireActiveScope()
            check(canReadPurchaseTerms())
            val record = checkNotNull(getActiveDraftRecord("purchase") ?: completedPurchase())
            check(record.commandId == operationId && record.companyId == scope.companyId.value &&
                record.actorId == scope.actorId.value && record.deviceId == scope.deviceId.value)
            val receipt = if (record.status == CommandStatus.COMPLETED) {
                runCatching { validatePurchaseReceipt(readCachedCommandResponse(record)).getOrThrow() }
                    .getOrElse { error ->
                        // Old versions cached even malformed successes. Only line arrays have a lookup contract.
                        if (StrictJsonParser.parse(String(commandStore.decryptPayload(record), Charsets.UTF_8)) is StrictJsonArray) {
                            commandStore.reopenInvalidCompletedCommand("purchase", record, "Invalid purchase receipt")
                        }
                        throw error
                    }
            } else {
                val bytes = commandStore.decryptPayload(record)
                val payload = bytes.decodeToString(throwOnInvalidSequence = true)
                val original = StrictJsonParser.parse(payload)
                if (original is StrictJsonObject) {
                    check(confirmed != null && confirmed == purchaseReview(operationId))
                } else {
                    check(record.status == CommandStatus.SUBMITTED || record.status == CommandStatus.UNKNOWN_ACK)
                    require(original is StrictJsonArray && original.elements.isNotEmpty())
                }
                executeDurableCommand(record.commandType, operationId, record.idempotencyKey, bytes,
                    validateResponse = ::validatePurchaseReceipt) { key ->
                    check(scope == requireActiveScope())
                    if (original is StrictJsonObject) {
                        apiClient.postPurchasePayload(companyId, payload, key)
                    } else {
                        val body = StrictJsonObject(mapOf("idempotency_key" to StrictJsonString(key), "lines" to original))
                        apiClient.recoverPurchase(companyId, CanonicalJsonSerializer.serialize(body))
                    }
                }.getOrThrow()
            }
            check(scope == requireActiveScope() && completedPurchase()?.commandId == operationId)
            val original = StrictJsonParser.parse(commandStore.decryptPayload(record).decodeToString())
            val fields = (original as? StrictJsonObject)?.properties
            val submitted = fields?.getValue("lines")?.asArray() ?: (original as StrictJsonArray)
            loadPurchaseDetail(receipt, fields?.getValue("supplier_id")?.asString(), submitted)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    override fun getDraftOperationId(formType: String): String {
        val scope = requireActiveScope()
        if (formType == "purchase") completedPurchase()?.let { return it.commandId }
        return commandStore.getDraftOperationId(
            scope.companyId.value, scope.actorId.value, scope.deviceId.value, formType, cachedReceiptValidation(formType)
        )
    }

    override fun rotateDraftOperationId(formType: String): String {
        val scope = requireActiveScope()
        return commandStore.rotateDraftOperationId(
            scope.companyId.value, scope.actorId.value, scope.deviceId.value, formType, cachedReceiptValidation(formType)
        )
    }

    override fun cancelDraftOperation(formType: String) {
        rotateDraftOperationId(formType)
    }

    override fun getActiveDraftPayload(formType: String): StrictJsonObject? {
        if ((formType == "shift_close" || formType == "shift.close") &&
            (reportAccess.value.denied || !currentSession.canViewReports())) return null
        val scope = authScopeProvider?.invoke() ?: return null
        ensureCachedReceiptValidated(scope, formType)
        return commandStore.getActiveDraftPayload(scope.companyId.value, scope.actorId.value, scope.deviceId.value, formType)
    }

    override fun getActiveDraftRecord(formType: String): MerchantCommandRecord? {
        val scope = authScopeProvider?.invoke() ?: return null
        ensureCachedReceiptValidated(scope, formType)
        return commandStore.getActiveDraftRecord(scope.companyId.value, scope.actorId.value, scope.deviceId.value, formType)
    }

    override fun getLatestCompletedShiftClose(): ShiftCloseResponse? {
        if (reportAccess.value.denied || !currentSession.canViewReports()) return null
        val scope = authScopeProvider?.invoke() ?: return null
        val record = commandStore.getLatestCompletedCommand(
            companyId = scope.companyId.value,
            actorId = scope.actorId.value,
            deviceId = scope.deviceId.value,
            commandType = "shift.close"
        ) ?: return null

        val snapBytes = commandStore.decryptSnapshot(record) ?: return null
        val jsonStr = String(snapBytes, StandardCharsets.UTF_8)
        val obj = try {
            StrictJsonParser.parse(jsonStr).asObject()
        } catch (_: Exception) {
            return null
        }
        val intent = decryptDraftPayloadObject(record) ?: return null
        val response = runCatching { validateCountReceipt(obj, intent) }.getOrNull() ?: return null
        val summary = _shiftSummaryFlow.value
        val drawer = if (summary == null) approvedCashAccount.id else summary.approvedCashAccountId ?: return null
        if (intent["cash_account_id"] != StrictJsonString(drawer.value) ||
            response.shiftDate != (summary?.shiftDate ?: WesternFormatters.currentDate()) ||
            response.currency != (summary?.currency ?: baseCurrency) ||
            response.currencyMinorUnits != (summary?.currencyMinorUnits ?: currencyMinorUnits)) return null

        return response
    }

    // A completed receipt proves the payment. A delayed receipt cannot prove today's balance.
    // Missing, revoked or mismatched follow-up data leaves the amount unknown without undoing the receipt.
    private fun currentPaymentParty(
        id: String, supplier: Boolean, scope: CurrentAuthScope, access: Long
    ): StrictJsonObject? {
        check(requireActiveScope() == scope) { "Session changed before payment balance refresh" }
        val reads = if (supplier) supplierReads else customerReads
        if (!ServerUlid.isValid(id) || reads.start() != access || reads.state.value.denied) return null
        val result = if (supplier) apiClient.getSupplier(companyId, ServerUlid.parse(id))
            else apiClient.getCustomer(companyId, ServerUlid.parse(id))
        check(requireActiveScope() == scope) { "Session changed during payment balance refresh" }
        val party = reads.check(result).getOrNull() ?: return null
        if (reads.start() != access || reads.state.value.denied) return null
        val fields = party.properties
        if (fields["id"].toNullableString() != id ||
            ("company_id" in fields && fields["company_id"].toNullableString() != companyId.value) ||
            fields["currency"].toNullableString() != baseCurrency
        ) return null
        return party
    }

    private fun StrictJsonObject.customerBalance() = when {
        "balance" in properties -> properties["balance"].toNullableBigDecimal()
        "balance_ils" in properties && baseCurrency == "ILS" -> properties["balance_ils"].toNullableBigDecimal()
        else -> properties["running_balance"].toNullableBigDecimal()
    }

    private fun StrictJsonObject.supplierBalance() = SupplierBalance(
        when {
            "balance_owed" in properties -> properties["balance_owed"].toNullableBigDecimal()
            "owed" in properties -> properties["owed"].toNullableBigDecimal()
            else -> properties["balance"].toNullableBigDecimal()
        },
        properties["advances"].toNullableBigDecimal()
    )

    // One party, one operation. Keep its place in read order across local persistence
    // or draft lookup and the dispatch back to the ViewModel, including cancellation.
    private inner class PaymentObservation : java.io.Closeable {
        var customer: BalanceReads<Customer, BigDecimal>.Read? = null
        var supplier: BalanceReads<Supplier, SupplierBalance>.Read? = null

        override fun close() {
            customer?.let(customerBalanceReads::finish)
            supplier?.let(supplierBalanceReads::finish)
        }
    }

    // The UI may resume after a newer detail (even a null balance), a page
    // change or a denial. Follow the same ordered publications as verification
    // until the caller has applied feedback. Never read back a historical voucher.
    internal class PaymentFeedback<Row, Balance>(
        private val id: String,
        private val order: BalanceReads<Row, Balance>,
        private val directory: DirectoryAccess,
        private val liveBalance: () -> Balance? = { null }
    ) : java.io.Closeable {
        private val access = directory.state.value
        private val read = order.observeDelivery(id)

        fun publish(show: (Balance?) -> Unit) {
            synchronized(order) {
                directory.ifCurrent(access.revision) {
                    if (!access.denied) show(read.current(id, liveBalance()))
                }
            }
        }

        override fun close() = order.finish(read)
    }

    internal fun customerPaymentFeedback(id: String) = PaymentFeedback(id, customerBalanceReads, customerReads) {
        // A local replay adds no observation. Only a current row can supply its balance.
        getCustomers().firstOrNull { it.id == id }?.balanceExact
    }

    internal fun supplierPaymentFeedback(id: String) = PaymentFeedback(id, supplierBalanceReads, supplierReads)

    private fun publishVerifiedBalance(
        id: String,
        supplier: Boolean,
        scope: CurrentAuthScope,
        access: Long,
        observation: PaymentObservation,
        expectedRevision: Long? = null,
        freshReceipt: StrictJsonObject? = null
    ): VerifiedPayment {
        val directory = if (supplier) supplierReads else customerReads
        val lock = if (supplier) getSupplierLock(id) else getCustomerLock(id)

        fun <Row, B> resolve(
            order: BalanceReads<Row, B>,
            early: BalanceReads<Row, B>.Read?,
            retain: (BalanceReads<Row, B>.Read) -> Unit,
            receiptBalance: B?,
            extract: (StrictJsonObject) -> B?,
            update: (B?) -> Unit
        ): B? {
            val read = synchronized(lock) {
                val revision = if (supplier) getSupplierRevision(id) else getCustomerRevision(id)
                if (expectedRevision != null && revision != expectedRevision) return null
                // A direct POST already advanced the revision. Advancing it again would
                // disqualify a later detail still in flight during markCompleted.
                if (receiptBalance != null && early != null) early else {
                    early?.let(order::finish)
                    if (supplier) incrementSupplierRevision(id) else incrementCustomerRevision(id)
                    order.start(id).also(retain)
                }
            }
            val observed = receiptBalance ?: currentPaymentParty(id, supplier, scope, access)?.let(extract)
            return synchronized(lock) {
                order.publishBalance(read, id, observed) { balance ->
                    synchronized(directory) {
                        check(requireActiveScope() == scope) { "Session changed during payment balance refresh" }
                        if (directory.start() != access || directory.state.value.denied) false
                        else {
                            update(balance)
                            true
                        }
                    }
                }
            }
        }

        if (supplier) {
            val receiptBalance = freshReceipt?.supplierBalance()?.takeIf { it.owed != null || it.advances != null }
            val balance = resolve(
                supplierBalanceReads, observation.supplier, { observation.supplier = it },
                receiptBalance, { it.supplierBalance() }
            ) { current ->
                _suppliersFlow.update { rows -> rows.map { if (it.id == id) it.withBalance(current) else it } }
            }
            return VerifiedPayment.Disbursement(id, balance ?: SupplierBalance(null, null))
        }
        val balance = resolve(
            customerBalanceReads, observation.customer, { observation.customer = it },
            freshReceipt?.customerBalance(), { it.customerBalance() }
        ) { current ->
            _customersFlow.update { rows -> rows.map { if (it.id == id) it.copy(balanceExact = current) else it } }
        }
        return VerifiedPayment.Collection(id, balance)
    }

    // An archived party will no longer be in the directory. An explicit status check must
    // never fall through to POST, even after an authoritative NOT_FOUND.
    override suspend fun verifyPendingPayment(formType: String, operationId: String): Result<VerifiedPayment?> =
        verifyPendingPayment(formType, operationId) {}

    internal suspend fun verifyPendingPayment(
        formType: String, operationId: String, onBalance: (VerifiedPayment) -> Unit
    ): Result<VerifiedPayment?> = PaymentObservation().use { observation ->
        checkPendingPayment(formType, operationId, observation).mapCatching { result ->
            val (receipt, access) = result ?: return@mapCatching null
            // Back on the caller's dispatcher. Resolve and apply together, even when
            // the party left the page while the completed draft was being retired.
            val supplier = receipt is VerifiedPayment.Disbursement
            val directory = if (supplier) supplierReads else customerReads
            val order = if (supplier) supplierBalanceReads else customerBalanceReads
            synchronized(order) {
                synchronized(directory) {
                    check(isScopeActive()) { "Session changed during verification" }
                    val allowed = directory.start() == access && !directory.state.value.denied
                    val current = when (receipt) {
                        is VerifiedPayment.Collection -> VerifiedPayment.Collection(
                            receipt.customerId,
                            observation.customer?.takeIf { allowed }?.current(receipt.customerId, receipt.balance)
                        )
                        is VerifiedPayment.Disbursement -> VerifiedPayment.Disbursement(
                            receipt.supplierId,
                            observation.supplier?.takeIf { allowed }?.current(receipt.supplierId, receipt.balance)
                                ?: SupplierBalance(null, null)
                        )
                    }
                    if (allowed) onBalance(current)
                    current
                }
            }
        }
    }

    private suspend fun checkPendingPayment(
        formType: String, operationId: String, observation: PaymentObservation
    ): Result<Pair<VerifiedPayment, Long>?> = withContext(ioDispatcher) {
        runCatching {
            val scope = requireActiveScope()
            val form = requireNotNull(paymentFormType(formType))
            val lock = "${scope.companyId.value}:${scope.actorId.value}:${scope.deviceId.value}:$form"
            check(inFlightFormTypes.add(lock)) { "Payment in progress" }
            try {
                val record = checkNotNull(getActiveDraftRecord(form)) { "No payment to verify" }
                check(record.commandId == operationId && paymentFormType(record.commandType) == form &&
                    record.companyId == scope.companyId.value && record.actorId == scope.actorId.value &&
                    record.deviceId == scope.deviceId.value && requireActiveScope() == scope) { "Payment changed" }
                val supplier = form == "supplier_payment"
                val payment = SubmittedPayment.fromDraft(supplier, checkNotNull(decryptDraftPayloadObject(record)))
                val access = (if (supplier) supplierReads else customerReads).start()
                val status = checkReceiptStatusOnServer(scope.companyId, record.idempotencyKey, operationId, form) { response ->
                    runCatching {
                        payment.read(response, record.idempotencyKey, companyId.value)
                        // markCompleted accepts previously submitted or unconfirmed commands only.
                        if (record.status == CommandStatus.PENDING) {
                            check(commandStore.transitionStatus(record.companyId, operationId, CommandStatus.PENDING, CommandStatus.SUBMITTED))
                        }
                        response
                    }
                } ?: return@runCatching null
                status.getOrThrow()
                check(requireActiveScope() == scope)
                val confirmed = publishVerifiedBalance(payment.partyId, supplier, scope, access, observation)
                // Resolve only this completed draft. A newer operation must never be rotated.
                getDraftOperationId(form)
                confirmed to access
            } finally {
                inFlightFormTypes.remove(lock)
            }
        }
    }

    override fun isDraftRecovering(formType: String): Boolean {
        val scope = authScopeProvider?.invoke() ?: return false
        ensureCachedReceiptValidated(scope, formType)
        val record = commandStore.getActiveDraftRecord(scope.companyId.value, scope.actorId.value, scope.deviceId.value, formType) ?: return false
        return record.status == CommandStatus.PENDING ||
            record.status == CommandStatus.SUBMITTED ||
            record.status == CommandStatus.UNKNOWN_ACK
    }

    override suspend fun loadCustomerDetail(customerId: String): Result<Customer> = getCustomerDetail(customerId)

    override suspend fun refreshHomeMetrics(): Result<HomeResponse?> = withContext(ioDispatcher) {
        val client = merchantReadClient ?: return@withContext Result.failure(IllegalStateException("MerchantReadClient not configured"))
        try {
            val res = client.getHome(companyId, retainedGeneration = retainedGeneration)
            when (res) {
                is MerchantReadResult.Success -> {
                    _homeMetricsFlow.value = res.value
                    Result.success(res.value)
                }
                is MerchantReadResult.Forbidden -> {
                    // Lacks permission (e.g. pos.home.view or reports permission) -> remains unknown, no fake 0
                    _homeMetricsFlow.value = null
                    Result.success(null)
                }
                is MerchantReadResult.AuthDenial -> {
                    reportReads.deny()
                    _homeMetricsFlow.value = null
                    Result.failure(SecurityException("Authentication denied: ${res.error?.message ?: "UNAUTHENTICATED"}"))
                }
                is MerchantReadResult.NetworkError -> {
                    // Preserves existing or null on network error, never fake 0
                    Result.failure(java.io.IOException("Network error loading home metrics: ${res.message}"))
                }
                is MerchantReadResult.SchemaError -> {
                    Result.failure(IllegalStateException("Schema error in home metrics: ${res.message}"))
                }
                else -> {
                    Result.failure(RuntimeException("Failed to refresh home metrics: $res"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun refreshShiftSummary(): Result<ShiftSummaryReportResponse?> = withContext(ioDispatcher) {
        val client = merchantReadClient ?: return@withContext Result.failure(IllegalStateException("MerchantReadClient not configured"))
        try {
            val revision = reportReads.start()
            val res = client.getShiftSummary(companyId, retainedGeneration = retainedGeneration)
            if (res !is MerchantReadResult.Success) {
                // A failed refresh cannot authorize submission from an older open dialog.
                reportReads.ifCurrent(revision) {
                    _shiftSummaryFlow.value = _shiftSummaryFlow.value?.copy(approvedCashAccountId = null)
                }
            }
            when (res) {
                is MerchantReadResult.Success -> {
                    reportReads.publish(revision) { _shiftSummaryFlow.value = res.value }
                    reportReads.ifCurrent(revision) { rehydrateCompletedShiftClose() }
                    Result.success(res.value)
                }
                is MerchantReadResult.Forbidden, is MerchantReadResult.AuthDenial -> {
                    reportReads.deny()
                    Result.failure(SecurityException("Financial report access denied"))
                }
                is MerchantReadResult.NetworkError -> {
                    Result.failure(java.io.IOException("Network error loading shift summary: ${res.message}"))
                }
                is MerchantReadResult.SchemaError -> {
                    Result.failure(IllegalStateException("Schema error in shift summary: ${res.message}"))
                }
                else -> {
                    Result.failure(RuntimeException("Failed to refresh shift summary: $res"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    internal class CountNotRecorded : IllegalStateException("Cash count was not recorded")
    internal class ShiftReviewChanged : IllegalStateException("Cash drawer review changed")

    private fun validateCountReceipt(snapshot: StrictJsonObject, intent: StrictJsonObject): ShiftCloseResponse {
        val receipt = ShiftCloseResponse.fromStrictJson(snapshot)
        require(snapshot["success"] == StrictJsonBoolean(true) &&
            snapshot["observation_recorded"] == StrictJsonBoolean(true) &&
            snapshot["is_shift_closed"] == StrictJsonBoolean(false) &&
            snapshot.require("shift_closure_id") == snapshot.require("id"))
        // Only unmarked pre-upgrade commands lacked a date on the wire. The server checks the legacy hash.
        if (intent["reviewed_shift"] != null) {
            require(intent["reviewed_shift"] == StrictJsonBoolean(true) && snapshot["shift_date"] == intent["shift_date"])
        }
        require(snapshot["currency"] == intent["currency"] &&
            snapshot["currency_minor_units"] == intent["currency_minor_units"] &&
            receipt.countedCash.compareTo(intent.require("counted_cash").asString().toBigDecimal()) == 0)
        // Account computes status on the exact ledger, then rounds book cash and variance independently.
        require(listOf(receipt.expectedCash, receipt.countedCash, receipt.variance).all { it.scale() <= receipt.currencyMinorUnits })
        val unit = BigDecimal.ONE.movePointLeft(receipt.currencyMinorUnits)
        val difference = receipt.expectedCash.add(receipt.variance).subtract(receipt.countedCash)
        require(difference.signum() == 0 || (difference.compareTo(unit) == 0 &&
            receipt.expectedCash.signum() > 0 && receipt.variance.signum() > 0))
        require(when (receipt.varianceStatus) {
            "SHORTAGE" -> receipt.variance.signum() <= 0
            "OVERAGE" -> receipt.variance.signum() >= 0
            else -> receipt.variance.signum() == 0
        })
        MerchantReadValidationUtils.validateDateTime(receipt.effectiveTimestamp, "cash count")
        for (name in listOf("observed_at", "closed_at")) {
            if (snapshot[name] != null) require(snapshot.require(name).asString() == receipt.effectiveTimestamp)
        }
        return receipt
    }

    override suspend fun closeShift(
        countedCash: BigDecimal,
        notes: String?,
        cashAccountId: String?,
        commandId: String,
        reviewedShift: LiveShiftSummary?
    ): Result<ShiftCloseResponse> = withContext(ioDispatcher) {
        if (!shiftCloseAdmissionLock.compareAndSet(false, true)) {
            return@withContext Result.failure(IllegalStateException("Shift close is already in flight"))
        }
        try {
            val before = requireActiveScope()
            val revision = reportReads.start()
            if (reportAccess.value.denied || !currentSession.canViewReports()) {
                throw SecurityException("Action is unauthorized. Missing required reports permission.")
            }
            val id = commandId.ifBlank { getDraftOperationId("shift_close") }
            val pending = getActiveDraftRecord("shift_close")
            check(pending == null || pending.commandId == id) {
                "Resolve the existing cash count attempt before starting another"
            }
            val key = pending?.idempotencyKey ?: "shiftclose-$id"
            require(key.isNotBlank() && key.length <= 128)
            val existing = pending ?: commandStore.findCommand(
                before.companyId.value, before.actorId.value, before.deviceId.value, key
            )
            val cleanNotes = cashCountNotes(notes)
            val intent = if (existing != null) {
                // Restore the original immutable intent, including pre-upgrade commands.
                check(existing.commandId == id && existing.status != CommandStatus.FAILED &&
                    existing.commandType in setOf("shift.close", "shift_close"))
                val saved = checkNotNull(decryptDraftPayloadObject(existing))
                val account = MerchantReadValidationUtils.requireUlid(saved, "cash_account_id")
                check(saved.require("counted_cash").asString() == countedCash.toPlainString() &&
                    cashCountNotes(saved["notes"]?.asString()) == cleanNotes && (cashAccountId == null || cashAccountId == account.value)) {
                    "Cash count was previously committed with different parameters"
                }
                MerchantReadValidationUtils.validateDateString(saved.require("shift_date").asString(), "shift_date")
                MerchantReadValidationUtils.validateCurrencyCode(saved.require("currency").asString(), "currency")
                MerchantReadValidationUtils.checkAllowedKeys(saved, setOf("counted_cash", "cash_account_id",
                    "shift_date", "currency", "currency_minor_units", "notes", "reviewed_shift"), "cash count")
                check(saved["reviewed_shift"] == null || saved["reviewed_shift"] == StrictJsonBoolean(true))
                saved
            } else {
                val current = _shiftSummaryFlow.value?.let(MerchantReadAdapter::toLiveShiftSummary)
                val drawer = reviewedShift?.approvedCashAccountId
                if (reviewedShift == null || reviewedShift != current || drawer == null || reviewedShift.expectedCash == null ||
                    (cashAccountId != null && cashAccountId != drawer.value)) throw ShiftReviewChanged()
                val fields = mutableMapOf<String, StrictJsonElement>(
                    "reviewed_shift" to StrictJsonBoolean(true),
                    "counted_cash" to StrictJsonString(countedCash.toPlainString()),
                    "cash_account_id" to StrictJsonString(drawer.value),
                    "currency" to StrictJsonString(reviewedShift.currency),
                    "currency_minor_units" to StrictJsonNumber(reviewedShift.currencyMinorUnits.toString(), isInt = true),
                    "shift_date" to StrictJsonString(reviewedShift.shiftDate)
                )
                if (cleanNotes != null) fields["notes"] = StrictJsonString(cleanNotes)
                StrictJsonObject(fields)
            }
            val units = intent.require("currency_minor_units").asInt()
            MerchantReadValidationUtils.validateMinorUnits(units)
            require(countedCash.signum() >= 0) { "Counted physical cash must be non-negative" }
            require(countedCash.scale() <= units) {
                "Counted physical cash precision (${countedCash.scale()}) exceeds currency minor units ($units)"
            }
            val legacy = existing != null && intent["reviewed_shift"] == null
            require(legacy || countedCash.precision() - countedCash.scale() <= 14)
            require(cleanNotes == null || cleanNotes.codePointCount(0, cleanNotes.length) <= 1000)

            // Preserve the encrypted intent and its digest. Project only reviewed fields onto the wire and proof.
            val fields = mutableMapOf(
                "reviewed_cash" to intent.require("counted_cash"),
                "cash_account_id" to intent.require("cash_account_id"),
                "shift_date" to intent.require("shift_date"),
                "currency" to intent.require("currency"),
                "currency_minor_units" to intent.require("currency_minor_units")
            )
            if (cleanNotes != null) fields["notes"] = StrictJsonString(cleanNotes)
            val absence = StrictJsonObject(fields + mapOf(
                "version" to StrictJsonString("v1"), "status" to StrictJsonString("not_recorded"),
                "company_id" to StrictJsonString(before.companyId.value), "idempotency_key" to StrictJsonString(key),
                "notes" to (fields["notes"] ?: StrictJsonNull)
            ))
            val mode = when {
                existing == null -> "submit_v1"
                legacy -> "verify_legacy_v1"
                else -> "verify_v1"
            }
            val request = StrictJsonObject(fields + ("shift_review" to StrictJsonString(mode)))
            val result = executeDurableCommand(
                commandType = existing?.commandType ?: "shift.close",
                commandId = id,
                idempotencyKey = key,
                canonicalPayloadBytes = CanonicalJsonSerializer.serializeToUtf8Bytes(intent),
                validateResponse = { snapshot ->
                    runCatching {
                        if (snapshot == absence) throw CountNotRecorded()
                        validateCountReceipt(snapshot, intent)
                        snapshot
                    }
                }
            ) { durableKey ->
                reportReads.check(apiClient.closeShift(before.companyId, durableKey, request))
            }
            if (result.isSuccess || result.exceptionOrNull() is CountNotRecorded) {
                // Only advance a terminal draft. Never rotate a newer intent or publish A's receipt under B.
                getDraftOperationId("shift_close")
                if (revision == reportReads.start() && refreshShiftSummary().isFailure) {
                    reportReads.ifCurrent(revision) { rehydrateCompletedShiftClose() }
                }
            }
            result.map { ShiftCloseResponse.fromStrictJson(it) }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        } finally {
            shiftCloseAdmissionLock.set(false)
        }
    }

    override suspend fun refreshTreasuryReport(): Result<TreasuryReportResponse?> = withContext(ioDispatcher) {
        val client = merchantReadClient ?: return@withContext Result.failure(IllegalStateException("MerchantReadClient not configured"))
        try {
            val revision = reportReads.start()
            val res = client.getTreasury(companyId, retainedGeneration = retainedGeneration)
            when (res) {
                is MerchantReadResult.Success -> {
                    reportReads.ifCurrent(revision) { _treasuryReportFlow.value = res.value }
                    Result.success(res.value)
                }
                is MerchantReadResult.Forbidden, is MerchantReadResult.AuthDenial -> {
                    reportReads.deny()
                    Result.failure(SecurityException("Financial report access denied"))
                }
                is MerchantReadResult.NetworkError -> {
                    Result.failure(java.io.IOException("Network error loading treasury report: ${res.message}"))
                }
                is MerchantReadResult.SchemaError -> {
                    Result.failure(IllegalStateException("Schema error in treasury report: ${res.message}"))
                }
                else -> {
                    Result.failure(RuntimeException("Failed to refresh treasury report: $res"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // Direct, recovered and cached payments must all pass the same check before completion.
    private suspend fun executePayment(
        command: ResolvedPaymentCommand,
        submitted: SubmittedPayment,
        post: suspend (String) -> Result<StrictJsonObject>
    ): Result<PaymentReceipt> {
        var directReply: StrictJsonObject? = null
        var verified: PaymentReceipt? = null
        executeDurableCommand(
            commandType = submitted.commandType,
            commandId = command.commandId,
            idempotencyKey = command.idempotencyKey,
            canonicalPayloadBytes = command.payloadBytes,
            isReceiptStatusChecked = true,
            validateResponse = { snapshot ->
                runCatching {
                    verified = submitted.read(snapshot, command.idempotencyKey, companyId.value)
                        .copy(origin = if (snapshot === directReply && command.activeDraft == null) {
                            PaymentOrigin.NEW
                        } else PaymentOrigin.RECOVERED)
                    snapshot
                }
            },
            onLocalReplay = { verified = verified?.copy(origin = PaymentOrigin.LOCAL_REPLAY) },
            postAction = { key -> post(key).onSuccess { directReply = it } }
        ).getOrElse { return Result.failure(it) }
        val receipt = checkNotNull(verified) { "Payment completed without verification" }
        if (command.activeDraft != null || command.commandId == command.persistedDraftId) {
            rotateDraftOperationId(checkNotNull(paymentFormType(submitted.commandType)))
        }
        return Result.success(receipt)
    }

    private data class ResolvedPaymentCommand(
        val commandId: String,
        val idempotencyKey: String,
        val effectivePaymentDate: String,
        val effectiveCashAccount: ServerUlid,
        val activeDraft: MerchantCommandRecord?,
        val persistedDraftId: String,
        val payloadBytes: ByteArray,
        val payloadDigest: String
    )

    private fun decryptDraftPayloadObject(record: MerchantCommandRecord?): StrictJsonObject? {
        if (record == null) return null
        return runCatching {
            val bytes = commandStore.decryptPayload(record)
            StrictJsonParser.parse(String(bytes, StandardCharsets.UTF_8)).asObject()
        }.getOrNull()
    }

    private fun validatePaymentAmount(
        amount: BigDecimal,
        allocations: List<PaymentAllocationInput>
    ): Result<BigDecimal> {
        val amountExact = try {
            amount.setScale(currencyMinorUnits, RoundingMode.UNNECESSARY)
        } catch (e: ArithmeticException) {
            return Result.failure(IllegalArgumentException("Payment amount $amount exceeds allowed precision of $currencyMinorUnits minor units for $baseCurrency"))
        }
        if (amountExact <= BigDecimal.ZERO) {
            return Result.failure(IllegalArgumentException("Payment amount must be strictly positive"))
        }

        var totalAllocated = BigDecimal.ZERO
        val targetSet = mutableSetOf<String>()
        for (alloc in allocations) {
            if (alloc.amountExact <= BigDecimal.ZERO) {
                return Result.failure(IllegalArgumentException("Allocation amount must be strictly positive"))
            }
            try {
                alloc.amountExact.setScale(ContractConstants.DECIMAL_SCALE, RoundingMode.UNNECESSARY)
            } catch (e: ArithmeticException) {
                return Result.failure(IllegalArgumentException("Allocation amount ${alloc.amountExact} exceeds allowed precision of ${ContractConstants.DECIMAL_SCALE} decimal places"))
            }
            val key = "${alloc.targetType}:${alloc.targetId}"
            if (!targetSet.add(key)) {
                return Result.failure(IllegalArgumentException("Duplicate allocation target detected: $key"))
            }
            totalAllocated = totalAllocated.add(alloc.amountExact)
        }
        if (totalAllocated > amountExact) {
            return Result.failure(IllegalArgumentException("Allocations ($totalAllocated) exceed total payment amount ($amountExact)"))
        }
        return Result.success(amountExact)
    }

    private fun prepareDurablePaymentSubmission(
        scope: CurrentAuthScope,
        formType: String,
        keyPrefix: String,
        partyFieldName: String,
        partyId: String,
        requestedPaymentId: String,
        amountExact: BigDecimal,
        note: String,
        cashAccountId: String?,
        paymentDate: String?,
        allocations: List<PaymentAllocationInput>
    ): Result<ResolvedPaymentCommand> {
        val persistedDraftId = getDraftOperationId(formType)
        val activeDraft = commandStore.getActiveDraftRecord(
            scope.companyId.value,
            scope.actorId.value,
            scope.deviceId.value,
            formType
        )
        if (activeDraft != null && requestedPaymentId.isNotBlank() && requestedPaymentId != activeDraft.commandId) {
            return Result.failure(
                IllegalStateException(
                    "Resolve the existing $formType [${activeDraft.commandId}] (${activeDraft.status}) before starting another"
                )
            )
        }
        val commandId = when {
            activeDraft != null -> activeDraft.commandId
            requestedPaymentId.isNotBlank() -> requestedPaymentId
            else -> persistedDraftId
        }
        val idempotencyKey = "$keyPrefix-$commandId"
        if (idempotencyKey.length > 128) {
            return Result.failure(IllegalArgumentException("Idempotency key exceeds 128 characters: $idempotencyKey"))
        }

        val draftPayloadObj = decryptDraftPayloadObject(activeDraft)
        val effectivePaymentDate = paymentDate
            ?: draftPayloadObj?.properties?.get("payment_date")?.asString()
            ?: WesternFormatters.currentDate()
        val effectiveCashAccount = if (!cashAccountId.isNullOrBlank()) {
            try {
                ServerUlid.parse(cashAccountId)
            } catch (e: IllegalArgumentException) {
                return Result.failure(e)
            }
        } else {
            draftPayloadObj?.properties?.get("money_account_id")?.asString()
                ?.takeIf { ServerUlid.isValid(it) }
                ?.let { ServerUlid.parse(it) }
                ?: approvedCashAccount.id
        }

        val allocElements = allocations.map { alloc ->
            StrictJsonObject(
                mapOf(
                    "target_type" to StrictJsonString(alloc.targetType),
                    "target_id" to StrictJsonString(alloc.targetId),
                    "amount" to StrictJsonString(alloc.amountExact.setScale(6, RoundingMode.HALF_UP).toPlainString())
                )
            )
        }
        val payloadObj = StrictJsonObject(
            mapOf(
                partyFieldName to StrictJsonString(partyId),
                "amount" to StrictJsonString(amountExact.setScale(6, RoundingMode.HALF_UP).toPlainString()),
                "currency" to StrictJsonString(baseCurrency),
                "payment_date" to StrictJsonString(effectivePaymentDate),
                "money_account_id" to StrictJsonString(effectiveCashAccount.value),
                "notes" to StrictJsonString(note),
                "allocations" to StrictJsonArray(allocElements)
            )
        )
        val payloadBytes = CanonicalJsonSerializer.serializeToUtf8Bytes(payloadObj)
        val payloadDigest = "sha256:" + java.security.MessageDigest.getInstance("SHA-256")
            .digest(payloadBytes).joinToString("") { "%02x".format(it) }

        val existingCmd = commandStore.findCommand(scope.companyId.value, scope.actorId.value, scope.deviceId.value, idempotencyKey)
        if (existingCmd != null && existingCmd.payloadDigest != payloadDigest) {
            return Result.failure(IllegalStateException("Idempotency key [$idempotencyKey] was previously committed with different parameters"))
        }
        if (activeDraft != null && activeDraft.commandId == commandId && activeDraft.payloadDigest != payloadDigest) {
            return Result.failure(IllegalStateException("Draft command [$commandId] has different parameters"))
        }

        return Result.success(
            ResolvedPaymentCommand(
                commandId = commandId,
                idempotencyKey = idempotencyKey,
                effectivePaymentDate = effectivePaymentDate,
                effectiveCashAccount = effectiveCashAccount,
                activeDraft = activeDraft,
                persistedDraftId = persistedDraftId,
                payloadBytes = payloadBytes,
                payloadDigest = payloadDigest
            )
        )
    }

    companion object {
        // Atomic in-flight admission across coroutines and repository instances in the process
        private val inFlightCommands = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        private val inFlightFormTypes = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

        fun isInFlight(companyId: String, actorId: String, deviceId: String, commandId: String): Boolean {
            return inFlightCommands.contains("$companyId:$actorId:$deviceId:$commandId")
        }

        internal fun clearInFlightForTest() {
            inFlightCommands.clear()
            inFlightFormTypes.clear()
        }

        suspend fun fromReadReady(
            readReady: StaffAuthState.ReadReady,
            outboxRepository: OutboxRepository,
            transport: ReadClientTransport,
            baseOrigin: String,
            commandStore: MerchantCommandStore,
            authScopeProvider: (() -> CurrentAuthScope?)? = null,
            onClose: (() -> Unit)? = null,
            authoritativeMinorUnits: Int? = null,
            merchantReadClient: MerchantReadClient? = null,
            offlineLeaseStore: OfflineLeaseStore,
            allowHttpLoopback: Boolean = false,
            // SaleSyncCoordinator owns its own denial and queue transitions.
            syncTransport: ReadClientTransport = transport,
            partialPaymentOnline: () -> Boolean = { true }
        ): ProductionTraderRepository {
            val bootstrap = readReady.bootstrap
            val session = readReady.session
            val role = when (session.roleLabel?.lowercase(Locale.ROOT)) {
                "owner" -> UserRole.OWNER
                "manager" -> UserRole.MANAGER
                else -> UserRole.CASHIER
            }

            val retainedScope = requireNotNull(authScopeProvider?.invoke()) { "Authenticated scope is required" }
            val tokenProvider: () -> String = {
                val current = requireNotNull(authScopeProvider?.invoke()) { "Authenticated scope is no longer active" }
                require(current.companyId == bootstrap.companyId && current.actorId == session.actorUlid && current.deviceId == session.deviceUuid && current.generation == retainedScope.generation)
                current.token
            }

            val apiClient = MobileMerchantApiClient(
                transport = transport,
                baseOrigin = baseOrigin,
                tokenProvider = tokenProvider
            )

            val saleSyncGateway = HttpSaleSyncGateway(
                transport = syncTransport,
                baseOrigin = baseOrigin,
                tokenProvider = tokenProvider
            )

            val syncCoordinator = SaleSyncCoordinatorImpl(
                outboxRepository = outboxRepository,
                gateway = saleSyncGateway
            )

            val readTokenProvider = MerchantReadTokenProvider { reqCompanyId, retainedGen ->
                val current = authScopeProvider?.invoke() ?: return@MerchantReadTokenProvider null
                if (current.companyId != reqCompanyId || current.actorId != session.actorUlid || current.deviceId != session.deviceUuid) {
                    return@MerchantReadTokenProvider null
                }
                if (retainedGen != null && current.generation != retainedGen) {
                    return@MerchantReadTokenProvider null
                }
                current.token
            }

            val effectiveReadClient = merchantReadClient ?: MerchantReadClient(
                transport = transport,
                baseOrigin = baseOrigin,
                allowHttpLoopback = com.example.BuildConfig.DEBUG && allowHttpLoopback,
                tokenProvider = readTokenProvider
            )

            // Obtain authoritative business settings from server
            currentCoroutineContext().ensureActive()
            val settingsRes = apiClient.getBusinessSettings(bootstrap.companyId)
            currentCoroutineContext().ensureActive()
            val settingsObj = settingsRes.getOrNull()

            val cityAr = settingsObj?.properties?.get("city_ar")?.asString() ?: ""
            val cityEn = settingsObj?.properties?.get("city_en")?.asString() ?: ""
            val phone = settingsObj?.properties?.get("phone")?.asString() ?: ""
            val taxNumber = settingsObj?.properties?.get("tax_number")?.asString() ?: ""

            val cmu = authoritativeMinorUnits ?: bootstrap.currencyMinorUnits ?: run {
                val elem = settingsObj?.properties?.get("default_currency_minor_units")
                    ?: throw (settingsRes.exceptionOrNull() ?: IllegalStateException("Missing currency precision in business settings"))
                val parsed = when (elem) {
                    is com.example.data.mobile.contract.StrictJsonNumber -> elem.asInt()
                    is com.example.data.mobile.contract.StrictJsonString -> elem.value.toIntOrNull()
                    else -> null
                } ?: throw IllegalStateException("Invalid default_currency_minor_units type in business settings")
                require(parsed in 0..6) { "default_currency_minor_units out of range 0..6: $parsed" }
                parsed
            }

            val realBusinessInfo = BusinessInfo(
                nameAr = bootstrap.companyName,
                nameEn = bootstrap.companyName,
                cityAr = cityAr,
                cityEn = cityEn,
                phone = phone,
                taxNumber = taxNumber,
                defaultCurrency = bootstrap.baseCurrency,
                defaultCurrencyMinorUnits = cmu,
                defaultTaxPercent = 0.0,
                laravelSyncStatus = "متصل بالخادم (Laravel Mobile API v1/v2)"
            )

            return ProductionTraderRepository(
                companyId = bootstrap.companyId,
                companyName = bootstrap.companyName,
                actorId = session.actorUlid,
                actorName = session.actorName ?: bootstrap.staff.name,
                role = role,
                permissions = bootstrap.staff.permissions.toSet(),
                deviceId = session.deviceUuid,
                baseCurrency = bootstrap.baseCurrency,
                currencyMinorUnits = cmu,
                defaultWarehouse = bootstrap.defaultWarehouse,
                approvedCashAccount = bootstrap.approvedCashAccount,
                walkInCustomerId = bootstrap.walkInCustomerId,
                bootstrapUnits = bootstrap.units,
                bootstrapTaxes = bootstrap.taxes,
                apiClient = apiClient,
                outboxRepository = outboxRepository,
                saleSyncGateway = saleSyncGateway,
                syncCoordinator = syncCoordinator,
                authScopeProvider = authScopeProvider,
                onClose = onClose,
                initialBusinessInfo = realBusinessInfo,
                commandStore = commandStore,
                merchantReadClient = effectiveReadClient,
                autoRefresh = false,
                offlineLeaseStore = offlineLeaseStore,
                partialPaymentOnline = partialPaymentOnline
            )
        }

        fun forTesting(
            apiClient: MobileMerchantApiClient,
            companyId: ServerUlid,
            actorId: ServerUlid,
            deviceId: ClientUuid,
            warehouseId: ServerUlid = ServerUlid.parse("01JMB000000000000000000003"),
            commandStore: MerchantCommandStore = InMemoryMerchantCommandStore(),
            authScopeProvider: (() -> CurrentAuthScope?)? = null,
            merchantReadClient: MerchantReadClient? = null,
            baseCurrency: String = "ILS",
            currencyMinorUnits: Int = 2,
            permissions: Set<String> = setOf("pos.sale", "purchases.manage", "vendors.view", "purchasing.purchase.create",
                "purchasing.purchase.post", "purchasing.purchase.view", "purchasing.cost.view", "money.expense.view", "money.expense.manage", "reports.financial.view"),
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
            outboxRepository: OutboxRepository? = null,
            saleSyncGateway: SaleSyncGateway? = null,
            bootstrapTaxes: List<BootstrapTax> = emptyList(),
            bootstrapUnits: List<BootstrapUnit> = emptyList(),
            offlineLeaseStore: OfflineLeaseStore = InMemoryOfflineLeaseStore(),
            partialPaymentOnline: () -> Boolean = { true }
        ): ProductionTraderRepository {
            val readTokenProvider = MerchantReadTokenProvider { reqCompanyId, retainedGen ->
                val current = (authScopeProvider ?: { CurrentAuthScope(companyId = companyId, actorId = actorId, deviceId = deviceId, token = "test-token", generation = 1L) }).invoke()
                    ?: return@MerchantReadTokenProvider null
                if (current.companyId != reqCompanyId || current.actorId != actorId || current.deviceId != deviceId) {
                    return@MerchantReadTokenProvider null
                }
                if (retainedGen != null && current.generation != retainedGen) {
                    return@MerchantReadTokenProvider null
                }
                current.token
            }

            val effectiveReadClient = merchantReadClient ?: MerchantReadClient(
                transport = object : com.example.data.mobile.readclient.ReadClientTransport {
                    override fun execute(request: com.example.data.mobile.readclient.TransportRequest): com.example.data.mobile.readclient.TransportResponse {
                        return com.example.data.mobile.readclient.TransportResponse(200, emptyMap(), "{}")
                    }
                },
                baseOrigin = "https://api.example.com",
                tokenProvider = readTokenProvider
            )

            return ProductionTraderRepository(
                companyId = companyId,
                companyName = "Test Company",
                actorId = actorId,
                actorName = "Test Actor",
                role = UserRole.OWNER,
                permissions = permissions,
                deviceId = deviceId,
                baseCurrency = baseCurrency,
                currencyMinorUnits = currencyMinorUnits,
                defaultWarehouse = DefaultWarehouse(id = warehouseId, code = "WH-01", name = "Main Warehouse"),
                approvedCashAccount = ApprovedCashAccount(id = ServerUlid.parse("01JMB000000000000000000004"), code = "CASH-01", name = "Main Drawer", currency = baseCurrency),
                walkInCustomerId = ServerUlid.parse("01JMB000000000000000000005"),
                bootstrapUnits = bootstrapUnits,
                bootstrapTaxes = bootstrapTaxes,
                apiClient = apiClient,
                outboxRepository = outboxRepository,
                saleSyncGateway = saleSyncGateway,
                ioDispatcher = ioDispatcher,
                authScopeProvider = authScopeProvider ?: { CurrentAuthScope(companyId = companyId, actorId = actorId, deviceId = deviceId, token = "test-token", generation = 1L) },
                commandStore = commandStore,
                merchantReadClient = effectiveReadClient,
                autoRefresh = false,
                offlineLeaseStore = offlineLeaseStore,
                partialPaymentOnline = partialPaymentOnline
            )
        }
    }
}
