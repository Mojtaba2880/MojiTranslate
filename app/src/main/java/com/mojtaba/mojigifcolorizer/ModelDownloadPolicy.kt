package com.mojtaba.mojigifcolorizer

internal data class DownloadContentRange(
    val start: Long,
    val endInclusive: Long,
    val total: Long
)

internal object ModelDownloadPolicy {
    private val rangePattern = Regex("""bytes\s+(\d+)-(\d+)/(\d+)""", RegexOption.IGNORE_CASE)

    fun parseContentRange(value: String?): DownloadContentRange? {
        val match = value?.trim()?.let { rangePattern.matchEntire(it) } ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        val total = match.groupValues[3].toLongOrNull() ?: return null
        if (start < 0L || end < start || total <= end) return null
        return DownloadContentRange(start, end, total)
    }

    fun canAppend(requestedOffset: Long, responseCode: Int, contentRange: String?, expectedTotal: Long): Boolean {
        if (responseCode != 206 || requestedOffset <= 0L) return false
        val range = parseContentRange(contentRange) ?: return false
        return range.start == requestedOffset && range.total == expectedTotal
    }

    fun rangeStartsAtZero(responseCode: Int, contentRange: String?, expectedTotal: Long): Boolean {
        if (responseCode != 206) return responseCode == 200
        val range = parseContentRange(contentRange) ?: return false
        return range.start == 0L && range.total == expectedTotal
    }

    fun shouldRestartFromBeginning(requestedOffset: Long, responseCode: Int): Boolean =
        requestedOffset > 0L && responseCode == 200

    fun retryDelayMs(retryIndex: Int): Long {
        val exponent = retryIndex.coerceIn(0, 4)
        return 1_000L shl exponent
    }
}
