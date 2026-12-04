package cn.pylin.xykcb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class CourseScheduleEngineTest {

    private val sampleJwSnapshotJson = """
        {
          "version": 5,
          "activeAccountId": "hnit_a:2024001",
          "settings": {
            "largeSection": true,
            "showWeekend": true,
            "language": "zh-cn"
          },
          "scheduleCache": {
            "selectedTermId": "2026-2027-1",
            "data": {
              "currentTermId": "2026-2027-1",
              "activeTermId": "2026-2027-1",
              "terms": [
                {
                  "termId": "2026-2027-1",
                  "startDate": "2026-08-31",
                  "totalWeeks": 20,
                  "mergeableSections": ["1-2", "3-4", "5-6", "7-8", "9-10"],
                  "timeSlots": [
                    {"section": 1, "start": "08:00", "end": "08:45", "periodGroup": 1},
                    {"section": 2, "start": "08:55", "end": "09:40", "periodGroup": 1},
                    {"section": 3, "start": "10:00", "end": "10:45", "periodGroup": 2},
                    {"section": 4, "start": "10:55", "end": "11:40", "periodGroup": 2},
                    {"section": 5, "start": "14:00", "end": "14:45", "periodGroup": 3},
                    {"section": 6, "start": "14:55", "end": "15:40", "periodGroup": 3},
                    {"section": 7, "start": "16:00", "end": "16:45", "periodGroup": 4},
                    {"section": 8, "start": "16:55", "end": "17:40", "periodGroup": 4},
                    {"section": 9, "start": "19:00", "end": "19:45", "periodGroup": 5},
                    {"section": 10, "start": "19:55", "end": "20:40", "periodGroup": 5}
                  ]
                }
              ],
              "courses": [
                {
                  "id": "course-1",
                  "termId": "2026-2027-1",
                  "name": "高等数学",
                  "teacher": "张老师",
                  "location": "J1-101(智慧教室)",
                  "weekday": 1,
                  "sections": [1, 2],
                  "weeks": [1, 2, 3]
                },
                {
                  "id": "course-2",
                  "termId": "2026-2027-1",
                  "name": "大学物理",
                  "teacher": "李老师",
                  "location": "J2-202(多媒体)",
                  "weekday": 1,
                  "sections": [3, 4],
                  "weeks": [1, 2]
                }
              ]
            }
          },
          "customCourses": [
            {
              "id": "ov-1",
              "type": "override",
              "targetHash": "course-2",
              "termId": "2026-2027-1",
              "name": "大学物理（实验）",
              "teacher": "王老师",
              "location": "实验楼301",
              "weekday": 1,
              "sections": [5, 6],
              "weeks": [1, 2]
            },
            {
              "id": "add-1",
              "type": "add",
              "termId": "2026-2027-1",
              "name": "晚间自习",
              "teacher": "",
              "location": "图书馆(语音室)",
              "weekday": 1,
              "sections": [9, 10],
              "weeks": [1]
            }
          ]
        }
    """.trimIndent()

    @Test
    fun parsesJwScheduleWithOverridesAdditionsAndLocationCleanup() {
        val snapshot = CourseScheduleEngine.parseSnapshot(sampleJwSnapshotJson)
        assertNotNull(snapshot)
        val schedule = CourseScheduleEngine.prepare(snapshot)

        assertEquals(1, schedule.getCurrentWeek("2026-08-31"))
        assertEquals(2, schedule.getCurrentWeek("2026-09-07"))
        assertEquals(20, schedule.getTotalWeeks("2026-08-31"))
        assertEquals(5, schedule.getDailyPeriodCount("2026-08-31"))

        val weekly = schedule.getWeeklyCourses("2026-08-31")
        val mondayCourses = weekly[0]
        assertEquals(3, mondayCourses.size)

        assertEquals("高等数学", mondayCourses[0].courseName)
        assertEquals(listOf(1), mondayCourses[0].largeSections)
        assertEquals("J1-101", CourseScheduleEngine.processLocation(mondayCourses[0].location))

        assertEquals("大学物理（实验）", mondayCourses[1].courseName)
        assertEquals(listOf(3), mondayCourses[1].largeSections)

        assertEquals("晚间自习", mondayCourses[2].courseName)
        assertEquals(listOf(5), mondayCourses[2].largeSections)
        assertEquals("图书馆", CourseScheduleEngine.processLocation(mondayCourses[2].location))
    }

    @Test
    fun buildsOccurrencesForDateInLargeAndSmallSectionModes() {
        val snapshot = CourseScheduleEngine.parseSnapshot(sampleJwSnapshotJson)!!
        val mondayWeek1 = Calendar.getInstance().apply {
            set(2026, Calendar.AUGUST, 31, 7, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }

        val dailyOcc = CourseScheduleEngine.prepare(snapshot).getCourseOccurrencesForDate(mondayWeek1)
        assertEquals(3, dailyOcc.size)
        assertEquals("高等数学", dailyOcc[0].course.courseName)
        assertEquals(8, dailyOcc[0].startTime.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, dailyOcc[0].startTime.get(Calendar.MINUTE))
        assertEquals(9, dailyOcc[0].endTime!!.get(Calendar.HOUR_OF_DAY))
        assertEquals(40, dailyOcc[0].endTime!!.get(Calendar.MINUTE))

        // Switch to small-section mode and verify contiguous sections coalesce into one reminder per course session
        snapshot.getJSONObject("settings").put("largeSection", false)
        val smallSchedule = CourseScheduleEngine.prepare(snapshot)
        assertEquals(10, smallSchedule.getDailyPeriodCount("2026-08-31"))
        val smallRem = smallSchedule.getReminderOccurrencesForDate(mondayWeek1)
        assertEquals(3, smallRem.size)
        assertEquals(8, smallRem[0].startTime.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, smallRem[0].startTime.get(Calendar.MINUTE))
        assertEquals(9, smallRem[0].endTime!!.get(Calendar.HOUR_OF_DAY))
        assertEquals(40, smallRem[0].endTime!!.get(Calendar.MINUTE))
    }

    @Test
    fun parsesLocalAccountAndBootSnapshotFallback() {
        val localJson = """
            {
              "version": 5,
              "activeAccountId": "local:abc",
              "settings": {"largeSection": true, "showWeekend": false},
              "localTerms": {
                "currentTermId": "t1",
                "terms": [
                  {
                    "termId": "t1",
                    "startDate": "2026-09-01",
                    "totalWeeks": 16,
                    "timeSlots": [
                      {"section": 1, "start": "08:30", "end": "09:15", "periodGroup": 1},
                      {"section": 2, "start": "09:25", "end": "10:10", "periodGroup": 1}
                    ],
                    "mergeableSections": ["1-2"]
                  }
                ]
              },
              "customCourses": [
                {
                  "id": "c1",
                  "type": "add",
                  "termId": "t1",
                  "name": "本地自建课",
                  "teacher": "自定",
                  "location": "A101",
                  "weekday": 2,
                  "sections": [1, 2],
                  "weeks": [1]
                }
              ]
            }
        """.trimIndent()
        val localSnap = CourseScheduleEngine.parseSnapshot(localJson)!!
        val localSchedule = CourseScheduleEngine.prepare(localSnap)
        assertFalse(localSchedule.weekendEnabled)
        assertEquals(16, localSchedule.getTotalWeeks("2026-09-01"))
        val tuesday = localSchedule.getWeeklyCourses("2026-09-01")[1]
        assertEquals(1, tuesday.size)
        assertEquals("本地自建课", tuesday[0].courseName)

        // Boot snapshot fallback must exclude partner-only (p == 1) courses
        val bootJson = """
            {
              "version": 5,
              "bootSnapshot": {
                "v": 1,
                "termId": "t1",
                "startDate": "2026-08-31",
                "totalWeeks": 18,
                "largeSection": true,
                "rows": [{"lb": "1-2", "st": "08:00", "et": "09:40", "secs": [1, 2]}],
                "courses": [
                  {"n": "自己课程", "d": 1, "s": [1, 2], "w": [1]},
                  {"n": "伴侣课程", "d": 1, "s": [1, 2], "w": [1], "p": 1}
                ]
              }
            }
        """.trimIndent()
        val bootSnap = CourseScheduleEngine.parseSnapshot(bootJson)!!
        val bootSchedule = CourseScheduleEngine.prepare(bootSnap)
        val bootMonday = bootSchedule.getWeeklyCourses("2026-08-31")[0]
        assertEquals(1, bootMonday.size)
        assertEquals("自己课程", bootMonday[0].courseName)

        val mondayBootCal = Calendar.getInstance().apply {
            set(2026, Calendar.AUGUST, 31, 7, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val bootOcc = bootSchedule.getCourseOccurrencesForDate(mondayBootCal)
        assertEquals(1, bootOcc.size)
        assertEquals("自己课程", bootOcc[0].course.courseName)
        assertEquals(8, bootOcc[0].startTime.get(Calendar.HOUR_OF_DAY))
    }

    @Test
    fun handlesSignedOutEmptySnapshotAndMultiTermRollover() {
        val emptySnap = CourseScheduleEngine.parseSnapshot("""{"version":5,"activeAccountId":""}""")
        val emptySchedule = CourseScheduleEngine.prepare(emptySnap)
        assertTrue(emptySchedule.getWeeklyCourses("2026-09-01").all { it.isEmpty() })
        val anyDate = Calendar.getInstance().apply { set(2026, Calendar.SEPTEMBER, 1, 8, 0, 0) }
        assertTrue(emptySchedule.getCourseOccurrencesForDate(anyDate).isEmpty())

        val rolloverJson = """
            {
              "version": 5,
              "activeAccountId": "usc:2024",
              "scheduleCache": {
                "selectedTermId": "2025-2026-2",
                "data": {
                  "currentTermId": "2025-2026-2",
                  "activeTermId": "2025-2026-2",
                  "terms": [
                    {"termId": "2025-2026-2", "startDate": "2026-03-02", "totalWeeks": 20},
                    {"termId": "2026-2027-1", "startDate": "2026-08-31", "totalWeeks": 20}
                  ],
                  "courses": [
                    {"id": "new-1", "termId": "2026-2027-1", "name": "新学期课程", "weekday": 1, "sections": [1, 2], "weeks": [1]}
                  ]
                }
              }
            }
        """.trimIndent()
        val rolloverSnap = CourseScheduleEngine.parseSnapshot(rolloverJson)!!
        val mondayNewTerm = CourseScheduleEngine.prepare(rolloverSnap).getWeeklyCourses("2026-08-31")[0]
        assertEquals(1, mondayNewTerm.size)
        assertEquals("新学期课程", mondayNewTerm[0].courseName)
    }

    @Test
    fun navigatesWidgetDaysRespectingWeekendAndWeekBounds() {
        // Friday -> Monday next week when weekend disabled
        val fridayToMonday = CourseWidgetNavigation.moveDay(
            currentDay = 5,
            currentWeekOffset = 0,
            direction = 1,
            showWeekend = false,
            baseWeek = 1,
            totalWeeks = 20,
        )
        assertEquals(1, fridayToMonday.currentDay)
        assertEquals(1, fridayToMonday.currentWeekOffset)

        // Monday week 1 cannot go backward
        val atStart = CourseWidgetNavigation.moveDay(
            currentDay = 1,
            currentWeekOffset = 0,
            direction = -1,
            showWeekend = true,
            baseWeek = 1,
            totalWeeks = 20,
        )
        assertEquals(1, atStart.currentDay)
        assertEquals(0, atStart.currentWeekOffset)

        // Sunday -> Monday next week when weekend enabled
        val sundayToNext = CourseWidgetNavigation.moveDay(
            currentDay = 7,
            currentWeekOffset = 0,
            direction = 1,
            showWeekend = true,
            baseWeek = 5,
            totalWeeks = 20,
        )
        assertEquals(1, sundayToNext.currentDay)
        assertEquals(1, sundayToNext.currentWeekOffset)
    }

    @Test
    fun prioritizesSelectedTermIdAndSplitsDiscontiguousSmallSections() {
        val json = """
            {
              "version": 5,
              "settings": {"largeSection": false, "showWeekend": true},
              "scheduleCache": {
                "selectedTermId": "2025-2026-2",
                "data": {
                  "currentTermId": "2026-2027-1",
                  "activeTermId": "2026-2027-1",
                  "terms": [
                    {
                      "termId": "2025-2026-2",
                      "startDate": "2026-08-31",
                      "totalWeeks": 20,
                      "timeSlots": [
                        {"section": 1, "start": "08:00", "end": "08:45", "periodGroup": 1},
                        {"section": 2, "start": "08:55", "end": "09:40", "periodGroup": 1},
                        {"section": 5, "start": "14:00", "end": "14:45", "periodGroup": 3},
                        {"section": 6, "start": "14:55", "end": "15:40", "periodGroup": 3}
                      ]
                    },
                    {
                      "termId": "2026-2027-1",
                      "startDate": "2026-08-31",
                      "totalWeeks": 20,
                      "timeSlots": [{"section": 1, "start": "08:00", "end": "08:45", "periodGroup": 1}]
                    }
                  ],
                  "courses": [
                    {"id": "c-sel", "termId": "2025-2026-2", "name": "自选学期拆分课", "weekday": 1, "sections": [1, 2, 5, 6], "weeks": [1]}
                  ]
                }
              }
            }
        """.trimIndent()
        val snap = CourseScheduleEngine.parseSnapshot(json)!!
        val prepared = CourseScheduleEngine.prepare(snap)

        val monday = Calendar.getInstance().apply {
            set(2026, Calendar.AUGUST, 31, 7, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val rem = prepared.getReminderOccurrencesForDate(monday)
        assertEquals(2, rem.size)
        assertEquals("自选学期拆分课", rem[0].course.courseName)
        assertEquals(8, rem[0].startTime.get(Calendar.HOUR_OF_DAY))
        assertEquals(9, rem[0].endTime!!.get(Calendar.HOUR_OF_DAY))
        assertEquals(14, rem[1].startTime.get(Calendar.HOUR_OF_DAY))
        assertEquals(15, rem[1].endTime!!.get(Calendar.HOUR_OF_DAY))
    }

    @Test
    fun detectsWidgetTitleDoubleClickWithinWindow() {
        assertFalse(CourseWidgetClickLogic.isDoubleClick(lastClickMs = 0L, nowMs = 1000L))
        assertTrue(CourseWidgetClickLogic.isDoubleClick(lastClickMs = 1000L, nowMs = 1499L))
        assertFalse(CourseWidgetClickLogic.isDoubleClick(lastClickMs = 1000L, nowMs = 1500L))
        assertFalse(CourseWidgetClickLogic.isDoubleClick(lastClickMs = 1000L, nowMs = 950L))
    }

    @Test
    fun resolvesWidgetV4OpacityAndThemeColors() {
        assertEquals(0xFF34C759.toInt(), CourseWidgetColors.parseHexColorInt("#34c759"))
        assertEquals(0xFF34C759.toInt(), CourseWidgetColors.parseHexColorInt("not-a-color"))

        val lightYellow = CourseWidgetColors.resolve(
            themeMode = ShellPrefs.THEME_LIGHT,
            brandColorHex = "#FACC15",
            systemNight = true,
        )
        assertFalse(lightYellow.isDark)
        assertEquals(0xBFFFFFFF.toInt(), lightYellow.surfaceArgb)
        assertEquals(0xB3, (lightYellow.headerArgb ushr 24) and 0xFF)
        assertEquals(0xFF111827.toInt(), lightYellow.headerTextColor)
        assertEquals(0xFF111827.toInt(), lightYellow.textPrimary)

        val darkGreen = CourseWidgetColors.resolve(
            themeMode = ShellPrefs.THEME_SYSTEM,
            brandColorHex = "#34C759",
            systemNight = true,
        )
        assertTrue(darkGreen.isDark)
        assertEquals(0x4D000000, darkGreen.surfaceArgb)
        assertEquals(0xB3, (darkGreen.headerArgb ushr 24) and 0xFF)
        assertEquals(0xFFFFFFFF.toInt(), darkGreen.headerTextColor)
        assertEquals(0xFFFFFFFF.toInt(), darkGreen.textPrimary)
    }

    @Test
    fun resolvesSlotStartTimeForLargeAndSmallSections() {
        fun snapshotJson(largeSection: Boolean) = """
            {
              "version": 5,
              "settings": {"largeSection": $largeSection, "showWeekend": true},
              "scheduleCache": {
                "selectedTermId": "2026-1",
                "data": {
                  "terms": [
                    {
                      "termId": "2026-1",
                      "startDate": "2026-08-31",
                      "totalWeeks": 20,
                      "mergeableSections": ["1-2", "3-4"],
                      "timeSlots": [
                        {"section": 1, "start": "08:00", "end": "08:45", "periodGroup": 1},
                        {"section": 2, "start": "08:55", "end": "09:40", "periodGroup": 1},
                        {"section": 3, "start": "10:00", "end": "10:45", "periodGroup": 2},
                        {"section": 4, "start": "10:55", "end": "11:40", "periodGroup": 2}
                      ]
                    }
                  ],
                  "courses": []
                }
              }
            }
        """.trimIndent()

        val largePrepared = CourseScheduleEngine.prepare(CourseScheduleEngine.parseSnapshot(snapshotJson(true)))
        assertEquals("08:00", largePrepared.getSlotStartTime("2026-08-31", 1))
        assertEquals("10:00", largePrepared.getSlotStartTime("2026-08-31", 2))
        assertEquals("", largePrepared.getSlotStartTime("2026-08-31", 3))

        val smallPrepared = CourseScheduleEngine.prepare(CourseScheduleEngine.parseSnapshot(snapshotJson(false)))
        assertEquals("08:00", smallPrepared.getSlotStartTime("2026-08-31", 1))
        assertEquals("08:55", smallPrepared.getSlotStartTime("2026-08-31", 2))
        assertEquals("10:00", smallPrepared.getSlotStartTime("2026-08-31", 3))
    }

    @Test
    fun evaluatesClassAndDailyReminderDueWindowsWithTolerance() {
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.AUGUST, 31, 8, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val startMs = cal.timeInMillis
        val endMs = startMs + 90L * 60_000L

        // 15 minutes before is 07:45; 20s early wakeup (07:44:40) is accepted, 60s early (07:44:00) is not
        assertTrue(CourseNotificationPlanner.isClassReminderDue(startMs, endMs, 15, startMs - 15L * 60_000L - 20_000L))
        assertFalse(CourseNotificationPlanner.isClassReminderDue(startMs, endMs, 15, startMs - 15L * 60_000L - 60_000L))

        // Post-start 10m grace accepted (08:09), past grace rejected (08:11)
        assertTrue(CourseNotificationPlanner.isClassReminderDue(startMs, endMs, 15, startMs + 9L * 60_000L))
        assertFalse(CourseNotificationPlanner.isClassReminderDue(startMs, endMs, 15, startMs + 11L * 60_000L))

        // Short class capped by endTime
        assertFalse(CourseNotificationPlanner.isClassReminderDue(startMs, startMs + 5L * 60_000L, 0, startMs + 6L * 60_000L))

        // Daily reminder early 20s wakeup accepted, too early rejected, past accepted
        val dailyTarget = startMs + 14L * 60L * 60_000L
        assertTrue(CourseNotificationPlanner.isDailyReminderDue(dailyTarget - 20_000L, dailyTarget))
        assertFalse(CourseNotificationPlanner.isDailyReminderDue(dailyTarget - 60_000L, dailyTarget))
        assertTrue(CourseNotificationPlanner.isDailyReminderDue(dailyTarget + 60_000L, dailyTarget))
    }

    @Test
    fun plansSingleEarliestNextAlarmSkippingDeliveredAndEmptyDays() {
        val json = """
            {
              "version": 5,
              "settings": {"largeSection": true, "showWeekend": true},
              "scheduleCache": {
                "selectedTermId": "2026-1",
                "data": {
                  "terms": [
                    {
                      "termId": "2026-1",
                      "startDate": "2026-08-31",
                      "totalWeeks": 20,
                      "timeSlots": [
                        {"section": 1, "start": "08:00", "end": "08:45", "periodGroup": 1},
                        {"section": 3, "start": "14:00", "end": "14:45", "periodGroup": 2}
                      ]
                    }
                  ],
                  "courses": [
                    {"id": "mon-am", "termId": "2026-1", "name": "早课", "weekday": 1, "sections": [1], "weeks": [1]},
                    {"id": "mon-pm", "termId": "2026-1", "name": "午课", "weekday": 1, "sections": [3], "weeks": [1]},
                    {"id": "wed-am", "termId": "2026-1", "name": "周三课", "weekday": 3, "sections": [1], "weeks": [1]}
                  ]
                }
              }
            }
        """.trimIndent()
        val prepared = CourseScheduleEngine.prepare(CourseScheduleEngine.parseSnapshot(json))

        // Monday 07:50 (week 1): mon-am (07:45) already passed & delivered, mon-pm (13:45) is earliest vs daily 22:00 (and Tuesday has no courses anyway)
        val monMorning = Calendar.getInstance().apply {
            set(2026, Calendar.AUGUST, 31, 7, 50, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val nextFromMonMorning = CourseNotificationPlanner.findNextTriggerMillis(
            schedule = prepared,
            now = monMorning,
            beforeMinutes = 15,
            dailyHour = 22,
            dailyMinute = 0,
            lookaheadDays = 7,
            isClassDelivered = { it.course.courseName == "早课" },
            lastDailyDateKey = null,
        )
        val expectedMonPmTrigger = Calendar.getInstance().apply {
            set(2026, Calendar.AUGUST, 31, 13, 45, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        assertEquals(expectedMonPmTrigger, nextFromMonMorning)

        // Monday 15:00: no more courses Monday, Tuesday has NO courses (skip Mon 22:00 daily), Tuesday 22:00 IS selected (since Wed has wed-am)
        val monAfternoon = Calendar.getInstance().apply {
            set(2026, Calendar.AUGUST, 31, 15, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val nextFromMonAfternoon = CourseNotificationPlanner.findNextTriggerMillis(
            schedule = prepared,
            now = monAfternoon,
            beforeMinutes = 15,
            dailyHour = 22,
            dailyMinute = 0,
            lookaheadDays = 7,
            isClassDelivered = { false },
            lastDailyDateKey = null,
        )
        val expectedTueDaily = Calendar.getInstance().apply {
            set(2026, Calendar.SEPTEMBER, 1, 22, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        assertEquals(expectedTueDaily, nextFromMonAfternoon)

        // Tuesday 22:05 (after daily reminder delivered on Tue): next trigger advances to Wednesday wed-am 07:45
        val tueNight = Calendar.getInstance().apply {
            set(2026, Calendar.SEPTEMBER, 1, 22, 5, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val nextFromTueNight = CourseNotificationPlanner.findNextTriggerMillis(
            schedule = prepared,
            now = tueNight,
            beforeMinutes = 15,
            dailyHour = 22,
            dailyMinute = 0,
            lookaheadDays = 7,
            isClassDelivered = { false },
            lastDailyDateKey = "20260901",
        )
        val expectedWedAmTrigger = Calendar.getInstance().apply {
            set(2026, Calendar.SEPTEMBER, 2, 7, 45, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        assertEquals(expectedWedAmTrigger, nextFromTueNight)
    }
}
