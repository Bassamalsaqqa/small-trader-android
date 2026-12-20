package com.example.ui.screens

import java.math.BigDecimal
import com.example.viewmodel.MissingProductEditStatus
import com.example.viewmodel.ReadStatus
import com.example.model.TraderScreen
import androidx.compose.material3.CircularProgressIndicator
import com.example.data.mobile.merchantread.LiveStockMovementHistory
import com.example.data.mobile.merchantread.StockMovementItem
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddShoppingCart
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.model.AppLanguage
import com.example.data.ProductionTraderRepository.EditReview
import com.example.model.ProductEditSnapshot
import com.example.model.CatalogDraft
import com.example.model.Product
import com.example.model.ProductCategory
import com.example.model.StockMovement
import com.example.model.WesternFormatters
import com.example.ui.components.SelectAllNumericOutlinedTextField
import com.example.ui.components.StitchBadge
import com.example.ui.components.StitchBadgeTone
import com.example.ui.components.StitchBidiUtils
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.TraderTheme
import com.example.viewmodel.TraderUiState
import java.math.RoundingMode

private enum class CatalogStockFilter {
    ALL,
    LOW_OR_OUT,
    OUT_OF_STOCK,
    NON_STOCK
}

@Composable
fun ProductsCatalogScreen(
    state: TraderUiState,
    onSearchChange: (String) -> Unit,
    onCategorySelect: (ProductCategory) -> Unit,
    onProductClick: (Product) -> Unit,
    onAddProductToSale: (Product) -> Unit = {},
    onQuickRestock: (Product) -> Unit = {},
    launchCreate: Boolean = false,
    onLaunchConsumed: () -> Unit = {},
    onOpenPurchases: () -> Unit = {},
    launchLowStock: Boolean = false,
    onLowStockConsumed: () -> Unit = {},
    onSaveProduct: ((productId: String?, nameAr: String, category: ProductCategory, unitAr: String, barcode: String, priceIls: BigDecimal, costIls: BigDecimal?, minStockThreshold: Int, initialStock: Int, warehouseAr: String, lotBatchCode: String, expiryDate: String?, isWeightedDisplayOnly: Boolean) -> Unit)? = null,
    onRetryRefresh: (() -> Unit)? = null,
    onCreateLive: (() -> Unit)? = null
) {
    val createDraft = rememberSaveableStateHolder()
    val readStatus = state.readStatusFor(TraderScreen.PRODUCTS_CATALOG)
    val lang = state.language
    val canEditProducts = state.currentSession.canEditProducts()
    val canViewCost = state.currentSession.canViewCost()
    val isDemo = state.currentSession.isDemoSession
    // Keep restored demo-only filters out of a live catalog after activity recreation.
    var stockFilter by key(isDemo) { rememberSaveable { mutableStateOf(CatalogStockFilter.ALL) } }
    var isCreateProductOpen by rememberSaveable { mutableStateOf(false) }
    var isStockTransferPreviewOpen by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(canEditProducts) {
        if (!canEditProducts) {
            isCreateProductOpen = false
            isStockTransferPreviewOpen = false
        }
    }
    fun create() {
        if (isDemo) isCreateProductOpen = true else onCreateLive?.invoke()
    }
    LaunchedEffect(launchCreate) {
        if (launchCreate && canEditProducts) {
            create()
            onLaunchConsumed()
        }
    }
    LaunchedEffect(launchLowStock) {
        if (launchLowStock) {
            stockFilter = if (isDemo) CatalogStockFilter.LOW_OR_OUT else CatalogStockFilter.ALL
            onLowStockConsumed()
        }
    }
    val activeProducts = if (state.isScopeInvalidated) emptyList() else state.products
    val hasMoreCatalog = !state.isScopeInvalidated && state.productsHasMore
    val (lowOrOutCount, outOfStockCount, nonStockCount) = remember(activeProducts, isDemo) {
        var lowOrOut = 0
        var outOfStock = 0
        var nonStock = 0
        for (product in activeProducts) {
            if (product.isStockTracked) {
                if (product.isLowStock) lowOrOut++
                if (product.isOutOfStock) outOfStock++
            } else {
                nonStock++
            }
        }
        Triple(if (isDemo) lowOrOut else 0, outOfStock, nonStock)
    }
    val visibleCategories = state.visibleProductCategories
    val effectiveSelectedCategory = state.effectiveSelectedCategory

    val displayedProducts = remember(state.filteredProducts, stockFilter) {
        state.filteredProducts.filter { product ->
            when (stockFilter) {
                CatalogStockFilter.ALL -> true
                CatalogStockFilter.LOW_OR_OUT -> product.isStockTracked && product.isLowStock
                CatalogStockFilter.OUT_OF_STOCK -> product.isOutOfStock
                CatalogStockFilter.NON_STOCK -> !product.isStockTracked
            }
        }
    }
    val isDebouncingOrSearching = state.isDebouncingOrSearchingProducts

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("products_catalog_screen")
    ) {
        CatalogControls {
            // Title, Live Pulse & Quick Add Action Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = lang.tr("إدارة المخزون والمنتجات", "Inventory & Products"),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (!state.isScopeInvalidated) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (lowOrOutCount > 0) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .background(TraderTheme.financial.warning, shape = RoundedCornerShape(4.dp))
                                )
                            }
                            Text(
                                text = if (hasMoreCatalog) {
                                    if (lowOrOutCount > 0) {
                                        lang.tr(
                                            "${WesternFormatters.formatInt(activeProducts.size)}+ صنفاً مسجلاً (كتالوج جزئي) — ${WesternFormatters.formatInt(lowOrOutCount)} بحاجة لإعادة طلب",
                                            "${WesternFormatters.formatInt(activeProducts.size)}+ registered (partial catalog) — ${WesternFormatters.formatInt(lowOrOutCount)} need reorder"
                                        )
                                    } else {
                                        lang.tr(
                                            "${WesternFormatters.formatInt(activeProducts.size)}+ صنفاً مسجلاً (كتالوج جزئي)",
                                            "${WesternFormatters.formatInt(activeProducts.size)}+ registered (partial catalog)"
                                        )
                                    }
                                } else if (lowOrOutCount > 0) {
                                    lang.tr(
                                        "${WesternFormatters.formatInt(activeProducts.size)} صنفاً مسجلاً — ${WesternFormatters.formatInt(lowOrOutCount)} بحاجة لإعادة طلب",
                                        "${WesternFormatters.formatInt(activeProducts.size)} registered — ${WesternFormatters.formatInt(lowOrOutCount)} need reorder"
                                    )
                                } else if (!isDemo) {
                                    val count = WesternFormatters.formatInt(activeProducts.size)
                                    lang.tr("$count صنفاً مسجلاً", "$count registered")
                                } else {
                                    lang.tr(
                                        "${WesternFormatters.formatInt(activeProducts.size)} صنفاً مسجلاً — المخزون مكتمل",
                                        "${WesternFormatters.formatInt(activeProducts.size)} registered — stock full"
                                    )
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (canEditProducts && (if (isDemo) onSaveProduct != null else onCreateLive != null)) {
                    Button(
                        onClick = ::create,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("add_product_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = lang.tr("إضافة صنف", "Add Product"),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                        )
                    }
                }
            }

            // Integrated Search Field
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = onSearchChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("catalog_search_input"),
                singleLine = true,
                placeholder = {
                    Text(
                        text = lang.tr(
                            "ابحث باسم الصنف، العبوة أو الباركود...",
                            "Search by product name, unit, or barcode..."
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                },
                trailingIcon = {
                    if (isDebouncingOrSearching || state.searchQuery.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isDebouncingOrSearching) {
                                CircularProgressIndicator(
                                    modifier = Modifier
                                        .padding(horizontal = 6.dp)
                                        .size(20.dp)
                                        .testTag("product_search_progress"),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            if (state.searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = { onSearchChange("") },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("catalog_clear_search_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Clear,
                                        contentDescription = lang.tr("مسح البحث", "Clear search")
                                    )
                                }
                            }
                        }
                    }
                },
                shape = RoundedCornerShape(10.dp)
            )

            // Secondary Utility: Warehouses, Transfer & Expiry Preview
            OutlinedButton(
                onClick = { isStockTransferPreviewOpen = true },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .testTag("open_stock_transfer_preview_button")
            ) {
                Icon(Icons.Default.Inventory2, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = lang.tr("المستودعات والجرد والصلاحية", "Warehouses, Counts & Expiry"),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Inward Goods / Purchases Banner (Strictly guarded for Supplier Managers)
            if (state.currentSession.canManageSuppliers()) {
                val pendingReceiptBillsCount = remember(state.purchaseBills) {
                    state.purchaseBills.count(PurchasesFilter.AWAITING_RECEIPT::matches)
                }
                Surface(
                    onClick = onOpenPurchases,
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 44.dp)
                        .testTag("open_purchases_banner")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Inventory2,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Column {
                                Text(
                                    text = lang.tr("فواتير المشتريات والتوريد", "Purchases & Inward Goods"),
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = lang.tr("سجل فواتير الموردين ومتابعة استلام البضائع", "Supplier bills & goods receipt"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (state.hasCompletePurchaseHistory && pendingReceiptBillsCount > 0) {
                            StitchBadge(
                                text = lang.tr(
                                    "${WesternFormatters.formatInt(pendingReceiptBillsCount)} بانتظار الاستلام",
                                    "$pendingReceiptBillsCount awaiting receipt"
                                ),
                                tone = StitchBadgeTone.WARNING
                            )
                        }
                    }
                }
            }

            if (hasMoreCatalog && state.searchQuery.isBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.3f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("catalog_limited_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = lang.tr(
                                "يتم عرض أول ${WesternFormatters.formatInt(activeProducts.size)} صنفاً مسجلاً فقط — استخدم البحث للوصول المباشر إلى بقية الأصناف على الخادم.",
                                "Showing the first ${WesternFormatters.formatInt(activeProducts.size)} registered items only — use search to query the full server catalog."
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }

            // Category Browsing Filter Chips (hide unmapped categories in production when none can match)
            if (state.currentSession.isDemoSession || visibleCategories.size > 1) {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(visibleCategories, key = { it.name }) { cat ->
                        FilterChip(
                            selected = effectiveSelectedCategory == cat,
                            onClick = { onCategorySelect(cat) },
                            label = { Text(cat.label(lang)) },
                            modifier = Modifier.testTag("catalog_category_${cat.name}")
                        )
                    }
                }
            }

            // Inventory Availability Filter Chips
            if (!state.isScopeInvalidated) {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        FilterChip(
                            selected = stockFilter == CatalogStockFilter.ALL,
                            onClick = { stockFilter = CatalogStockFilter.ALL },
                            label = {
                                val allCountStr = if (hasMoreCatalog) "${WesternFormatters.formatInt(activeProducts.size)}+" else WesternFormatters.formatInt(activeProducts.size)
                                Text(
                                    lang.tr(
                                        "كل الأصناف ($allCountStr)",
                                        "All ($allCountStr)"
                                    )
                                )
                            },
                            modifier = Modifier.testTag("catalog_stock_filter_ALL")
                        )
                    }
                    if (isDemo) {
                        item {
                            FilterChip(
                                selected = stockFilter == CatalogStockFilter.LOW_OR_OUT,
                                onClick = { stockFilter = CatalogStockFilter.LOW_OR_OUT },
                                label = {
                                    Text(
                                        lang.tr(
                                            "نواقص (${WesternFormatters.formatInt(lowOrOutCount)})",
                                            "Needs Restock (${WesternFormatters.formatInt(lowOrOutCount)})"
                                        )
                                    )
                                },
                                modifier = Modifier.testTag("catalog_stock_filter_LOW")
                            )
                        }
                    }
                    if (outOfStockCount > 0 || stockFilter == CatalogStockFilter.OUT_OF_STOCK) {
                        item {
                            FilterChip(
                                selected = stockFilter == CatalogStockFilter.OUT_OF_STOCK,
                                onClick = { stockFilter = CatalogStockFilter.OUT_OF_STOCK },
                                label = {
                                    Text(
                                        lang.tr(
                                            "نفد المخزون (${WesternFormatters.formatInt(outOfStockCount)})",
                                            "Out of Stock (${WesternFormatters.formatInt(outOfStockCount)})"
                                        )
                                    )
                                },
                                modifier = Modifier.testTag("catalog_stock_filter_OUT")
                            )
                        }
                    }
                    if (nonStockCount > 0) {
                        item {
                            FilterChip(
                                selected = stockFilter == CatalogStockFilter.NON_STOCK,
                                onClick = { stockFilter = CatalogStockFilter.NON_STOCK },
                                label = {
                                    Text(
                                        lang.tr(
                                            "بدون جرد (${WesternFormatters.formatInt(nonStockCount)})",
                                            "Non-Stock (${WesternFormatters.formatInt(nonStockCount)})"
                                        )
                                    )
                                },
                                modifier = Modifier.testTag("catalog_stock_filter_NON_STOCK")
                            )
                        }
                    }
                }
            }
        }

        // Section Title & Items Count
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = lang.tr("قائمة الأصناف المعروضة", "Catalog Products"),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!state.isScopeInvalidated) {
                val categoryTotal = remember(
                    state.isScopeInvalidated,
                    state.searchQuery,
                    stockFilter,
                    state.products,
                    effectiveSelectedCategory
                ) {
                    if (state.searchQuery.isBlank() && stockFilter == CatalogStockFilter.ALL) {
                        state.categoryProductCount(effectiveSelectedCategory)
                    } else {
                        0
                    }
                }
                Text(
                    text = if (state.searchQuery.isBlank() && stockFilter == CatalogStockFilter.ALL) {
                        val total = categoryTotal
                        val totalSuffix = if (hasMoreCatalog) "+" else ""
                        if (total > displayedProducts.size) lang.tr(
                            "عرض ${WesternFormatters.formatInt(displayedProducts.size)} من أصل ${WesternFormatters.formatInt(total)}$totalSuffix",
                            "Showing ${WesternFormatters.formatInt(displayedProducts.size)} of ${WesternFormatters.formatInt(total)}$totalSuffix"
                        ) else lang.tr(
                            "${WesternFormatters.formatInt(displayedProducts.size)}$totalSuffix صنف",
                            "${WesternFormatters.formatInt(displayedProducts.size)}$totalSuffix items"
                        )
                    } else lang.tr(
                        "${WesternFormatters.formatInt(displayedProducts.size)} صنف",
                        "${WesternFormatters.formatInt(displayedProducts.size)} items"
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
        )

        // Scannable Product Directory List (Lower area preserved as approved; keeps matching results during debounce)
        val guardState = state.catalogGuardState(hasDisplayedProducts = displayedProducts.isNotEmpty())
        if (guardState != null) {
            CatalogGuardNotice(
                guardState = guardState,
                lang = lang,
                searchQuery = state.searchQuery,
                searchError = state.productSearchError,
                onRetrySearch = onSearchChange,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )
        } else if (displayedProducts.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (state.searchQuery.isBlank() && state.products.isEmpty() && readStatus != ReadStatus.READY) {
                        CatalogLoadStatus(readStatus, lang, onRetryRefresh)
                    } else {
                        Text(
                            text = lang.tr(
                                "لا توجد أصناف مطابقة للبحث أو التصنيف المحدد",
                                "No products match the current search or filter"
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (state.searchQuery.isNotBlank() ||
                            effectiveSelectedCategory != ProductCategory.ALL ||
                            stockFilter != CatalogStockFilter.ALL
                        ) {
                            TextButton(
                                onClick = {
                                    onSearchChange("")
                                    onCategorySelect(ProductCategory.ALL)
                                    stockFilter = CatalogStockFilter.ALL
                                }
                            ) {
                                Text(lang.tr("إعادة ضبط الفلاتر وعرض الكل", "Reset Filters & Show All"))
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(displayedProducts, key = { it.id }) { product ->
                    CatalogDirectoryRow(
                        product = product,
                        lang = lang,
                        canViewCost = canViewCost,
                        currency = state.businessInfo.defaultCurrency,
                        onClick = { onProductClick(product) }
                    )
                }
            }
        }
    }

    if (isDemo && canEditProducts && isCreateProductOpen && onSaveProduct != null) {
        createDraft.SaveableStateProvider("product_${state.products.size}") {
            ProductEditorDialog(
                initialProduct = null,
                lang = lang,
                onDismiss = { isCreateProductOpen = false },
                onConfirmSave = { pid, nameAr, cat, unitAr, barcode, price, cost, minThreshold, initialStock, warehouse, lot, expiry, isWeighted ->
                    onSaveProduct(pid, nameAr, cat, unitAr, barcode, price, cost, minThreshold, initialStock, warehouse, lot, expiry, isWeighted)
                    isCreateProductOpen = false
                }
            )
        }
    }

    if (isStockTransferPreviewOpen) {
        StockCountTransferPreviewDialog(
            products = state.products,
            lang = lang,
            onDismiss = { isStockTransferPreviewOpen = false }
        )
    }
}

@Composable
private fun CatalogDirectoryRow(
    product: Product,
    lang: AppLanguage,
    canViewCost: Boolean,
    currency: String,
    onClick: () -> Unit
) {
    val isOutOfStock = product.isOutOfStock
    val isLowStock = !isOutOfStock && product.isLowStock

    val available = WesternFormatters.formatQuantity(product.stockCountExact).let { quantity ->
        val stockUnit = product.stockUnit(lang)
        if (stockUnit == product.unit(lang)) quantity else "$quantity $stockUnit"
    }
    val stockBadgeText = when {
        !product.isStockTracked -> lang.tr("بدون جرد", "Non-stock")
        isOutOfStock -> lang.tr("نفد (0)", "Out (0)")
        isLowStock -> lang.tr(
            "منخفض: $available",
            "Low: $available"
        )
        else -> lang.tr(
            "متوفر: $available",
            "In stock: $available"
        )
    }

    val stockBadgeBg = when {
        !product.isStockTracked -> MaterialTheme.colorScheme.surfaceVariant
        isOutOfStock -> TraderTheme.financial.debitContainer
        isLowStock -> TraderTheme.financial.warningContainer
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
    }

    val stockBadgeTextColor = when {
        !product.isStockTracked -> MaterialTheme.colorScheme.onSurfaceVariant
        isOutOfStock -> TraderTheme.financial.onDebitContainer
        isLowStock -> TraderTheme.financial.onWarningContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("catalog_item_${product.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left/Start: Product Name + Unit + Category + Barcode (no cost or cart buttons here)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = product.name(lang),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = product.unit(lang),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "•",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                    Text(
                        text = product.category.label(lang),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (product.barcode.isNotBlank()) {
                        Text(
                            text = "•",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Text(
                                text = product.barcode,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            // Right/End: Selling Price + Restrained Availability Pill
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = WesternFormatters.formatCurrency(product.priceExact, currency),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    color = MaterialTheme.colorScheme.onSurface
                )

                if (canViewCost && product.isStockTracked && product.costExact != null) {
                    Text(
                        text = "${lang.tr("التكلفة:", "Cost:")} ${WesternFormatters.formatCurrency(product.costExact, currency)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = stockBadgeBg
                ) {
                    Text(
                        text = stockBadgeText,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = stockBadgeTextColor,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun ProductDetailScreen(
    state: TraderUiState,
    onBack: () -> Unit,
    onUpdatePrice: (expected: Product, newPrice: BigDecimal, onComplete: (Boolean) -> Unit) -> Unit,
    onAdjustStock: (productId: String, delta: Int, reason: String) -> Unit,
    onAddToBasket: (Product) -> Unit = {},
    onDismissFeedback: (() -> Unit)? = null,
    onSaveProduct: ((productId: String?, nameAr: String, category: ProductCategory, unitAr: String, barcode: String, priceIls: BigDecimal, costIls: BigDecimal?, minStockThreshold: Int, initialStock: Int, warehouseAr: String, lotBatchCode: String, expiryDate: String?, isWeightedDisplayOnly: Boolean) -> Unit)? = null,
    onAdjustStockWithResult: ((productId: String, delta: Int, reason: String, onComplete: (Boolean) -> Unit) -> Unit)? = null,
    onRetryHistory: ((String) -> Unit)? = null,
    loadEdit: (suspend (String) -> ProductEditSnapshot)? = null,
    saveEdit: (suspend (ProductEditSnapshot, CatalogDraft) -> Unit)? = null,
    reviewEdit: (suspend (String) -> EditReview?)? = null,
    retryEdit: (suspend (EditReview) -> Unit)? = null
) {
    val lang = state.language
    val product = state.selectedProductForDetail
    if (product == null) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                when (state.missingProductEditStatus) {
                    MissingProductEditStatus.CONFIRMED -> lang.tr(
                        "تم تأكيد التعديل، لكن تعذّر تحديث بيانات الصنف.",
                        "Change confirmed, but the product could not be refreshed."
                    )
                    MissingProductEditStatus.UNCONFIRMED -> lang.tr(
                        "لم يتأكد حفظ التعديل وتعذّر تحديث بيانات الصنف. افتح الصنف مجددًا وراجع الطلب السابق قبل إعادة الإرسال.",
                        "Change unconfirmed. The product could not be refreshed. Reopen the product and review the previous request before resending."
                    )
                    null -> lang.tr("بيانات الصنف غير متاحة.", "Product details unavailable.")
                }
            )
            Button(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(lang.tr("رجوع", "Back"))
            }
        }
        return
    }
    val canEditProducts = state.currentSession.canEditProducts()
    val canViewCost = state.currentSession.canViewCost()
    val canAdjustStock = state.currentSession.canAdjustStock()
    val isDemo = state.currentSession.isDemoSession
    val liveHistory = if (!isDemo && state.selectedProductHistory?.productId == product.id) {
        state.selectedProductHistory
    } else null
    val historyError = if (!isDemo && liveHistory == null) state.productHistoryError else null
    val isHistoryLoading = !isDemo && liveHistory == null && (state.isLoadingProductHistory || historyError == null)

    val movements = remember(state.stockMovements, product.id) {
        state.stockMovements.filter { it.productId == product.id }
    }

    var priceSupported by remember(product, isDemo, canEditProducts) { mutableStateOf(isDemo) }
    LaunchedEffect(product, isDemo, canEditProducts) {
        if (!isDemo && canEditProducts && loadEdit != null) {
            priceSupported = try {
                loadEdit(product.id).supportsPrice(product.productUnitId)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
        }
    }
    var isEditPriceOpen by rememberSaveable(product.id) { mutableStateOf(false) }
    var isAdjustStockOpen by rememberSaveable(product.id) { mutableStateOf(false) }
    var isEditProductOpen by rememberSaveable(product.id) { mutableStateOf(false) }

    LaunchedEffect(canEditProducts, canAdjustStock) {
        if (!canEditProducts) {
            isEditPriceOpen = false
            isEditProductOpen = false
        }
        if (!canAdjustStock) isAdjustStockOpen = false
    }
    val feedbackMessage = lang.tr(
        state.lastInventoryActionMessageAr ?: "",
        state.lastInventoryActionMessageEn ?: ""
    ).takeIf { it.isNotBlank() }

    val isOutOfStock = product.isOutOfStock
    val isLowStock = !isOutOfStock && product.isLowStock

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("product_detail_screen")
    ) {

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("product_detail_list"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Feedback Banner after Price or Stock Update
            if (feedbackMessage != null) {
                item {
                    val isError = state.isInventoryActionError
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isError) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            TraderTheme.financial.incomeContainer
                        },
                        border = BorderStroke(
                            1.dp,
                            if (isError) {
                                MaterialTheme.colorScheme.error.copy(alpha = 0.4f)
                            } else {
                                TraderTheme.financial.income.copy(alpha = 0.4f)
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("product_detail_feedback_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = if (isError) Icons.Default.Warning else Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = if (isError) {
                                        MaterialTheme.colorScheme.onErrorContainer
                                    } else {
                                        TraderTheme.financial.income
                                    },
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = feedbackMessage,
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (isError) {
                                        MaterialTheme.colorScheme.onErrorContainer
                                    } else {
                                        TraderTheme.financial.income
                                    }
                                )
                            }
                            if (onDismissFeedback != null) {
                                IconButton(
                                    onClick = onDismissFeedback,
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Clear,
                                        contentDescription = lang.tr("إغلاق", "Dismiss"),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Card 1: Product Concise Identity Card
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Category Chip & Unit Row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                                ) {
                                    Text(
                                        text = product.category.label(lang),
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }

                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant
                                ) {
                                    Text(
                                        text = product.unit(lang),
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (product.isWeightedDisplayOnly) {
                                    StitchBadge(
                                        text = lang.tr("صنف وزني", "Weighted Item"),
                                        tone = StitchBadgeTone.PRIMARY
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (product.isStockTracked) {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.secondaryContainer
                                    }
                                ) {
                                    Text(
                                        text = if (product.isStockTracked) {
                                            lang.tr("صنف مخزني", "Stock Item")
                                        } else {
                                            lang.tr("بدون جرد", "Non-Stock")
                                        },
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (product.isStockTracked) {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        } else {
                                            MaterialTheme.colorScheme.onSecondaryContainer
                                        },
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }

                        // Full Product Name
                        Text(
                            text = product.name(lang),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        // Barcode Row
                        if (product.barcode.isNotBlank()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.QrCodeScanner,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                    Text(
                                        text = product.barcode,
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontFamily = MonoFontFamily,
                                            fontWeight = FontWeight.SemiBold
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Card 2: Pricing & Profit Margins (Tonal Card, Guarded for Manager/Owner)
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Section Header
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Payments,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = lang.tr("التسعير وهامش الربح", "Pricing & Margin"),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        // Price and Margin Figures
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            // Selling Price (Always visible to all roles)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = lang.tr("سعر البيع", "Selling Price"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = WesternFormatters.formatCurrency(product.priceExact, state.businessInfo.defaultCurrency),
                                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.testTag("product_detail_price_value")
                                )
                            }

                            // Cost Price & Calculated Margin (Strictly Owner/Manager guarded)
                            if (canViewCost && product.costExact != null && product.priceExact != null) {
                                val unitMargin = product.priceExact.subtract(product.costExact)
                                val marginPercent = if (product.priceExact.signum() > 0) {
                                    unitMargin.movePointRight(2).divide(product.priceExact, 2, RoundingMode.HALF_UP)
                                } else null
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("product_detail_cost_section")
                                ) {
                                    Text(
                                        text = lang.tr("تكلفة الشراء", "Cost Price"),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = WesternFormatters.formatCurrency(product.costExact, state.businessInfo.defaultCurrency),
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = buildString {
                                            append(lang.tr("الهامش:", "Margin:"))
                                            append(" ${WesternFormatters.formatCurrency(unitMargin, state.businessInfo.defaultCurrency)}")
                                            if (marginPercent != null) append(" (${WesternFormatters.formatNumber(marginPercent)}%)")
                                        },
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            color = if (unitMargin.signum() >= 0) TraderTheme.financial.income else TraderTheme.financial.debit,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    )
                                }
                            }
                        }

                        // Price Edit Action (Authorized Manager/Owner only)
                        if (canEditProducts && priceSupported) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                            OutlinedButton(
                                onClick = { isEditPriceOpen = true },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("edit_product_price_button")
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = lang.tr("تعديل السعر وتحديث الهامش", "Edit Price & Margin"),
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                                )
                            }
                        }
                    }
                }
            }

            // Card 3: Stock Status & Warehouse Location (Restrained Tonal Alert Card)
            item {
                val containerColor = when {
                    isOutOfStock -> TraderTheme.financial.debitContainer.copy(alpha = 0.25f)
                    isLowStock -> TraderTheme.financial.warningContainer.copy(alpha = 0.25f)
                    else -> MaterialTheme.colorScheme.surface
                }
                val borderColor = when {
                    isOutOfStock -> TraderTheme.financial.debit.copy(alpha = 0.35f)
                    isLowStock -> TraderTheme.financial.warning.copy(alpha = 0.35f)
                    else -> MaterialTheme.colorScheme.outlineVariant
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = containerColor,
                    border = BorderStroke(1.dp, borderColor),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Section Header with Status Badge
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Inventory2,
                                    contentDescription = null,
                                    tint = when {
                                        isOutOfStock -> TraderTheme.financial.debit
                                        isLowStock -> TraderTheme.financial.warning
                                        else -> MaterialTheme.colorScheme.primary
                                    },
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = lang.tr("حالة المخزون والمستودع", "Stock & Warehouse"),
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }

                            if (product.isStockTracked) {
                                when {
                                    isOutOfStock -> StitchBadge(lang.tr("نفد المخزون", "Out of Stock"), tone = StitchBadgeTone.DANGER)
                                    isLowStock -> StitchBadge(lang.tr("نواقص المخزون", "Low Stock"), tone = StitchBadgeTone.WARNING)
                                    else -> StitchBadge(lang.tr("متوفر", "In Stock"), tone = StitchBadgeTone.SUCCESS)
                                }
                            }
                        }

                        if (product.isStockTracked) {
                            // Stock Count & Threshold
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = lang.tr("المخزون المتوفر حالياً", "Current Stock"),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = "${WesternFormatters.formatQuantity(product.stockCountExact)} ${product.stockUnit(lang)}",
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                        color = when {
                                            isOutOfStock -> TraderTheme.financial.debit
                                            isLowStock -> TraderTheme.financial.warning
                                            else -> MaterialTheme.colorScheme.onSurface
                                        },
                                        modifier = Modifier.testTag("product_detail_stock_value")
                                    )
                                }

                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = lang.tr("حد إعادة الطلب (الإنذار)", "Reorder Threshold"),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = product.minStockThresholdExact?.let {
                                            "${WesternFormatters.formatQuantity(it)} ${product.stockUnit(lang)}"
                                        } ?: "—",
                                        style = MaterialTheme.typography.titleSmall.copy(
                                            fontFamily = MonoFontFamily,
                                            fontWeight = FontWeight.SemiBold
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }

                            // Storage Location
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = lang.tr("الموقع والمكان:", "Storage Location:"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = product.warehouse(lang),
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }

                            // Stock Adjustment Action (Strictly Owner/Manager guarded)
                            if (canAdjustStock) {
                                HorizontalDivider(color = borderColor.copy(alpha = 0.5f))
                                Button(
                                    onClick = { isAdjustStockOpen = true },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("adjust_product_stock_button")
                                ) {
                                    Icon(Icons.Default.Inventory2, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = lang.tr("تسوية وتعديل المخزون", "Adjust Stock"),
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                                    )
                                }
                            }
                        } else {
                            // Non-stock Item Content
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = lang.tr("بدون جرد كميات", "Non-stock item"),
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("product_detail_stock_value")
                                )
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("non_stock_item_explanation")
                                ) {
                                    Text(
                                        text = lang.tr(
                                            "هذا البند مخصص للخدمات أو المواد السريعة غير المقيدة بجرد مستودعي — يباع في نقطة البيع دون خصم رصيد مخزني.",
                                            "This line is a non-stock service or quick item — it can be sold at POS without deducting physical inventory."
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Card 4: Logistics & Batch Details (Progressive Disclosure)
            if (product.isStockTracked || !product.expiryDate.isNullOrBlank() || product.warehouse(lang).isNotBlank()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            // Section Header
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.LocalShipping,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = lang.tr("بيانات التوريد والدفعة", "Logistics & Batch Details"),
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }

                            // Batch / Lot Code
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = lang.tr("رقم الدفعة (Batch):", "Lot / Batch Code:"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                    Text(
                                        text = (product.lotBatchCode ?: "").ifBlank { "—" },
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }

                            // Expiry Date
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = lang.tr("تاريخ انتهاء الصلاحية:", "Expiry Date:"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = product.expiryDate ?: lang.tr("غير محدد", "Not specified"),
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }

                            // Warehouse
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = lang.tr("المستودع الرئيسي:", "Primary Warehouse:"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = product.warehouse(lang),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }

                            // Edit Product Dialog Button (Manager/Owner only)
                            if (canEditProducts && (if (isDemo) onSaveProduct != null else loadEdit != null && saveEdit != null)) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                                OutlinedButton(
                                    onClick = { isEditProductOpen = true },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("edit_product_button")
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = lang.tr(
                                            "تعديل بيانات الصنف، الباركود والمستودع",
                                            "Edit Product Details, Barcode & Warehouse"
                                        ),
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Stock Movement History Section (For stock-tracked products)
            if (product.isStockTracked) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = lang.tr("سجل حركات المخزون", "Stock Movement History"),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        val count = if (!isDemo && liveHistory != null) liveHistory.movements.size else movements.size
                        Text(
                            text = lang.tr(
                                "${WesternFormatters.formatInt(count)} حركة",
                                "${WesternFormatters.formatInt(count)} entries"
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (!isDemo && isHistoryLoading) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("product_stock_history_loading")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(24.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = lang.tr("جارٍ تحميل سجل الحركات...", "Loading stock movements..."),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else if (!isDemo && historyError != null) {
                    item {
                        val localizedError = if (historyError.contains(" | ")) {
                            lang.tr(historyError.substringBefore(" | "), historyError.substringAfter(" | "))
                        } else {
                            lang.tr(
                                "تعذر تحميل حركات المخزون. يرجى المحاولة مرة أخرى.",
                                "Could not load stock movements. Please try again."
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("product_stock_history_error")
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(28.dp)
                                )
                                Text(
                                    text = localizedError,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    textAlign = TextAlign.Center
                                )
                                if (onRetryHistory != null) {
                                    OutlinedButton(
                                        onClick = { onRetryHistory(product.id) },
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("product_stock_history_retry_button")
                                    ) {
                                        Text(
                                            text = lang.tr("إعادة المحاولة", "Retry"),
                                            color = MaterialTheme.colorScheme.error,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else if (!isDemo && liveHistory != null) {
                    if (liveHistory.movements.isEmpty()) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = lang.tr(
                                        "لا توجد حركات مخزنية مسجلة لهذا الصنف بعد.",
                                        "No stock movements recorded for this item yet."
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(14.dp)
                                )
                            }
                        }
                    } else {
                        items(liveHistory.movements, key = { it.id.value }) { smItem ->
                            LiveStockMovementRow(item = smItem, lang = lang)
                        }
                    }
                } else {
                    if (movements.isEmpty()) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = lang.tr(
                                        "لا توجد حركات مخزنية مسجلة لهذا الصنف بعد.",
                                        "No stock movements recorded for this item yet."
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(14.dp)
                                )
                            }
                        }
                    } else {
                        items(movements, key = { it.id }) { sm ->
                            StockMovementRow(sm = sm, lang = lang)
                        }
                    }
                }
            }
        }

        // Sticky Bottom Action Bar (R2-PRODUCT-DETAIL 52dp Primary Action)
        Surface(
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = { onAddToBasket(product) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .testTag("product_detail_add_to_basket_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.AddShoppingCart,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = lang.tr("إضافة إلى سلة البيع", "Add to Basket"),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                    ) {
                        Text(
                            text = WesternFormatters.formatCurrency(product.priceExact, state.businessInfo.defaultCurrency),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }

    // Authorized Price Edit Dialog
    val reviewing = if (!isDemo && canEditProducts && (isEditPriceOpen || isEditProductOpen) &&
        reviewEdit != null && retryEdit != null) {
        androidx.compose.runtime.key(product.id, state.currentSession, canViewCost) {
            PendingEditDialog(product.id, lang, canViewCost, reviewEdit, retryEdit) {
                isEditProductOpen = false
                isEditPriceOpen = false
            }
        }
    } else false
    if (!reviewing && isEditPriceOpen && canEditProducts && priceSupported) {
        var failed by remember(product.id, state.currentSession) { mutableStateOf(false) }
        var newPriceText by remember(product.id, state.currentSession, product.productUnitId, product.priceExact) {
            mutableStateOf(product.priceExact?.let { it.setScale(maxOf(2, it.stripTrailingZeros().scale())).toPlainString() }.orEmpty())
        }
        val parsedPrice = WesternFormatters.parseMoneyInput(newPriceText, state.businessInfo.defaultCurrencyMinorUnits) ?: BigDecimal.ZERO
        val isBelowCost = canViewCost && product.isStockTracked && parsedPrice > BigDecimal.ZERO && product.costExact?.let { parsedPrice < it } == true

        AlertDialog(
            onDismissRequest = { if (!state.isActionBusy) isEditPriceOpen = false },
            shape = RoundedCornerShape(16.dp),
            title = {
                Text(
                    text = lang.tr("تعديل سعر البيع", "Edit Selling Price"),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                )
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = product.name(lang),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                    )
                    val previous = product.priceExact?.toPlainString() ?: lang.tr("غير محدد", "Unset")
                    Text(
                        text = "${lang.tr("السعر الحالي", "Current price")} · $previous ${state.businessInfo.defaultCurrency} / ${product.unit(lang)}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (canViewCost && product.isStockTracked && product.costExact != null) {
                        Text(
                            text = "${lang.tr("تكلفة الشراء المسجلة:", "Recorded Cost:")} ${WesternFormatters.formatCurrency(product.costExact, state.businessInfo.defaultCurrency)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    SelectAllNumericOutlinedTextField(
                        enabled = !state.isActionBusy,
                        value = newPriceText,
                        onValueChange = { newPriceText = WesternFormatters.decimalEdit(it) },
                        label = { Text(lang.tr("سعر البيع الجديد (${state.businessInfo.defaultCurrency})", "New selling price (${state.businessInfo.defaultCurrency})")) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        textStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("price_input_field")
                    )
                    if (failed) Text(lang.tr("لم يتم تأكيد السعر. أعد فتح التعديل لمراجعة الطلب.", "Price unconfirmed. Reopen the editor to review the request."), color = MaterialTheme.colorScheme.error)
                    if (isBelowCost) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = TraderTheme.financial.warningContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = lang.tr(
                                    "تنبيه: السعر المدخل أقل من تكلفة الشراء (${WesternFormatters.formatCurrency(product.costExact, state.businessInfo.defaultCurrency)})",
                                    "Warning: Entered price is below cost (${WesternFormatters.formatCurrency(product.costExact, state.businessInfo.defaultCurrency)})"
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = TraderTheme.financial.warning,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (parsedPrice > BigDecimal.ZERO) {
                            onUpdatePrice(product, parsedPrice) { success ->
                                failed = !success
                                if (success) isEditPriceOpen = false
                            }
                        }
                    },
                    enabled = parsedPrice > BigDecimal.ZERO && !state.isActionBusy,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.testTag("confirm_price_update_button")
                ) {
                    Text(lang.tr("حفظ السعر", "Save Price"))
                }
            },
            dismissButton = {
                TextButton(enabled = !state.isActionBusy, onClick = { isEditPriceOpen = false }) {
                    Text(lang.tr("إلغاء", "Cancel"))
                }
            }
        )
    }

    // Authorized Stock Adjustment Dialog with Direction Toggle, Reason Presets & Safe Outcome Preview
    if (isAdjustStockOpen && canAdjustStock && product.isStockTracked) {
        var isAddingStock by rememberSaveable { mutableStateOf(true) }
        var qtyInputText by rememberSaveable { mutableStateOf("10") }
        var stockReasonText by remember {
            mutableStateOf(lang.tr("استلام بضاعة جديدة للمستودع", "New stock received"))
        }

        val rawQty = qtyInputText.toIntOrNull()?.takeIf { it > 0 } ?: 0
        val signedDelta = if (isAddingStock) rawQty else -rawQty
        val resultingStock = product.stockCountExact + signedDelta.toBigDecimal()
        val isResultValid = rawQty > 0 && resultingStock >= BigDecimal.ZERO && stockReasonText.trim().isNotEmpty()

        val reasonPresets = if (isAddingStock) {
            listOf(
                lang.tr("استلام بضاعة جديدة للمستودع", "New stock received"),
                lang.tr("تصحيح جرد فعلي (زيادة)", "Audit count correction (add)"),
                lang.tr("مرتجع سليم للرفوف", "Returned intact to shelf")
            )
        } else {
            listOf(
                lang.tr("تالف أو منتهي الصلاحية", "Damaged or expired"),
                lang.tr("تصحيح جرد فعلي (عجز)", "Audit count correction (shortage)"),
                lang.tr("استهلاك ضيافة ومحل", "Store internal use")
            )
        }

        AlertDialog(
            onDismissRequest = { isAdjustStockOpen = false },
            shape = RoundedCornerShape(16.dp),
            title = {
                Text(
                    text = lang.tr("تسوية وتعديل رصيد المخزون", "Inventory Stock Adjustment"),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                )
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "${product.name(lang)} • ${lang.tr("المخزون الحالي:", "Current Stock:")} ${WesternFormatters.formatQuantity(product.stockCountExact)} ${product.stockUnit(lang)}",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    // Add vs Deduct Direction Chips
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = isAddingStock,
                            onClick = {
                                isAddingStock = true
                                stockReasonText = lang.tr("استلام بضاعة جديدة للمستودع", "New stock received")
                            },
                            leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text(lang.tr("إضافة وتوريد (+)", "Add Stock (+)")) },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                        )
                        FilterChip(
                            selected = !isAddingStock,
                            onClick = {
                                isAddingStock = false
                                stockReasonText = lang.tr("تالف أو منتهي الصلاحية", "Damaged or expired")
                            },
                            leadingIcon = { Icon(Icons.Default.Remove, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text(lang.tr("خصم / تالف (−)", "Deduct (−)")) },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                        )
                    }

                    SelectAllNumericOutlinedTextField(
                        value = qtyInputText,
                        onValueChange = {
                            qtyInputText = WesternFormatters.decimalEdit(it)
                        },
                        isError = qtyInputText.isNotBlank() && rawQty == 0,
                        supportingText = if (qtyInputText.isNotBlank() && rawQty == 0) ({
                            Text(lang.tr("أدخل عدداً صحيحاً أكبر من صفر", "Enter a whole quantity greater than zero"))
                        }) else null,
                        label = {
                            Text(
                                if (isAddingStock) lang.tr("الكمية المضافة", "Quantity to Add")
                                else lang.tr("الكمية المخصومة", "Quantity to Deduct")
                            )
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        textStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("stock_delta_input")
                    )

                    // Reason Presets
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(reasonPresets) { preset ->
                            FilterChip(
                                selected = stockReasonText == preset,
                                onClick = { stockReasonText = preset },
                                label = { Text(preset, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }

                    OutlinedTextField(
                        value = stockReasonText,
                        onValueChange = { stockReasonText = it },
                        label = { Text(lang.tr("سبب التعديل (مطلوب للسجل)", "Reason for Adjustment")) },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("stock_reason_input")
                    )

                    // Safe Outcome Preview Banner
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (resultingStock < BigDecimal.ZERO) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (resultingStock < BigDecimal.ZERO) {
                                lang.tr(
                                    "غير مسموح: لا يمكن خصم ${WesternFormatters.formatInt(rawQty)} والمخزون المتوفر ${WesternFormatters.formatQuantity(product.stockCountExact)} فقط.",
                                    "Invalid: Cannot deduct ${WesternFormatters.formatInt(rawQty)} when current stock is ${WesternFormatters.formatQuantity(product.stockCountExact)}."
                                )
                            } else {
                                lang.tr(
                                    "الرصيد الناتج بعد التعديل: ${WesternFormatters.formatQuantity(resultingStock)} ${product.stockUnit(lang)}",
                                    "Resulting stock after adjustment: ${WesternFormatters.formatQuantity(resultingStock)} ${product.stockUnit(lang)}"
                                )
                            },
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                            color = if (resultingStock < BigDecimal.ZERO) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (isResultValid) {
                            if (onAdjustStockWithResult != null) {
                                onAdjustStockWithResult(product.id, signedDelta, stockReasonText.trim()) { success ->
                                    if (success) isAdjustStockOpen = false
                                }
                            } else {
                                onAdjustStock(product.id, signedDelta, stockReasonText.trim())
                                isAdjustStockOpen = false
                            }
                        }
                    },
                    enabled = isResultValid && !state.isActionBusy,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.testTag("confirm_stock_adjust_button")
                ) {
                    Text(lang.tr("تأكيد وحفظ الحركة", "Confirm Adjustment"))
                }
            },
            dismissButton = {
                TextButton(onClick = { isAdjustStockOpen = false }) {
                    Text(lang.tr("إلغاء", "Cancel"))
                }
            }
        )
    }

    if (!reviewing && canEditProducts && isEditProductOpen && !isDemo) {
        androidx.compose.runtime.key(product.id, state.currentSession) {
            LiveProductEditor(product.id, lang, loadEdit, saveEdit) { isEditProductOpen = false }
        }
    } else if (isDemo && canEditProducts && isEditProductOpen && onSaveProduct != null) {
        ProductEditorDialog(
            initialProduct = product,
            allowPriceAndUnitEdit = isDemo,
            lang = lang,
            onDismiss = { isEditProductOpen = false },
            onConfirmSave = { pid, nameAr, cat, unitAr, barcode, price, cost, minStock, stock, warehouseAr, lotBatch, expiry, weighted ->
                onSaveProduct(pid, nameAr, cat, unitAr, barcode, price, cost, minStock, stock, warehouseAr, lotBatch, expiry, weighted)
                isEditProductOpen = false
            }
        )
    }
}

@Composable
private fun PendingEditDialog(
    id: String, lang: AppLanguage, canViewCost: Boolean,
    load: suspend (String) -> EditReview?, retry: suspend (EditReview) -> Unit, close: () -> Unit
): Boolean {
    var review by remember { mutableStateOf<EditReview?>(null) }
    var clear by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(id) {
        try {
            val pending = load(id)
            check(canViewCost || pending?.changes?.containsKey("cost") != true)
            review = pending
            clear = pending == null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    if (clear) return false
    val original = review
    if (sending && original != null) LaunchedEffect(original) {
        try {
            retry(original)
            close()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            review = null
            sending = false
            failed = true
        }
    }
    AlertDialog(
        onDismissRequest = { if (!sending) close() },
        title = { Text(lang.tr("مراجعة التعديل السابق", "Review previous edit")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    failed -> Text(lang.tr("تعذر تأكيد الطلب. تحقق من الاتصال والصلاحيات ثم أعد فتح التعديل.",
                        "Could not confirm the request. Check your connection and permissions, then reopen the editor."))
                    original == null -> Text(lang.tr("جارٍ التحقق…", "Checking…"))
                    else -> {
                        Text(lang.tr("قد يكون التعديل السابق قد حُفظ. إعادة المحاولة ترسل التعديل التالي فقط.",
                            "The previous edit may already be saved. Retry sends only the changes below."))
                        original.changes.forEach { (field, values) ->
                            val label = when (field) {
                                "name_ar" -> lang.tr("الاسم بالعربية", "Arabic name")
                                "name_en" -> lang.tr("الاسم بالإنجليزية", "English name")
                                "barcode" -> lang.tr("الباركود", "Barcode")
                                "cost" -> lang.tr("تكلفة الوحدة الأساسية (₪)", "Base unit cost (₪)")
                                else -> lang.tr("سعر البيع", "Selling price")
                            }
                            Text(label, style = MaterialTheme.typography.titleSmall)
                            Text(lang.tr("سابقًا", "Before") + " · \u2068" + (values.first ?: "—") + "\u2069")
                            Text(lang.tr("المطلوب", "Requested") + " · \u2068" + values.second + "\u2069")
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (original != null) Button(enabled = !sending, onClick = { sending = true }) {
                Text(if (sending) lang.tr("جارٍ الإرسال…", "Sending…") else lang.tr("إعادة إرسال التعديل السابق", "Retry previous edit"))
            }
        },
        dismissButton = {
            TextButton(enabled = !sending, onClick = close) { Text(lang.tr("ترك الطلب معلّقًا", "Leave unresolved")) }
        }
    )
    return true
}

@Composable
private fun LiveProductEditor(
    id: String,
    lang: AppLanguage,
    load: (suspend (String) -> ProductEditSnapshot)?,
    save: (suspend (ProductEditSnapshot, CatalogDraft) -> Unit)?,
    close: () -> Unit
) {
    var snapshot by remember { mutableStateOf<ProductEditSnapshot?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(id) {
        try {
            snapshot = requireNotNull(load)(id)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    val original = snapshot
    if (original == null || save == null || !(original.canEditNames || original.canEditBarcode || original.canEditCost)) {
        AlertDialog(
            onDismissRequest = close,
            text = { Text(when {
                failed -> lang.tr("تعذر تحميل الصنف. حاول مجددًا.", "Could not load product. Try again.")
                original == null -> lang.tr("جارٍ التحميل…", "Loading…")
                else -> lang.tr("التعديل متاح عبر الويب فقط.", "Edit this product on the web.")
            }) },
            confirmButton = { TextButton(onClick = close) { Text(lang.tr("إغلاق", "Close")) } }
        )
        return
    }
    var ar by remember { mutableStateOf(original.nameAr.orEmpty()) }
    var en by remember { mutableStateOf(original.nameEn.orEmpty()) }
    var code by remember { mutableStateOf(original.barcode.orEmpty()) }
    var cost by remember { mutableStateOf(original.cost?.toPlainString().orEmpty()) }
    var pending by remember { mutableStateOf<CatalogDraft?>(null) }
    val busy = pending != null
    val amount = WesternFormatters.enteredDecimal(cost)
    val costChanged = cost.isNotEmpty() && (amount == null || original.cost?.compareTo(amount) != 0)
    val clearingCost = com.example.model.clearingCost(original.cost, cost)
    val badCost = clearingCost || costChanged && (amount == null || amount.signum() < 0 ||
        amount.stripTrailingZeros().scale() > 2 || cost.any { it !in "0123456789." })
    val changed = ar != original.nameAr.orEmpty() || en != original.nameEn.orEmpty() ||
        code != original.barcode.orEmpty() || costChanged
    fun invalid(value: String, previous: String?) =
        value != previous.orEmpty() && (value.isBlank() || value != value.trim() || value.any { it.isISOControl() })
    val badInput = invalid(ar, original.nameAr) || invalid(en, original.nameEn) ||
        invalid(code, original.barcode) || code.length > 128 || badCost

    LaunchedEffect(pending) {
        val request = pending ?: return@LaunchedEffect
        try {
            save(original, request)
            close()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
            pending = null
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(lang.tr("تعديل الصنف", "Edit product")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (original.canEditNames) {
                    OutlinedTextField(ar, { ar = it }, enabled = !busy, singleLine = true,
                        label = { Text(lang.tr("الاسم بالعربية", "Arabic name")) })
                    OutlinedTextField(en, { en = it }, enabled = !busy, singleLine = true,
                        label = { Text(lang.tr("الاسم بالإنجليزية", "English name")) })
                }
                if (original.canEditBarcode) OutlinedTextField(code, { code = it }, enabled = !busy,
                    singleLine = true, label = { Text(lang.tr("الباركود", "Barcode")) })
                if (original.canEditCost) SelectAllNumericOutlinedTextField(
                    value = cost, enabled = !busy, isError = badCost,
                    onValueChange = { cost = WesternFormatters.decimalEdit(it) },
                    label = { Text(lang.tr("تكلفة الوحدة الأساسية (₪)", "Base unit cost (₪)")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                if (clearingCost) Text(lang.tr("لا يمكن مسح التكلفة. أعد القيمة أو أدخل تكلفة جديدة.", "Cost cannot be cleared. Restore it or enter a new cost."), color = MaterialTheme.colorScheme.error)
                else if (badInput) Text(lang.tr("راجع الحقول المعدّلة.", "Check the edited fields."), color = MaterialTheme.colorScheme.error)
                if (failed) Text(lang.tr("لم يتم تأكيد الحفظ. أعد فتح التعديل لمراجعة الطلب.", "Save unconfirmed. Reopen the editor to review the request."), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Button(enabled = changed && !busy && !badInput, onClick = {
                failed = false
                pending = CatalogDraft(ar, en, code, amount.takeIf { costChanged })
            }) { Text(if (busy) lang.tr("جارٍ الحفظ…", "Saving…") else lang.tr("حفظ", "Save")) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = close) { Text(lang.tr("إلغاء", "Cancel")) } }
    )
}

@Composable
internal fun ProductEditorDialog(
    initialProduct: Product?,
    lang: AppLanguage,
    allowPriceAndUnitEdit: Boolean = true,
    onDismiss: () -> Unit,
    onConfirmSave: (
        productId: String?,
        nameAr: String,
        category: ProductCategory,
        unitAr: String,
        barcode: String,
        priceIls: BigDecimal,
        costIls: BigDecimal?,
        minStockThreshold: Int,
        initialStock: Int,
        warehouseAr: String,
        lotBatchCode: String,
        expiryDate: String?,
        isWeightedDisplayOnly: Boolean
    ) -> Unit
) {
    val isEditing = initialProduct != null
    var nameAr by rememberSaveable(initialProduct) { mutableStateOf(initialProduct?.nameAr ?: "") }
    var selectedCategory by rememberSaveable(initialProduct) {
        mutableStateOf(initialProduct?.category ?: ProductCategory.PANTRY)
    }
    var unitAr by rememberSaveable(initialProduct) { mutableStateOf(initialProduct?.unitAr ?: "حبة") }
    var priceText by rememberSaveable(initialProduct) {
        mutableStateOf(initialProduct?.priceExact?.toPlainString().orEmpty())
    }
    var costText by rememberSaveable(initialProduct) {
        mutableStateOf(initialProduct?.costExact?.toPlainString().orEmpty())
    }
    var stockText by rememberSaveable(initialProduct) {
        mutableStateOf(initialProduct?.stockCount?.toString() ?: "10")
    }
    var minStockText by rememberSaveable(initialProduct) {
        mutableStateOf(initialProduct?.minStockThreshold?.toString() ?: "4")
    }
    var barcodeText by rememberSaveable(initialProduct) {
        mutableStateOf(initialProduct?.barcode ?: "7290009988")
    }
    var warehouseAr by rememberSaveable(initialProduct) {
        mutableStateOf(initialProduct?.warehouseAr ?: "رف المعرض الأمامي - A1")
    }
    var lotBatchText by rememberSaveable(initialProduct) {
        mutableStateOf(initialProduct?.lotBatchCode ?: "")
    }
    var expiryText by rememberSaveable(initialProduct) {
        mutableStateOf(initialProduct?.expiryDate ?: "")
    }
    var isWeightedDisplayOnly by rememberSaveable(initialProduct) {
        mutableStateOf(initialProduct?.isWeightedDisplayOnly ?: false)
    }

    val parsedPrice = WesternFormatters.parseMoneyInput(priceText, 2) ?: BigDecimal.ZERO
    val parsedCost = WesternFormatters.enteredDecimal(costText)
    val keepCost = !allowPriceAndUnitEdit && (costText.isBlank() ||
        (parsedCost != null && initialProduct?.costExact?.compareTo(parsedCost) == 0))
    val validCost = keepCost || (parsedCost != null && parsedCost.signum() >= 0 && parsedCost.stripTrailingZeros().scale() <= 2)
    val parsedStock = stockText.toIntOrNull() ?: 0
    val parsedMinStock = minStockText.toIntOrNull() ?: 3
    val canSubmit = nameAr.trim().length >= 2 && (!allowPriceAndUnitEdit || parsedPrice.signum() > 0) && validCost

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (isEditing) {
                    lang.tr("تعديل بطاقة الصنف والمستودع", "Edit Product & Warehouse Card")
                } else {
                    lang.tr("تعريف صنف جديد بالمخزون", "Create New Catalog Product")
                },
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = nameAr,
                    onValueChange = { nameAr = it },
                    label = { Text(lang.tr("اسم الصنف بالعربية *", "Arabic Product Name *")) },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("product_editor_name_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SelectAllNumericOutlinedTextField(
                        value = priceText,
                        readOnly = !allowPriceAndUnitEdit,
                        onValueChange = {
                            priceText = WesternFormatters.decimalEdit(it)
                                .filter { ch -> ch.isDigit() || ch == '.' }
                        },
                        label = {
                            Text(if (allowPriceAndUnitEdit) lang.tr("سعر البيع (₪) *", "Sale Price (₪) *")
                                else lang.tr("سعر البيع", "Sale price"))
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("product_editor_price_input")
                    )
                    SelectAllNumericOutlinedTextField(
                        value = costText,
                        onValueChange = {
                            costText = WesternFormatters.decimalEdit(it)
                                .filter { ch -> ch.isDigit() || ch == '.' }
                        },
                        label = { Text(if (allowPriceAndUnitEdit) lang.tr("التكلفة (₪) *", "Unit cost (₪) *") else lang.tr("التكلفة (اختياري)", "Unit cost (optional)")) },
                        isError = costText.isNotBlank() && !validCost,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("product_editor_cost_input")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = unitAr,
                        readOnly = !allowPriceAndUnitEdit,
                        onValueChange = { unitAr = it },
                        label = { Text(lang.tr("الوحدة (كغم / كيس / علبة)", "Unit (Ar)")) },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("product_editor_unit_input")
                    )
                    if (!isEditing) {
                        SelectAllNumericOutlinedTextField(
                            value = stockText,
                            onValueChange = {
                                stockText = WesternFormatters.sanitizeWesternDigits(it).filter { ch -> ch.isDigit() }
                            },
                            label = { Text(lang.tr("رصيد افتتاحي", "Opening Stock")) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("product_editor_stock_input")
                        )
                    } else {
                        SelectAllNumericOutlinedTextField(
                            value = minStockText,
                            onValueChange = {
                                minStockText = WesternFormatters.sanitizeWesternDigits(it).filter { ch -> ch.isDigit() }
                            },
                            label = { Text(lang.tr("حد التنبيه الأدنى", "Min Alert Stock")) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("product_editor_min_stock_input")
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = barcodeText,
                        readOnly = !allowPriceAndUnitEdit,
                        onValueChange = { barcodeText = WesternFormatters.sanitizeWesternDigits(it) },
                        label = { Text(lang.tr("الباركود / SKU", "Barcode / SKU")) },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("product_editor_barcode_input")
                    )
                    OutlinedTextField(
                        value = warehouseAr,
                        onValueChange = { warehouseAr = it },
                        label = { Text(lang.tr("المستودع / الرف", "Warehouse / Shelf")) },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("product_editor_warehouse_input")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = lotBatchText,
                        onValueChange = { lotBatchText = it },
                        label = { Text(lang.tr("رقم التشغيلة (Lot)", "Lot / Batch")) },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("product_editor_lot_input")
                    )
                    OutlinedTextField(
                        value = expiryText,
                        onValueChange = { expiryText = WesternFormatters.sanitizeWesternDigits(it) },
                        label = { Text(lang.tr("تاريخ الصلاحية (YYYY-MM)", "Expiry Date")) },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("product_editor_expiry_input")
                    )
                }

                // Weighted / Fractional goods toggle (display-only honesty)
                FilterChip(
                    selected = isWeightedDisplayOnly,
                    onClick = { isWeightedDisplayOnly = !isWeightedDisplayOnly },
                    label = {
                        Text(
                            lang.tr(
                                "صنف موزون بالجرام / كسور الكيلو (معاينة عرض فقط بدون ترحيل كسري وهمي)",
                                "Weighted / Fractional Item (Display preview only — integer stock ledger)"
                            ),
                            style = MaterialTheme.typography.labelSmall
                        )
                    },
                    modifier = Modifier.testTag("product_editor_weighted_chip")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (canSubmit) {
                        onConfirmSave(
                            initialProduct?.id,
                            nameAr.trim(),
                            selectedCategory,
                            unitAr.trim().ifBlank { "حبة" },
                            barcodeText.trim(),
                            parsedPrice,
                            if (keepCost) null else parsedCost,
                            parsedMinStock,
                            parsedStock,
                            warehouseAr.trim(),
                            lotBatchText.trim(),
                            expiryText.trim().ifBlank { null },
                            isWeightedDisplayOnly
                        )
                    }
                },
                enabled = canSubmit,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.testTag("confirm_save_product_button")
            ) {
                Text(lang.tr("حفظ بطاقة الصنف", "Save Product"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(lang.tr("إلغاء", "Cancel"))
            }
        }
    )
}

@Composable
private fun StockCountTransferPreviewDialog(
    products: List<Product>,
    lang: AppLanguage,
    onDismiss: () -> Unit
) {
    val expiryTracked = remember(products) { products.filter { !it.expiryDate.isNullOrBlank() } }
    val weightedItems = remember(products) { products.filter { it.isWeightedDisplayOnly } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = lang.tr(
                    "معاينة المستودعات، التحويل المخزني، والتشغيلات (Lot/Expiry)",
                    "Warehouses, Stock Transfers & Lot/Expiry Preview"
                ),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = lang.tr(
                            "التعديل المباشر لحركة ومخزون الصنف متاح من بطاقة تفاصيل الصنف.",
                            "Direct stock adjustments and movements are managed from the Product Detail screen."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(10.dp)
                    )
                }

                Text(
                    text = lang.tr("المستودعات ومواقع التخزين المعرّفة:", "Configured Storage Locations:"),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                )
                Text(
                    text = lang.tr(
                        "• المستودع الرئيسي الخلفي (جملة وكراتين)\n• رف المعرض الأمامي - A1 / B2 (بيع مباشر)\n• ثلاجة الألبان والمبردات - C1\n• ركن المحمصة والبهارات (أصناف موزونة)",
                        "• Main Backroom Warehouse (Bulk)\n• Front Aisle - A1 / B2 (Direct POS)\n• Dairy Chiller - C1\n• Roastery & Spices Corner (Weighted goods)"
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                HorizontalDivider()

                Text(
                    text = lang.tr(
                        "أصناف بتشغيلة وتاريخ صلاحية (${WesternFormatters.formatInt(expiryTracked.size)} صنف):",
                        "Lot & Expiry Tracked Items (${WesternFormatters.formatInt(expiryTracked.size)}):"
                    ),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                )
                expiryTracked.take(4).forEach { item ->
                    Text(
                        text = "• ${item.name(lang)} — Lot: ${item.lotBatchCode} • ${lang.tr("صلاحية:", "Exp:")} ${item.expiryDate}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                if (weightedItems.isNotEmpty()) {
                    HorizontalDivider()
                    Text(
                        text = lang.tr(
                            "أصناف موزونة بالجرام/الكيلو (${WesternFormatters.formatInt(weightedItems.size)} صنف — عرض مرجعي):",
                            "Weighted Goods (${WesternFormatters.formatInt(weightedItems.size)} — display reference):"
                        ),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                    )
                    weightedItems.forEach { item ->
                        Text(
                            text = "• ${item.name(lang)} (${WesternFormatters.formatIls(item.priceIls)} / ${item.unit(lang)}) — 0.250 kg = ${WesternFormatters.formatIls(item.priceIls * 0.25)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.testTag("close_stock_transfer_preview_button")
            ) {
                Text(lang.tr("إغلاق المعاينة", "Close Preview"))
            }
        }
    )
}

@Composable
private fun StockMovementRow(
    sm: StockMovement,
    lang: AppLanguage
) {
    val isPositive = sm.delta > 0
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("stock_movement_${sm.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = sm.reason(lang),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = sm.date,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "${if (isPositive) "+" else ""}${WesternFormatters.formatQuantity(sm.delta)}",
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    color = if (isPositive) TraderTheme.financial.income else TraderTheme.financial.debit
                )
                Text(
                    text = "${lang.tr("الرصيد:", "Stock:")} ${WesternFormatters.formatQuantity(sm.resultingStock)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun LiveStockMovementRow(
    item: StockMovementItem,
    lang: AppLanguage
) {
    val isPositive = item.delta.compareTo(BigDecimal.ZERO) > 0
    val deltaStr = WesternFormatters.formatExactOrPlain(item.delta)
    val resultingStr = WesternFormatters.formatExactOrPlain(item.resultingStock)
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("stock_movement_${item.id.value}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = item.reason,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = item.date,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = if (isPositive) "+$deltaStr" else deltaStr,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    color = if (isPositive) TraderTheme.financial.income else TraderTheme.financial.debit
                )
                Text(
                    text = "${lang.tr("الرصيد:", "Stock:")} $resultingStr",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

internal enum class CatalogGuardState {
    SCOPE_INVALIDATED,
    SEARCHING,
    SEARCH_ERROR
}

internal fun TraderUiState.catalogGuardState(hasDisplayedProducts: Boolean): CatalogGuardState? = when {
    isScopeInvalidated -> CatalogGuardState.SCOPE_INVALIDATED
    isDebouncingOrSearchingProducts && !hasDisplayedProducts -> CatalogGuardState.SEARCHING
    !isDebouncingOrSearchingProducts && searchQuery.isNotBlank() && productSearchError != null -> CatalogGuardState.SEARCH_ERROR
    else -> null
}

@Composable
internal fun CatalogGuardNotice(
    guardState: CatalogGuardState,
    lang: AppLanguage,
    searchQuery: String,
    searchError: String?,
    onRetrySearch: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        when (guardState) {
            CatalogGuardState.SCOPE_INVALIDATED -> {
                Text(
                    text = lang.tr("انتهت صلاحية الجلسة أو تغير نطاق الشركة", "Session expired or company scope changed"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
            CatalogGuardState.SEARCHING -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(32.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = lang.tr("جاري البحث في الأصناف...", "Searching products..."),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            CatalogGuardState.SEARCH_ERROR -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        modifier = Modifier.size(40.dp),
                        tint = MaterialTheme.colorScheme.error
                    )
                    Text(
                        text = lang.tr(
                            "فشل البحث في الأصناف: $searchError",
                            "Product search failed: $searchError"
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center
                    )
                    Button(
                        onClick = { onRetrySearch(searchQuery) },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("product_search_retry_button")
                    ) {
                        Text(lang.tr("إعادة المحاولة", "Retry"))
                    }
                }
            }
        }
    }
}

@Composable
internal fun CatalogLoadStatus(readStatus: ReadStatus, lang: AppLanguage, onRetryRefresh: (() -> Unit)?) {
    if (readStatus == ReadStatus.LOADING) {
        CircularProgressIndicator()
    } else if (readStatus == ReadStatus.FAILED) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = lang.tr("تعذر تحديث الأصناف", "Could not load products"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f, fill = false)
            )
            if (onRetryRefresh != null) {
                TextButton(onClick = onRetryRefresh, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(lang.tr("إعادة المحاولة", "Retry"), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun CatalogControls(content: @Composable () -> Unit) {
    // Keep results reachable on short displays and while the keyboard is open.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.heightIn(max = maxHeight * 0.6f).padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) { content() }
        }
    }
}
