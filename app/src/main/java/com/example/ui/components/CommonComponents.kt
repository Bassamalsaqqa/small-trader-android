package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PointOfSale
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Store
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.PointOfSale
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.AppLanguage
import com.example.model.BluetoothPrinterDevice
import com.example.model.PrinterStatus
import com.example.model.Product
import com.example.model.TraderScreen
import com.example.model.WesternFormatters
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.TraderTheme
import com.example.viewmodel.TraderUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmallTraderTopBar(
    state: TraderUiState,
    onNavigateBack: () -> Unit,
    onNavigateTo: (TraderScreen) -> Unit,
    onToggleLanguage: () -> Unit
) {
    val lang = state.language
    var accountOpen by remember { mutableStateOf(false) }

    // Initials for avatar button (e.g. "أك" or initials from user session name)
    val initials = remember(state.currentSession.name) {
        val parts = state.currentSession.name.trim().split(" ").filter { it.isNotBlank() }
        when {
            parts.size >= 2 -> "${parts[0].first()}${parts[1].first()}"
            parts.isNotEmpty() && parts[0].length >= 2 -> parts[0].take(2)
            parts.isNotEmpty() -> parts[0].take(1)
            else -> "—"
        }
    }

    Surface(
        color = TraderTheme.palette.nav,
        contentColor = TraderTheme.palette.navText,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("small_trader_top_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(TopAppBarDefaults.windowInsets)
                .padding(horizontal = 8.dp, vertical = if (state.currentScreen == TraderScreen.NEW_SALE) 0.dp else 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Navigation Icon: Back button when not root destination
            if (!state.isRootDestination) {
                IconButton(
                    onClick = onNavigateBack,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("top_bar_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = lang.tr("رجوع", "Back"),
                        tint = TraderTheme.palette.navText,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            // Header / Title / Identity Area (Flexible weight, adaptive height, no clipping at font2 360dp)
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (state.currentScreen == TraderScreen.HOME) {
                    Column(
                        modifier = Modifier.weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(1.dp)
                    ) {
                        Text(
                            text = state.businessInfo.name(lang),
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 16.sp
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = state.currentSession.name,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                            color = TraderTheme.palette.navHeading,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier.weight(1f, fill = false),
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = lang.tr(
                                when (state.currentScreen) {
                                    TraderScreen.PEOPLE -> "الحسابات"
                                    TraderScreen.PURCHASES -> "المشتريات"
                                    TraderScreen.NEW_SALE -> "بيع جديد"
                                    TraderScreen.INVOICES_HISTORY -> "المبيعات"
                                    TraderScreen.PRODUCTS_CATALOG -> "المخزون"
                                    TraderScreen.CASH_PAYMENT -> "الدفع"
                                    TraderScreen.INVOICE_REVIEW -> "مراجعة البيع"
                                    TraderScreen.CUSTOMERS -> "الزبائن"
                                    TraderScreen.CUSTOMER_DETAIL -> "حساب الزبون"
                                    TraderScreen.SUPPLIERS -> "الموردون"
                                    TraderScreen.SUPPLIER_DETAIL -> "حساب المورد"
                                    TraderScreen.EXPENSES -> "المصاريف"
                                    TraderScreen.FINANCIAL_REPORTS -> "التقارير والصندوق"
                                    TraderScreen.USER_PROFILE -> "حسابي"
                                    TraderScreen.BUSINESS_SETTINGS -> "إعدادات المتجر"
                                    TraderScreen.PRODUCT_DETAIL -> "تفاصيل الصنف"
                                    TraderScreen.RECEIPT -> "إيصال البيع"
                                    else -> "التاجر الصغير"
                                },
                                when (state.currentScreen) {
                                    TraderScreen.PEOPLE -> "Accounts"
                                    TraderScreen.PURCHASES -> "Purchases"
                                    TraderScreen.NEW_SALE -> "New Sale"
                                    TraderScreen.INVOICES_HISTORY -> "Sales"
                                    TraderScreen.PRODUCTS_CATALOG -> "Inventory"
                                    TraderScreen.CASH_PAYMENT -> "Payment"
                                    TraderScreen.INVOICE_REVIEW -> "Sale Review"
                                    TraderScreen.CUSTOMERS -> "Customers"
                                    TraderScreen.CUSTOMER_DETAIL -> "Customer Account"
                                    TraderScreen.SUPPLIERS -> "Suppliers"
                                    TraderScreen.SUPPLIER_DETAIL -> "Supplier Account"
                                    TraderScreen.EXPENSES -> "Expenses"
                                    TraderScreen.FINANCIAL_REPORTS -> "Reports & Cash"
                                    TraderScreen.USER_PROFILE -> "My account"
                                    TraderScreen.BUSINESS_SETTINGS -> "Settings"
                                    TraderScreen.PRODUCT_DETAIL -> "Product Detail"
                                    TraderScreen.RECEIPT -> "Receipt"
                                    else -> "Small Trader"
                                }
                            ),
                            style = if (state.currentScreen == TraderScreen.NEW_SALE)
                                MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                            else MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            maxLines = if (state.currentScreen == TraderScreen.NEW_SALE) 1 else 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Actions Area: Language Toggle (>= 48dp) + Accessible Avatar (>= 48dp)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (!state.isScopeInvalidated && com.example.ui.assistant.LocalAssistant.current != null) {
                    val party = when (state.currentScreen) {
                        TraderScreen.CUSTOMER_DETAIL -> state.selectedCustomerForDetail?.let {
                            com.example.ui.assistant.PartyHint(it.id, it.name(lang), false)
                        }
                        TraderScreen.SUPPLIER_DETAIL -> state.selectedSupplierForDetail?.let {
                            com.example.ui.assistant.PartyHint(it.id, it.name(lang), true)
                        }
                        else -> null
                    }
                    com.example.ui.assistant.AssistantButton(lang, state.isDarkTheme, party)
                }
                // ALWAYS easily reachable >=48dp AR/EN language button invoking existing onToggleLanguage
                Surface(
                    onClick = onToggleLanguage,
                    shape = RoundedCornerShape(12.dp),
                    color = TraderTheme.palette.navHover,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .widthIn(min = 48.dp)
                        .semantics {
                            contentDescription = lang.tr(
                                "تبديل لغة الواجهة إلى الإنجليزية",
                                "Switch interface language to Arabic"
                            )
                        }
                        .testTag("top_bar_language_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = if (lang == AppLanguage.AR) "EN" else "عربي",
                            modifier = Modifier.padding(horizontal = 6.dp)
                                .padding(bottom = if (lang == AppLanguage.EN) 4.dp else 0.dp)
                                .width(IntrinsicSize.Max),
                            maxLines = 1,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = TraderTheme.palette.navText,
                                fontSize = 12.sp,
                                lineHeight = 16.sp
                            )
                        )
                    }
                }

                // Accessible Avatar button
                Surface(
                    onClick = { accountOpen = true },
                    shape = CircleShape,
                    color = TraderTheme.palette.navHover,
                    modifier = Modifier
                        .size(48.dp)
                        .semantics {
                            contentDescription = lang.tr("الحساب والإعدادات", "Account and settings")
                        }
                        .testTag("top_bar_account_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = initials,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = TraderTheme.palette.navText,
                                fontSize = 13.sp
                            )
                        )
                    }
                }
            }
        }
    }

    if (accountOpen) {
        AccountBottomSheet(
            state = state,
            onDismissRequest = { accountOpen = false },
            onNavigateTo = { destination ->
                accountOpen = false
                onNavigateTo(destination)
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountBottomSheet(
    state: TraderUiState,
    onDismissRequest: () -> Unit,
    onNavigateTo: (TraderScreen) -> Unit
) {
    val lang = state.language
    val session = state.currentSession
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("account_bottom_sheet")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).testTag("account_sheet_identity_card")) {
                    if (state.isScopeInvalidated) {
                        Text(lang.tr("يرجى تسجيل الدخول مجدداً.", "Please sign in again."))
                    } else {
                        Text(
                            session.name.ifBlank { lang.tr("حسابي", "My account") },
                            style = MaterialTheme.typography.titleLarge
                        )
                        val store = state.businessInfo.name(lang)
                        if (store.isNotBlank()) {
                            Text(store, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (session.isDemoSession) {
                            Text(session.role.label(lang), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                IconButton(
                    onClick = onDismissRequest,
                    modifier = Modifier.size(48.dp).testTag("account_sheet_close_button")
                ) {
                    Icon(Icons.Default.Close, lang.tr("إغلاق", "Close"))
                }
            }
            if (!state.isScopeInvalidated) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                AccountNavigationRow(
                    Icons.Default.AccountCircle, lang.tr("حسابي", "My account"), "account_sheet_profile_row"
                ) { onNavigateTo(TraderScreen.USER_PROFILE) }
                val assistant = com.example.ui.assistant.LocalAssistant.current
                if (assistant != null && !session.isDemoSession) {
                    AccountNavigationRow(
                        Icons.Default.Chat, lang.tr("مساعد التاجر", "Merchant assistant"), "account_sheet_assistant_row"
                    ) { onDismissRequest(); assistant(lang, state.isDarkTheme, null) }
                }
                AccountNavigationRow(
                    Icons.Default.Settings, lang.tr("إعدادات المتجر", "Store settings"), "account_sheet_settings_row"
                ) { onNavigateTo(TraderScreen.BUSINESS_SETTINGS) }
                if (session.canViewReports()) {
                    AccountNavigationRow(
                        Icons.Default.PointOfSale, lang.tr("التقارير وجرد الصندوق", "Reports and cash count"),
                        "account_sheet_reports_row"
                    ) { onNavigateTo(TraderScreen.FINANCIAL_REPORTS) }
                }
                if (session.canManageExpenses()) {
                    AccountNavigationRow(
                        Icons.Default.AccountBalanceWallet, lang.tr("المصاريف", "Expenses"), "account_sheet_expenses_row"
                    ) { onNavigateTo(TraderScreen.EXPENSES) }
                }
            }
        }
    }
}

@Composable
private fun AccountNavigationRow(icon: ImageVector, title: String, testTag: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        color = Color.Transparent,
        modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).testTag(testTag)
    ) {
        Row(
            Modifier.padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Icon(
                Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp)
            )
        }
    }
}

/**
 * Stitch ST-01 Root Bottom Navigation Bar.
 *
 * Implements 5 physical slots in strict Right-to-Left order:
 * Slot 1: الرئيسية (Home)
 * Slot 2: المبيعات (Sales Ledger / Register)
 * Slot 3: [+] Modal Quick Action Trigger (Center elevated circular action)
 * Slot 4: المخزون (Inventory / Catalog)
 * Slot 5: الحسابات (Accounts / People & Debts)
 *
 * Enforces >= 48dp touch targets, TalkBack accessibility bounds, shared label sizing,
 * and 2x font scale resilience.
 */
@Composable
fun SmallTraderBottomBar(
    state: TraderUiState,
    onSelectScreen: (TraderScreen) -> Unit,
    onOpenQuickActions: () -> Unit = {}
) {
    val lang = state.language
    val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    val navBarHeight = when {
        fontScale >= 1.6f -> 96.dp
        fontScale >= 1.3f -> 88.dp
        else -> 80.dp
    }

    Surface(
        color = TraderTheme.palette.nav,
        shadowElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
    ) {
        androidx.compose.foundation.layout.BoxWithConstraints(
            Modifier.fillMaxWidth().wrapContentWidth().widthIn(max = 600.dp).fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars)
        ) {
            val density = androidx.compose.ui.platform.LocalDensity.current
            val measurer = androidx.compose.ui.text.rememberTextMeasurer()
            val labelStyle = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, lineHeight = 16.sp)
            val labels = listOf(lang.tr("رئيسية", "Home"), lang.tr("مبيعات", "Sales"),
                lang.tr("مخزون", "Stock"), lang.tr("حسابات", "People"))
            val widest = labels.maxOf { measurer.measure(it, style = labelStyle, softWrap = false).size.width }
            val available = with(density) { ((maxWidth - 48.dp) / 4 - 9.dp).toPx() }
            val sharedStyle = labelStyle.copy(fontSize = 12.sp * (available / widest).coerceIn(0.75f, 1f))
            Row(
                modifier = Modifier.fillMaxWidth()
                    .heightIn(min = navBarHeight)
                    .height(IntrinsicSize.Min)
                    .selectableGroup(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Slot 1: رئيسية (Home)
                val isHomeSelected = state.currentScreen == TraderScreen.HOME
                SmallTraderNavSlot(
                    selected = isHomeSelected,
                    onClick = { onSelectScreen(TraderScreen.HOME) },
                    icon = Icons.Default.Home,
                    label = labels[0],
                    labelStyle = sharedStyle,
                    contentDescription = lang.tr("الرئيسية", "Home"),
                    tabTestTag = "nav_home_tab",
                    labelTestTag = "nav_home_label",
                    modifier = Modifier.weight(1f)
                )

                // Slot 2: مبيعات (Sales / Invoices)
                val isSalesSelected = state.currentScreen == TraderScreen.INVOICES_HISTORY
                SmallTraderNavSlot(
                    selected = isSalesSelected,
                    onClick = { onSelectScreen(TraderScreen.INVOICES_HISTORY) },
                    icon = Icons.AutoMirrored.Filled.ReceiptLong,
                    label = labels[1],
                    labelStyle = sharedStyle,
                    contentDescription = lang.tr("المبيعات", "Sales"),
                    tabTestTag = "nav_invoices_tab",
                    labelTestTag = "nav_invoices_label",
                    modifier = Modifier.weight(1f)
                )

                // Slot 3: Quick Action [+] Center Elevated Button (Stitch ST-01 / ST-03)
                Box(
                    modifier = Modifier
                        .width(48.dp)
                        .padding(vertical = 6.dp)
                .fillMaxHeight()
                        .testTag("nav_quick_add_container"),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        onClick = onOpenQuickActions,
                        shape = CircleShape,
                        color = TraderTheme.palette.navSelected,
                        shadowElevation = 0.dp,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("nav_quick_add")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = lang.tr("إجراء سريع جديد", "Quick action"),
                                tint = TraderTheme.palette.onNavSelected,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                }

                // Slot 4: مخزون (Inventory / Stock)
                val isInventorySelected = state.currentScreen == TraderScreen.PRODUCTS_CATALOG
                SmallTraderNavSlot(
                    selected = isInventorySelected,
                    onClick = { onSelectScreen(TraderScreen.PRODUCTS_CATALOG) },
                    icon = Icons.Default.Inventory2,
                    label = labels[2],
                    labelStyle = sharedStyle,
                    contentDescription = lang.tr("المخزون", "Inventory"),
                    tabTestTag = "nav_inventory_tab",
                    labelTestTag = "nav_inventory_label",
                    modifier = Modifier.weight(1f)
                )

                // Slot 5: حسابات (Accounts / People)
                val isPeopleSelected = state.currentScreen == TraderScreen.PEOPLE || state.currentScreen == TraderScreen.PURCHASES
                SmallTraderNavSlot(
                    selected = isPeopleSelected,
                    onClick = { onSelectScreen(TraderScreen.PEOPLE) },
                    icon = Icons.Default.People,
                    label = labels[3],
                    labelStyle = sharedStyle,
                    contentDescription = lang.tr("الحسابات", "People"),
                    tabTestTag = "nav_people_tab",
                    labelTestTag = "nav_people_label",
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun SmallTraderNavSlot(
    selected: Boolean,
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    labelStyle: androidx.compose.ui.text.TextStyle,
    contentDescription: String,
    tabTestTag: String,
    labelTestTag: String,
    modifier: Modifier = Modifier
) {
    val selectedColor = TraderTheme.palette.brandMark
    val unselectedColor = TraderTheme.palette.navText
    val color = if (selected) selectedColor else unselectedColor

    Surface(
        onClick = onClick,
        color = if (selected) TraderTheme.palette.navHover else androidx.compose.ui.graphics.Color.Transparent,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .padding(vertical = 6.dp)
            .fillMaxHeight()
            .testTag(tabTestTag)
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
                this.selected = selected
                this.role = androidx.compose.ui.semantics.Role.Tab
            }
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 4.dp, vertical = 4.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier.size(24.dp)
                )
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = label,
                style = labelStyle,
                color = color,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().testTag(labelTestTag)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SimulatedBarcodeScannerSheet(
    state: TraderUiState,
    onDismiss: () -> Unit,
    onScanProduct: (Product) -> Unit,
    onScanRandom: () -> Unit,
    onToggleFlashlight: () -> Unit = {},
    onManualInputChange: (String) -> Unit,
    onSubmitManual: () -> Unit
) {
    val lang = state.language
    val financial = TraderTheme.financial
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val basketLines = lang.basketLineCount(state.basket.size)
    val linesByProduct = remember(state.basket) { state.basket.groupBy { it.product.id } }
    val basketSubtotal = state.basketPreview(state.basketSubtotalExact, state.basket.pendingAmount())
    val bannerText = if (lang == AppLanguage.AR) state.lastScannedBannerAr else state.lastScannedBannerEn

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header: Truthful simulation disclosure
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.QrCodeScanner,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = lang.tr("إدخال الباركود", "Barcode Entry"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (state.currentSession.isDemoSession) Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            text = lang.tr("وضع المحاكاة", "Simulation"),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = lang.tr("إغلاق", "Close"),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // 1. Direct Manual Barcode Entry Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TraderField(
                    value = state.manualBarcodeInput,
                    onValueChange = onManualInputChange,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("manual_barcode_input"),
                    singleLine = true,
                    label = { Text(lang.tr("الباركود", "Barcode")) },
                    placeholder = {
                        Text(
                            text = if (!state.currentSession.isDemoSession) lang.tr("الباركود الكامل", "Full barcode") else lang.tr(
                                "رقم الباركود أو آخر 4 أرقام (مثال: 1014)",
                                "Full barcode or last 4 digits (e.g. 1014)"
                            ),
                            style = MaterialTheme.typography.bodySmall
                        )
                    },
                    trailingIcon = {
                        if (state.manualBarcodeInput.isNotEmpty()) {
                            IconButton(onClick = { onManualInputChange("") }) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = lang.tr("مسح", "Clear"),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = MonoFontFamily,
                        fontWeight = FontWeight.SemiBold
                    ),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (state.currentSession.isDemoSession) KeyboardType.Number else KeyboardType.Text,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { onSubmitManual() })
                )
                StitchPrimaryButton(
                    onClick = onSubmitManual,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .heightIn(min = 54.dp)
                        .testTag("submit_manual_barcode_button")
                ) {
                    Text(
                        text = lang.tr("إدخال", "Add"),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // 2. Live Feedback & Basket Summary Strip (handles successive scans, unknown codes, and stock caps)
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = when {
                    bannerText != null && state.isBannerError -> MaterialTheme.colorScheme.errorContainer
                    bannerText != null -> financial.incomeContainer
                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                },
                border = BorderStroke(
                    width = 1.dp,
                    color = when {
                        bannerText != null && state.isBannerError -> MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
                        bannerText != null -> financial.income.copy(alpha = 0.35f)
                        else -> MaterialTheme.colorScheme.outlineVariant
                    }
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("scanner_feedback_banner")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = bannerText ?: lang.tr(
                                "السلة الحالية: $basketLines ($basketSubtotal)",
                                "Current basket: $basketLines ($basketSubtotal)"
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = when {
                                bannerText != null && state.isBannerError -> MaterialTheme.colorScheme.error
                                bannerText != null -> financial.income
                                else -> MaterialTheme.colorScheme.onSurface
                            },
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (bannerText != null) {
                            Text(
                                text = lang.tr(
                                    "إجمالي السلة: $basketLines • $basketSubtotal",
                                    "Basket total: $basketLines • $basketSubtotal"
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (state.currentSession.isDemoSession) StitchTonalButton(
                        onClick = onScanRandom,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("scan_random_product_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.QrCodeScanner,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = lang.tr("مسح عشوائي", "Random Scan"),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // 3. Catalog Barcodes for Fast Successive Taps
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = lang.tr("اضغط على الصنف لإضافته", "Tap a product to add it"),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (state.scanCountSession > 0) {
                    Text(
                        text = lang.tr(
                            "عمليات المسح: ${WesternFormatters.formatInt(state.scanCountSession)}",
                            "Scans: ${WesternFormatters.formatInt(state.scanCountSession)}"
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 160.dp, max = 250.dp)
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(state.products, key = { it.id }) { product ->
                        val selectedLines = linesByProduct[product.id].orEmpty()
                        val avail = state.scopedAvailabilityFor(product)
                        val unitConv = product.conversionToBaseExact.takeIf { it > java.math.BigDecimal.ZERO } ?: java.math.BigDecimal.ONE
                        val baseDemand = state.basketBaseDemandExact(product.id)
                        val remainingBase = avail.availableQuantityExact.subtract(baseDemand)
                        val isOutOfStock = avail.isStockTracked && avail.availableQuantityExact <= java.math.BigDecimal.ZERO
                        val isMaxStock = avail.isStockTracked &&
                            avail.availableQuantityExact > java.math.BigDecimal.ZERO &&
                            (remainingBase <= java.math.BigDecimal.ZERO || (unitConv.compareTo(java.math.BigDecimal.ONE) != 0 && remainingBase < unitConv))

                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        if (selectedLines.isNotEmpty()) {
                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                                        } else {
                                            Color.Transparent
                                        }
                                    )
                                    .clickable(enabled = !isOutOfStock && !isMaxStock) { onScanProduct(product) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                                    .testTag("scanner_preset_${product.id}"),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = product.name(lang),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = if (selectedLines.isNotEmpty()) FontWeight.Bold else FontWeight.SemiBold,
                                        color = if (isOutOfStock) {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = product.barcode,
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        val unitLabel = product.unit(lang).trim()
                                        if (unitLabel.isNotEmpty()) {
                                            Text(
                                                text = "• $unitLabel",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Text(
                                            text = when {
                                                !avail.isStockTracked -> lang.tr("• مادة حرة", "• Custom")
                                                isOutOfStock -> lang.tr("• نفد المخزون", "• Out of stock")
                                                isMaxStock -> lang.tr(
                                                    "• الحد الأقصى (${WesternFormatters.formatQuantity(avail.availableQuantityExact)})",
                                                    "• Max (${WesternFormatters.formatQuantity(avail.availableQuantityExact)})"
                                                )
                                                else -> lang.tr(
                                                    "• متاح ${WesternFormatters.formatQuantity(avail.availableQuantityExact)}",
                                                    "• Avail ${WesternFormatters.formatQuantity(avail.availableQuantityExact)}"
                                                )
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = if (isOutOfStock || isMaxStock) FontWeight.SemiBold else FontWeight.Normal,
                                            color = when {
                                                isOutOfStock -> MaterialTheme.colorScheme.error
                                                isMaxStock -> financial.warning
                                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    }
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (selectedLines.isNotEmpty()) {
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = MaterialTheme.colorScheme.primary
                                        ) {
                                            Text(
                                                text = selectedLines.basketSummary(lang),
                                                style = MaterialTheme.typography.labelMedium.copy(
                                                    fontFamily = MonoFontFamily,
                                                    fontWeight = FontWeight.Bold
                                                ),
                                                color = MaterialTheme.colorScheme.onPrimary,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                        }
                                    }

                                    Text(
                                        text = StitchBidiUtils.formatHumanMoney2dp(product.priceExact, state.businessInfo.defaultCurrency, lang),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isOutOfStock) {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                }
                            }
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BluetoothPrinterModalSheet(
    state: TraderUiState,
    onDismiss: () -> Unit,
    onScanPrinters: () -> Unit,
    onConnectPrinter: (BluetoothPrinterDevice) -> Unit,
    onDisconnectPrinter: () -> Unit,
    onSelectPaperWidth: (Int) -> Unit,
    onTestPrint: () -> Unit
) {
    val lang = state.language
    val financial = TraderTheme.financial
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("printer_modal_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Print,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = lang.tr("إعدادات الطباعة الحرارية", "Thermal Print Settings"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = lang.tr("محاكاة", "Simulation"),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = lang.tr("إغلاق", "Close"),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Current Status Callout (Ready / Disconnected / Error)
            val isError = state.printerStatus == PrinterStatus.ERROR
            val isReady = state.connectedPrinter != null && state.connectedPrinter.isPaired
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = when {
                    isError -> MaterialTheme.colorScheme.errorContainer
                    isReady -> financial.incomeContainer
                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                },
                border = BorderStroke(
                    width = 1.dp,
                    color = when {
                        isError -> MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                        isReady -> financial.income.copy(alpha = 0.35f)
                        else -> MaterialTheme.colorScheme.outlineVariant
                    }
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("printer_sheet_status_banner")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (lang == AppLanguage.AR) state.printProgressStepAr else state.printProgressStepEn,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = when {
                            isError -> MaterialTheme.colorScheme.error
                            isReady -> financial.income
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.weight(1f)
                    )
                    if (state.connectedPrinter != null) {
                        TextButton(
                            onClick = onDisconnectPrinter,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("disconnect_printer_button")
                        ) {
                            Text(
                                text = lang.tr("فصل", "Disconnect"),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // Paper width selector (58mm vs 80mm)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = lang.tr("عرض ورق المعاينة الحراري:", "Preview Paper Width:"),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TraderFilter(
                        selected = state.receiptPaperWidthMm == 58,
                        onClick = { onSelectPaperWidth(58) },
                        label = {
                            Text(
                                text = lang.tr("58mm (قياس قياسي)", "58mm (Standard Roll)"),
                                fontFamily = MonoFontFamily
                            )
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("paper_width_58_chip")
                    )
                    TraderFilter(
                        selected = state.receiptPaperWidthMm == 80,
                        onClick = { onSelectPaperWidth(80) },
                        label = {
                            Text(
                                text = lang.tr("80mm (قياس عريض)", "80mm (Wide Roll)"),
                                fontFamily = MonoFontFamily
                            )
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("paper_width_80_chip")
                    )
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = lang.tr("أجهزة الطابعات المحاكاة", "Simulated Printer Devices"),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                TextButton(
                    onClick = onScanPrinters,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("scan_printers_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(lang.tr("تحديث القائمة", "Refresh List"))
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                state.availablePrinters.forEach { device ->
                    val isSelected = state.connectedPrinter?.id == device.id
                    val isOfflineDevice = !device.isPaired
                    Card(
                        onClick = {
                            if (isSelected) onDisconnectPrinter() else onConnectPrinter(device)
                        },
                        shape = RoundedCornerShape(12.dp),
                        border = when {
                            isSelected -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                            isOfflineDevice -> BorderStroke(1.dp, financial.warning.copy(alpha = 0.45f))
                            else -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        },
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                            } else {
                                MaterialTheme.colorScheme.surface
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("printer_device_${device.id}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = if (isSelected) {
                                        Icons.Default.BluetoothConnected
                                    } else {
                                        Icons.Default.Bluetooth
                                    },
                                    contentDescription = null,
                                    tint = when {
                                        isSelected -> MaterialTheme.colorScheme.primary
                                        isOfflineDevice -> financial.warning
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = device.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = if (isOfflineDevice) {
                                            lang.tr(
                                                "${device.address} • ${device.paperWidthMm}mm • خارج النطاق (محاكاة خطأ)",
                                                "${device.address} • ${device.paperWidthMm}mm • Offline (simulated failure)"
                                            )
                                        } else {
                                            lang.tr(
                                                "${device.address} • ${device.paperWidthMm}mm • متاحة للمحاكاة",
                                                "${device.address} • ${device.paperWidthMm}mm • Available (simulated)"
                                            )
                                        },
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                        color = if (isOfflineDevice) {
                                            financial.warning
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (!isOfflineDevice) {
                                    Icon(
                                        imageVector = Icons.Default.BatteryChargingFull,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = financial.income
                                    )
                                    Text(
                                        text = "${WesternFormatters.formatInt(device.batteryPercent)}%",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                }
                                when {
                                    isSelected -> {
                                        Text(
                                            text = lang.tr("محددة ✓", "Selected ✓"),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = financial.income
                                        )
                                    }
                                    isOfflineDevice -> {
                                        Text(
                                            text = lang.tr("اختبار الفشل", "Test Fail"),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = financial.warning
                                        )
                                    }
                                    else -> {
                                        Text(
                                            text = lang.tr("اختيار", "Select"),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (state.activeReceipt != null) {
                StitchPrimaryButton(
                    onClick = onTestPrint,
                    enabled = state.connectedPrinter != null && state.connectedPrinter.isPaired,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("sheet_print_receipt_button"),
                    contentPadding = PaddingValues(horizontal = 16.dp)
                ) {
                    Icon(Icons.Default.Print, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = lang.tr(
                            "معاينة طباعة الإيصال (${WesternFormatters.formatInvoiceCode(state.activeReceipt.invoiceNumber)})",
                            "Simulate Print (${WesternFormatters.formatInvoiceCode(state.activeReceipt.invoiceNumber)})"
                        ),
                        fontSize = 15.sp
                    )
                }
            }
        }
    }
}

@Composable
fun CustomQuickItemDialog(
    language: AppLanguage,
    onDismiss: () -> Unit,
    onConfirm: (name: String, priceIls: String) -> Unit
) {
    var nameText by remember { mutableStateOf("") }
    var priceText by remember { mutableStateOf("") }

    TraderDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = language.tr("مادة حرة سريعة", "Quick Custom Item"),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TraderField(
                    value = nameText,
                    onValueChange = { nameText = it },
                    label = { Text(language.tr("اسم الصنف (اختياري)", "Item Name (Optional)")) },
                    placeholder = { Text(language.tr("مثال: خضار مشكلة / خبز", "e.g. Produce / Bread")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("custom_item_name_input")
                )
                SelectAllNumericField(
                    value = priceText,
                    onValueChange = { priceText = WesternFormatters.sanitizeWesternDigits(it) },
                    label = { Text(language.tr("السعر بالشيكل (₪)", "Price in Shekels (₪)")) },
                    placeholder = { Text("10.00") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Decimal,
                        imeAction = ImeAction.Done
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("custom_item_price_input")
                )
            }
        },
        confirmButton = {
            StitchPrimaryButton(
                onClick = { onConfirm(nameText, priceText) },
                enabled = (WesternFormatters.sanitizeWesternDigits(priceText).toDoubleOrNull() ?: 0.0) > 0.0,
                modifier = Modifier.testTag("custom_item_confirm_button")
            ) {
                Text(language.tr("إضافة للسلة", "Add to Basket"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(language.tr("إلغاء", "Cancel"))
            }
        }
    )
}

/**
 * Reusable numeric input field wrapping [NumericEditor] with first-focus full-range selection.
 * Selects the full text on first focus (pointer click or keyboard focus) so immediate typing replaces
 * prefilled/default numeric figures cleanly, while preserving normal cursor placement on subsequent
 * taps or key navigation, preserving unchanged values on blur, and tracking external value updates.
 */
@Composable
fun SelectAllNumericField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = MaterialTheme.typography.titleLarge,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    supportingText: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    errorDescription: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = true,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() }
) {
    val latestValue by rememberUpdatedState(value)
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    var tfv by remember {
        mutableStateOf(TextFieldValue(text = value, selection = TextRange(value.length)))
    }
    var wasFocused by remember { mutableStateOf(false) }
    var unfocusedPressTimestampMs by remember { mutableStateOf<Long?>(null) }
    var pendingTapCursorSelectAll by remember { mutableStateOf(false) }
    var hasPointerTapInFocusSession by remember { mutableStateOf(false) }
    var hasEditedOrNavigatedInFocusSession by remember { mutableStateOf(false) }

    val syncedTfv = if (value == tfv.text) {
        tfv
    } else {
        val prevAtEnd = tfv.selection.collapsed && tfv.selection.end == tfv.text.length
        val newSelection = if (prevAtEnd) {
            TextRange(value.length)
        } else {
            TextRange(
                tfv.selection.start.coerceIn(0, value.length),
                tfv.selection.end.coerceIn(0, value.length)
            )
        }
        TextFieldValue(text = value, selection = newSelection)
    }
    SideEffect {
        if (tfv != syncedTfv) {
            tfv = syncedTfv
        }
    }

    NumericEditor(
        value = syncedTfv,
        onValueChange = { incoming ->
            val resolved = if (
                pendingTapCursorSelectAll &&
                enabled &&
                !readOnly &&
                incoming.text == latestValue &&
                incoming.text.isNotEmpty()
            ) {
                pendingTapCursorSelectAll = false
                incoming.copy(selection = TextRange(0, incoming.text.length))
            } else {
                if (incoming.text != latestValue) {
                    pendingTapCursorSelectAll = false
                    hasEditedOrNavigatedInFocusSession = true
                }
                incoming
            }
            tfv = resolved
            if (resolved.text != latestValue) {
                latestOnValueChange(resolved.text)
            }
        },
        modifier = modifier
            .pointerInput(enabled, readOnly) {
                var pressPos: Offset? = null
                awaitPointerEventScope {
                    while (true) {
                        val initialEvent = awaitPointerEvent(PointerEventPass.Initial)
                        val primaryChange = initialEvent.changes.firstOrNull()
                        when (initialEvent.type) {
                            PointerEventType.Press -> {
                                val isInitialTapForSession = enabled && !readOnly && (
                                    !wasFocused ||
                                        (!hasPointerTapInFocusSession && !hasEditedOrNavigatedInFocusSession)
                                )
                                if (isInitialTapForSession) {
                                    pressPos = primaryChange?.position
                                    unfocusedPressTimestampMs = android.os.SystemClock.uptimeMillis()
                                    if (wasFocused) {
                                        // Field was auto-focused by a dialog/scroll before any user interaction;
                                        // preserve select-all on this first pointer tap and guard tap cursor placement.
                                        hasPointerTapInFocusSession = true
                                        val currentText = latestValue
                                        if (currentText.isNotEmpty()) {
                                            tfv = syncedTfv.copy(
                                                text = currentText,
                                                selection = TextRange(0, currentText.length)
                                            )
                                            pendingTapCursorSelectAll = true
                                        }
                                    }
                                } else {
                                    pressPos = null
                                    unfocusedPressTimestampMs = null
                                    pendingTapCursorSelectAll = false
                                    hasPointerTapInFocusSession = true
                                }
                            }
                            PointerEventType.Move -> {
                                val start = pressPos
                                if (start != null && primaryChange != null &&
                                    (primaryChange.position - start).getDistance() > viewConfiguration.touchSlop
                                ) {
                                    // Scroll/drag cancelled tap: do not treat a later unrelated focus as this tap.
                                    pressPos = null
                                    unfocusedPressTimestampMs = null
                                    pendingTapCursorSelectAll = false
                                }
                            }
                            else -> Unit
                        }
                    }
                }
            }
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type == KeyEventType.KeyDown) {
                    unfocusedPressTimestampMs = null
                    pendingTapCursorSelectAll = false
                    hasEditedOrNavigatedInFocusSession = true
                }
                false
            }
            .onFocusChanged { focusState ->
                val isFocusedNow = focusState.hasFocus
                if (!wasFocused && isFocusedNow && enabled && !readOnly) {
                    val currentText = latestValue
                    tfv = syncedTfv.copy(
                        text = currentText,
                        selection = TextRange(0, currentText.length)
                    )
                    val pressTime = unfocusedPressTimestampMs
                    val recentUnfocusedPress = pressTime != null &&
                        (android.os.SystemClock.uptimeMillis() - pressTime) <= 2_000L
                    pendingTapCursorSelectAll = recentUnfocusedPress && currentText.isNotEmpty()
                    hasPointerTapInFocusSession = recentUnfocusedPress
                    hasEditedOrNavigatedInFocusSession = false
                    unfocusedPressTimestampMs = null
                } else if (!isFocusedNow) {
                    unfocusedPressTimestampMs = null
                    pendingTapCursorSelectAll = false
                    hasPointerTapInFocusSession = false
                    hasEditedOrNavigatedInFocusSession = false
                }
                wasFocused = isFocusedNow
            },
        enabled = enabled,
        readOnly = readOnly,
        textStyle = textStyle,
        label = label,
        placeholder = placeholder,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        supportingText = supportingText,
        isError = isError,
        errorDescription = errorDescription,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = singleLine,
        maxLines = maxLines,
        interactionSource = interactionSource
    )
}
