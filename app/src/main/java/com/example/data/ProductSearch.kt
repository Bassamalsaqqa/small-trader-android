package com.example.data

import com.example.model.Product
import com.example.model.ProductCategory
import java.util.Locale

/**
 * Shared product search and ranking primitive for Small Trader (التاجر الصغير).
 *
 * Single authoritative search implementation shared across:
 * 1. [TraderRepository.searchProducts]
 * 2. [com.example.viewmodel.TraderUiState.filteredProducts]
 * 3. [com.example.ui.screens.ReceivePurchaseBillDialog] item picker
 * 4. JVM benchmark performance regression tests
 */
object ProductSearch {

    /**
     * Pure, symmetric text normalizer:
     * - Maps Eastern Arabic digits (٠-٩) and Persian digits (۰-۹) to ASCII digits (0-9).
     * - Folds Arabic Alef variants (أ, إ, آ, ٱ) -> ا.
     * - Folds Taa Marbuta (ة) -> ه.
     * - Folds Alef Maqsura (ى) -> ي.
     * - Strips Harakat / diacritics (\u064B-\u065F, \u0670) and Tatweel (\u0640).
     * - Converts ASCII and Unicode characters to lowercase using Locale.ROOT.
     * - Trims surrounding whitespace.
     */
    fun normalize(raw: String): String {
        val len = raw.length
        if (len == 0) return ""
        val sb = StringBuilder(len)
        var i = 0
        while (i < len) {
            val rawCh = raw[i]
            if (rawCh > '\u007F' && (
                    Character.isUpperCase(rawCh) ||
                        Character.isTitleCase(rawCh) ||
                        Character.isSurrogate(rawCh) ||
                        rawCh == '\u03A3'
                    )
            ) {
                return normalizeSlow(raw)
            }
            val ch = if (rawCh in 'A'..'Z') (rawCh.code + 32).toChar() else rawCh
            val mapped = when (ch) {
                in '٠'..'٩' -> ('0'.code + (ch.code - '٠'.code)).toChar()
                in '۰'..'۹' -> ('0'.code + (ch.code - '۰'.code)).toChar()
                'أ', 'إ', 'آ', 'ٱ' -> 'ا'
                'ة' -> 'ه'
                'ى' -> 'ي'
                in '\u064B'..'\u065F', '\u0670', '\u0640' -> {
                    i++
                    continue
                }
                else -> ch
            }
            if (sb.isNotEmpty() || !mapped.isWhitespace()) {
                sb.append(mapped)
            }
            i++
        }
        var end = sb.length
        while (end > 0 && sb[end - 1].isWhitespace()) {
            end--
        }
        return if (end == 0) "" else if (end == sb.length) sb.toString() else sb.substring(0, end)
    }

    private fun normalizeSlow(raw: String): String {
        val lower = raw.lowercase(Locale.ROOT)
        val sb = StringBuilder(lower.length)
        for (i in 0 until lower.length) {
            val ch = lower[i]
            val mapped = when (ch) {
                in '٠'..'٩' -> ('0'.code + (ch.code - '٠'.code)).toChar()
                in '۰'..'۹' -> ('0'.code + (ch.code - '۰'.code)).toChar()
                'أ', 'إ', 'آ', 'ٱ' -> 'ا'
                'ة' -> 'ه'
                'ى' -> 'ي'
                in '\u064B'..'\u065F', '\u0670', '\u0640' -> continue
                else -> ch
            }
            if (sb.isNotEmpty() || !mapped.isWhitespace()) {
                sb.append(mapped)
            }
        }
        var end = sb.length
        while (end > 0 && sb[end - 1].isWhitespace()) {
            end--
        }
        return if (end == 0) "" else if (end == sb.length) sb.toString() else sb.substring(0, end)
    }

    private fun containsWordBoundary(text: String, query: String, qLen: Int, singleChar: Char): Boolean {
        if (qLen == 0 || text.length <= qLen) return false
        var idx = if (qLen == 1) text.indexOf(singleChar, startIndex = 1) else text.indexOf(query, startIndex = 1)
        while (idx >= 1) {
            if (text[idx - 1] == ' ') return true
            idx = if (qLen == 1) text.indexOf(singleChar, startIndex = idx + 1) else text.indexOf(query, startIndex = idx + 1)
        }
        return false
    }

    // Tiers 4-5 already ruled out index 0 (exact/prefix); any remaining match starts at >= 1.
    private fun matchNameSubstrOrBoundary(text: String, query: String, qLen: Int, singleChar: Char): Int {
        if (text.length <= qLen) return -1
        var idx = if (qLen == 1) text.indexOf(singleChar, startIndex = 1) else text.indexOf(query, startIndex = 1)
        if (idx < 0) return -1
        while (true) {
            if (text[idx - 1] == ' ') return 6
            idx = if (qLen == 1) text.indexOf(singleChar, startIndex = idx + 1) else text.indexOf(query, startIndex = idx + 1)
            if (idx < 0) return 8
        }
    }

    /**
     * Multi-tier relevance scoring:
     * - Tier 1: Exact barcode match (1000)
     * - Tier 2: Exact SKU match (950)
     * - Tier 3: Prefix barcode match (800)
     * - Tier 4: Prefix SKU match (750)
     * - Tier 5: Exact name match (AR or EN) (700)
     * - Tier 6: Prefix name match (AR or EN) (600)
     * - Tier 7: Word boundary match in name (" $normalizedQuery") (500)
     * - Tier 8: Substring SKU match (450)
     * - Tier 9: Substring match in name (400)
     * - Tier 10: Token match in unit, category label, or search tokens (200)
     *
     * Note on SKU vs ID: The Product model has barcode and internal id, plus optional SKU.
     * Internal id is NEVER matched as an SKU.
     */
    fun computeScore(product: Product, normalizedQuery: String): Int {
        val qLen = normalizedQuery.length
        if (qLen == 0) return 0
        if (product.normalizedBarcode.length == qLen && product.normalizedBarcode == normalizedQuery) return 1000
        if (product.normalizedSku.length == qLen && product.normalizedSku == normalizedQuery) return 950
        if (product.normalizedBarcode.startsWith(normalizedQuery)) return 800
        if (product.normalizedSku.isNotEmpty() && product.normalizedSku.startsWith(normalizedQuery)) return 750
        if ((product.normalizedNameAr.length == qLen && product.normalizedNameAr == normalizedQuery) ||
            (product.normalizedNameEn.length == qLen && product.normalizedNameEn == normalizedQuery)
        ) return 700
        if (product.normalizedNameAr.startsWith(normalizedQuery) || product.normalizedNameEn.startsWith(normalizedQuery)) return 600
        val singleChar = if (qLen == 1) normalizedQuery[0] else '\u0000'
        if (containsWordBoundary(product.normalizedNameAr, normalizedQuery, qLen, singleChar) ||
            containsWordBoundary(product.normalizedNameEn, normalizedQuery, qLen, singleChar)
        ) return 500
        if (product.normalizedSku.isNotEmpty() && product.normalizedSku.contains(normalizedQuery)) return 450
        if (product.normalizedNameAr.contains(normalizedQuery) || product.normalizedNameEn.contains(normalizedQuery)) return 400
        if (product.normalizedSearchTokens.contains(normalizedQuery)) return 200
        return 0
    }

    /**
     * Shared product search primitive.
     *
     * Invariants:
     * - Public result limit is strictly clamped to max 30 candidates.
     * - Defined handling for limit <= 0: returns emptyList().
     * - Filter criteria (category and stockTrackedOnly) apply across ALL tiers, including exact barcode.
     * - Stable, deterministic tie-breaking preserves original collection index.
     * - Zero retained index/cache state: safe across logout, company switch, mutable lists, and LinkedLists (O(N)).
     * - No active flag check (Product model has no active property; active filtering is not invented).
     */
    fun search(
        products: List<Product>,
        query: String,
        category: ProductCategory = ProductCategory.ALL,
        limit: Int = 30,
        stockTrackedOnly: Boolean = false
    ): List<Product> {
        val clampedLimit = if (limit <= 0) 0 else limit.coerceAtMost(30)
        if (clampedLimit == 0 || products.isEmpty()) return emptyList()

        val filterCategory = category != ProductCategory.ALL
        val q = normalize(query)

        if (q.isEmpty()) {
            val result = ArrayList<Product>(clampedLimit)
            for (prod in products) {
                if ((!filterCategory || prod.category == category) && (!stockTrackedOnly || prod.isStockTracked)) {
                    result.add(prod)
                    if (result.size == clampedLimit) break
                }
            }
            return result
        }

        val qLen = q.length
        val singleChar = if (qLen == 1) q[0] else '\u0000'
        val buckets = arrayOfNulls<ArrayList<Product>>(10)
        val counts = IntArray(10)
        var minRequiredTier = 9

        for (prod in products) {
            if (filterCategory && prod.category != category) continue
            if (stockTrackedOnly && !prod.isStockTracked) continue

            if (minRequiredTier == 9) {
                val hasTokenMatch = if (qLen == 1) {
                    prod.normalizedSearchTokens.indexOf(singleChar) >= 0
                } else {
                    prod.normalizedSearchTokens.contains(q)
                }
                if (!hasTokenMatch) continue
            }

            val tier = scoreTier(prod, q, qLen, singleChar, minRequiredTier)
            if (tier < 0) continue

            var bucket = buckets[tier]
            if (bucket == null) {
                bucket = ArrayList(minOf(clampedLimit, 8))
                buckets[tier] = bucket
            }
            if (bucket.size < clampedLimit) {
                bucket.add(prod)
            }
            counts[tier]++

            var cumulative = 0
            for (t in 0..minRequiredTier) {
                cumulative += counts[t]
                if (cumulative >= clampedLimit) {
                    minRequiredTier = t - 1
                    break
                }
            }
            if (minRequiredTier < 0) break
        }

        val result = ArrayList<Product>(clampedLimit)
        for (tier in 0..9) {
            val bucket = buckets[tier] ?: continue
            for (j in 0 until bucket.size) {
                result.add(bucket[j])
                if (result.size == clampedLimit) return result
            }
        }
        return result
    }

    private fun scoreTier(
        prod: Product,
        q: String,
        qLen: Int,
        singleChar: Char,
        minRequiredTier: Int
    ): Int {
        if (prod.normalizedBarcode.length == qLen && prod.normalizedBarcode == q) return 0
        if (minRequiredTier < 1) return -1
        if (prod.normalizedSku.length == qLen && prod.normalizedSku == q) return 1
        if (minRequiredTier < 2) return -1
        if (prod.normalizedBarcode.startsWith(q)) return 2
        if (minRequiredTier < 3) return -1
        if (prod.normalizedSku.isNotEmpty() && prod.normalizedSku.startsWith(q)) return 3
        if (minRequiredTier < 4) return -1
        if ((prod.normalizedNameAr.length == qLen && prod.normalizedNameAr == q) ||
            (prod.normalizedNameEn.length == qLen && prod.normalizedNameEn == q)
        ) return 4
        if (minRequiredTier < 5) return -1
        if (prod.normalizedNameAr.startsWith(q) || prod.normalizedNameEn.startsWith(q)) return 5
        if (minRequiredTier < 6) return -1

        if (minRequiredTier < 8) {
            if (containsWordBoundary(prod.normalizedNameAr, q, qLen, singleChar) ||
                containsWordBoundary(prod.normalizedNameEn, q, qLen, singleChar)
            ) return 6
            if (minRequiredTier == 7 && prod.normalizedSku.isNotEmpty() && prod.normalizedSku.contains(q)) return 7
            return -1
        }

        val arMatch = matchNameSubstrOrBoundary(prod.normalizedNameAr, q, qLen, singleChar)
        if (arMatch == 6) return 6
        val enMatch = matchNameSubstrOrBoundary(prod.normalizedNameEn, q, qLen, singleChar)
        if (enMatch == 6) return 6
        if (prod.normalizedSku.isNotEmpty() && prod.normalizedSku.contains(q)) return 7
        if (arMatch == 8 || enMatch == 8) return 8
        return if (minRequiredTier == 9) 9 else -1
    }

    fun countMatches(
        products: List<Product>,
        query: String,
        category: ProductCategory = ProductCategory.ALL,
        stockTrackedOnly: Boolean = false
    ): Int {
        val q = normalize(query)
        val qLen = q.length
        val singleChar = if (qLen == 1) q[0] else '\u0000'
        val filterCategory = category != ProductCategory.ALL
        var count = 0
        for (prod in products) {
            if ((!filterCategory || prod.category == category) &&
                (!stockTrackedOnly || prod.isStockTracked) &&
                (qLen == 0 || if (qLen == 1) prod.normalizedSearchTokens.indexOf(singleChar) >= 0 else prod.normalizedSearchTokens.contains(q))
            ) {
                count++
            }
        }
        return count
    }
}
