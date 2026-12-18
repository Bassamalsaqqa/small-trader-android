package com.example

import com.example.data.OfflineDemoTraderRepository
import com.example.data.ProductSearch
import com.example.model.Product
import com.example.model.ProductCategory
import com.example.model.UserRole
import com.example.model.UserSession
import com.example.ui.screens.CatalogGuardState
import com.example.ui.screens.catalogGuardState
import com.example.viewmodel.TraderUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import java.math.BigDecimal
import java.util.LinkedList
import java.util.Locale
import java.util.Random

/**
 * Performance, Boundedness, and Relevance Benchmark for Product Search
 * over a representative 10,000 synthetic product dataset on the JVM.
 *
 * Verifies:
 * 1. Boundedness & Defined Clamping: Limits <= 0 return empty; oversized limits clamp to max 30.
 * 2. Relevance hierarchy: Exact barcode (Tier 1) > Prefix barcode (Tier 2) > Name (Tier 3) > Token (Tier 4).
 * 3. Normalization: Arabic Alef/Ta-Marbuta/Tashkeel and Eastern Arabic digits (٠-٩) match consistently.
 * 4. Repeatable JVM Timing: Benchmarks the actual shared ProductSearch primitive and repository API.
 */
class ProductSearchPerformanceTest {

    companion object {
        const val ENV_BENCHMARK_ENABLED = "PRODUCT_SEARCH_BENCHMARK_ENABLED"
        const val PROPERTY_BENCHMARK_ENABLED = "productSearch.benchmark.enabled"

        fun isBenchmarkEnabled(): Boolean {
            return System.getenv(ENV_BENCHMARK_ENABLED)?.trim()?.toBoolean() == true ||
                System.getProperty(PROPERTY_BENCHMARK_ENABLED)?.trim()?.toBoolean() == true
        }
    }

    private fun generate10kProducts(): List<Product> {
        val categories = ProductCategory.entries.filter { it != ProductCategory.ALL }
        val arabicBases = listOf(
            "أرز بسمتي فاخر", "سكر أبيض ناعم", "زيت زيتون بكر", "طحين قمح أبيض",
            "شاي أسود سيلاني", "قهوة برازيلي مطحونة", "معكرونة إيطالية", "حليب كامل الدسم",
            "جبنة بيضاء نابلسية", "صابون غسيل ملابس", "سائل جلي صحون", "مسحوق بهارات مشكل",
            "عصير تفاح طبيعي", "حلاوة طحينية بالفستق", "بسكويت سادة بالشاي", "تونة بالزيت النباتي"
        )
        val englishBases = listOf(
            "Basmati Rice", "White Sugar", "Olive Oil", "Wheat Flour",
            "Ceylon Black Tea", "Brazilian Coffee", "Italian Pasta", "Whole Milk",
            "Nabulsi Cheese", "Laundry Detergent", "Dish Soap", "Mixed Spices",
            "Natural Apple Juice", "Halva with Pistachio", "Tea Biscuits", "Tuna in Vegetable Oil"
        )
        val units = listOf(
            ("كغم" to "kg"),
            ("علبة" to "can"),
            ("لتر" to "L"),
            ("كيس" to "bag"),
            ("قطعة" to "pcs")
        )

        val list = ArrayList<Product>(10000)
        val rng = Random(42) // Fixed seed for 100% deterministic reproducibility

        for (i in 0 until 9999) {
            val baseIdx = i % arabicBases.size
            val unitIdx = (i / 3) % units.size
            val cat = categories[i % categories.size]
            val barcode = String.format(Locale.US, "625100%07d", i)
            val price = 5.0 + (i % 80) + 0.50
            val cost = price * 0.75

            list.add(
                Product(
                    id = "syn_p_$i",
                    nameAr = "${arabicBases[baseIdx]} دفعة $i",
                    nameEn = "${englishBases[baseIdx]} Batch $i",
                    category = cat,
                    barcode = barcode,
                    priceIls = price,
                    costIls = cost,
                    unitAr = units[unitIdx].first,
                    unitEn = units[unitIdx].second,
                    stockCount = 10 + (i % 100),
                    minStockThreshold = 8,
                    accentHex = 0xFF255FD6
                )
            )
        }

        // Injected exact benchmark target product at position 5000
        list.add(
            5000,
            Product(
                id = "p_benchmark_target",
                nameAr = "زعتر بلدي بلدي فاخر مع سمسم",
                nameEn = "Authentic Baladi Zaatar with Sesame",
                category = ProductCategory.ROASTERY,
                barcode = "6259990001234",
                priceIls = 25.00,
                costIls = 18.00,
                unitAr = "كغم",
                unitEn = "kg",
                stockCount = 45,
                minStockThreshold = 10,
                accentHex = 0xFF255FD6
            )
        )

        return list
    }

    @Test
    fun search10k_emptyQueryAndLimits_strictlyClampedWithDefinedHandling() {
        val products = generate10kProducts()
        val repo = OfflineDemoTraderRepository(initialProducts = products)

        // 1. Empty query clamps to limit 30 by default
        val resultsDefault = repo.searchProducts(query = "", category = ProductCategory.ALL, limit = 30)
        assertEquals("Default search on empty query must clamp to 30 items", 30, resultsDefault.size)

        // 2. Custom bounded limit <= 30
        val resultsCustomLimit = repo.searchProducts(query = "", category = ProductCategory.ALL, limit = 15)
        assertEquals("Custom limit on empty query must clamp to requested 15 items", 15, resultsCustomLimit.size)

        // 3. Oversized limit (e.g. 10000) strictly clamped to max 30
        val resultsOversized = repo.searchProducts(query = "", category = ProductCategory.ALL, limit = 10000)
        assertEquals("Oversized limit 10000 must be clamped to max 30", 30, resultsOversized.size)

        // 4. Defined handling for limit <= 0 (never crashes, returns emptyList)
        val resultsZero = repo.searchProducts(query = "", category = ProductCategory.ALL, limit = 0)
        assertEquals("Limit 0 must safely return empty list", 0, resultsZero.size)

        val resultsNegative = repo.searchProducts(query = "", category = ProductCategory.ALL, limit = -5)
        assertEquals("Negative limit must safely return empty list without crash", 0, resultsNegative.size)

        // 5. Shared ProductSearch primitive exhibits identical behavior
        val primitiveNegative = ProductSearch.search(products, "", limit = -1)
        assertEquals("Primitive with negative limit must return empty list", 0, primitiveNegative.size)

        val primitiveOversized = ProductSearch.search(products, "", limit = 500)
        assertEquals("Primitive with oversized limit must clamp to 30", 30, primitiveOversized.size)
    }

    @Test
    fun search10k_exactBarcode_ranksTopPriorityAboveAllOthers() {
        val products = generate10kProducts()
        val targetBarcode = "6259990001234"

        // Search via the shared primitive
        val ranked = ProductSearch.search(products, targetBarcode, limit = 30)

        assertFalse("Must find matching product for exact barcode", ranked.isEmpty())
        val topMatch = ranked.first()
        assertEquals("Exact barcode match must be ranked #1", "p_benchmark_target", topMatch.id)
        assertEquals("Barcode must match target exactly", targetBarcode, topMatch.barcode)
    }

    @Test
    fun search10k_arabicDigitNormalization_matchesWesternBarcode() {
        val products = generate10kProducts()

        // Eastern Arabic digits for "6259990001234" -> "٦٢٥٩٩٩٠٠٠١٢٣٤"
        val arabicDigitQuery = "٦٢٥٩٩٩٠٠٠١٢٣٤"
        val ranked = ProductSearch.search(products, arabicDigitQuery, limit = 30)

        assertFalse("Must find matching product when searching with Arabic digits", ranked.isEmpty())
        assertEquals("Arabic digit query must match exact barcode at rank #1", "p_benchmark_target", ranked.first().id)
    }

    @Test
    fun search10k_arabicAlefNormalization_matchesRegardlessOfHamzaVariants() {
        val products = generate10kProducts()

        // Query without hamza "ارز" should match "أرز بسمتي فاخر"
        val queryNoHamza = "ارز"
        val ranked = ProductSearch.search(products, queryNoHamza, limit = 30)

        assertFalse("Must find matching products for normalized Alef", ranked.isEmpty())
        assertTrue("Results must contain rice items", ranked.any { it.nameAr.contains("أرز") })
        assertTrue("Results must not exceed bounded limit 30", ranked.size <= 30)
    }

    @Test
    fun search10k_repeatableTimingMeasurement_reportsActualJvmPerformance() {
        val products = generate10kProducts()
        val repo = OfflineDemoTraderRepository(initialProducts = products)
        val queries = listOf("6251000000001", "زيت", "Coffee", "٦٢٥٩٩٩", "سكر", "حليب", "6259990001234")
        val hitCounts = queries.map { baseline257313fCountMatches(products, it) }

        // 1. Modest justified warmup (5 cycles matching original 257313f harness) applied symmetrically to both arms
        val warmupCycles = 5
        for (w in 0 until warmupCycles) {
            for (q in queries) {
                if (w % 2 == 0) {
                    baseline257313fSearch(products, q, limit = 30)
                    repo.searchProducts(q, limit = 30)
                } else {
                    repo.searchProducts(q, limit = 30)
                    baseline257313fSearch(products, q, limit = 30)
                }
            }
        }

        // 2. Measure actual paired execution across queries (alternating arm order per iteration)
        val iterations = 10
        val timingsMs = ArrayList<Double>(iterations * queries.size)
        val baselineTimingsMs = ArrayList<Double>(iterations * queries.size)
        val candPerQueryMs = Array(queries.size) { DoubleArray(iterations) }
        val basePerQueryMs = Array(queries.size) { DoubleArray(iterations) }

        for (iter in 0 until iterations) {
            val baselineFirst = (iter % 2 == 0)
            for (qi in queries.indices) {
                val q = queries[qi]
                val bRes: List<Product>
                val cRes: List<Product>
                val baseNs: Long
                val candNs: Long

                if (baselineFirst) {
                    val t0 = System.nanoTime()
                    bRes = baseline257313fSearch(products, q, limit = 30)
                    baseNs = System.nanoTime() - t0

                    val t1 = System.nanoTime()
                    cRes = repo.searchProducts(q, limit = 30)
                    candNs = System.nanoTime() - t1
                } else {
                    val t1 = System.nanoTime()
                    cRes = repo.searchProducts(q, limit = 30)
                    candNs = System.nanoTime() - t1

                    val t0 = System.nanoTime()
                    bRes = baseline257313fSearch(products, q, limit = 30)
                    baseNs = System.nanoTime() - t0
                }

                assertEquals("Matched 10k parity mismatch for '$q'", bRes.map { it.id }, cRes.map { it.id })
                assertTrue("Result must be bounded to 30", cRes.size <= 30)

                val candMs = candNs / 1_000_000.0
                val baseMs = baseNs / 1_000_000.0
                timingsMs.add(candMs)
                baselineTimingsMs.add(baseMs)
                candPerQueryMs[qi][iter] = candMs
                basePerQueryMs[qi][iter] = baseMs
            }
        }

        val sortedTimings = timingsMs.sorted()
        val minMs = sortedTimings.first()
        val medianMs = sortedTimings[sortedTimings.size / 2]
        val p95Ms = sortedTimings[(sortedTimings.size * 95) / 100]
        val maxMs = sortedTimings.last()
        val avgMs = timingsMs.average()

        val sortedBase = baselineTimingsMs.sorted()
        val baseMedianMs = sortedBase[sortedBase.size / 2]
        val baseP95Ms = sortedBase[(sortedBase.size * 95) / 100]
        val baseAvgMs = baselineTimingsMs.average()

        println("=== 10k SYNTHETIC PRODUCT SEARCH JVM BENCHMARK (IN-PROCESS WARM QUERY TIMING, NOT APP STARTUP/COLD HARDWARE) ===")
        println("Dataset Size: 10,000 products (warmup=$warmupCycles symmetric, iterations=$iterations balanced 50/50)")
        println("Total Queries Evaluated: ${timingsMs.size}")
        println(String.format(Locale.US, "Average Search Latency: %.3f ms (257313f baseline avg: %.3f ms)", avgMs, baseAvgMs))
        println(String.format(Locale.US, "Min: %.3f ms | Median: %.3f ms | p95: %.3f ms | Max: %.3f ms", minMs, medianMs, p95Ms, maxMs))
        println(String.format(Locale.US, "257313f Baseline Min: %.3f ms | Median: %.3f ms | p95: %.3f ms | Max: %.3f ms", sortedBase.first(), baseMedianMs, baseP95Ms, sortedBase.last()))
        for (qi in queries.indices) {
            val baseSorted = basePerQueryMs[qi].sortedArray()
            val candSorted = candPerQueryMs[qi].sortedArray()
            val baseRaw = basePerQueryMs[qi].joinToString(",") { String.format(Locale.US, "%.4f", it) }
            val candRaw = candPerQueryMs[qi].joinToString(",") { String.format(Locale.US, "%.4f", it) }
            println(
                String.format(
                    Locale.US,
                    "PER_QUERY_10K q='%s' hits=%d | BASE p50=%.4fms p95=%.4fms max=%.4fms rawMs=[%s] | CAND p50=%.4fms p95=%.4fms max=%.4fms rawMs=[%s]",
                    queries[qi],
                    hitCounts[qi],
                    baseSorted[iterations / 2],
                    baseSorted[(iterations * 95) / 100],
                    baseSorted.last(),
                    baseRaw,
                    candSorted[iterations / 2],
                    candSorted[(iterations * 95) / 100],
                    candSorted.last(),
                    candRaw
                )
            )
        }
        println("==================================================")

        // Non-fragile safety sanity check: in-memory benchmark completes reliably
        assertTrue("Benchmark average latency sanity check", avgMs < 1000.0)
    }

    private fun baseline257313fNormalize(raw: String): String {
        if (raw.isEmpty()) return ""
        val sb = StringBuilder(raw.length)
        for (ch in raw.lowercase(Locale.ROOT)) {
            when (ch) {
                in '٠'..'٩' -> sb.append(('0'.code + (ch.code - '٠'.code)).toChar())
                in '۰'..'۹' -> sb.append(('0'.code + (ch.code - '۰'.code)).toChar())
                'أ', 'إ', 'آ', 'ٱ' -> sb.append('ا')
                'ة' -> sb.append('ه')
                'ى' -> sb.append('ي')
                in '\u064B'..'\u065F', '\u0670', '\u0640' -> {}
                else -> sb.append(ch)
            }
        }
        return sb.toString().trim()
    }

    private fun baseline257313fComputeScore(product: Product, normalizedQuery: String): Int {
        if (normalizedQuery.isEmpty()) return 0
        if (product.normalizedBarcode == normalizedQuery) return 1000
        if (product.normalizedSku.isNotEmpty() && product.normalizedSku == normalizedQuery) return 950
        if (product.normalizedBarcode.startsWith(normalizedQuery)) return 800
        if (product.normalizedSku.isNotEmpty() && product.normalizedSku.startsWith(normalizedQuery)) return 750
        if (product.normalizedNameAr == normalizedQuery || product.normalizedNameEn == normalizedQuery) return 700
        if (product.normalizedNameAr.startsWith(normalizedQuery) || product.normalizedNameEn.startsWith(normalizedQuery)) return 600
        if (product.normalizedNameAr.contains(" $normalizedQuery") || product.normalizedNameEn.contains(" $normalizedQuery")) return 500
        if (product.normalizedSku.isNotEmpty() && product.normalizedSku.contains(normalizedQuery)) return 450
        if (product.normalizedNameAr.contains(normalizedQuery) || product.normalizedNameEn.contains(normalizedQuery)) return 400
        if (product.normalizedSearchTokens.contains(normalizedQuery)) return 200
        return 0
    }

    private data class OracleScoredProduct(
        val product: Product,
        val score: Int,
        val originalIndex: Int
    )

    private fun baseline257313fSearch(
        products: List<Product>,
        query: String,
        category: ProductCategory = ProductCategory.ALL,
        limit: Int = 30,
        stockTrackedOnly: Boolean = false
    ): List<Product> {
        val clampedLimit = if (limit <= 0) 0 else limit.coerceAtMost(30)
        if (clampedLimit == 0 || products.isEmpty()) return emptyList()
        val q = baseline257313fNormalize(query)
        val filtered = products.filter { prod ->
            (category == ProductCategory.ALL || prod.category == category) &&
                (!stockTrackedOnly || prod.isStockTracked)
        }
        if (q.isEmpty()) return filtered.take(clampedLimit)
        return filtered
            .mapIndexedNotNull { idx, prod ->
                val score = baseline257313fComputeScore(prod, q)
                if (score > 0) OracleScoredProduct(prod, score, idx) else null
            }
            .sortedWith(
                compareByDescending<OracleScoredProduct> { it.score }
                    .thenBy { it.originalIndex }
            )
            .map { it.product }
            .take(clampedLimit)
    }

    private fun baseline257313fCountMatches(
        products: List<Product>,
        query: String,
        category: ProductCategory = ProductCategory.ALL,
        stockTrackedOnly: Boolean = false
    ): Int {
        val q = baseline257313fNormalize(query)
        val filtered = products.filter { prod ->
            (category == ProductCategory.ALL || prod.category == category) &&
                (!stockTrackedOnly || prod.isStockTracked)
        }
        if (q.isEmpty()) return filtered.size
        return filtered.count { baseline257313fComputeScore(it, q) > 0 }
    }

    @Test
    fun normalize_exactParityAcrossAllUnicodeCodepoints_bmpAndSupplementary() {
        for (cp in 0..0xFFFF) {
            val ch = cp.toChar()
            if (Character.isSurrogate(ch)) continue
            val s = ch.toString()
            val expected = baseline257313fNormalize(s)
            val actual = ProductSearch.normalize(s)
            if (expected != actual) {
                assertEquals("BMP mismatch U+%04X".format(cp), expected, actual)
            }
            val padded = " \u064B$s\u0640 "
            val expectedPadded = baseline257313fNormalize(padded)
            val actualPadded = ProductSearch.normalize(padded)
            if (expectedPadded != actualPadded) {
                assertEquals("BMP padded mismatch U+%04X".format(cp), expectedPadded, actualPadded)
            }
        }
        val specialCases = listOf("Σ", "AΣ", "ΣA", "AΣB", " \u064BΣ\u0650 ", "\u0000", "\u2000", "\u00A0", " \u0000ab\u2000 ")
        for (sc in specialCases) {
            val expected = baseline257313fNormalize(sc)
            val actual = ProductSearch.normalize(sc)
            if (expected != actual) {
                assertEquals("Special normalization mismatch '$sc'", expected, actual)
            }
        }
        for (cp in 0x10000..0x10FFFF) {
            val s = String(Character.toChars(cp))
            val expected = baseline257313fNormalize(s)
            val actual = ProductSearch.normalize(s)
            if (expected != actual) {
                assertEquals("Supplementary mismatch U+%X".format(cp), expected, actual)
            }
        }
    }

    @Test
    fun search_exactParityWithOriginal257313fOracle_acrossAllEdgeCases() {
        val base = generate10kProducts().toMutableList()
        // Short 1-2 char SKUs, short barcodes, punctuation, supplementary Unicode, word-boundary vs SKU precedence, and >35 ties
        base.add(
            5,
            Product(
                id = "p_short_sku_1",
                nameAr = "صنف ١",
                nameEn = "Item One",
                category = ProductCategory.PANTRY,
                barcode = "7",
                priceExact = BigDecimal("2.00"),
                costExact = BigDecimal("1.00"),
                unitAr = "قطعة",
                unitEn = "pcs",
                stockCount = 5,
                minStockThreshold = 1,
                accentHex = 0xFF255FD6,
                sku = "A"
            )
        )
        base.add(
            12,
            Product(
                id = "p_short_sku_2",
                nameAr = "شاي + نعناع #500",
                nameEn = "Tea+Mint #500 item/12",
                category = ProductCategory.BEVERAGES,
                barcode = "72",
                priceExact = BigDecimal("5.00"),
                costExact = BigDecimal("3.00"),
                unitAr = "علبة",
                unitEn = "can",
                stockCount = 12,
                minStockThreshold = 2,
                accentHex = 0xFF255FD6,
                sku = "sk"
            )
        )
        // Word-boundary second occurrence ("xab ab") vs SKU substring ("ab") vs name substring ("xab")
        base.add(
            20,
            Product(
                id = "p_name_substr_only",
                nameAr = "منتج xab",
                nameEn = "Prod xab",
                category = ProductCategory.PANTRY,
                barcode = "771000000001",
                priceExact = BigDecimal("3.00"),
                costExact = BigDecimal("2.00"),
                unitAr = "قطعة",
                unitEn = "pcs",
                stockCount = 5,
                minStockThreshold = 1,
                accentHex = 0xFF255FD6,
                sku = "NONE"
            )
        )
        base.add(
            21,
            Product(
                id = "p_sku_substr_over_name_substr",
                nameAr = "منتج xab",
                nameEn = "Prod xab",
                category = ProductCategory.PANTRY,
                barcode = "771000000002",
                priceExact = BigDecimal("3.50"),
                costExact = BigDecimal("2.00"),
                unitAr = "قطعة",
                unitEn = "pcs",
                stockCount = 5,
                minStockThreshold = 1,
                accentHex = 0xFF255FD6,
                sku = "X-AB-1"
            )
        )
        base.add(
            22,
            Product(
                id = "p_boundary_second_occ",
                nameAr = "xab ab",
                nameEn = "xab ab",
                category = ProductCategory.PANTRY,
                barcode = "771000000003",
                priceExact = BigDecimal("4.00"),
                costExact = BigDecimal("2.00"),
                unitAr = "قطعة",
                unitEn = "pcs",
                stockCount = 5,
                minStockThreshold = 1,
                accentHex = 0xFF255FD6,
                sku = "X-AB-2"
            )
        )
        base.add(
            120,
            Product(
                id = "p_sku_exact",
                nameAr = "منتج رمز خاص",
                nameEn = "Special Code Product",
                category = ProductCategory.PANTRY,
                barcode = "9900000000011",
                priceExact = BigDecimal("12.50"),
                costExact = BigDecimal("9.00"),
                unitAr = "قطعة",
                unitEn = "pcs",
                stockCount = 5,
                minStockThreshold = 2,
                accentHex = 0xFF255FD6,
                isStockTracked = true,
                sku = "ZTR-77"
            )
        )
        base.add(
            4200,
            Product(
                id = "p_supplementary_unicode",
                nameAr = "𐐀𐐷 زيت زيتون 🫒",
                nameEn = "𐐀𐐷 Adlam 𞤢𞤣𞤤𞤢𞤥 Olive",
                category = ProductCategory.PANTRY,
                barcode = "88001122",
                priceExact = BigDecimal("30.00"),
                costExact = BigDecimal("20.00"),
                unitAr = "لتر",
                unitEn = "L",
                stockCount = 4,
                minStockThreshold = 1,
                accentHex = 0xFF255FD6,
                sku = "𐐀-1"
            )
        )
        base.add(
            8500,
            Product(
                id = "p_untracked_match",
                nameAr = "خدمة توصيل زيت",
                nameEn = "Olive Oil Delivery Service",
                category = ProductCategory.PANTRY,
                barcode = "9900000000022",
                priceExact = BigDecimal("15.00"),
                costExact = null,
                unitAr = "خدمة",
                unitEn = "srv",
                stockCount = 0,
                minStockThreshold = 0,
                accentHex = 0xFF255FD6,
                isStockTracked = false,
                sku = "SRV-OIL"
            )
        )
        // >35 tie-breaking products for query "TIE40" (with exact SKU at t=39)
        for (t in 0 until 40) {
            base.add(
                100 + t * 150,
                Product(
                    id = "p_tie_$t",
                    nameAr = "منتج تعادل TIE40 رقم $t",
                    nameEn = "Tie Item TIE40 #$t",
                    category = ProductCategory.ROASTERY,
                    barcode = "77000000$t",
                    priceExact = BigDecimal("4.00"),
                    costExact = BigDecimal("2.00"),
                    unitAr = "قطعة",
                    unitEn = "pcs",
                    stockCount = 10,
                    minStockThreshold = 2,
                    accentHex = 0xFF255FD6,
                    sku = if (t == 39) "TIE40" else "TIE40-$t"
                )
            )
        }

        val snapshot = base.toList()
        val queries = listOf(
            "", "   ", "a", "A", "ز", "7", "72", "٧٢", "sk", "SK", "ab",
            "625", "6251000000001", "6259990001234", "٦٢٥٩٩٩",
            "زيت", "ارز", "أرز", "زعتر", "Coffee", "oil", "rice",
            "ZTR-77", "ztr", "SRV-OIL", "item/12", "#500", "Tea+Mint",
            "𐐀𐐷", "𐐨𐐰", "𞤢𞤣𞤤", "🫒", "TIE40",
            "Special Code Product", "نابلسية", "كغم", "غيرموجود", "zzz_none"
        )
        val categories = listOf(ProductCategory.ALL, ProductCategory.PANTRY, ProductCategory.BEVERAGES, ProductCategory.ROASTERY)
        val limits = listOf(-1, 0, 1, 5, 30, 100)

        for (cat in categories) {
            for (q in queries) {
                for (trackedOnly in listOf(false, true)) {
                    for (lim in limits) {
                        val oracle = baseline257313fSearch(snapshot, q, cat, lim, trackedOnly)
                        val candidate = ProductSearch.search(snapshot, q, cat, lim, trackedOnly)
                        assertEquals(
                            "Oracle parity mismatch cat=$cat q='$q' tracked=$trackedOnly lim=$lim",
                            oracle.map { it.id },
                            candidate.map { it.id }
                        )
                    }
                    val oracleCount = baseline257313fCountMatches(snapshot, q, cat, trackedOnly)
                    val candidateCount = ProductSearch.countMatches(snapshot, q, cat, trackedOnly)
                    assertEquals(
                        "Oracle countMatches mismatch cat=$cat q='$q' tracked=$trackedOnly",
                        oracleCount,
                        candidateCount
                    )
                }
            }
        }

        // Verify explicit tier precedence: word-boundary (500) > SKU substr (450) > name substr (400)
        val abRanked = ProductSearch.search(snapshot, "ab", ProductCategory.PANTRY, limit = 5).map { it.id }
        val idxBoundary = abRanked.indexOf("p_boundary_second_occ")
        val idxSkuSubstr = abRanked.indexOf("p_sku_substr_over_name_substr")
        val idxNameSubstr = abRanked.indexOf("p_name_substr_only")
        assertTrue("Word-boundary match must outrank SKU substring", idxBoundary in 0 until idxSkuSubstr)
        assertTrue("SKU substring must outrank name substring", idxSkuSubstr in 0 until idxNameSubstr)

        // MutableList middle mutation & LinkedList parity
        val mutableCatalog = generate10kProducts().take(512).toMutableList()
        assertTrue(ProductSearch.search(mutableCatalog, "UNIQUE_MID_MUTATED_999").isEmpty())
        mutableCatalog[256] = mutableCatalog[256].copy(
            nameAr = "منتج معدل وسط القائمة",
            nameEn = "UNIQUE_MID_MUTATED_999 Item",
            sku = "MID999"
        )
        val afterMidMutation = ProductSearch.search(mutableCatalog, "UNIQUE_MID_MUTATED_999")
        assertEquals(listOf(mutableCatalog[256].id), afterMidMutation.map { it.id })

        val linkedCatalog = LinkedList(mutableCatalog)
        for (q in listOf("UNIQUE_MID_MUTATED_999", "MID999", "زيت", "625", "a")) {
            assertEquals(
                "LinkedList parity mismatch for '$q'",
                baseline257313fSearch(mutableCatalog, q).map { it.id },
                ProductSearch.search(linkedCatalog, q).map { it.id }
            )
        }
    }

    @Test
    fun traderUiState_categoryAllSkip_and_transientMergedListMutation_preserveBaselineContract() {
        val prodSession = UserSession(
            id = "u_prod",
            name = "Prod Owner",
            username = "owner",
            role = UserRole.OWNER,
            branchNameAr = "الرئيسي",
            branchNameEn = "Main",
            isDemoSession = false
        )
        val demoSession = UserSession(
            id = "u_demo",
            name = "Demo Owner",
            username = "demo",
            role = UserRole.OWNER,
            branchNameAr = "تجريبي",
            branchNameEn = "Demo",
            isDemoSession = true
        )
        val catalogSample = generate10kProducts().take(300)
        val pantryOnlyCatalog = catalogSample.filter { it.category == ProductCategory.PANTRY }
        val beverageServerHit = Product(
            id = "p_srv_bev_1",
            nameAr = "عصير بكر مستورد",
            nameEn = "Imported Juice",
            category = ProductCategory.BEVERAGES,
            barcode = "777000112",
            priceIls = 18.0,
            costIls = 12.0,
            unitAr = "علبة",
            unitEn = "can",
            stockCount = 5,
            accentHex = 0xFF255FD6
        )

        // 1. Exhaustive categoryALLskip baseline oracle parity across sessions, categories, and server results
        for (session in listOf(demoSession, prodSession)) {
            for (prods in listOf(emptyList(), pantryOnlyCatalog)) {
                for (srv in listOf(null, emptyList(), listOf(beverageServerHit))) {
                    for (selectedCat in ProductCategory.entries) {
                        for (q in listOf("", "زيت", "عصير")) {
                            val state = TraderUiState(
                                currentSession = session,
                                products = prods,
                                productSearchQuery = if (srv != null) q else "",
                                productSearchResults = srv,
                                isSearchingProducts = srv != null,
                                searchQuery = q,
                                selectedCategory = selectedCat
                            )
                            val expectedCat = if (!session.isDemoSession && selectedCat !in state.visibleProductCategories) {
                                ProductCategory.ALL
                            } else {
                                selectedCat
                            }
                            val expectedSource = if (q.trim().isBlank() || srv == null) prods else srv
                            val expectedFiltered = baseline257313fSearch(
                                expectedSource,
                                q,
                                expectedCat,
                                limit = 30
                            )
                            assertEquals(
                                "TraderUiState filteredProducts parity mismatch demo=${session.isDemoSession} cat=$selectedCat q='$q'",
                                expectedFiltered.map { it.id },
                                state.filteredProducts.map { it.id }
                            )
                        }
                    }
                }
            }
        }

        // 2. Transient merged-list mutation regression (no stale memoization across in-place middle mutations)
        val mutableCatalog = generate10kProducts().take(512).toMutableList()
        val serverHit = Product(
            id = "p_server_only_hit",
            nameAr = "زيت بكر مستورد",
            nameEn = "Imported Virgin Oil",
            category = ProductCategory.PANTRY,
            barcode = "777000111",
            priceIls = 35.0,
            costIls = 25.0,
            unitAr = "لتر",
            unitEn = "L",
            stockCount = 8,
            accentHex = 0xFF255FD6
        )
        val mutableServerResults = mutableListOf(serverHit)
        val debouncingState = TraderUiState(
            products = mutableCatalog,
            searchQuery = "زيت بكر",
            productSearchQuery = "زيت",
            productSearchResults = mutableServerResults,
            isSearchingProducts = true
        )

        val beforeMutation = debouncingState.filteredProducts
        val countBeforeMutation = debouncingState.allCategoriesMatchCount
        assertTrue("Merged debounced source must include server hit", beforeMutation.any { it.id == "p_server_only_hit" })
        assertFalse("Unmutated catalog must not contain synthetic marker", beforeMutation.any { it.nameEn.contains("UNIQUE_MID_MUTATED_999") })

        // In-place middle mutation on products list while sharing the same TraderUiState instance
        mutableCatalog[256] = mutableCatalog[256].copy(
            nameAr = "زيت بكر معدل وسط",
            nameEn = "UNIQUE_MID_MUTATED_999",
            sku = "MID999"
        )
        val afterCatalogMidMutation = debouncingState.filteredProducts
        assertTrue(
            "Transient debounced merged read must immediately reflect middle-element mutation in products",
            afterCatalogMidMutation.any { it.id == mutableCatalog[256].id && it.nameEn == "UNIQUE_MID_MUTATED_999" }
        )
        assertEquals(
            "allCategoriesMatchCount must immediately reflect middle-element mutation during debounced merge",
            countBeforeMutation + 1,
            debouncingState.allCategoriesMatchCount
        )

        // In-place mutation on serverResults list while sharing the same TraderUiState instance
        mutableServerResults[0] = serverHit.copy(
            nameAr = "منتج غير مطابق",
            nameEn = "Non Matching Server Item"
        )
        val afterServerMutation = debouncingState.filteredProducts
        assertFalse(
            "Transient debounced merged read must immediately reflect serverResults mutation",
            afterServerMutation.any { it.id == "p_server_only_hit" }
        )

        // Scope invalidation clears visible results
        val invalidated = debouncingState.copy(isScopeInvalidated = true, products = emptyList(), productSearchResults = null)
        assertTrue(invalidated.filteredProducts.isEmpty())
        assertEquals(0, invalidated.allCategoriesMatchCount)
    }

    @Test
    fun sharedCatalogGuardAndCounts_preserveDebounceMutableListScopeAndErrorParity() {
        val prodSession = UserSession(
            id = "u_prod",
            name = "Prod Owner",
            username = "owner",
            role = UserRole.OWNER,
            branchNameAr = "الرئيسي",
            branchNameEn = "Main",
            isDemoSession = false
        )
        val demoSession = UserSession(
            id = "u_demo",
            name = "Demo Owner",
            username = "demo",
            role = UserRole.OWNER,
            branchNameAr = "تجريبي",
            branchNameEn = "Demo",
            isDemoSession = true
        )
        val mutableCatalog = generate10kProducts().take(12).toMutableList()
        val initialPantryCount = mutableCatalog.count { it.category == ProductCategory.PANTRY }

        val demoBase = TraderUiState(currentSession = demoSession, products = mutableCatalog)
        assertEquals(mutableCatalog.size, demoBase.categoryProductCount(ProductCategory.ALL))
        assertEquals(initialPantryCount, demoBase.categoryProductCount(ProductCategory.PANTRY))
        assertFalse(demoBase.isDebouncingOrSearchingProducts)
        assertNull(demoBase.catalogGuardState(hasDisplayedProducts = false))

        // Mutable-list contract: in-place mutations on products must immediately reflect in counts
        mutableCatalog[0] = mutableCatalog[0].copy(category = ProductCategory.PANTRY)
        mutableCatalog.add(mutableCatalog[0].copy(id = "added_pantry_item", category = ProductCategory.PANTRY))
        assertEquals(mutableCatalog.size, demoBase.categoryProductCount(ProductCategory.ALL))
        assertEquals(mutableCatalog.count { it.category == ProductCategory.PANTRY }, demoBase.categoryProductCount(ProductCategory.PANTRY))

        // Demo search error surfaces SEARCH_ERROR retry state rather than spinner
        val demoError = demoBase.copy(searchQuery = "oil", productSearchError = "Network timeout")
        assertFalse(demoError.isDebouncingOrSearchingProducts)
        assertEquals(CatalogGuardState.SEARCH_ERROR, demoError.catalogGuardState(hasDisplayedProducts = false))

        // Blank searchQuery does not trigger SEARCH_ERROR or SEARCHING even if stale error/loading flags exist
        val blankQueryProd = TraderUiState(
            currentSession = prodSession,
            products = mutableCatalog,
            searchQuery = "   ",
            isSearchingProducts = true,
            productSearchError = "stale error"
        )
        assertFalse(blankQueryProd.isDebouncingOrSearchingProducts)
        assertNull(blankQueryProd.catalogGuardState(hasDisplayedProducts = false))

        // Production prefix debounce shows SEARCHING only when displayed results are empty
        val prodDebouncing = TraderUiState(
            currentSession = prodSession,
            products = mutableCatalog,
            searchQuery = "زيت",
            productSearchQuery = "ز",
            isSearchingProducts = true
        )
        assertTrue(prodDebouncing.isDebouncingOrSearchingProducts)
        assertEquals(CatalogGuardState.SEARCHING, prodDebouncing.catalogGuardState(hasDisplayedProducts = false))
        assertNull(prodDebouncing.catalogGuardState(hasDisplayedProducts = true))

        // Query mismatch alone (even if isSearchingProducts is false) remains debouncing/searching
        val prodMismatchDebounce = prodDebouncing.copy(isSearchingProducts = false)
        assertTrue(prodMismatchDebounce.isDebouncingOrSearchingProducts)
        assertEquals(CatalogGuardState.SEARCHING, prodMismatchDebounce.catalogGuardState(hasDisplayedProducts = false))

        // Committed query (ignoring trim/case) stops debouncing and surfaces SEARCH_ERROR on failure
        val prodError = TraderUiState(
            currentSession = prodSession,
            products = mutableCatalog,
            searchQuery = "juice",
            productSearchQuery = " JUICE ",
            isSearchingProducts = false,
            productSearchError = "503"
        )
        assertFalse(prodError.isDebouncingOrSearchingProducts)
        assertEquals(CatalogGuardState.SEARCH_ERROR, prodError.catalogGuardState(hasDisplayedProducts = false))
        assertEquals(CatalogGuardState.SEARCH_ERROR, prodError.catalogGuardState(hasDisplayedProducts = true))

        // Scope invalidation always wins over searching and error states
        val invalidatedOnError = prodError.copy(isScopeInvalidated = true)
        assertFalse(invalidatedOnError.isDebouncingOrSearchingProducts)
        assertEquals(CatalogGuardState.SCOPE_INVALIDATED, invalidatedOnError.catalogGuardState(hasDisplayedProducts = true))
        assertEquals(0, invalidatedOnError.categoryProductCount(ProductCategory.ALL))
        assertEquals(0, invalidatedOnError.categoryProductCount(ProductCategory.PANTRY))
        assertEquals(listOf(ProductCategory.ALL), invalidatedOnError.visibleProductCategories)
        val invalidatedWhileSearching = prodDebouncing.copy(isScopeInvalidated = true)
        assertFalse(invalidatedWhileSearching.isDebouncingOrSearchingProducts)
        assertEquals(CatalogGuardState.SCOPE_INVALIDATED, invalidatedWhileSearching.catalogGuardState(hasDisplayedProducts = false))

        // Unmapped category in production falls back consistently for both filteredProducts and categoryProductCount()
        val pantryOnly = mutableCatalog.filter { it.category == ProductCategory.PANTRY }
        val unmappedCatState = TraderUiState(
            currentSession = prodSession,
            products = pantryOnly,
            selectedCategory = ProductCategory.BEVERAGES
        )
        assertEquals(ProductCategory.ALL, unmappedCatState.effectiveSelectedCategory)
        assertEquals(pantryOnly.size, unmappedCatState.categoryProductCount())
        assertEquals(0, unmappedCatState.categoryProductCount(ProductCategory.BEVERAGES))
    }

    private fun generateNonRepeatingProducts(count: Int): List<Product> {
        val cats = ProductCategory.entries.filter { it != ProductCategory.ALL }
        val list = ArrayList<Product>(count)
        for (i in 0 until count) {
            val cat = cats[i % cats.size]
            val codeHex = Integer.toString(i + 0x10000, 36)
            list.add(
                Product(
                    id = "nr_$i",
                    nameAr = "صنف فريد رقم $i كود $codeHex",
                    nameEn = "Unique Item $i Code $codeHex",
                    category = cat,
                    barcode = String.format(Locale.US, "629%010d", i + 100000),
                    priceExact = BigDecimal("12.50"),
                    costExact = BigDecimal("9.00"),
                    unitAr = "قطعة",
                    unitEn = "pcs",
                    stockCount = 10,
                    minStockThreshold = 2,
                    accentHex = 0xFF255FD6,
                    sku = "SK$codeHex"
                )
            )
        }
        return list
    }

    private fun buildNonRepeatingQuerySpecs(dataset: List<Product>): List<Pair<String, String>> {
        val size = dataset.size
        val rareBarcode = dataset[size - 1].barcode
        val rareSku = dataset[size / 2].sku ?: ""
        val rareNameCode = "Code ${Integer.toString((size * 3 / 4) + 0x10000, 36)}"
        val rareArabicItem = "رقم ${size - 2}"
        val fewHitBarcodePrefix = "629000010002" // matches 100020..100029 (10 hits across all dataset sizes >= 30)
        return listOf(
            "absent_ascii" to "zzz_no_match",
            "absent_ar" to "غيرموجود_999",
            "rare_barcode" to rareBarcode,
            "rare_sku" to rareSku,
            "rare_name_en" to rareNameCode,
            "rare_name_ar" to rareArabicItem,
            "few_hit_prefix" to fewHitBarcodePrefix,
            "many_hit_sku_prefix" to "sk",
            "many_hit_ar" to "فريد",
            "many_hit_1char" to "a"
        )
    }

    @Test
    fun search_nonRepeatingCatalog_exactParityWithOriginal257313fOracle() {
        for (size in listOf(30, 50, 250)) {
            val dataset = generateNonRepeatingProducts(size)
            val querySpecs = buildNonRepeatingQuerySpecs(dataset)
            for ((label, q) in querySpecs) {
                for (category in listOf(ProductCategory.ALL, ProductCategory.PANTRY)) {
                    val expected = baseline257313fSearch(dataset, q, category = category)
                    val actual = ProductSearch.search(dataset, q, category = category)
                    assertEquals(
                        "Non-repeating parity mismatch size=$size cat=$category label=$label q='$q'",
                        expected.map { it.id },
                        actual.map { it.id }
                    )
                    val expectedCount = baseline257313fCountMatches(dataset, q, category = category)
                    val actualCount = ProductSearch.countMatches(dataset, q, category = category)
                    assertEquals(
                        "Non-repeating countMatches mismatch size=$size cat=$category label=$label q='$q'",
                        expectedCount,
                        actualCount
                    )
                }
            }
        }
    }

    @Test
    fun benchmark_perQuery_absentRareFewHit_and_nonRepeatingRealistic_withMemory() {
        Assume.assumeTrue(
            "ProductSearch scale/heap benchmark is opt-in. Run with $ENV_BENCHMARK_ENABLED=true " +
                "./gradlew :app:testDebugUnitTest --tests \"com.example.ProductSearchPerformanceTest.benchmark_perQuery_absentRareFewHit_and_nonRepeatingRealistic_withMemory\" " +
                "(direct JVM runner property: -D$PROPERTY_BENCHMARK_ENABLED=true).",
            isBenchmarkEnabled()
        )

        fun usedHeapBytes(): Long {
            val rt = Runtime.getRuntime()
            repeat(3) {
                System.gc()
                Thread.sleep(20)
            }
            return rt.totalMemory() - rt.freeMemory()
        }

        println(
            "BENCH_METHODOLOGY: COLD_PER_QUERY=single-pass on freshly generated dataset prior to per-size warmup " +
                "(balanced 50/50 arm order per size & across sizes; later sizes share in-process JVM JIT state); " +
                "WARM_PER_QUERY=paired in-process JVM query timing after symmetric warmup (10 iters <=10k, 6 iters 50k, 50/50 order). " +
                "JVM warm query variation and in-process timing are NOT Android app startup or cold device hardware."
        )
        val sizes = listOf(30, 50, 10_000, 50_000)
        for (sizeIdx in sizes.indices) {
            val size = sizes[sizeIdx]
            val dataset = generateNonRepeatingProducts(size)
            val querySpecs = buildNonRepeatingQuerySpecs(dataset)
            val hitCounts = querySpecs.map { (_, q) -> baseline257313fCountMatches(dataset, q) }

            // Cold single-pass in-process measurement before this size's warmup loop, with balanced 50/50 baseline/candidate order.
            // Note: sizes >30 execute in the same JVM process and inherit prior JIT compilation (not app startup or cold hardware).
            val heapBefore = usedHeapBytes()
            val coldBaseNs = LongArray(querySpecs.size)
            val coldCandNs = LongArray(querySpecs.size)
            for (qi in querySpecs.indices) {
                val (label, q) = querySpecs[qi]
                val baselineFirst = ((sizeIdx + qi) % 2 == 0)
                val bRes: List<Product>
                val cRes: List<Product>
                if (baselineFirst) {
                    val t0 = System.nanoTime()
                    bRes = baseline257313fSearch(dataset, q)
                    coldBaseNs[qi] = System.nanoTime() - t0

                    val t1 = System.nanoTime()
                    cRes = ProductSearch.search(dataset, q)
                    coldCandNs[qi] = System.nanoTime() - t1
                } else {
                    val t1 = System.nanoTime()
                    cRes = ProductSearch.search(dataset, q)
                    coldCandNs[qi] = System.nanoTime() - t1

                    val t0 = System.nanoTime()
                    bRes = baseline257313fSearch(dataset, q)
                    coldBaseNs[qi] = System.nanoTime() - t0
                }

                assertEquals("Cold parity mismatch size=$size label=$label q='$q'", bRes.map { it.id }, cRes.map { it.id })
                println(
                    String.format(
                        Locale.US,
                        "COLD_PER_QUERY size=%d class=%s q='%s' hits=%d order=%s | base=%.2fus | cand=%.2fus",
                        size,
                        label,
                        q,
                        hitCounts[qi],
                        if (baselineFirst) "base_first" else "cand_first",
                        coldBaseNs[qi] / 1_000.0,
                        coldCandNs[qi] / 1_000.0
                    )
                )
            }
            val heapAfter = usedHeapBytes()
            val retainedSearchDeltaKb = (heapAfter - heapBefore) / 1024.0
            coldBaseNs.sort()
            coldCandNs.sort()

            // Modest justified warmup matching MerchantRound3EngineeringTest (10 cycles at <=10k, 5 cycles at 50k),
            // applied symmetrically to both arms in alternating order.
            val warmupCycles = if (size >= 50_000) 5 else 10
            for (w in 0 until warmupCycles) {
                for (qi in querySpecs.indices) {
                    val q = querySpecs[qi].second
                    if ((w + qi) % 2 == 0) {
                        baseline257313fSearch(dataset, q)
                        ProductSearch.search(dataset, q)
                    } else {
                        ProductSearch.search(dataset, q)
                        baseline257313fSearch(dataset, q)
                    }
                }
            }

            // Warm paired in-process JVM measurement (even 6 iterations at 50k and 10 at <=10k for exact 50/50 order; all raw samples preserved)
            val itersPerQuery = if (size >= 50_000) 6 else 10
            val warmBaseAllNs = LongArray(itersPerQuery * querySpecs.size)
            val warmCandAllNs = LongArray(itersPerQuery * querySpecs.size)
            val warmBasePerQueryNs = Array(querySpecs.size) { LongArray(itersPerQuery) }
            val warmCandPerQueryNs = Array(querySpecs.size) { LongArray(itersPerQuery) }
            var sampleIdx = 0

            for (iter in 0 until itersPerQuery) {
                val baselineFirst = (iter % 2 == 0)
                for (qi in querySpecs.indices) {
                    val (label, q) = querySpecs[qi]
                    val bRes: List<Product>
                    val cRes: List<Product>
                    val bNs: Long
                    val cNs: Long

                    if (baselineFirst) {
                        val t0 = System.nanoTime()
                        bRes = baseline257313fSearch(dataset, q)
                        bNs = System.nanoTime() - t0

                        val t1 = System.nanoTime()
                        cRes = ProductSearch.search(dataset, q)
                        cNs = System.nanoTime() - t1
                    } else {
                        val t1 = System.nanoTime()
                        cRes = ProductSearch.search(dataset, q)
                        cNs = System.nanoTime() - t1

                        val t0 = System.nanoTime()
                        bRes = baseline257313fSearch(dataset, q)
                        bNs = System.nanoTime() - t0
                    }

                    assertEquals("Warm parity mismatch size=$size label=$label q='$q'", bRes.map { it.id }, cRes.map { it.id })
                    warmBaseAllNs[sampleIdx] = bNs
                    warmCandAllNs[sampleIdx] = cNs
                    warmBasePerQueryNs[qi][iter] = bNs
                    warmCandPerQueryNs[qi][iter] = cNs
                    sampleIdx++
                }
            }

            for (qi in querySpecs.indices) {
                val (label, q) = querySpecs[qi]
                val bSorted = warmBasePerQueryNs[qi].sortedArray()
                val cSorted = warmCandPerQueryNs[qi].sortedArray()
                val bRaw = warmBasePerQueryNs[qi].joinToString(",") { String.format(Locale.US, "%.2f", it / 1_000.0) }
                val cRaw = warmCandPerQueryNs[qi].joinToString(",") { String.format(Locale.US, "%.2f", it / 1_000.0) }
                println(
                    String.format(
                        Locale.US,
                        "WARM_PER_QUERY size=%d class=%s q='%s' hits=%d warmup=%d | BASE p50=%.2fus p95=%.2fus max=%.2fus rawUs=[%s] | CAND p50=%.2fus p95=%.2fus max=%.2fus rawUs=[%s]",
                        size,
                        label,
                        q,
                        hitCounts[qi],
                        warmupCycles,
                        bSorted[itersPerQuery / 2] / 1_000.0,
                        bSorted[(itersPerQuery * 95) / 100] / 1_000.0,
                        bSorted.last() / 1_000.0,
                        bRaw,
                        cSorted[itersPerQuery / 2] / 1_000.0,
                        cSorted[(itersPerQuery * 95) / 100] / 1_000.0,
                        cSorted.last() / 1_000.0,
                        cRaw
                    )
                )
            }

            warmBaseAllNs.sort()
            warmCandAllNs.sort()
            val totalWarm = warmBaseAllNs.size
            println(
                "BENCH_NON_REPEATING size=$size | retainedMemDelta=${retainedSearchDeltaKb}KB | " +
                    "COLD 257313f p50=${coldBaseNs[querySpecs.size / 2] / 1_000.0}us p95=${coldBaseNs[(querySpecs.size * 95) / 100] / 1_000.0}us | " +
                    "COLD cand p50=${coldCandNs[querySpecs.size / 2] / 1_000.0}us p95=${coldCandNs[(querySpecs.size * 95) / 100] / 1_000.0}us | " +
                    "WARM 257313f p50=${warmBaseAllNs[totalWarm / 2] / 1_000.0}us p95=${warmBaseAllNs[(totalWarm * 95) / 100] / 1_000.0}us | " +
                    "WARM cand p50=${warmCandAllNs[totalWarm / 2] / 1_000.0}us p95=${warmCandAllNs[(totalWarm * 95) / 100] / 1_000.0}us"
            )
        }
    }
}
