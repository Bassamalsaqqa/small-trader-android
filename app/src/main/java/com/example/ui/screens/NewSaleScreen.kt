package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import com.example.ui.components.StitchPrimaryButton
import com.example.ui.components.StitchTonalButton
import com.example.ui.components.TraderField
import java.math.BigDecimal
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import com.example.ui.components.filterScrollHints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.AppLanguage
import com.example.model.BasketItem
import com.example.model.Product
import com.example.model.ProductCategory
import com.example.model.TraderScreen
import com.example.model.WesternFormatters
import com.example.ui.components.StitchBadge
import com.example.ui.components.StitchBadgeTone
import com.example.ui.components.PendingAmount
import com.example.ui.components.StitchBidiUtils
import com.example.ui.components.basketLineCount
import com.example.ui.components.basketPreview
import com.example.ui.components.basketSummary
import com.example.ui.components.singleMeasuredLine
import com.example.ui.components.pendingAmount
import com.example.ui.components.saleMoney
import com.example.ui.components.StitchCard
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.TraderTheme
import com.example.viewmodel.ReadStatus
import com.example.viewmodel.ScopedProductAvailability
import com.example.viewmodel.TraderUiState
import com.example.viewmodel.isPackagedUnit
import com.example.viewmodel.maxUnitQuantityForBaseStock
import com.example.viewmodel.normalizedConversionToBase
import com.example.viewmodel.singleCatalogLine

/**
 * Rebuilt Native New Sale (POS) Catalog Screen for Small Trader (التاجر الصغير).
 *
 * Implements Google Stitch Canonical Direction (ST-06, ST-07, ST-53 / DESIGN_LOCK.md):
 * 1. Unified Search & Scanner: 48dp tactile search field with barcode entry trigger,
 *    clearing shortcut, and horizontal scrolling category pills.
 * 2. Dense Product Cards: Standard 12dp Stitch cards with 8dp spacing and 16dp gutters.
 *    Long Arabic titles wrap cleanly without clipping on narrow 360dp screens.
 * 3. Exception-Based Stock: Stock badges appear strictly by exception (out-of-stock, low-stock),
 *    eliminating visual noise for healthy items.
 * 4. Zero Add -> Tactile Stepper: Unselected products feature a clear 48dp (+) add button;
 *    selected products reveal an inline 48dp accessible stepper (- qty +) with clear math.
 * 5. Bounded Sticky Review Dock: Derived units & net total in a sticky bottom dock;
 *    on phones, opening the basket replaces the catalog until the user returns to it.
 * 6. Full RTL & Theme Adaptability: Adheres to semantic color tokens for flawless Light and Dark theme,
 *    Western Arabic digits, and RTL directional isolation.
 */
@Composable
fun NewSaleScreen(
    state: TraderUiState,
    onSearchQueryChange: (String) -> Unit,
    onSelectCategory: (ProductCategory) -> Unit,
    onAddProduct: (Product) -> Unit,
    onDecrementProduct: (String) -> Unit,
    onRemoveProduct: (String) -> Unit,
    onClearBasket: () -> Unit,
    onOpenScanner: () -> Unit,
    onOpenCustomItem: () -> Unit,
    onProceedToInvoiceReview: () -> Unit,
    onOpenSaleOptions: () -> Unit = onProceedToInvoiceReview,
    onIncrementLine: ((String) -> Unit)? = null,
    onDecrementLine: ((String) -> Unit)? = null,
    onRemoveLine: ((String) -> Unit)? = null,
    onRetryCatalog: (() -> Unit)? = null,
    showTitle: Boolean = true
) {
    val lang = state.language
    var showBasket by rememberSaveable(state.basket.isNotEmpty()) { mutableStateOf(false) }
    val isBasketExpanded = showBasket && state.basket.isNotEmpty()
    val catalogState = rememberSaveableStateHolder()
    val showBarcodeInRows = state.searchQuery.any { it.isDigit() }
    val isDebouncingOrSearching = state.isDebouncingOrSearchingProducts

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("new_sale_screen")
    ) {
        val isWidePos = maxWidth >= 840.dp
        val shortPane = maxHeight < 480.dp

        // Size the header from the space left after the basket, including when the IME is open.
        val catalog: @Composable (Modifier) -> Unit = { pane ->
            BoxWithConstraints(pane) {
                // Keep a complete 48dp product action below the scanner and divider.
                val catalogSpace = (maxHeight * 0.55f).coerceIn(53.dp, 132.dp)
                val headerLimit = maxOf(48.dp, maxHeight - catalogSpace).coerceAtMost(maxHeight)
                val enlarged = LocalDensity.current.fontScale > 1.15f
                val compact = catalogSpace < 110.dp || (shortPane && enlarged)
                val compactSearch = compact || (maxWidth < 420.dp && enlarged)
                // Reserve full rows for search and, when possible, the category strip.
                val needsTitleSpace = enlarged && maxWidth < 420.dp && state.basket.isNotEmpty()
                val showCategories = compact && maxHeight >= 155.dp && !needsTitleSpace
                val headerHeight = when {
                    showCategories -> 102.dp
                    compact -> 48.dp
                    else -> headerLimit
                }
                Column(Modifier.fillMaxSize()) {
                    PosSearchAndCategoryHeader(
                        modifier = Modifier.heightIn(max = headerHeight),
                        compact = compactSearch,
                        showCategories = showCategories,
                        showTitle = showTitle,
                        state = state,
                        isSearching = isDebouncingOrSearching,
                        onSearchQueryChange = onSearchQueryChange,
                        onSelectCategory = onSelectCategory,
                        onAddSingleFilteredProduct = onAddProduct,
                        onOpenScanner = onOpenScanner,
                        onOpenCustomItem = onOpenCustomItem
                    )

                    HorizontalDivider(
                        thickness = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant
                    )

                    PosCatalogResultsBody(
                        compact = compact,
                        besideCart = isWidePos && !shortPane,
                        state = state,
                        showBarcodeInRows = showBarcodeInRows,
                        lang = lang,
                        onSearchQueryChange = onSearchQueryChange,
                        onSelectCategory = onSelectCategory,
                        onAddProduct = onAddProduct,
                        onDecrementProduct = onDecrementProduct,
                        onOpenCustomItem = onOpenCustomItem,
                        onRetryCatalog = onRetryCatalog,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                }
            }
        }

        val compactDock = !isWidePos && state.basket.isNotEmpty() && maxHeight < 360.dp
        val showBasketHeader = maxHeight >= 160.dp
        val dock: @Composable (Constraints?) -> Unit = { splitSpace ->
            val emptyScroll = rememberScrollState()
            if (compactDock && !isBasketExpanded) {
                CompactBasketBar(state, false, { showBasket = true }, onProceedToInvoiceReview, onOpenSaleOptions)
            } else Box(if (state.basket.isEmpty()) Modifier.verticalScroll(emptyScroll) else Modifier) {
                BasketStickyBottomSheet(
                    state = state,
                    isExpanded = isBasketExpanded,
                    splitSpace = splitSpace,
                    compactPhone = compactDock,
                    onToggleExpand = { showBasket = !isBasketExpanded },
                    onIncrement = onAddProduct,
                    onDecrement = onDecrementProduct,
                    onRemove = onRemoveProduct,
                    onClearBasket = {
                        onClearBasket()
                        showBasket = false
                    },
                    onProceedToPayment = onProceedToInvoiceReview,
                    onOpenSaleOptions = onOpenSaleOptions,
                    onIncrementLine = onIncrementLine,
                    onDecrementLine = onDecrementLine,
                    onRemoveLine = onRemoveLine
                )
            }
        }

        BackHandler(enabled = isBasketExpanded && !isWidePos) { showBasket = false }
        if (isWidePos) {
            Row(modifier = Modifier.fillMaxSize()) {
                catalog(Modifier.weight(1.2f).fillMaxHeight())

                VerticalDivider(
                    thickness = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant
                )

                Column(
                    modifier = Modifier
                        .weight(0.8f)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.surface)
                ) {
                    // Keep the catalog (and its focused editor) mounted across IME resizes.
                    if (shortPane) BoxWithConstraints { dock(constraints) } else WidePersistentCartPane(
                        state = state,
                        onIncrement = onAddProduct,
                        onDecrement = onDecrementProduct,
                        onRemove = onRemoveProduct,
                        onClearBasket = onClearBasket,
                        onProceedToPayment = onProceedToInvoiceReview,
                        onOpenSaleOptions = onOpenSaleOptions,
                        onIncrementLine = onIncrementLine,
                        onDecrementLine = onDecrementLine,
                        onRemoveLine = onRemoveLine
                    )
                }
            }
        } else if (isBasketExpanded) {
            // One quantity editor per line. Keep the way back visible even for a long basket.
            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                if (showBasketHeader) TextButton(onClick = { showBasket = false },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("basket_return_to_products")) {
                    Icon(Icons.Default.KeyboardArrowDown, null)
                    Text(lang.tr("العودة للأصناف", "Back to products"))
                }
                Box(Modifier.weight(1f)) { dock(null) }
            }
        } else {
            val basketLimit = if (maxHeight < 210.dp) (maxHeight - 104.dp).coerceAtLeast(48.dp)
                else maxOf(96.dp, maxHeight * 0.5f).coerceAtMost(maxHeight)
            Column(modifier = Modifier.fillMaxSize()) {
                catalogState.SaveableStateProvider("catalog") {
                    catalog(Modifier.weight(1f).fillMaxWidth())
                }
                Box(Modifier.heightIn(max = basketLimit)) {
                    dock(null)
                }
            }
        }
    }
}

@Composable
private fun PosCatalogResultsBody(
    compact: Boolean,
    besideCart: Boolean,
    state: TraderUiState,
    showBarcodeInRows: Boolean,
    lang: AppLanguage,
    onSearchQueryChange: (String) -> Unit,
    onSelectCategory: (ProductCategory) -> Unit,
    onAddProduct: (Product) -> Unit,
    onDecrementProduct: (String) -> Unit,
    onOpenCustomItem: () -> Unit,
    onRetryCatalog: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val catalogStatus = state.readStatusFor(TraderScreen.PRODUCTS_CATALOG)
    val filteredProducts = state.filteredProducts
    val guardState = state.catalogGuardState(hasDisplayedProducts = filteredProducts.isNotEmpty())
    if (guardState != null) {
        CatalogGuardNotice(
            guardState = guardState,
            lang = lang,
            searchQuery = state.searchQuery,
            onRetrySearch = onSearchQueryChange,
            modifier = modifier.verticalScroll(rememberScrollState())
        )
    } else if (state.searchQuery.isBlank() && state.products.isEmpty() && catalogStatus != ReadStatus.READY) {
        Box(
            modifier = modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            CatalogLoadStatus(catalogStatus, lang, onRetryCatalog)
        }
    } else if (filteredProducts.isEmpty()) {
        val effectiveSelectedCategory = state.effectiveSelectedCategory
        ZeroResultCatalogState(
            searchQuery = state.searchQuery,
            demo = state.currentSession.isDemoSession,
            canAdd = state.currentSession.isDemoSession || state.currentSession.canEditProducts() && !state.isNetworkOffline,
            selectedCategory = effectiveSelectedCategory,
            allCategoriesMatchCount = if (effectiveSelectedCategory != ProductCategory.ALL) state.allCategoriesMatchCount else 0,
            lang = lang,
            onShowAllCategories = { onSelectCategory(ProductCategory.ALL) },
            onClearSearch = {
                onSearchQueryChange("")
                if (effectiveSelectedCategory != ProductCategory.ALL) {
                    onSelectCategory(ProductCategory.ALL)
                }
            },
            onOpenCustomItem = onOpenCustomItem,
            modifier = modifier
        )
    } else {
        // Index the immutable basket once instead of rescanning it for each catalog row.
        val basketByProduct = remember(state.basket) { state.basket.groupBy { it.product.id } }
        LazyColumn(
            modifier = modifier.testTag("product_catalog_list"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = if (compact) 1.dp else 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(filteredProducts, key = { it.id }) { result ->
                // Search can return a different selling unit for a product already in the catalog.
                val product = if (state.productSearchResults == null) result else {
                    remember(result, state.products, state.productSearchResults) { state.catalogProductForAddition(result) }
                }
                val selectedLines = basketByProduct[product.id].orEmpty()
                val availability = state.scopedAvailabilityFor(product)
                ProductSaleCatalogRow(
                    compact = compact,
                    besideCart = besideCart,
                    product = product,
                    availability = availability,
                    lang = lang,
                    selectedLine = selectedLines.singleCatalogLine(product),
                    selectedLineCount = selectedLines.size,
                    pendingAmount = selectedLines.pendingAmount(),
                    baseDemandExact = state.basketBaseDemandExact(product.id),
                    basketTotalExact = selectedLines.fold(BigDecimal.ZERO) { total, item -> total + item.lineTotalExact },
                    currencyCode = state.businessInfo.defaultCurrency,
                    showBarcode = showBarcodeInRows,
                    onAdd = { onAddProduct(product) },
                    onDecrement = { onDecrementProduct(product.id) }
                )
            }
        }
    }
}

/**
 * ST-06 / ST-07 Unified POS Instrument Header:
 * - Search bar with Western digit normalization and clear query shortcut.
 * - Embedded 48dp barcode entry trigger.
 * - Horizontal scrolling category pills with active pale blue highlights.
 * - Pinned '+ Custom' item button.
 */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun PosSearchAndCategoryHeader(
    modifier: Modifier,
    compact: Boolean,
    showCategories: Boolean,
    showTitle: Boolean,
    state: TraderUiState,
    isSearching: Boolean = false,
    onSearchQueryChange: (String) -> Unit,
    onSelectCategory: (ProductCategory) -> Unit,
    onAddSingleFilteredProduct: (Product) -> Unit,
    onOpenScanner: () -> Unit,
    onOpenCustomItem: () -> Unit
) {
    val lang = state.language
    val financial = TraderTheme.financial
    val focusManager = LocalFocusManager.current
    var pendingEnter by remember { mutableStateOf<Key?>(null) }
    fun submitSearch() {
        pendingEnter = null
        state.filteredProducts.singleOrNull()?.let { onAddSingleFilteredProduct(state.catalogProductForAddition(it)) }
        focusManager.clearFocus()
    }

    // Keep the first result and its 48dp stepper within reach while searching.
    val shortWindow = LocalConfiguration.current.screenHeightDp < 600
    val hasActiveQuery = state.searchQuery.isNotEmpty()
    val numericQuery = hasActiveQuery && state.searchQuery.all { it.isDigit() }
    val visibleCategories = state.visibleProductCategories
    val effectiveSelectedCategory = state.effectiveSelectedCategory

    val bannerMsg = if (lang == AppLanguage.AR) state.lastScannedBannerAr else state.lastScannedBannerEn
    val scroll = rememberScrollState()
    var searchFocused by remember { mutableStateOf(false) }
    val lastRow = remember { BringIntoViewRequester() }
    LaunchedEffect(searchFocused, scroll.viewportSize, bannerMsg, showCategories) {
        // A tight viewport can show just the editor or the editor and one strip.
        if (scroll.viewportSize > 0 && (searchFocused || bannerMsg == null)) {
            lastRow.bringIntoView()
        }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier
            .verticalScroll(scroll)
            .fillMaxWidth()
            .padding(horizontal = if (compact) 0.dp else 16.dp, vertical = if (shortWindow) 4.dp else 8.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (compact) 0.dp else 12.dp, vertical = if (shortWindow) 6.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(if (shortWindow || compact) 6.dp else 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = if (compact) 12.dp else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (showTitle) Text(
                        text = if (LocalDensity.current.fontScale > 1.15f) lang.tr("بيع جديد", "New sale")
                            else lang.tr("نقطة البيع (بيع جديد)", "New Sale (POS)"),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${state.businessInfo.name(lang)} • ${lang.tr("الكاشير:", "Cashier:")} ${state.currentSession.name}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                val filteredCount = state.filteredProducts.size
                val categoryTotal = remember(
                    state.isScopeInvalidated,
                    state.searchQuery,
                    state.products,
                    effectiveSelectedCategory
                ) {
                    if (state.searchQuery.isBlank()) state.categoryProductCount(effectiveSelectedCategory) else 0
                }
                val badgeText = if (state.searchQuery.isBlank() && categoryTotal > filteredCount) {
                    lang.tr(
                        "عرض ${WesternFormatters.formatInt(filteredCount)} من أصل ${WesternFormatters.formatInt(categoryTotal)}",
                        "Showing ${WesternFormatters.formatInt(filteredCount)} of ${WesternFormatters.formatInt(categoryTotal)}"
                    )
                } else if (filteredCount == 1) {
                    lang.tr("صنف واحد", "1 item")
                } else {
                    lang.tr(
                        "${WesternFormatters.formatInt(filteredCount)} صنفاً",
                        "${WesternFormatters.formatInt(filteredCount)} items"
                    )
                }
                StitchBadge(
                    text = badgeText,
                    tone = StitchBadgeTone.PRIMARY
                )
            }

            TraderField(
                value = state.searchQuery,
                compactPadding = compact,
                onValueChange = onSearchQueryChange,
                label = {
                    Text(lang.tr("اسم الصنف أو الباركود", "Product or barcode"),
                        Modifier.padding(horizontal = if (compact) 12.dp else 0.dp).testTag("sale_search_label"))
                },
                placeholder = {
                    Text(if (compact) lang.tr("اسم أو باركود", "Name or barcode") else lang.tr("بحث", "Search"),
                        Modifier.testTag("sale_search_hint"),
                        style = MaterialTheme.typography.bodySmall, maxLines = 1)
                },
                textStyle = (if (shortWindow || compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyLarge)
                    .copy(textDirection = if (numericQuery) TextDirection.Ltr else TextDirection.Content),
                // Leave room for the full barcode on narrow phones, including at standard text size.
                leadingIcon = if (numericQuery || (compact && hasActiveQuery)) null else ({
                    Icon(Icons.Default.Search, null, Modifier.size(20.dp).testTag("sale_search_icon"))
                }),
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (hasActiveQuery) Box(contentAlignment = Alignment.Center) {
                            IconButton(
                                onClick = { onSearchQueryChange("") },
                                modifier = Modifier.size(48.dp).testTag("clear_search_button")
                            ) {
                                Icon(Icons.Default.Clear, lang.tr("مسح البحث", "Clear search"), Modifier.size(20.dp))
                            }
                            if (isSearching) CircularProgressIndicator(
                                modifier = Modifier.size(26.dp).testTag("product_search_progress"),
                                strokeWidth = 2.dp, color = LocalContentColor.current
                            )
                        }
                        IconButton(onClick = onOpenScanner,
                            modifier = Modifier.size(48.dp)
                                .then(if (showCategories) Modifier else Modifier.bringIntoViewRequester(lastRow))
                                .testTag("sale_scan_barcode_button")) {
                            Icon(Icons.Default.QrCodeScanner, lang.tr("إدخال باركود", "Enter barcode"), Modifier.size(22.dp))
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
                modifier = Modifier.fillMaxWidth()
                    .onFocusChanged {
                        searchFocused = it.isFocused
                        if (!it.isFocused) pendingEnter = null
                    }
                    .onPreviewKeyEvent { event ->
                        if (event.key != Key.Enter && event.key != Key.NumPadEnter) {
                            return@onPreviewKeyEvent false
                        }
                        if (pendingEnter != event.key && !event.nativeKeyEvent.hasNoModifiers()) {
                            return@onPreviewKeyEvent false
                        }
                        // Keep focus through key-down and repeats so release cannot
                        // activate a shell control after Search clears focus.
                        when (event.type) {
                            KeyEventType.KeyDown -> {
                                if (event.nativeKeyEvent.repeatCount == 0) pendingEnter = event.key
                            }
                            KeyEventType.KeyUp -> {
                                if (pendingEnter == event.key) {
                                    pendingEnter = null
                                    if (!event.nativeKeyEvent.isCanceled) submitSearch()
                                }
                            }
                            else -> return@onPreviewKeyEvent false
                        }
                        true
                    }
                    .semantics {
                        contentDescription = lang.tr("البحث عن الأصناف بالاسم أو الباركود", "Search products by name or barcode")
                    }
                    .testTag("product_search_input")
            )

            // Category Filter Pills & Custom Item Trigger (ST-06 horizontal scroll)
            val categoriesScroll = androidx.compose.foundation.lazy.rememberLazyListState()
            LazyRow(
                state = categoriesScroll,
                modifier = Modifier.fillMaxWidth().filterScrollHints(categoriesScroll)
                    .then(if (showCategories) Modifier.bringIntoViewRequester(lastRow) else Modifier),
                contentPadding = PaddingValues(0.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (state.currentSession.isDemoSession || state.currentSession.canEditProducts() && !state.isNetworkOffline) item {
                    Surface(
                        onClick = onOpenCustomItem,
                        shape = RoundedCornerShape(9999.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("sale_custom_item_chip")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = if (compact) 3.dp else 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = if (state.currentSession.isDemoSession) lang.tr("صنف حر", "Custom")
                                    else lang.tr("إضافة صنف", "Add product"),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                // Category Filter Pills (hide unmapped categories in production when none can match)
                items(visibleCategories, key = { it.name }) { category ->
                    val isSelected = effectiveSelectedCategory == category
                    val p = TraderTheme.palette
                    val pillBg = if (isSelected) p.selection else p.tray
                    val pillTextColor = if (isSelected) p.onSelection else p.secondary

                    Surface(
                        onClick = { onSelectCategory(category) },
                        shape = RoundedCornerShape(9999.dp),
                        color = pillBg,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("category_chip_${category.name}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = if (compact) 3.dp else 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (category == ProductCategory.ALL && isSelected) {
                                Icon(
                                    imageVector = Icons.Default.Storefront,
                                    contentDescription = null,
                                    tint = pillTextColor,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Text(
                                text = category.label(lang),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = pillTextColor
                            )
                        }
                    }
                }
            }

            // Truthful Scan / Stock Limit Feedback Banner
            AnimatedVisibility(
                visible = bannerMsg != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                if (bannerMsg != null) {
                    // Reveal new feedback once, without stealing the viewport back on IME resize.
                    if (transition.currentState == EnterExitState.Visible) {
                        LaunchedEffect(bannerMsg) {
                            if (!searchFocused) scroll.scrollTo(scroll.maxValue)
                        }
                    }
                    val isError = state.isBannerError
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isError) MaterialTheme.colorScheme.errorContainer else financial.incomeContainer,
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (isError) MaterialTheme.colorScheme.error.copy(alpha = 0.35f) else financial.income.copy(alpha = 0.35f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp)
                            .testTag("sale_feedback_banner")
                            .semantics { liveRegion = LiveRegionMode.Polite }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (isError) MaterialTheme.colorScheme.error else financial.income)
                            )
                            Text(
                                text = bannerMsg,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isError) MaterialTheme.colorScheme.error else financial.income
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Zero-Result State with Clean Cross-Category Recovery (ST-06).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ZeroResultCatalogState(
    demo: Boolean,
    canAdd: Boolean,
    searchQuery: String,
    selectedCategory: ProductCategory,
    allCategoriesMatchCount: Int,
    lang: AppLanguage,
    onShowAllCategories: () -> Unit,
    onClearSearch: () -> Unit,
    onOpenCustomItem: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surface)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 24.dp)
            .testTag("zero_result_search_state"),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = if (searchQuery.isNotBlank()) {
                    lang.tr(
                        "لا توجد أصناف مطابقة لـ «${searchQuery.trim()}»",
                        "No products matching «${searchQuery.trim()}»"
                    )
                } else {
                    lang.tr("لا توجد أصناف في هذا القسم", "No products in this category")
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )

            if (selectedCategory != ProductCategory.ALL && allCategoriesMatchCount > 0) {
                Text(
                    text = lang.tr(
                        "يوجد ${WesternFormatters.formatInt(allCategoriesMatchCount)} صنف مطابق في الأقسام الأخرى",
                        "Found ${WesternFormatters.formatInt(allCategoriesMatchCount)} matching item(s) in other categories"
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (selectedCategory != ProductCategory.ALL && allCategoriesMatchCount > 0) {
                    StitchPrimaryButton(
                        onClick = onShowAllCategories,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("search_all_categories_button")
                    ) {
                        Text(
                            text = lang.tr(
                                "عرض في كل الأقسام (${WesternFormatters.formatInt(allCategoriesMatchCount)})",
                                "Show in All (${WesternFormatters.formatInt(allCategoriesMatchCount)})"
                            )
                        )
                    }
                }

                if (searchQuery.isNotEmpty() || selectedCategory != ProductCategory.ALL) {
                    StitchTonalButton(
                        onClick = onClearSearch,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("zero_result_clear_button")
                    ) {
                        Text(lang.tr("مسح البحث", "Clear Search"))
                    }
                }

                if (canAdd) StitchTonalButton(
                    onClick = onOpenCustomItem,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("zero_result_custom_item_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(if (demo) lang.tr("مادة حرة بالسعر", "Custom Item") else lang.tr("إضافة صنف", "Add product"))
                }
            }
        }
    }
}

/**
 * Compact Dense Retail POS Product Row (ST-06 / ST-07 / ST-53):
 * - Neutral surface with an outline on selected items.
 * - Arabic title wraps cleanly over 2 lines without clipping on narrow 360dp screens.
 * - Unselected: Tabular price + quiet 48dp (+) add button. Stock shown strictly by exception.
 * - Selected: Exact selected-line total (including saved units/prices/tax) +
 *   tactile 48dp stepper capsule (- qty +).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProductSaleCatalogRow(
    compact: Boolean,
    besideCart: Boolean,
    product: Product,
    availability: ScopedProductAvailability,
    lang: AppLanguage,
    selectedLine: BasketItem?,
    selectedLineCount: Int,
    pendingAmount: PendingAmount?,
    baseDemandExact: BigDecimal,
    basketTotalExact: BigDecimal,
    currencyCode: String,
    showBarcode: Boolean,
    onAdd: () -> Unit,
    onDecrement: () -> Unit
) {
    val stock = SaleStock(product, availability, baseDemandExact)
    val singleLineQuantity = selectedLine?.quantity
    val isSelected = selectedLineCount > 0
    val removesLine = singleLineQuantity != null && singleLineQuantity <= BigDecimal.ONE
    val isOutOfStock = stock.out
    val canAddCatalogUnit = !stock.cannotIncrement

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isSelected) TraderTheme.palette.selection else TraderTheme.palette.paper,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .clickable(enabled = canAddCatalogUnit) { onAdd() }
            .testTag("product_card_${product.id}")
    ) {
        val wideName = !compact && (LocalDensity.current.fontScale > 1.15f || isOutOfStock)
        val unitPrice = if (selectedLine != null && pendingAmount == null) {
            StitchBidiUtils.formatHumanMoney2dp(selectedLine.unitPriceExact, currencyCode, lang)
        } else null
        val priceBelowName = compact && !isSelected && !isOutOfStock
        val nameBelowStepper = compact && unitPrice != null && LocalConfiguration.current.screenWidthDp < 420 &&
            LocalDensity.current.fontScale > 1.15f
        val price: @Composable () -> Unit = {
            Text(
                text = StitchBidiUtils.formatHumanMoney2dp(product.priceExact, currencyCode, lang),
                modifier = Modifier.testTag("catalog_price_${product.id}"),
                style = MaterialTheme.typography.titleMedium.copy(textDirection = TextDirection.Ltr),
                fontWeight = FontWeight.Bold,
                color = if (isOutOfStock) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
            )
        }
        val selectedUnit: @Composable () -> Unit = {
            if (unitPrice != null) Text(
                StitchBidiUtils.displayTokens(lang.tr("سعر الوحدة $unitPrice", "Unit price $unitPrice")),
                Modifier.fillMaxWidth().testTag("product_unit_price_${product.id}"),
                style = MaterialTheme.typography.bodySmall, color = TraderTheme.palette.onSelection
            )
        }
        // At enlarged text the amount and stock use the full row above the stepper.
        val selectedDetails: @Composable () -> Unit = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!compact || unitPrice == null) Text(
                    text = pendingAmount?.label(lang)
                        ?: StitchBidiUtils.formatHumanMoney2dp(basketTotalExact, currencyCode, lang),
                    modifier = Modifier.testTag("product_basket_total_${product.id}"),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        textDirection = TextDirection.Ltr
                    ),
                    fontWeight = FontWeight.Bold,
                    color = TraderTheme.palette.onSelection
                )
                StockBadge(stock, lang)
            }
        }
        val productName: @Composable () -> Unit = {
            Text(
                text = product.name(lang),
                style = if (nameBelowStepper) MaterialTheme.typography.bodySmall else MaterialTheme.typography.titleMedium,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                modifier = Modifier.fillMaxWidth().testTag("catalog_name_${product.id}"),
                color = if (isOutOfStock) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = if (compact) 1.dp else 10.dp)) {
            if (wideName) {
                productName()
                selectedUnit()
                if (isSelected) selectedDetails()
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = if (compact) Alignment.Top else Alignment.CenterVertically
            ) {
                // Product Information Column (RTL Start)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    if (nameBelowStepper) {
                        Text(product.unit(lang), style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content))
                    } else if (!wideName) {
                        productName()
                        if (priceBelowName) price()
                        if (!compact) selectedUnit()
                    }

                    if (isSelected) {
                        if (!wideName) selectedDetails()
                    } else {
                        // Unselected: Packaging unit + exception-only stock status
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val unitLabel = product.unit(lang).trim()
                            if (unitLabel.isNotEmpty()) {
                                Text(
                                    text = unitLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            if (showBarcode && product.barcode.isNotBlank()) {
                                Text(
                                    text = "• ${product.barcode}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }

                            if (availability.isStockTracked) {
                                StockBadge(stock, lang)
                            } else {
                                Text(
                                    text = lang.tr("• خدمة", "• Service"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Action / Stepper Column (RTL End)
                if (!isSelected) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!priceBelowName) price()

                        if (isOutOfStock) {
                            StitchBadge(
                                text = lang.tr("نفدت الكمية", "Out of Stock"),
                                tone = StitchBadgeTone.DANGER
                            )
                        } else {
                            // 48dp tactile (+) Add trigger
                            Surface(
                                onClick = onAdd,
                                enabled = canAddCatalogUnit,
                                shape = RoundedCornerShape(10.dp),
                                color = if (canAddCatalogUnit) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                                contentColor = if (canAddCatalogUnit) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("add_product_${product.id}")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = lang.tr("إضافة للسلة", "Add to basket"),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                } else {
                    // Anchor the stepper to the first line even when a long name wraps.
                    Surface(
                        modifier = Modifier.align(Alignment.Top),
                        shape = RoundedCornerShape(10.dp),
                        color = TraderTheme.palette.paper,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            if (besideCart) Text(
                                lang.tr("في السلة", "In basket"),
                                modifier = Modifier.padding(top = 4.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = TraderTheme.palette.secondary
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = onDecrement,
                                    enabled = singleLineQuantity != null,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("dec_product_${product.id}")
                                ) {
                                    Icon(
                                        imageVector = if (removesLine) {
                                            Icons.Default.DeleteOutline
                                        } else {
                                            Icons.Default.Remove
                                        },
                                        contentDescription = when {
                                            singleLineQuantity == null -> lang.tr("عدّل الكمية في السلة", "Edit quantity in basket")
                                            removesLine -> lang.tr("إزالة الصنف من السلة", "Remove product from basket")
                                            besideCart -> lang.tr("إنقاص كمية الصنف", "Decrease product quantity")
                                            else -> lang.tr("إنقاص", "Decrease")
                                        },
                                        tint = when {
                                            singleLineQuantity == null -> LocalContentColor.current
                                            removesLine -> MaterialTheme.colorScheme.error
                                            else -> MaterialTheme.colorScheme.onSurface
                                        },
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                Text(
                                    text = singleLineQuantity?.let { WesternFormatters.formatQuantity(it) }
                                        ?: lang.basketLineCount(selectedLineCount),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .widthIn(min = 26.dp)
                                        .padding(horizontal = 2.dp)
                                        .testTag("qty_product_${product.id}"),
                                    maxLines = 1,
                                    softWrap = false
                                )

                                IconButton(
                                    onClick = onAdd,
                                    enabled = canAddCatalogUnit,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("inc_product_${product.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = if (besideCart) lang.tr("إضافة وحدة من الصنف", "Add one product unit")
                                            else lang.tr("زيادة", "Increase"),
                                        tint = if (!canAddCatalogUnit) {
                                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                                        } else {
                                            MaterialTheme.colorScheme.primary
                                        },
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (compact && unitPrice != null) {
                if (nameBelowStepper) productName()
                selectedUnit()
                val total = StitchBidiUtils.formatHumanMoney2dp(basketTotalExact, currencyCode, lang)
                Text(
                    text = StitchBidiUtils.displayTokens(lang.tr("مجموع السطر $total", "Line total $total")),
                    modifier = Modifier.fillMaxWidth().testTag("product_basket_total_${product.id}"),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                    color = TraderTheme.palette.onSelection
                )
            }
            // A catalog addition can have a different unit or price from the line already in the cart.
            val catalogPrice = product.priceExact
            if (isSelected && canAddCatalogUnit && catalogPrice != null &&
                (selectedLine == null || catalogPrice.compareTo(selectedLine.unitPriceExact) != 0)) {
                val next = StitchBidiUtils.reviewMoney(catalogPrice, currencyCode, lang)
                val unit = product.unit(lang).trim().takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
                Text(
                    text = StitchBidiUtils.displayTokens(lang.tr("سعر الإضافة $next", "Add at $next") + unit),
                    modifier = Modifier.testTag("catalog_add_price_${product.id}"),
                    style = MaterialTheme.typography.bodySmall,
                    color = TraderTheme.palette.onSelection
                )
            }
        }
    }
}

// Separate pack size from the purchased quantity in the equation.
@Composable
private fun BasketPackLabel(unit: String, lang: AppLanguage) {
    val label = android.text.BidiFormatter.getInstance(lang.isRtl).unicodeWrap(unit)
    Text(
        text = lang.tr("الوحدة · $label", "Unit · $label"),
        style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag("basket_pack_label")
    )
}

private fun TraderUiState.linePreview(item: BasketItem, unitSuffix: String): String {
    val pending = item.pendingAmount()
    val quantity = "${WesternFormatters.formatQuantity(item.quantity)}$unitSuffix"
    if (pending == PendingAmount.PRICE) return "$quantity • ${pending.label(language)}"
    if (item.precomputedLineTotalExact != null) return "$quantity • ${StitchBidiUtils.displayTokens(saleMoney(item.precomputedLineTotalExact))}"
    val operator = if (pending == PendingAmount.TAX) "≈" else "="
    return StitchBidiUtils.displayTokens("${saleMoney(item.unitPriceExact)} × $quantity $operator ${saleMoney(item.lineTotalExact)}")
}

@Composable
private fun checkoutPadding() = if (LocalConfiguration.current.screenHeightDp < 600) 6.dp else 12.dp

private fun summaryHeight(fontScale: Float) = if (fontScale > 1.5f) 180.dp else 140.dp

/** Preserve the localized prefix and the isolated amount. Unusually long values can scroll at 12sp. */
@Composable
private fun CompactBasketAmount(
    amount: String,
    color: Color,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.labelLarge.copy(textDirection = TextDirection.Content)
) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val width = constraints.maxWidth
        val density = LocalDensity.current
        val (size, naturalWidth) = remember(amount, style, width, measurer, density) {
            (style.fontSize.value.toInt() downTo 12).asSequence().map { sp ->
                val result = measurer.measure(amount, style.copy(fontSize = sp.sp), softWrap = false)
                sp to result.size.width
            }.first { (sp, px) -> px <= width || sp == 12 }
        }
        val scrolls = naturalWidth > width
        // For a standalone LTR money token always start on the most significant digits.
        // Keep the surrounding language for estimates and pending-price messages.
        val direction = if (scrolls && amount.startsWith('\u2066')) LayoutDirection.Ltr else LocalLayoutDirection.current
        CompositionLocalProvider(LocalLayoutDirection provides direction) {
            key(amount) {
                val overflow = if (scrolls) {
                    val scroll = rememberScrollState()
                    Modifier.filterScrollHints(scroll, tint = color, gutter = 14.dp).horizontalScroll(scroll)
                } else Modifier
                Box(Modifier.fillMaxWidth().then(overflow)) {
                    // Bound the paragraph even inside the scroller so RTL text has a real start edge.
                    val line = if (scrolls) Modifier.width(with(density) { naturalWidth.toDp() }) else Modifier.fillMaxWidth()
                    Text(
                        amount, line.testTag("basket_subtotal_text"),
                        color = color, style = style.copy(fontSize = size.sp), maxLines = 1
                    )
                }
            }
        }
    }
}

/** One-row checkout for keyboard-constrained views. Tapping the amount toggles the item list. */
@Composable
private fun CompactBasketBar(
    state: TraderUiState,
    expanded: Boolean,
    onToggle: () -> Unit,
    onReview: () -> Unit,
    onOptions: () -> Unit,
    amount: String = state.basketPreview(state.basketNetTotalExact, state.basket.pendingAmount())
) {
    val lang = state.language
    val palette = TraderTheme.palette
    val largeType = LocalDensity.current.fontScale > 1.5f
    val toggle = if (expanded) lang.tr("إخفاء السلة", "Hide basket") else lang.tr("عرض السلة", "Show basket")
    Row(Modifier.fillMaxWidth().background(palette.nav), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.weight(1f).heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = toggle, onClick = onToggle)
                .testTag("toggle_basket_drawer_button").padding(horizontal = 3.dp)
        ) {
            // At large text the disclosure moves above the amount, leaving its full width for money.
            Icon(
                if (expanded) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                null,
                if (largeType) Modifier.size(16.dp).align(Alignment.TopCenter).offset(y = (-4).dp)
                else Modifier.size(20.dp).align(Alignment.CenterStart),
                tint = palette.navText
            )
            CompactBasketAmount(
                amount, palette.navText,
                Modifier.fillMaxWidth().align(Alignment.Center).padding(start = if (largeType) 0.dp else 20.dp)
            )
        }
        Button(
            onClick = onReview,
            modifier = Modifier.heightIn(min = 48.dp).testTag("review_invoice_button"),
            colors = ButtonDefaults.buttonColors(containerColor = palette.phoneAction, contentColor = palette.onPhoneAction),
            contentPadding = PaddingValues(horizontal = 3.dp, vertical = 4.dp), shape = RoundedCornerShape(10.dp)
        ) {
            Text(
                lang.tr("مراجعة", "Review"),
                Modifier.semantics { contentDescription = lang.tr("مراجعة السلة", "Review Basket") },
                style = if (largeType) MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp)
                    else MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold
            )
        }
        IconButton(onClick = onOptions, modifier = Modifier.size(48.dp).testTag("open_sale_options_button")) {
            Icon(Icons.AutoMirrored.Filled.ReceiptLong, lang.tr("خيارات", "Options"), tint = palette.navText)
        }
    }
}

/**
 * Sticky Bottom Basket Dock & Bounded Expandable Drawer (ST-07):
 * - Quiet 48dp bar when empty with draft access.
 * - Elevated floating dock when active with item count and subtotal.
 * - The lines scroll independently of the persistent checkout controls.
 * - Primary button 'مراجعة السلة' invokes onProceedToPayment (navigates to Invoice Review).
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun BasketStickyBottomSheet(
    state: TraderUiState,
    isExpanded: Boolean,
    splitSpace: Constraints?,
    compactPhone: Boolean,
    onToggleExpand: () -> Unit,
    onIncrement: (Product) -> Unit,
    onDecrement: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClearBasket: () -> Unit,
    onProceedToPayment: () -> Unit,
    onOpenSaleOptions: () -> Unit,
    onIncrementLine: ((String) -> Unit)? = null,
    onDecrementLine: ((String) -> Unit)? = null,
    onRemoveLine: ((String) -> Unit)? = null
) {
    val lang = state.language
    val financial = TraderTheme.financial
    val hasItems = state.basket.isNotEmpty()
    val pending = state.basket.pendingAmount()
    val hasDiscount = state.hasDiscount
    val linkedCustomer = state.selectedCustomer

    if (!hasItems) {
        // Quiet, flat 48dp status bar when basket is empty (ST-06)
        Surface(
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .testTag("toggle_basket_drawer_button"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (linkedCustomer != null) {
                            lang.tr(
                                "حساب: ${linkedCustomer.name(lang)} • السلة فارغة",
                                "Account: ${linkedCustomer.name(lang)} • Basket empty"
                            )
                        } else {
                            lang.tr("السلة فارغة", "Basket empty")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = state.saleMoney(BigDecimal.ZERO),
                            style = MaterialTheme.typography.labelLarge.copy(
                                textDirection = TextDirection.Ltr
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.testTag("basket_subtotal_text")
                        )

                        if (LocalDensity.current.fontScale <= 1.5f) Text(
                            text = lang.tr("مراجعة السلة", "Review Basket"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.testTag("review_invoice_button")
                        )
                    }
                }

                // Point-of-sale draft recovery button
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.Start,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onOpenSaleOptions,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("open_saved_drafts_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.BookmarkBorder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (state.savedDrafts.isNotEmpty()) {
                                lang.tr(
                                    "المسودات (${WesternFormatters.formatInt(state.savedDrafts.size)})",
                                    "Saved drafts (${WesternFormatters.formatInt(state.savedDrafts.size)})"
                                )
                            } else {
                                lang.tr("المسودات والخيارات", "Drafts & Options")
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
        return
    }

    // Active Basket & Checkout Dock (ST-07)
    val summary = android.text.BidiFormatter.getInstance(lang.isRtl).unicodeWrap(state.basket.basketSummary(lang))
    val badge = state.basket.singleMeasuredLine(lang)?.let { WesternFormatters.formatQuantity(it.quantity) }
        ?: WesternFormatters.formatInt(state.basket.size)
    val dockLabel = when {
        hasDiscount -> lang.tr("الصافي بعد الخصم", "Net after discount")
        linkedCustomer != null -> linkedCustomer.name(lang)
        else -> lang.tr("$summary في السلة", "$summary in basket")
    }
    val total = state.basketPreview(state.basketNetTotalExact, pending)
    val split = splitSpace?.let { checkoutLayout(it, isExpanded, lang, badge, dockLabel, total) }
    val compactDock = compactPhone || split == SplitCheckout.Compact
    val edgeToEdge = compactDock || split == SplitCheckout.FullWidth
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 2.dp,
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (edgeToEdge) 0.dp else 16.dp, vertical = if (compactDock) 0.dp else 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Only the item list scrolls. Review, total and Collapse stay in the viewport.
            AnimatedVisibility(
                modifier = if (isExpanded) Modifier.weight(1f) else Modifier,
                visible = isExpanded,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(horizontal = if (edgeToEdge) 16.dp else 0.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (compactDock) summary else lang.tr(
                                "محتويات السلة ($summary)",
                                "Basket Items ($summary)"
                            ),
                            modifier = Modifier.weight(1f).testTag("basket_drawer_summary"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        TextButton(
                            onClick = onClearBasket,
                            enabled = !state.isResumingDraft,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("clear_basket_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = lang.tr("إفراغ السلة", "Clear"),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }

                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant
                    )

                    val productLineCounts = state.basketLineCountByProduct

                    state.basket.forEach { item ->
                        key(item.lineId) {
                            val stock = state.stockForLine(item)
                            val tagKey = if ((productLineCounts[item.product.id] ?: 0) == 1) item.product.id else item.lineId
                            val unitLabel = item.product.unit(lang).trim()
                            val showPack = unitLabel.any { it.isDigit() }
                            val unitSuffix = if (unitLabel.isNotEmpty() && !showPack) " $unitLabel" else ""
                            val stacked = LocalConfiguration.current.screenWidthDp < 360 || LocalDensity.current.fontScale > 1.15f
                            FlowRow(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                maxItemsInEachRow = if (stacked) 1 else 2,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(
                                    modifier = if (stacked) Modifier.fillMaxWidth() else Modifier.weight(1f).padding(end = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = item.product.name(lang),
                                        modifier = Modifier.testTag("basket_name_$tagKey"),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (showPack) BasketPackLabel(unitLabel, lang)
                                    Text(
                                        text = state.linePreview(item, unitSuffix),
                                        modifier = Modifier.testTag("basket_price_$tagKey"),
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            textDirection = TextDirection.Ltr
                                        ),
                                        fontWeight = FontWeight.Medium,
                                        color = when {
                                            stock.over -> MaterialTheme.colorScheme.error
                                            stock.cannotIncrement -> financial.warning
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                    BasketLineStockStatusText(stock, unitSuffix, lang)
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    IconButton(
                                        onClick = { onRemoveLine?.invoke(item.lineId) ?: onRemove(item.product.id) },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("basket_remove_$tagKey")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.DeleteOutline,
                                            contentDescription = lang.tr("حذف الصنف", "Remove item"),
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }

                                    IconButton(
                                        onClick = { onDecrementLine?.invoke(item.lineId) ?: onDecrement(item.product.id) },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("basket_dec_$tagKey")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Remove,
                                            contentDescription = lang.tr("إنقاص", "Decrease"),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }

                                    Text(
                                        text = WesternFormatters.formatInt(item.quantity),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.widthIn(min = 20.dp),
                                        maxLines = 1,
                                        softWrap = false
                                    )

                                    IconButton(
                                        onClick = { onIncrementLine?.invoke(item.lineId) ?: onIncrement(item.product) },
                                        enabled = !stock.cannotIncrement,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("basket_inc_$tagKey")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Add,
                                            contentDescription = lang.tr("زيادة", "Increase"),
                                            tint = if (stock.cannotIncrement) {
                                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                                            } else {
                                                MaterialTheme.colorScheme.primary
                                            },
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (hasDiscount) {
                        val subtotal = state.basketPreview(state.basketSubtotalExact, pending)
                        val discount = state.saleMoney(state.calculatedDiscountExact)
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                        Text(
                            text = lang.tr(
                                "المجموع الفرعي $subtotal • خصم -$discount",
                                "Subtotal $subtotal • Discount -$discount"
                            ),
                            style = MaterialTheme.typography.bodySmall.copy(
                                textDirection = TextDirection.Ltr
                            ),
                            color = financial.income,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant
                    )
                }
            }
            if (compactDock) {
                CompactBasketBar(state, isExpanded, onToggleExpand, onProceedToPayment, onOpenSaleOptions, total)
            } else BoxWithConstraints(modifier = Modifier.fillMaxWidth()
                .background(TraderTheme.palette.nav, RoundedCornerShape(16.dp))
                .padding(horizontal = 12.dp, vertical = checkoutPadding())) {
                val fontScale = LocalDensity.current.fontScale
                val stacked = if (split != null) split != SplitCheckout.SingleRow
                    else maxWidth < 380.dp || fontScale > 1.15f || maxHeight < 160.dp
                val bounded = split == null && constraints.hasBoundedHeight
                val largeType = fontScale > 1.5f
                val amountOnly = bounded && maxHeight < summaryHeight(fontScale)

                if (stacked) {
                    // Stacked 2-tier layout: Summary + Quiet Options on top, Full-width Review below
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(if (amountOnly) 0.dp else 8.dp)
                    ) {
                        Row(
                            modifier = if (bounded) {
                                Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                            } else Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Basket summary drawer trigger
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(
                                        role = Role.Button,
                                        onClickLabel = if (isExpanded) lang.tr("إخفاء السلة", "Hide basket")
                                            else lang.tr("عرض السلة", "Show basket"),
                                        onClick = onToggleExpand
                                    )
                                    .padding(end = 4.dp)
                                    .testTag("toggle_basket_drawer_button")
                            ) {
                                if (!largeType && !amountOnly) Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = TraderTheme.palette.navHover,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 36.dp, minHeight = 36.dp)
                                        .heightIn(min = 36.dp)
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(horizontal = 6.dp)
                                    ) {
                                        Text(
                                            text = badge,
                                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                            color = TraderTheme.palette.onTotal,
                                            softWrap = true
                                        )
                                    }
                                }

                                if (!largeType && !amountOnly) Spacer(modifier = Modifier.width(8.dp))
                                if (amountOnly) Icon(
                                    if (isExpanded) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                                    null, modifier = Modifier.size(16.dp), tint = TraderTheme.palette.totalCaption
                                )

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(1.dp)
                                ) {
                                    if (!amountOnly) Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Text(
                                            text = dockLabel,
                                            modifier = Modifier.weight(1f, fill = false),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (hasDiscount) TraderTheme.palette.brandMark else TraderTheme.palette.totalCaption,
                                            maxLines = if (largeType && split == null) 2 else 3,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Icon(
                                            imageVector = if (isExpanded) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                                            contentDescription = lang.tr("عرض أو إخفاء السلة", "Toggle basket details"),
                                            modifier = Modifier.size(16.dp),
                                            tint = TraderTheme.palette.totalCaption
                                        )
                                    }

                                    if (amountOnly) {
                                        CompactBasketAmount(total, TraderTheme.palette.onTotal)
                                    } else if (split != null) {
                                        CompactBasketAmount(total, TraderTheme.palette.onTotal, Modifier.fillMaxWidth(),
                                            MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, textDirection = TextDirection.Content))
                                    } else Text(
                                        text = total,
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontWeight = FontWeight.Bold,
                                            textDirection = TextDirection.Content
                                        ),
                                        color = TraderTheme.palette.onTotal,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("basket_subtotal_text")
                                    )
                                }
                            }

                            // Secondary Quiet Options button
                            if (largeType) IconButton(onClick = onOpenSaleOptions,
                                modifier = Modifier.size(48.dp).testTag("open_sale_options_button")) {
                                Icon(Icons.AutoMirrored.Filled.ReceiptLong, lang.tr("خيارات", "Options"),
                                    tint = TraderTheme.palette.totalCaption)
                            } else TextButton(
                                onClick = onOpenSaleOptions,
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("open_sale_options_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ReceiptLong,
                                    contentDescription = null,
                                    tint = TraderTheme.palette.totalCaption,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = lang.tr("خيارات", "Options"),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = TraderTheme.palette.totalCaption,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }

                        // Full-width Primary Review CTA (min 48dp, content never clipped)
                        Button(
                            onClick = onProceedToPayment,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = TraderTheme.palette.phoneAction,
                                contentColor = TraderTheme.palette.onPhoneAction
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("review_invoice_button")
                        ) {
                            Text(
                                text = lang.tr("مراجعة السلة", "Review Basket"),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2
                            )
                            if (fontScale <= 1.5f) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                } else {
                    // Single-row layout for standard viewports
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(
                                    role = Role.Button,
                                    onClick = onToggleExpand
                                )
                                .padding(end = 8.dp)
                                .testTag("toggle_basket_drawer_button")
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = TraderTheme.palette.navHover,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 40.dp, minHeight = 40.dp)
                                    .height(40.dp)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 6.dp)
                                ) {
                                    Text(
                                        text = badge,
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                        color = TraderTheme.palette.onTotal,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(10.dp))

                            Column(
                                modifier = Modifier.weight(1f, fill = false)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        text = dockLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (hasDiscount) TraderTheme.palette.brandMark else TraderTheme.palette.totalCaption,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Icon(
                                        imageVector = if (isExpanded) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                                        contentDescription = lang.tr("عرض أو إخفاء السلة", "Toggle basket details"),
                                        modifier = Modifier.size(16.dp),
                                        tint = TraderTheme.palette.totalCaption
                                    )
                                }
                                Text(
                                    text = total,
                                    style = MaterialTheme.typography.titleLarge.copy(
                                        fontWeight = FontWeight.Bold,
                                        textDirection = TextDirection.Content
                                    ),
                                    color = TraderTheme.palette.onTotal,
                                    modifier = Modifier.testTag("basket_subtotal_text")
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            TextButton(
                                onClick = onOpenSaleOptions,
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("open_sale_options_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ReceiptLong,
                                    contentDescription = null,
                                    tint = TraderTheme.palette.totalCaption,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = lang.tr("خيارات", "Options"),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = TraderTheme.palette.totalCaption,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }

                            Button(
                                onClick = onProceedToPayment,
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = TraderTheme.palette.phoneAction,
                                    contentColor = TraderTheme.palette.onPhoneAction
                                ),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("review_invoice_button")
                            ) {
                                Text(
                                    text = lang.tr("مراجعة السلة", "Review Basket"),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                    contentDescription = null,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private enum class SplitCheckout { Compact, Stacked, FullWidth, SingleRow }

// The catalog stays mounted while the independent cart changes height. Measure
// the text at the pane's real width before composing a single set of controls.
@Composable
private fun checkoutLayout(
    pane: Constraints,
    expanded: Boolean,
    lang: AppLanguage,
    badge: String,
    caption: String,
    amount: String
): SplitCheckout {
    val density = LocalDensity.current
    val type = MaterialTheme.typography
    val text = rememberTextMeasurer()
    val padding = checkoutPadding()
    return with(density) {
        val width = pane.maxWidth - 2 * (16.dp.roundToPx() + 12.dp.roundToPx())
        val tap = 48.dp.roundToPx()
        val rowGap = 6.dp.roundToPx()
        val reserved = if (expanded) tap + rowGap else 0
        val room = pane.maxHeight - reserved - 2 * (rowGap + padding.roundToPx())
        if (room < tap) return@with SplitCheckout.Compact

        // Calculate geometry once. A fractional-density pane can be just below
        // 380 dp even when its pixel width matches the rounded breakpoint.
        val large = fontScale > 1.5f
        val bold = type.titleMedium.copy(fontWeight = FontWeight.Bold)
        val digits = if (large) 0 else text.measure(badge, bold).size.width + 2 * rowGap
        val options = if (large) tap else {
            val title = text.measure(lang.tr("خيارات", "Options"), type.labelMedium).size.width
            maxOf(ButtonDefaults.MinWidth.roundToPx(), 2 * 8.dp.roundToPx() + 16.dp.roundToPx() + 4.dp.roundToPx() + title)
        }
        val reviewLabel = lang.tr("مراجعة السلة", "Review Basket")
        val reviewStyle = type.titleSmall.copy(fontWeight = FontWeight.Bold)
        if (width.toDp() >= 380.dp && fontScale <= 1.15f) {
            val label = text.measure(caption, type.labelMedium, softWrap = false).size
            val money = text.measure(amount, type.titleLarge.copy(fontWeight = FontWeight.Bold), softWrap = false).size
            val button = text.measure(reviewLabel, reviewStyle, softWrap = false).size.width +
                2 * 14.dp.roundToPx() + rowGap + 17.dp.roundToPx()
            val summary = maxOf(40.dp.roundToPx(), digits) + 10.dp.roundToPx() + 8.dp.roundToPx() +
                maxOf(label.width + 3.dp.roundToPx() + 16.dp.roundToPx(), money.width)
            if (summary + options + rowGap + button <= width) {
                val height = maxOf(tap, maxOf(label.height, 16.dp.roundToPx()) + money.height)
                return@with if (room >= height) SplitCheckout.SingleRow else SplitCheckout.Compact
            }
        }

        // In a stacked checkout, large text uses an icon-only Options button and no badge.
        val amountHeight = text.measure(amount, bold, softWrap = false).size.height
        val count = if (large) 0 else maxOf(36.dp.roundToPx(), digits) + 8.dp.roundToPx()
        val arrow = 16.dp.roundToPx()
        fun fits(available: Int): Boolean {
            val labelWidth = available - options - count - 4.dp.roundToPx() - 3.dp.roundToPx() - arrow
            if (labelWidth <= 0) return false
            val label = text.measure(caption, type.labelSmall, maxLines = 3,
                constraints = Constraints(maxWidth = labelWidth)).size.height
            val top = maxOf(tap, maxOf(label, arrow) + 1.dp.roundToPx() + amountHeight)
            val review = text.measure(reviewLabel, reviewStyle, maxLines = 2,
                constraints = Constraints(maxWidth = available - 2 * rowGap)).size.height
            return room >= top + 8.dp.roundToPx() + maxOf(tap, review + 2 * rowGap)
        }
        // Recover the outer margins before dropping the caption for a long selling unit.
        when {
            fits(width) -> SplitCheckout.Stacked
            fits(width + 2 * 16.dp.roundToPx()) -> SplitCheckout.FullWidth
            else -> SplitCheckout.Compact
        }
    }
}

/**
 * Adaptive Wide Screen POS Cart Pane (840dp+):
 * - Persistent right-hand cart panel for tablet viewports.
 * - Standard StitchCard styling with 12dp radii and clear status badges.
 */
@Composable
private fun WidePersistentCartPane(
    state: TraderUiState,
    onIncrement: (Product) -> Unit,
    onDecrement: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClearBasket: () -> Unit,
    onProceedToPayment: () -> Unit,
    onOpenSaleOptions: () -> Unit,
    onIncrementLine: ((String) -> Unit)? = null,
    onDecrementLine: ((String) -> Unit)? = null,
    onRemoveLine: ((String) -> Unit)? = null
) {
    val lang = state.language
    val financial = TraderTheme.financial
    val hasItems = state.basket.isNotEmpty()
    val pending = state.basket.pendingAmount()
    val hasDiscount = state.hasDiscount
    val linkedCustomer = state.selectedCustomer

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${lang.tr("سلة البيع", "Active Cart")} (${state.basket.basketSummary(lang)})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (linkedCustomer != null) {
                    Text(
                        text = lang.tr(
                            "الزبون: ${linkedCustomer.name(lang)}",
                            "Customer: ${linkedCustomer.name(lang)}"
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            if (hasItems) {
                TextButton(
                    onClick = onClearBasket,
                    enabled = !state.isResumingDraft,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("clear_basket_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = lang.tr("إفراغ", "Clear"),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        if (!hasItems) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = lang.tr(
                        "السلة فارغة • اختر أصنافاً من القائمة",
                        "Cart is empty • Select items from catalog"
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            val productLineCounts = state.basketLineCountByProduct

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(state.basket, key = { it.lineId }) { item ->
                    val stock = state.stockForLine(item)
                    val tagKey = if ((productLineCounts[item.product.id] ?: 0) == 1) item.product.id else item.lineId
                    val unitLabel = item.product.unit(lang).trim()
                    val showPack = unitLabel.any { it.isDigit() }
                    val unitSuffix = if (unitLabel.isNotEmpty() && !showPack) " $unitLabel" else ""

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = item.product.name(lang),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.testTag("basket_name_$tagKey")
                                )
                                if (showPack) BasketPackLabel(unitLabel, lang)
                                Text(
                                    text = state.linePreview(item, unitSuffix),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        textDirection = TextDirection.Ltr
                                    ),
                                    color = if (stock.over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold
                                )
                                BasketLineStockStatusText(stock, unitSuffix, lang)
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(lang.tr("كمية السطر", "Line quantity"),
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                IconButton(
                                    onClick = { onRemoveLine?.invoke(item.lineId) ?: onRemove(item.product.id) },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("basket_remove_$tagKey")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = lang.tr("حذف السطر", "Remove line"),
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { onDecrementLine?.invoke(item.lineId) ?: onDecrement(item.product.id) },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("basket_dec_$tagKey")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Remove,
                                        contentDescription = lang.tr("إنقاص كمية السطر", "Decrease line quantity"),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Text(
                                    text = WesternFormatters.formatInt(item.quantity),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 4.dp).testTag("basket_qty_$tagKey")
                                )
                                IconButton(
                                    onClick = { onIncrementLine?.invoke(item.lineId) ?: onIncrement(item.product) },
                                    enabled = !stock.cannotIncrement,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("basket_inc_$tagKey")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = lang.tr("زيادة كمية السطر", "Increase line quantity"),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (hasDiscount) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = lang.tr("المجموع الفرعي", "Subtotal"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = state.basketPreview(state.basketSubtotalExact, pending),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = lang.tr("الخصم", "Discount"),
                        style = MaterialTheme.typography.bodySmall,
                        color = financial.income
                    )
                    Text(
                        text = "-${state.saleMoney(state.calculatedDiscountExact)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = financial.income,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (pending == null) lang.tr("المبلغ المطلوب", "Total Due")
                        else lang.tr("المجموع", "Total"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = state.basketPreview(state.basketNetTotalExact, pending),
                    style = MaterialTheme.typography.titleLarge.copy(
                        textDirection = TextDirection.Ltr
                    ),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.testTag("basket_subtotal_text")
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StitchTonalButton(
                onClick = onOpenSaleOptions,
                shape = RoundedCornerShape(10.dp),
                enabled = hasItems,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("open_sale_options_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ReceiptLong,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = lang.tr("خيارات", "Options"),
                    style = MaterialTheme.typography.labelLarge
                )
            }

            Button(
                onClick = onProceedToPayment,
                shape = RoundedCornerShape(10.dp),
                enabled = hasItems,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .weight(1.5f)
                    .heightIn(min = 48.dp)
                    .testTag("review_invoice_button")
            ) {
                Text(
                    text = lang.tr("مراجعة السلة", "Review Basket"),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

// Both rows use the same product stock. An editable line must leave the
// stock already claimed by other selling units or prices in this basket.
private fun TraderUiState.stockForLine(item: BasketItem): SaleStock {
    val availability = scopedAvailabilityFor(item.product)
    return SaleStock(
        item.product, availability, basketBaseDemandExact(item.product.id),
        insufficient = item.product.id in insufficientStockProductIds,
        limitBase = remainingBaseForLine(item, availability.availableQuantityExact)
    )
}

// A full +1 step may be unavailable while a smaller measured quantity still fits.
private class SaleStock(
    product: Product,
    availability: ScopedProductAvailability,
    demand: BigDecimal,
    insufficient: Boolean = false,
    private val limitBase: BigDecimal = availability.availableQuantityExact
) {
    private val tracked = availability.isStockTracked
    private val conversion = product.normalizedConversionToBase()
    private val packaged = product.isPackagedUnit()
    private val available = availability.availableQuantityExact
    private val remaining = available - demand
    val out = tracked && available.signum() <= 0
    val over = insufficient || (tracked && remaining.signum() < 0)
    val cannotIncrement = tracked && remaining < conversion

    private fun inUnits(base: BigDecimal) =
        if (packaged) maxUnitQuantityForBaseStock(base, conversion) else base

    fun notice(lang: AppLanguage, basketUnit: String? = null): String? {
        if (!tracked) return null
        if (out) return if (basketUnit == null) lang.tr("نفد", "Out")
            else lang.tr("غير متوفر بالمخزون (0$basketUnit)", "Out of stock (0$basketUnit)")
        if (packaged && available < conversion) {
            return if (basketUnit == null) lang.tr("المتاح أقل من عبوة واحدة", "Less than 1 package available")
                else lang.tr("المتاح أقل من عبوة واحدة (0$basketUnit)", "Less than 1 package available (0$basketUnit)")
        }
        if (over || remaining.signum() == 0 || (packaged && cannotIncrement)) {
            val limit = WesternFormatters.formatQuantity(inUnits(limitBase)) + basketUnit.orEmpty()
            return when {
                over -> lang.tr("يتجاوز المتاح ($limit)", "Exceeds available ($limit)")
                basketUnit != null -> lang.tr("الحد الأقصى ($limit)", "Max stock ($limit)")
                else -> lang.tr("الحد الأقصى ($limit)", "Max ($limit)")
            }
        }
        val left = inUnits(remaining)
        if (left >= BigDecimal("5")) return null
        val amount = WesternFormatters.formatQuantity(left) + basketUnit.orEmpty()
        return lang.tr("متبقي $amount", "Only $amount left")
    }
}

@Composable
private fun StockBadge(stock: SaleStock, lang: AppLanguage) {
    val text = stock.notice(lang) ?: return
    StitchBadge(text, tone = if (stock.out || stock.over) StitchBadgeTone.DANGER else StitchBadgeTone.WARNING)
}

@Composable
private fun BasketLineStockStatusText(stock: SaleStock, unitSuffix: String, lang: AppLanguage) {
    if (!stock.over && !stock.cannotIncrement) return
    Text(
        text = stock.notice(lang, unitSuffix) ?: return,
        style = MaterialTheme.typography.labelSmall,
        color = if (stock.over) MaterialTheme.colorScheme.error else TraderTheme.financial.warning
    )
}
