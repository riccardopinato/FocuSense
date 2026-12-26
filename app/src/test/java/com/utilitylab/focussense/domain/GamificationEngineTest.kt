package com.utilitylab.focussense.domain

import com.utilitylab.focussense.data.local.FocusSessionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class GamificationEngineTest {
    private val zone = ZoneId.of("Europe/Rome")

    private fun session(
        id: Long,
        date: LocalDate,
        minutes: Int,
        status: SessionStatus = SessionStatus.COMPLETED,
        growth: Int = 0,
        core: FocusCoreStage = FocusCoreStage.SPARK,
        integrity: Int = 90,
        screenOffSeconds: Long = 0,
        context: SessionContext = SessionContext.WORK
    ): FocusSessionEntity {
        val start = date.atTime(10, 0)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()

        return FocusSessionEntity(
            id = id,
            startedAt = start,
            endedAt = start + minutes * 60_000L,
            plannedDurationMinutes = minutes,
            actualDurationSeconds = minutes * 60L,
            contextKey = context.key,
            sessionStatusKey = status.name,
            growthPoints = growth,
            coreStageKey = core.name,
            integrityScore = integrity,
            screenOffSeconds = screenOffSeconds
        )
    }

    @Test
    fun shortSessionGivesNoXp() {
        assertEquals(
            0,
            GamificationEngine.xpForSession(
                session(1, LocalDate.of(2026, 9, 19), 9, growth = 50)
            )
        )
    }

    @Test
    fun newSessionXpUsesGrowthPoints() {
        val s = session(
            1,
            LocalDate.of(2026, 9, 19),
            50,
            growth = 47
        )
        assertEquals(47, GamificationEngine.xpForSession(s))
    }

    @Test
    fun abandonedSessionGetsOnlySmallFallbackWithoutGrowth() {
        val s = session(
            1,
            LocalDate.of(2026, 9, 19),
            50,
            status = SessionStatus.ABANDONED,
            growth = 0,
            core = FocusCoreStage.FRACTURED
        )
        assertEquals(10, GamificationEngine.xpForSession(s))
    }

    @Test
    fun completedCoresDriveSanctuaryCountAndBadges() {
        val today = LocalDate.of(2026, 9, 19)
        val sessions = (1L..10L).map { id ->
            session(
                id = id,
                date = today.minusDays((id % 3).toLong()),
                minutes = 30,
                growth = 30,
                core = FocusCoreStage.ORB
            )
        }

        val result = GamificationEngine.build(
            sessions = sessions,
            zoneId = zone,
            today = today
        )

        assertEquals(10, result.totalCores)
        assertTrue(ProgressBadge.FIRST_CORE in result.unlockedBadges)
        assertTrue(ProgressBadge.TEN_CORES in result.unlockedBadges)
    }

    @Test
    fun prismAndDeepFocusUnlockDedicatedBadges() {
        val today = LocalDate.of(2026, 9, 19)
        val result = GamificationEngine.build(
            sessions = listOf(
                session(
                    1,
                    today,
                    50,
                    growth = 60,
                    core = FocusCoreStage.PRISM,
                    integrity = 99,
                    screenOffSeconds = 31 * 60L
                )
            ),
            zoneId = zone,
            today = today
        )

        assertTrue(ProgressBadge.PRISM_CORE in result.unlockedBadges)
        assertTrue(ProgressBadge.DEEP_FOCUS in result.unlockedBadges)
    }

    @Test
    fun interruptedSessionDoesNotCountForProgress() {
        val today = LocalDate.of(2026, 9, 19)
        val result = GamificationEngine.build(
            sessions = listOf(
                session(
                    1,
                    today,
                    30,
                    status = SessionStatus.INTERRUPTED,
                    growth = 20,
                    core = FocusCoreStage.FRACTURED
                )
            ),
            zoneId = zone,
            today = today
        )

        assertEquals(0, result.validSessions)
        assertEquals(0, result.totalCores)
    }

    @Test
    fun localWeekResetsOnMondayWithoutLosingHistoricalProgress() {
        val sunday = LocalDate.of(2026, 12, 27)
        val monday = sunday.plusDays(1)
        val sessions = listOf(session(1, sunday, 20))

        val sundayResult = GamificationEngine.build(sessions, zoneId = zone, today = sunday)
        val mondayResult = GamificationEngine.build(sessions, zoneId = zone, today = monday)
        val tuesdayResult = GamificationEngine.build(sessions, zoneId = zone, today = monday.plusDays(1))

        assertEquals(sunday.minusDays(6), sundayResult.weekly.weekStart)
        assertEquals(1, sundayResult.weekly.validSessions)
        assertEquals(20, sundayResult.weekly.validMinutes)
        assertEquals(monday, mondayResult.weekly.weekStart)
        assertEquals(0, mondayResult.weekly.validSessions)
        assertEquals(0, mondayResult.weekly.validMinutes)
        assertEquals(1, mondayResult.currentStreak)
        assertEquals(0, tuesdayResult.currentStreak)
        assertEquals(1, tuesdayResult.bestStreak)
        assertEquals(sundayResult.totalCores, tuesdayResult.totalCores)
        assertEquals(sundayResult.level, tuesdayResult.level)
    }

    @Test
    fun futureLocalDatesDoNotInflateContinuityOrWeeklyGoals() {
        val today = LocalDate.of(2026, 12, 21)
        val result = GamificationEngine.build(
            sessions = listOf(
                session(1, today.minusDays(2), 20),
                session(2, today.plusDays(1), 30),
                session(3, today.plusDays(2), 30),
                session(4, today.plusDays(3), 30)
            ),
            zoneId = zone,
            today = today
        )
        assertEquals(0, result.currentStreak)
        assertEquals(1, result.bestStreak)
        assertEquals(0, result.weekly.validSessions)
        assertEquals(0, result.weekly.validMinutes)
        assertTrue(ProgressBadge.THREE_DAY_STREAK !in result.unlockedBadges)
    }

    @Test
    fun continuityUsesSelectedZoneAtCivilWeekBoundary() {
        val sunday = LocalDate.of(2026, 12, 27)
        val monday = sunday.plusDays(1)
        val start = sunday.atTime(23, 30).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()
        val record = session(1, sunday, 20).copy(startedAt = start, endedAt = start + 20 * 60_000L)
        val utc = GamificationEngine.build(listOf(record), zoneId = ZoneId.of("UTC"), today = monday)
        val rome = GamificationEngine.build(listOf(record), zoneId = zone, today = monday)
        assertEquals(0, utc.weekly.validSessions)
        assertEquals(1, rome.weekly.validSessions)
        assertEquals(20, rome.weekly.validMinutes)
    }

    @Test
    fun onlyCompletedValidSessionsCountForContinuityAndWeek() {
        val today = LocalDate.of(2026, 12, 21)
        val sessions = listOf(
            session(1, today.minusDays(1), 20, status = SessionStatus.ABANDONED),
            session(2, today, 9),
            session(3, today, 20, status = SessionStatus.INTERRUPTED)
        )
        val result = GamificationEngine.build(sessions, zoneId = zone, today = today)
        assertEquals(0, result.currentStreak)
        assertEquals(0, result.bestStreak)
        assertEquals(0, result.weekly.validSessions)
        assertEquals(0, result.weekly.validMinutes)
    }
}
