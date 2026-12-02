package com.example.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class FirestoreBatchSizerTest {
    @Test
    fun splitsByTotalEstimatedBytes() {
        val chunks = FirestoreBatchSizer.chunk(
            items = listOf(4, 4, 4, 1),
            estimatedBytes = { it },
            maxWrites = 10,
            maxBytes = 8
        )
        assertEquals(listOf(listOf(4, 4), listOf(4, 1)), chunks)
    }

    @Test
    fun splitsByWriteCountEvenWhenPayloadIsSmall() {
        val chunks = FirestoreBatchSizer.chunk(
            items = listOf("a", "b", "c"),
            estimatedBytes = { 1 },
            maxWrites = 2,
            maxBytes = 100
        )
        assertEquals(listOf(listOf("a", "b"), listOf("c")), chunks)
    }

    @Test
    fun rejectsSingleWriteLargerThanBatchBudget() {
        assertThrows(IllegalArgumentException::class.java) {
            FirestoreBatchSizer.chunk(
                items = listOf(9),
                estimatedBytes = { it },
                maxBytes = 8
            )
        }
    }

    @Test
    fun emptyInputProducesNoBatches() {
        assertEquals(
            emptyList<List<Int>>(),
            FirestoreBatchSizer.chunk(
                items = emptyList<Int>(),
                estimatedBytes = { it }
            )
        )
    }
}
