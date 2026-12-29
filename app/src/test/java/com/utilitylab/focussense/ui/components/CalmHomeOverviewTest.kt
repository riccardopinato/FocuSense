package com.utilitylab.focussense.ui.components

import com.utilitylab.focussense.data.local.FocusSessionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalmHomeOverviewTest {
    private fun ended(id: Long, score: Int? = null, environment: Int? = null, integrity: Int? = null, rating: Int? = null, pickup: Int = 0) =
        FocusSessionEntity(
            id = id, startedAt = id, endedAt = id + 1,
            plannedDurationMinutes = 25, focusScore = score,
            environmentScore = environment, integrityScore = integrity,
            selfFocusRating = rating, pickupCount = pickup
        )

    @Test
    fun missingScoresAndNewUserDoNotDisplayZeroAsMeasurement() {
        val empty = homeOverviewData(emptyList())
        assertFalse(empty.hasEndedSessions)
        assertNull(empty.recentScore)
        assertNull(empty.environment)
        assertNull(empty.latestRating)

        val missing = homeOverviewData(listOf(ended(1)))
        assertTrue(missing.hasEndedSessions)
        assertNull(missing.recentScore)
        assertNull(missing.integrity)
        assertNull(missing.latestRating)
        assertEquals(0, missing.pickupCount)
    }

    @Test
    fun recentScoreUsesSevenEndedSessionsAndRatingNeverSubstitutesForLatest() {
        val sessions = listOf(
            ended(8, score = 0, environment = 0, integrity = 42, pickup = 3),
            ended(7, score = 90, rating = 5),
            ended(6), ended(5), ended(4), ended(3), ended(2),
            ended(1, score = 100, rating = 1)
        )
        val result = homeOverviewData(sessions)
        assertEquals(45, result.recentScore)
        assertEquals(0, result.environment)
        assertEquals(42, result.integrity)
        assertNull(result.latestRating)
        assertEquals(5, result.lastRatedSessionRating)
        assertEquals(3, result.pickupCount)
    }

    @Test
    fun realLatestRatingIsSeparateFromScoresAndInvalidRangesAreMissing() {
        val result = homeOverviewData(listOf(ended(3, score = 101, environment = -1, integrity = 100, rating = 4)))
        assertNull(result.recentScore)
        assertNull(result.environment)
        assertEquals(100, result.integrity)
        assertEquals(4, result.latestRating)
        assertEquals(4, result.lastRatedSessionRating)
        assertNull(homeOverviewData(listOf(ended(2, rating = 6))).latestRating)
    }
}
