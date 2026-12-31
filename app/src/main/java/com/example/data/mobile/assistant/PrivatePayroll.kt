package com.example.data.mobile.assistant

import java.text.Normalizer

private val formatting = Regex("""[\p{Cf}\p{M}ـ]""")
private val payrollWords = Regex(
    """(?:^|[^a-z])(?:advanc(?:es?|ed|ing)|salar(?:y|ies|ied)|wages?|pay[\s\p{Pd}]*(?:rolls?|checks?|slips?|stubs?))(?![a-z])|سلف|راتب|رواتب|[أا]جور|[أا]جر(?:[ةه]|(?:ي|ك|نا|كم|كن|هما|هم|هن)?(?=$|[^ء-ي]))""",
    RegexOption.IGNORE_CASE
)

internal fun privatePayrollText(text: String): Boolean =
    payrollWords.containsMatchIn(Normalizer.normalize(text, Normalizer.Form.NFKC).replace(formatting, ""))
