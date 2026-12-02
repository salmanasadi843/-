package com.example.data.repository

/**
 * Splits Firestore writes by both operation count and estimated serialized payload size.
 * The 8 MiB budget leaves headroom below Firestore's 10 MiB request limit.
 */
internal object FirestoreBatchSizer {
    const val MAX_WRITES = 400
    const val MAX_ESTIMATED_BYTES = 8 * 1024 * 1024

    fun <T> chunk(
        items: List<T>,
        estimatedBytes: (T) -> Int,
        maxWrites: Int = MAX_WRITES,
        maxBytes: Int = MAX_ESTIMATED_BYTES
    ): List<List<T>> {
        require(maxWrites > 0) { "maxWrites must be positive" }
        require(maxBytes > 0) { "maxBytes must be positive" }

        val result = mutableListOf<List<T>>()
        var current = mutableListOf<T>()
        var currentBytes = 0L

        items.forEach { item ->
            val itemBytes = estimatedBytes(item)
            require(itemBytes >= 0 && itemBytes <= maxBytes) {
                "A Firestore write exceeds the configured batch byte budget."
            }
            if (current.isNotEmpty() &&
                (current.size >= maxWrites || currentBytes + itemBytes > maxBytes)
            ) {
                result += current
                current = mutableListOf()
                currentBytes = 0L
            }
            current += item
            currentBytes += itemBytes.toLong()
        }
        if (current.isNotEmpty()) result += current
        return result
    }
}
