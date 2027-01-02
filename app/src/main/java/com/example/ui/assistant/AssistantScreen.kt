package com.example.ui.assistant

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.mobile.assistant.*
import com.example.model.AppLanguage
import com.example.ui.components.TraderField
import com.example.ui.theme.TraderTheme

internal typealias RunTask = (AssistantSession.() -> Unit) -> Unit
@Composable
internal fun AppLanguage.SaleReference(id: String, customer: Boolean = false) {
    val codes = LocalSaleCodes.current
    val code = (if (customer) codes.customers else codes.products)[id] ?: return
    val label = if (customer) tr("رمز الزبون", "Customer code") else tr("رمز الصنف", "SKU")
    Text(label + " · " + isolate(code), style = MaterialTheme.typography.bodyMedium)
}

internal fun isolate(value: String) = "\u2066$value\u2069"
private fun Json.label(name: String) = obj(name).str("label")
private fun Json.money(field: String) = isolate(str(field) + " " + str("currency"))

@Composable
internal fun AssistantScreen(
    lang: AppLanguage, shop: String, actor: String, state: Workspace, run: RunTask, party: PartyHint? = null, review: StatementReview? = null, close: () -> Unit
) = with(lang) {
    val card = state.card
    val profiles = state.profiles
    val kind = card?.str("kind")
    val profileCard = kind in setOf("insight", "transcript", "invoice_document", "workspace", "forgotten")
    val terms = card?.get("terms")?.asObject()
    var hint by remember { mutableStateOf(party) }
    var message by remember { mutableStateOf(party?.question(lang).orEmpty()) }
    LaunchedEffect(card) {
        if (kind == "work_review" && state.prompt != null) message = ""
    }
    var returnToQuestion by remember { mutableStateOf(false) }
    val sent = state.prompt
    val enabled = !state.busy
    var correction by remember(card) { mutableStateOf("") }
    val editing = remember(card) { mutableStateOf<String?>(null) }
    val header: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().background(TraderTheme.palette.nav).padding(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(tr("مساعد التاجر", "Merchant assistant"), color = TraderTheme.palette.navText,
                    style = MaterialTheme.typography.titleLarge)
                Text("$shop · $actor", color = TraderTheme.palette.navHeading)
            }
            TextButton(onClick = close) { Text(tr("رجوع", "Back"), color = TraderTheme.palette.navText) }
        }
    }
    val approval: @Composable () -> Unit = {
        if (kind == "review" && card != null && terms != null && !state.stale) {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text(tr("المتبقي على الزبون ", "Customer owes ") + terms.money("due"), style = MaterialTheme.typography.titleMedium)
                    Button(onClick = { run { confirm(card) } }, enabled = enabled && editing.value == null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(tr("اعتماد البيع ", "Approve sale ") + terms.money("total"))
                    }
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding(),
        contentAlignment = androidx.compose.ui.Alignment.TopCenter) {
        val compact = maxHeight < 480.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f ||
            shop.length + actor.length > 52
        Column(Modifier.widthIn(max = 760.dp).fillMaxSize()) {
            if (!compact) header()
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            key(card, state.balances, state.aliases.choice, state.records.card, state.statements.result, state.sharing.active, state.sharing.pending) {
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (compact) header()
                    state.withdrawn?.let { purpose ->
                        Text(tr("تم سحب الإذن · ", "Permission withdrawn · ") + permissionLabel(lang, purpose),
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                    if (state.error != null) {
                        val problem = if (state.aliases.saveRefused && state.error in setOf("STALE_REVIEW", "CANNOT_PREPARE")) "NAME_UNAVAILABLE" else state.error
                        Text(when (problem) {
                            "DENIED" -> tr("ما عندك صلاحية. ارجع لحسابك.", "Access denied. Return to your account.")
                            "CONFLICT" -> tr("تغيّر الطلب. تحقّق من حالته قبل المتابعة.", "Request changed. Check its status before continuing.")
                            "STOPPED" -> tr("المساعد متوقف حاليًا.", "The assistant is paused.")
                            "NAME_REQUIRED" -> tr("اكتب اسم الاختصار كاملًا.", "Enter the full shortcut name.")
                            "FOLLOW_UP_UNAVAILABLE" -> tr("اكتب السؤال كاملًا مع الفترة والعملة.", "Ask the full question with the period and currency.")
                            "STALE_REVIEW" -> tr("تغيّرت التفاصيل. راجعها من جديد.", "Details changed. Review them again.")
                            "DRAFT_EDIT_DENIED" -> tr("لا تملك صلاحية تعديل هذه المسودة. قد تتطلب أسعارها إذنًا إضافيًا.",
                                "You can’t edit this draft. Manual prices may require extra permission.")
                            "PRICE_PERMISSION_REQUIRED" -> tr("تحتاج لصلاحية تعديل السعر اليدوي. بقيت المسودة كما هي.",
                                "Manual prices require price editing permission. Your draft is unchanged.")
                            "NO_SIMULATION" -> tr("المحاكاة غير متاحة. تحتاج نسخة صادرة وموافقة سارية لهذا الزبون والفترة. لم تُرسل رسالة.",
                                "Simulation unavailable. It needs an issued copy and current consent for this customer and period. Nothing was sent.")
                            "NAME_UNAVAILABLE" -> tr("تعذّر حفظ الاختصار. اختر اسمًا آخر أو ابحث عن اختصار محفوظ واحذفه إذا أردت.",
                                "Couldn’t save that shortcut. Try another name, or find and delete an existing shortcut if you choose.")
                            "SELECT_BALANCE_RECORD" -> tr("افتح سجل الزبون أو المورّد واسأل عن الرصيد من هناك.",
                                "Open the customer or supplier record and ask for the balance there.")
                            "RESELECT_BALANCE" -> tr("تغيّرت الخيارات. حدّث الصلاحيات واسأل من جديد.",
                                "Choices changed. Refresh access and ask again.")
                            "CANNOT_PREPARE" -> tr("راجع الأسماء والكميات والمبلغ.", "Check names, quantities and amount.")
                            "RATE_LIMITED" -> tr("استنى شوي وحاول مرة ثانية.", "Wait a moment and try again.")
                            else -> tr("تعذّر التحقق. تأكد من الاتصال.", "Couldn’t verify the result. Check your connection.")
                        }, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
                    }
                    if (!sent.isNullOrBlank() && card != null && kind in setOf("answer", "review", "choice", "insight", "work_review")) {
                        Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.large) {
                            Text(sent, Modifier.padding(12.dp))
                        }
                    }
                    when {
                        state.balances != null -> BalancePicker(lang, state.balances, enabled, run) { returnToQuestion = true }
                        state.aliases.choice != null -> AliasPanel(lang, state, run)
                        state.sharing.active -> SharingPanel(lang, state.sharing, enabled, run, state.historyEnabled)
                        state.statements.query != null || state.statements.search != null -> {
                            StatementPanel(lang, state.statements, enabled, run, review)
                            ShortcutStart(lang, state, run, save = true)
                            if (state.sharing.available && review != null) SharingStart(lang, state.statements, enabled, run)
                        }
                        state.records.action != null -> RecordPanel(lang, state.records, enabled, run)
                        state.revisionLost -> {
                            Text(tr("تعذّر تأكيد التعديل. استرجع المراجعة المحدّثة قبل المتابعة.",
                                "The edit is unconfirmed. Retrieve the updated review before continuing."))
                            Button(onClick = { run { recoverRevision() } }, enabled = enabled) {
                                Text(tr("استرجاع المراجعة", "Retrieve review"))
                            }
                        }
                        kind == "work_receipt" && card != null -> MoneyDetails(lang, card, status = state.documentStatus)
                        state.pendingWork != null -> MoneyRecovery(lang, state, run)
                        kind == "work_review" && card != null -> MoneyReview(lang, card, state, run)
                        state.pending && kind != "receipt" -> {
                            val status = card?.str("state")
                            Text(when (status) {
                                "rejected" -> tr("رُفض البيع.", "Sale rejected.")
                                "cancelled" -> tr("أُلغي الطلب.", "Request cancelled.")
                                "known_absent" -> tr("لم يُسجّل البيع. راجع التفاصيل قبل الاعتماد.", "Sale not posted. Review before approving.")
                                "in_progress" -> tr("الطلب قيد المعالجة.", "Still processing.")
                                else -> tr("نتيجة البيع غير مؤكدة. لا تكرر البيع.", "Sale unconfirmed. Don’t enter it again.")
                            })
                            if (status == "known_absent" && card != null && state.enabled) {
                                state.retryReview?.let { review ->
                                    val sale = review.obj("terms")
                                    Text(sale.label("customer") + " · " + sale.money("total"))
                                    Text(tr("المقبوض ", "Received ") + sale.money("cash_received"))
                                    Text(tr("المتبقي ", "Due ") + sale.money("due"))
                                    Button(onClick = { run { retry(review) } }, enabled = enabled) {
                                        Text(tr("أعد إرسال البيع نفسه", "Retry the same sale"))
                                    }
                                }
                                Button(onClick = { run { revise(card, mapOf("kind" to "refresh")) } }, enabled = enabled) {
                                    Text(tr("مراجعة جديدة", "Get fresh review"))
                                }
                            }
                            if (status !in listOf("rejected", "cancelled")) {
                                Button(onClick = { run { lookup() } }, enabled = enabled) {
                                    Text(tr("تحقّق من الطلب الأصلي", "Check original request"))
                                }
                            }
                        }
                        profileCard && card != null -> ProfileCard(lang, card, state, run) { message = it; hint = null }
                        state.error == "RESELECT_BALANCE" -> {
                            Button(onClick = { run { open() } }, enabled = enabled) { Text(tr("تحديث الصلاحيات", "Refresh access")) }
                        }
                        card == null && state.paused && profiles != null -> {
                            Text(tr("المساعد متوقف. يمكنك سحب موافقتك أو مسح السياق.",
                                "Assistant paused. You can withdraw consent or clear your context."))
                            ShortcutStart(lang, state, run)
                            ProfileControls(lang, profiles, enabled, run, paused = true)
                        }
                        card == null && (state.records.actions.isNotEmpty() || state.actions.isNotEmpty() || profiles != null || state.workflows.isNotEmpty()) -> {
                            Text(tr("شو بدك تعمل؟", "What would you like to do?"), style = MaterialTheme.typography.headlineSmall)
                            ShortcutStart(lang, state, run)
                            if (state.statements.metrics.isNotEmpty()) StatementPanel(lang, state.statements, enabled, run, review)
                            MoneyStart(lang, state, run) { openAdvance ->
                                hint?.let {
                                    InputChip(selected = true, onClick = { hint = null; message = "" },
                                        label = { Text(it.label + tr(" · إزالة", " · Clear")) })
                                }
                                if ("record.balance" in state.actions) TextButton(onClick = {
                                    message = hint?.question(lang) ?: tr("كم رصيد ", "What is the balance for ")
                                }) { Text(tr("استعلام عن رصيد", "Check a balance")) }
                                if ("sale.cash.partial" in state.actions) TextButton(onClick = {
                                    hint = null
                                    message = tr("بعت ل", "Sell ")
                                }) { Text(tr("بيع مع قبض جزئي", "Sale with partial payment")) }
                                if ("media.prepare" in state.actions && profiles != null) MediaControls(lang, enabled, run, profiles)
                                val canAsk = profiles?.allows(Profile.Ask) == true
                                if (profiles != null && canAsk && profiles.strings("metrics").isNotEmpty()) TextButton(onClick = {
                                    hint = null
                                    message = tr("اعرض تقرير ", "Show a report for ")
                                }) { Text(tr("اسأل عن تقرير", "Ask about a report")) }
                                if (canAsk && profiles != null && "catalogue.sale-price" in profiles.strings("metrics")) {
                                    TextButton(enabled = enabled, onClick = {
                                        hint = null
                                        message = tr("سعر ", "Price of ")
                                    }) { Text(tr("استعلام عن سعر البيع", "Check a sale price")) }
                                }
                                val missing = remember(message) { missingFact(message) }
                                val statement = remember(message) { ShortCashStatement.parse(message) }
                                val local = remember(message, profiles) {
                                    localPrompt(message, canAsk && profiles != null && "inventory.expiry" in profiles.strings("metrics"))
                                }
                                val advance = remember(message, local) {
                                    if (local == LocalPrompt.Payroll) advanceHint(message) else null
                                }
                                val canStart = advance != null && RecordAction.Advance in state.records.actions &&
                                    state.enabled && !state.paused && !state.pending && state.error == null &&
                                    state.pendingWork == null && state.form == null && state.retryReview == null &&
                                    !state.revisionLost && !state.stale && state.prompt == null && hint == null &&
                                    state.statements.query == null && state.statements.search == null
                                val forgetting = ForgetShortcut.matches(message)
                                val allowed = if (missing != null) false else if (forgetting) state.aliases.enabled else if (local != null) canStart else if (statement != null) statement.action in state.workflows
                                    else canAsk || state.actions.isNotEmpty()
                                fun send() {
                                    if (message.isBlank() || !enabled || !allowed) return
                                    if (forgetting) {
                                        val command = message
                                        hint = null
                                        message = ""
                                        run { requestForget(command) }
                                        return
                                    }
                                    if (local != null) {
                                        if (canStart) {
                                            message = ""
                                            openAdvance(checkNotNull(advance))
                                        }
                                        return
                                    }
                                    val input = message.trim()
                                    val expected = hint
                                    run {
                                        if (statement != null) prepareShort(statement)
                                        else if (canAsk && expected == null) ask(input)
                                        else turn(mapOf("kind" to "text", "text" to input), expected?.id, expected?.role)
                                    }
                                }
                                val questionField = remember { FocusRequester() }
                                LaunchedEffect(returnToQuestion, enabled) {
                                    if (returnToQuestion && enabled) {
                                        returnToQuestion = false
                                        questionField.requestFocus()
                                    }
                                }
                                TraderField(message, { if (it.length <= 4096) { hint = null; message = it } }, Modifier.fillMaxWidth().focusRequester(questionField),
                                    enabled = enabled, label = { Text(tr("اكتب طلبك", "Your request")) },
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                    keyboardActions = KeyboardActions(onSend = { send() }))
                                if (missing != null) {
                                    Text(missing.hint(lang, reviewing = false))
                                } else if (local == LocalPrompt.Cheque) {
                                    Text(tr("هل الشيك وارد أم صادر؟ تأكّد من اسم الساحب والمبلغ والعملة وتاريخ الاستحقاق. لم يُسجّل شيء.",
                                        "Is the cheque incoming or outgoing? Check the drawer, amount, currency and due date. Nothing has been recorded."))
                                } else if (local == LocalPrompt.Expiry) {
                                    Text(tr("للفترة من اليوم حتى ٣٠ يومًا، اكتب «تقرير الصلاحية» أو «تقرير الصلاحية للمستودع الشرق» مع اسم مستودعك.",
                                        "For today through the next 30 days, type “Expiry report” or “Expiry report in warehouse East” with your warehouse name."))
                                } else if (local == LocalPrompt.Payroll && !canStart) {
                                    Text(tr("لم يُرسل شيء. ابدأ من خيارات الرواتب والسلف المتاحة.",
                                        "Nothing was sent. Start from the available payroll options."))
                                } else if (!allowed && message.isNotBlank()) {
                                    Text(tr("استخدم إحدى الحركات المتاحة أدناه.", "Use an available transaction below."))
                                }
                                Button(onClick = { send() }, enabled = enabled && allowed && message.isNotBlank()) {
                                    Text(if (canStart) tr("فتح نموذج السلفة", "Open advance form")
                                        else if (statement != null) tr("تحضير للمراجعة", "Prepare for review") else tr("إرسال", "Send"))
                                }
                            }
                        }
                        kind == "answer" && card != null -> {
                            Text(card.money("balance"), style = MaterialTheme.typography.headlineMedium)
                            Text(card.label("record") + state.balanceCode?.let { " · " + isolate(it) }.orEmpty() + " · " + when (card.str("direction")) {
                                "owed_to_shop" -> tr("عليه للمحل", "Owes the shop")
                                "owed_by_shop" -> tr("له على المحل", "Owed by the shop")
                                else -> tr("مسدّد", "Settled")
                            })
                            Text(tr("حسب القيود المرحّلة حتى ", "Posted ledger as of ") + isolate(card.str("as_of")))
                            state.history?.let { turn ->
                                Text(if (turn.payment == "none") tr("لا توجد دفعات مرحّلة بهذه العملة.", "No posted payment in this currency.")
                                    else tr("آخر دفعة مرحّلة", "Last posted payment") + " · " + isolate(turn.payment))
                                if ("customers.statement" in state.statements.metrics) {
                                    if (turn.code == null) Text(tr("أدخل رمز الزبون لعرض الكشف.", "Enter the customer code to view a statement."))
                                    CustomerHistoryPanel(lang, enabled, false) { action ->
                                        run { previousCustomerMonth(turn, action == HistoryAction.CORRECT) }
                                    }
                                }
                            }
                        }
                        kind == "receipt" && card != null -> {
                            Text(tr("إيصال البيع الأصلي", "Original sale receipt"), style = MaterialTheme.typography.titleLarge)
                            when (state.documentStatus) {
                                DocumentStatus.Reversed -> Text(tr("عُكس سند القبض لاحقًا. راجع رصيد الزبون قبل أي قبض جديد.",
                                    "The payment was later reversed. Check the customer’s balance before collecting again."),
                                    style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                                DocumentStatus.Posted -> Text(tr("سند القبض مرحّل", "Payment posted"))
                                null -> Unit
                            }
                            Text(tr("الفاتورة ", "Invoice ") + isolate(card.str("invoice_number")))
                            Text(tr("سند القبض ", "Receipt ") + isolate(card.str("payment_receipt_number")))
                            Text(tr("وقت الترحيل الأصلي ", "Originally posted at ") + isolate(card.str("posted_at")))
                            Text(tr("المجموع ", "Total ") + card.money("total"))
                            Text(tr("المقبوض عند البيع ", "Received at sale ") + card.money("cash_received"))
                            Text(tr("المتبقي عند البيع ", "Due at sale ") + card.money("due"))
                        }
                        card == null && state.canReload -> {
                            Button(onClick = { run { open() } }, enabled = enabled) {
                                Text(tr("حاول مرة ثانية", "Try again"))
                            }
                        }
                        state.uncertainSwitch && card != null -> {
                            Text(tr("لم نتأكد من تحويل البيع. لا تكرّر البيع.", "Switch unconfirmed. Do not enter another sale."))
                            Button(onClick = { run { switchToCredit(card) } }, enabled = enabled) {
                                Text(tr("التحقّق من نفس الطلب", "Check the same request"))
                            }
                        }
                        card != null -> {
                            if (state.stale) {
                                Button(onClick = { run { revise(card, mapOf("kind" to "refresh")) } }, enabled = enabled) {
                                    Text(tr("تحديث المراجعة", "Refresh review"))
                                }
                            } else if (terms != null) {
                                SaleReview(lang, card, enabled, run, editing, state.canSwitch, correction) { correction = it }
                            } else {
                                Text(when (card.str("field")) {
                                    "customer" -> tr("أي زبون؟", "Which customer?")
                                    "unit" -> tr("أي وحدة؟", "Which unit?")
                                    "warehouse" -> tr("أي مستودع؟", "Which warehouse?")
                                    "cash_account" -> tr("أي صندوق؟", "Which cash account?")
                                    else -> tr("أي صنف؟", "Which product?")
                                })
                                val options = card.rows("options")
                                val captions = saleCaptions(options.map { it.str("label") }, card.str("field"), LocalSaleCodes.current)
                                if (captions.any { !it.selectable }) {
                                    Text(tr("تعذر تمييز الخيارات. ألغِ الطلب وأدخل رمزًا فريدًا.",
                                        "Some choices look alike. Cancel and enter a unique code."))
                                }
                                for ((index, option) in options.withIndex()) {
                                    val caption = captions[index]
                                    val selectable = enabled && caption.selectable
                                    Surface(onClick = { run { revise(card, option.pick("choice_ref") + ("kind" to "choose")) } },
                                        enabled = selectable, shape = MaterialTheme.shapes.medium,
                                        color = if (selectable) MaterialTheme.colorScheme.secondaryContainer
                                            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                                        contentColor = if (selectable) MaterialTheme.colorScheme.onSecondaryContainer
                                            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                            .semantics { role = androidx.compose.ui.semantics.Role.Button }) {
                                        Text(caption.text, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium,
                                            softWrap = true, maxLines = Int.MAX_VALUE)
                                    }
                                }
                            }
                            TextButton(onClick = {
                                if (editing.value == "correction") message = correction
                                run { cancel(card) }
                            }, enabled = enabled) { Text(tr("إلغاء", "Cancel")) }
                        }
                    }
                    if (card != null && (profileCard || kind == "work_receipt" || kind == "answer" || kind == "receipt" ||
                            (kind == "status" && card.str("state") in listOf("rejected", "cancelled")))) {
                        Button(onClick = { hint = null; message = ""; run { done() } }, enabled = enabled) {
                            Text(if (kind == "transcript") tr("أعد التسجيل أو اكتب طلبك", "Record again or type instead")
                                else tr("طلب جديد", "New request"))
                        }
                    }
                    if (state.pending && state.canWithdrawWhilePending) {
                        val choices = state.withdrawals
                        if (choices == null) {
                            TextButton(onClick = { run { loadWithdrawals() } }, enabled = enabled) {
                                Text(tr("مراجعة الأذونات السابقة", "Review previous permissions"))
                            }
                        } else if (choices.isEmpty()) {
                            Text(tr("لا توجد أذونات متاحة للسحب.", "No permissions available to withdraw."))
                        } else {
                            for (item in choices) WithdrawPermission(lang, item, enabled, run)
                        }
                    }
                    if (compact) approval()
                }
            }
            if (!compact) approval()
        }
    }
}

@Composable
private fun SaleReview(lang: AppLanguage, card: Json, enabled: Boolean, run: RunTask, editing: MutableState<String?>,
    canSwitch: Boolean, correction: String, update: (String) -> Unit) = with(lang) {
    val terms = card.obj("terms")
    val currency = terms.str("currency")
    Text(tr("فاتورة بيع · بانتظار اعتمادك", "Sale · Awaiting approval"), style = MaterialTheme.typography.titleLarge)
    if (card.require("revision").asInt() > 1) {
        Text(tr("مراجعة محدّثة رقم ", "Updated review #") + card.require("revision").asInt())
    }
    val changes = card.strings("changes").map {
        when (it) {
            "unit_price" -> tr("سعر الوحدة", "Unit price")
            "quantity" -> tr("الكمية", "Quantity")
            "cash_received" -> tr("المقبوض", "Cash received")
            "tax" -> tr("الضريبة", "Tax")
            "total" -> tr("المجموع", "Total")
            "due" -> tr("المتبقي", "Amount due")
            "source" -> tr("مصدر السعر", "Price source")
            "availability" -> tr("المتوفر", "Availability")
            "authority" -> tr("الصلاحية", "Permission")
            else -> tr("شروط البيع", "Sale terms")
        }
    }
    if (changes.isNotEmpty()) Text(tr("تغيّر ", "Changed · ") + changes.joinToString(tr("، ", ", ")))
    Text(terms.label("customer") + " · " + isolate(terms.str("business_date")))
    SaleReference(terms.obj("customer").str("id"), customer = true)
    Text(terms.label("warehouse") + " · " + terms.label("cash_account"))
    for (line in terms.rows("lines")) {
        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(line.label("product") + " · " + line.label("unit"), style = MaterialTheme.typography.titleMedium)
                SaleReference(line.obj("product").str("id"))
                Text(isolate(line.str("quantity") + " × " + line.str("unit_price") + " " + currency))
                if (line.dec("tax_rate").signum() != 0) {
                    Text((if (line.require("tax_inclusive").asBoolean()) tr("شامل الضريبة ", "Tax included ") else tr("الضريبة المضافة ", "Tax added ")) +
                        isolate(line.str("tax_rate") + "% · " + line.str("tax")))
                }
                Text(tr("إجمالي الصنف ", "Line total ") + isolate(line.str("line_total") + " " + currency))
                for (source in listOfNotNull(line["offer"]?.asObject(), line.obj("basis"))) {
                    val prior = source["source"]?.asObject() ?: continue
                    Text(tr("آخر سعر ", "Previous price ") + prior.money("unit_price") + " · " +
                        isolate(prior.str("prior_quantity")) + " " + prior.str("unit_label") + " · " +
                        isolate(prior.str("source_number") + " · " + prior.str("source_date")))
                    if (source["choice_ref"] != null) {
                        FilledTonalButton(onClick = { run { revise(card, source.pick("choice_ref") + ("kind" to "choose")) } },
                            enabled = enabled && editing.value == null) { Text(tr("استخدم آخر سعر", "Use previous price")) }
                    } else Text(tr("تم اختيار السعر السابق", "Previous price selected"))
                }
                EditDecimal(lang, tr("الكمية", "Quantity"), "quantity", line, enabled, card, run, editing)
                EditDecimal(lang, tr("سعر الوحدة", "Unit price"), "unit_price", line, enabled, card, run, editing)
            }
        }
    }
    Text(tr("الضريبة ", "Tax ") + terms.money("tax"))
    EditDecimal(lang, tr("المقبوض نقدًا", "Cash received"), "cash_received", terms, enabled, card, run, editing)
    if (editing.value == "correction") {
        TraderField(correction, { if (it.length <= 256) update(it) }, Modifier.fillMaxWidth(),
            label = { Text(tr("ما الذي تغيّر؟", "What changed?")) }, enabled = enabled)
        val missing = remember(correction) { missingFact(correction) }
        val change = remember(card, correction) { saleCorrection(card, correction) }
        if (canSwitch && missing in setOf(MissingFact.NoCollection, MissingFact.Credit)) {
            Text(tr("سيُلغى اعتماد البيع النقدي السابق. راجع المسودة أولًا ثم اعتمد حفظها والبيع الآجل كلًا على حدة.",
                "This retires the cash review. Saving the draft and posting on credit each need separate approval."))
            Button(onClick = { run { switchToCredit(card) } }, enabled = enabled) {
                Text(tr("تحويل إلى مسودة بيع آجل", "Switch to unpaid draft"))
            }
        } else if (change != null) {
            Button(onClick = { run { revise(card, change) } }, enabled = enabled) {
                Text(tr("تحديث المراجعة", "Update review"))
            }
        } else {
            Text(missing?.hint(lang, reviewing = true) ?: tr(
                "اكتب مثلًا «قبضت ٨٠٫٥٠» أو ارجع للمراجعة لتعديل الكمية أو السعر.",
                "Try “Cash received 80.50” or return to review to edit quantity or price."))
            if (missing == MissingFact.ExactCash) {
                TextButton(onClick = { editing.value = "cash_received" }, enabled = enabled) {
                    Text(tr("تعديل المقبوض نقدًا", "Edit cash received"))
                }
            }
        }
        TextButton(onClick = { update(""); editing.value = null }, enabled = enabled) {
            Text(tr("تجاهل التصحيح والعودة للمراجعة", "Discard correction and return to review"))
        }
    } else if (editing.value == null) {
        TextButton(onClick = { editing.value = "correction" }, enabled = enabled) {
            Text(tr("تصحيح الطلب", "Correct request"))
        }
    }
}

@Composable
private fun EditDecimal(lang: AppLanguage, label: String, field: String, source: Json, enabled: Boolean, card: Json, run: RunTask, editing: MutableState<String?>) {
    val id = field + source["line_ref"]?.asString().orEmpty()
    var input by remember { mutableStateOf(source.str(field)) }
    if (editing.value != id) {
        TextButton(onClick = { editing.value = id }, enabled = enabled && editing.value == null) {
            Text("$label · " + isolate(source.str(field)) + lang.tr(" · تعديل", " · Edit"))
        }
        return
    }
    val amount = if (field == "cash_received") partialPayment(input, source.str("total"))
        else normalizeAmount(input, field == "quantity")
    val error = if (amount != null) null else when (field) {
        "cash_received" -> lang.tr("أدخل مبلغًا أكبر من صفر وأقل من ", "Enter an amount above zero and below ") + source.money("total")
        "quantity" -> lang.tr("أدخل كمية موجبة بما لا يزيد عن ٦ منازل عشرية.", "Enter a positive quantity with up to six decimal places.")
        else -> lang.tr("أدخل سعرًا بمنزلتين عشريتين كحد أقصى.", "Enter a price with up to two decimal places.")
    }
    TraderField(input, { if (it.length <= 22) input = it }, Modifier.fillMaxWidth(), enabled = enabled,
        label = { Text(label) }, singleLine = true, isError = error != null, errorDescription = error,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
    if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
    Button(onClick = {
        val change = mapOf("kind" to "set_$field", field to checkNotNull(amount)) +
            if (field == "cash_received") emptyMap() else source.pick("line_ref")
        run { revise(card, change) }
    }, enabled = enabled && amount != null) { Text(lang.tr("تحديث المراجعة", "Update review")) }
    TextButton(onClick = { editing.value = null; input = source.str(field) }) { Text(lang.tr("تراجع", "Discard edit")) }
}

internal fun partialPayment(input: String, total: String): String? =
    normalizeAmount(input, false)?.takeIf {
        val paid = it.toBigDecimal()
        paid.signum() > 0 && paid < total.toBigDecimal()
    }

internal fun normalizeAmount(input: String, quantity: Boolean): String? {
    val normalized = input.trim().map {
        when (it) {
            in '٠'..'٩' -> '0' + (it - '٠')
            in '۰'..'۹' -> '0' + (it - '۰')
            '٫' -> '.'
            else -> it
        }
    }.joinToString("")
    if (!Regex("[0-9]{1,14}(\\.[0-9]{1,6})?").matches(normalized)) return null
    val amount = normalized.toBigDecimal()
    if (quantity) return amount.takeIf { it.signum() > 0 }?.toPlainString()
    return amount.takeIf { it.scale() <= 2 }?.setScale(2)?.toPlainString()
}
