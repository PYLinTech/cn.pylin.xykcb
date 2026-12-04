package cn.pylin.xykcb

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.max
import kotlin.math.roundToInt

data class Course(
    val weekday: Int,
    val courseName: String,
    val location: String,
    val teacher: String,
    val weeks: Set<Int>,
    val sections: List<Int>,
    val largeSections: List<Int>,
    val startTime: String? = null,
    val endTime: String? = null,
) {
    fun isInWeek(week: Int): Boolean = weeks.contains(week)

    fun isInTimeSlot(weekday: Int, timeSlot: Int): Boolean =
        this.weekday == weekday && largeSections.contains(timeSlot)

    fun isInSection(weekday: Int, section: Int): Boolean =
        this.weekday == weekday && sections.contains(section)
}

data class CourseOccurrence(
    val course: Course,
    val startTime: Calendar,
    val endTime: Calendar?,
)

object CourseDataStore {
    private const val SNAPSHOT_FILE = "schedule_snapshot.json"
    private val lock = Any()

    @Volatile
    private var cachedRaw: String? = null

    @Volatile
    private var cachedJson: JSONObject? = null

    @Volatile
    private var cachedPrepared: CourseScheduleEngine.PreparedSchedule? = null

    fun save(context: Context, rawJson: String): Boolean {
        val clean = rawJson.trim()
        if (clean.isEmpty()) return false
        synchronized(lock) {
            val existing = cachedRaw ?: readInternal(context)
            if (clean == existing) return false
            val target = File(context.applicationContext.filesDir, SNAPSHOT_FILE)
            val tmp = File(context.applicationContext.filesDir, "$SNAPSHOT_FILE.tmp")
            runCatching {
                tmp.writeText(clean, Charsets.UTF_8)
                if (!tmp.renameTo(target)) {
                    target.writeText(clean, Charsets.UTF_8)
                    tmp.delete()
                }
                cachedRaw = clean
                val parsed = CourseScheduleEngine.parseSnapshot(clean)
                cachedJson = parsed
                cachedPrepared = CourseScheduleEngine.prepare(parsed)
                return true
            }.onFailure {
                runCatching { tmp.delete() }
            }
            return false
        }
    }

    fun isPreparedCached(): Boolean = cachedPrepared != null

    fun readPrepared(context: Context): CourseScheduleEngine.PreparedSchedule {
        cachedPrepared?.let { return it }
        return synchronized(lock) {
            cachedPrepared?.let { return it }
            CourseScheduleEngine.prepare(readJson(context)).also { cachedPrepared = it }
        }
    }

    fun readJson(context: Context): JSONObject? = synchronized(lock) {
        cachedJson?.let { return it }
        val raw = cachedRaw ?: readInternal(context)?.also { cachedRaw = it } ?: return null
        CourseScheduleEngine.parseSnapshot(raw)?.also { cachedJson = it }
    }

    private fun readInternal(context: Context): String? {
        val file = File(context.applicationContext.filesDir, SNAPSHOT_FILE)
        if (!file.isFile) return null
        return runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
    }
}

object CourseScheduleEngine {
    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private const val DEFAULT_TOTAL_WEEKS = 20
    private val EMPTY_WEEK: List<List<Course>> = List(7) { emptyList() }

    private data class LargeGroup(
        val index: Int,
        val sections: List<Int>,
        val startTime: String,
        val endTime: String,
    )

    private data class ParsedTimeSlot(
        val section: Int,
        val start: String,
        val end: String,
        val periodGroup: Int,
    )

    private data class TermWeekInfo(
        val week: Int,
        val weekday: Int,
        val outOfRange: Boolean,
    )

    private data class SemesterWeek(
        val termId: String,
        val week: Int,
        val startTimeMs: Long,
    )

    internal class PreparedTerm(
        val termId: String,
        val startDate: String,
        val startTimeMs: Long,
        val currentWeek: Int,
        val totalWeeks: Int,
        val slotCount: Int,
        val largeGroupCount: Int,
        val sectionStarts: Map<Int, String>,
        val sectionEnds: Map<Int, String>,
        val groupStarts: Map<Int, String>,
        val groupEnds: Map<Int, String>,
        val coursesByWeekday: List<List<Course>>,
    )

    class PreparedSchedule internal constructor(
        val largeSectionEnabled: Boolean,
        val weekendEnabled: Boolean,
        private val terms: List<PreparedTerm>,
        private val preferredTermId: String?,
        private val bootTerm: PreparedTerm?,
    ) {
        fun getCurrentWeek(todayStr: String): Int =
            resolveCurrentSemesterAndWeek(todayStr)?.week?.coerceAtLeast(1) ?: 1

        fun getTotalWeeks(todayStr: String): Int =
            resolveActiveTerm(todayStr)?.totalWeeks ?: DEFAULT_TOTAL_WEEKS

        fun getDailyPeriodCount(todayStr: String): Int {
            val term = resolveActiveTerm(todayStr) ?: bootTerm
            if (term != null) {
                if (largeSectionEnabled && term.largeGroupCount > 0) return term.largeGroupCount
                if (!largeSectionEnabled && term.slotCount > 0) return term.slotCount
                if (term.largeGroupCount > 0) return term.largeGroupCount
            }
            return if (largeSectionEnabled) 5 else 10
        }

        fun getSlotStartTime(todayStr: String, slot: Int): String {
            val term = resolveActiveTerm(todayStr) ?: bootTerm ?: return ""
            val starts = if (largeSectionEnabled && term.groupStarts.isNotEmpty()) {
                term.groupStarts
            } else {
                term.sectionStarts
            }
            return starts[slot].orEmpty()
        }

        fun getWeeklyCourses(todayStr: String): List<List<Course>> {
            val term = if (terms.isNotEmpty()) resolveActiveTerm(todayStr) else bootTerm
            return term?.coursesByWeekday ?: EMPTY_WEEK
        }

        fun getCourseOccurrencesForDate(targetDate: Calendar): List<CourseOccurrence> {
            val dateStr = formatDateStr(targetDate)
            val term = resolveTermForDate(dateStr) ?: return emptyList()
            val info = getTermWeekInfo(term, dateStr) ?: return emptyList()
            if (info.outOfRange || info.week < 1 || info.weekday !in 1..7) return emptyList()

            val dayCourses = term.coursesByWeekday[info.weekday - 1].filter { it.isInWeek(info.week) }
            if (dayCourses.isEmpty()) return emptyList()

            val occurrences = ArrayList<CourseOccurrence>(dayCourses.size)
            for (course in dayCourses) {
                val firstSec = course.sections.minOrNull()
                val lastSec = course.sections.maxOrNull()
                val startStr = course.startTime?.takeIf { it.isNotBlank() }
                    ?: firstSec?.let { term.sectionStarts[it] }
                val endStr = course.endTime?.takeIf { it.isNotBlank() }
                    ?: lastSec?.let { term.sectionEnds[it] }
                val startCal = timeOnDate(targetDate, startStr) ?: continue
                occurrences.add(
                    CourseOccurrence(
                        course = course,
                        startTime = startCal,
                        endTime = timeOnDate(targetDate, endStr),
                    ),
                )
            }
            occurrences.sortBy { it.startTime.timeInMillis }
            return occurrences
        }

        fun getReminderOccurrencesForDate(targetDate: Calendar): List<CourseOccurrence> {
            val dateStr = formatDateStr(targetDate)
            val term = resolveTermForDate(dateStr) ?: return emptyList()
            val info = getTermWeekInfo(term, dateStr) ?: return emptyList()
            if (info.outOfRange || info.week < 1 || info.weekday !in 1..7) return emptyList()

            val dayCourses = term.coursesByWeekday[info.weekday - 1].filter { it.isInWeek(info.week) }
            if (dayCourses.isEmpty()) return emptyList()

            val slotStarts = if (largeSectionEnabled && term.groupStarts.isNotEmpty()) {
                term.groupStarts
            } else {
                term.sectionStarts
            }
            val slotEnds = if (largeSectionEnabled && term.groupEnds.isNotEmpty()) {
                term.groupEnds
            } else {
                term.sectionEnds
            }

            val occurrences = ArrayList<CourseOccurrence>(dayCourses.size)
            for (course in dayCourses) {
                val reminderSlots = (
                    if (largeSectionEnabled && course.largeSections.isNotEmpty()) {
                        course.largeSections
                    } else {
                        course.sections
                    }
                    ).distinct().sorted()
                if (reminderSlots.isEmpty()) continue
                if (reminderSlots.last() - reminderSlots.first() + 1 == reminderSlots.size &&
                    !course.startTime.isNullOrBlank()
                ) {
                    val startCal = timeOnDate(targetDate, course.startTime)
                    if (startCal != null) {
                        occurrences.add(
                            CourseOccurrence(
                                course = course,
                                startTime = startCal,
                                endTime = timeOnDate(targetDate, course.endTime),
                            ),
                        )
                        continue
                    }
                }
                // Group contiguous slots so consecutive sections (e.g. 1, 2) emit a single reminder.
                var runStart = reminderSlots[0]
                var runEnd = reminderSlots[0]
                for (i in 1..reminderSlots.size) {
                    val next = if (i < reminderSlots.size) reminderSlots[i] else null
                    if (next != null && next == runEnd + 1) {
                        runEnd = next
                        continue
                    }
                    val startCal = timeOnDate(targetDate, slotStarts[runStart])
                    if (startCal != null) {
                        occurrences.add(
                            CourseOccurrence(
                                course = course,
                                startTime = startCal,
                                endTime = timeOnDate(targetDate, slotEnds[runEnd]),
                            ),
                        )
                    }
                    if (next != null) {
                        runStart = next
                        runEnd = next
                    }
                }
            }
            occurrences.sortBy { it.startTime.timeInMillis }
            return occurrences
        }

        private fun resolveActiveTerm(todayStr: String): PreparedTerm? {
            if (terms.isEmpty()) return bootTerm
            val sem = resolveCurrentSemesterAndWeek(todayStr)
            if (sem != null) {
                terms.firstOrNull { it.termId == sem.termId }?.let { return it }
            }
            return terms.firstOrNull()
        }

        private fun resolveTermForDate(dateStr: String): PreparedTerm? {
            if (terms.isEmpty()) return bootTerm
            val candidates = terms.mapNotNull { term ->
                val info = getTermWeekInfo(term, dateStr) ?: return@mapNotNull null
                if (info.outOfRange) return@mapNotNull null
                term
            }
            if (candidates.isEmpty()) return null
            if (!preferredTermId.isNullOrBlank()) {
                candidates.firstOrNull { it.termId == preferredTermId }?.let { return it }
            }
            return candidates.maxByOrNull { it.startTimeMs }
        }

        private fun resolveCurrentSemesterAndWeek(todayStr: String): SemesterWeek? {
            if (terms.isEmpty()) {
                val boot = bootTerm ?: return null
                val info = getTermWeekInfo(boot, todayStr)
                val week = if (info != null && !info.outOfRange) info.week else 1
                return SemesterWeek(boot.termId, week.coerceAtLeast(1), boot.startTimeMs)
            }
            val candidates = terms.map { term ->
                val info = getTermWeekInfo(term, todayStr)
                val week = if (info != null && !info.outOfRange) info.week else term.currentWeek
                SemesterWeek(term.termId, week, term.startTimeMs)
            }
            if (!preferredTermId.isNullOrBlank()) {
                candidates.firstOrNull { it.termId == preferredTermId && it.week > 0 }?.let { return it }
            }
            val inTerm = candidates.filter { it.week > 0 }.maxByOrNull { it.startTimeMs }
            if (inTerm != null) return inTerm
            if (!preferredTermId.isNullOrBlank()) {
                candidates.firstOrNull { it.termId == preferredTermId }?.let { return it.copy(week = 1) }
            }
            return candidates.maxByOrNull { it.startTimeMs }?.copy(week = 1)
        }
    }

    fun parseSnapshot(rawJson: String?): JSONObject? {
        if (rawJson.isNullOrBlank()) return null
        return runCatching { JSONObject(rawJson) }.getOrNull()
    }

    fun prepare(snapshot: JSONObject?): PreparedSchedule {
        if (snapshot == null) {
            return PreparedSchedule(
                largeSectionEnabled = true,
                weekendEnabled = true,
                terms = emptyList(),
                preferredTermId = null,
                bootTerm = null,
            )
        }
        val settings = snapshot.optJSONObject("settings")
        val boot = snapshot.optJSONObject("bootSnapshot")
        val largeSection = settings?.optBoolean("largeSection", true)
            ?: boot?.optBoolean("largeSection", true)
            ?: true
        val showWeekend = settings?.optBoolean("showWeekend", true)
            ?: boot?.optBoolean("showWeekend", true)
            ?: true

        val scheduleCache = snapshot.optJSONObject("scheduleCache")
        val cacheData = scheduleCache?.optJSONObject("data")
        val localTermsObj = snapshot.optJSONObject("localTerms")

        val remoteTerms = readObjectList(cacheData?.optJSONArray("terms"))
        val localTerms = readObjectList(localTermsObj?.optJSONArray("terms"))
        val rawTerms = if (remoteTerms.isNotEmpty()) remoteTerms else localTerms

        val preferredTermId = firstNonBlank(
            scheduleCache?.optString("selectedTermId", "").orEmpty(),
            cacheData?.optString("activeTermId", "").orEmpty(),
            cacheData?.optString("currentTermId", "").orEmpty(),
            localTermsObj?.optString("currentTermId", "").orEmpty(),
            boot?.optString("termId", "").orEmpty(),
        ).ifEmpty { null }

        val remoteCourses = readObjectList(cacheData?.optJSONArray("courses"))
        val customCourses = readObjectList(snapshot.optJSONArray("customCourses"))

        val preparedTerms = rawTerms.map { termObj ->
            val termId = termObj.optString("termId", "")
            val slots = parseTimeSlots(termObj.optJSONArray("timeSlots"))
            val largeGroups = buildLargeGroups(termObj, slots)
            val sectionToLarge = buildSectionToLargeMap(largeGroups, slots)
            val grouped = List(7) { mutableListOf<Course>() }
            parseCoursesForTerm(grouped, termId, remoteCourses, customCourses, sectionToLarge)
            grouped.forEach { dayList ->
                dayList.sortBy { it.largeSections.firstOrNull() ?: it.sections.firstOrNull() ?: Int.MAX_VALUE }
            }
            val startDate = termObj.optString("startDate", "")
            PreparedTerm(
                termId = termId,
                startDate = startDate,
                startTimeMs = parseDateUtcMs(startDate) ?: 0L,
                currentWeek = termObj.optInt("currentWeek", 0),
                totalWeeks = max(1, termObj.optInt("totalWeeks", DEFAULT_TOTAL_WEEKS)),
                slotCount = slots.size,
                largeGroupCount = largeGroups.size,
                sectionStarts = slots.associate { it.section to it.start },
                sectionEnds = slots.associate { it.section to it.end },
                groupStarts = largeGroups.associate { it.index to it.startTime },
                groupEnds = largeGroups.associate { it.index to it.endTime },
                coursesByWeekday = grouped,
            )
        }

        val preparedBoot = boot?.let { buildPreparedBootTerm(it) }

        return PreparedSchedule(
            largeSectionEnabled = largeSection,
            weekendEnabled = showWeekend,
            terms = preparedTerms,
            preferredTermId = preferredTermId,
            bootTerm = preparedBoot,
        )
    }

    fun formatDateStr(calendar: Calendar): String = String.format(
        Locale.US,
        "%04d-%02d-%02d",
        calendar.get(Calendar.YEAR),
        calendar.get(Calendar.MONTH) + 1,
        calendar.get(Calendar.DAY_OF_MONTH),
    )

    fun processLocation(location: String?): String {
        if (location.isNullOrBlank()) return ""
        return location
            .replace("(智慧教室)", "")
            .replace("（智慧教室）", "")
            .replace("(多媒体)", "")
            .replace("（多媒体）", "")
            .replace("(语音室)", "")
            .replace("（语音室）", "")
            .trim()
    }

    private fun buildPreparedBootTerm(boot: JSONObject): PreparedTerm {
        val rows = boot.optJSONArray("rows")
        val slots = mutableListOf<ParsedTimeSlot>()
        val sectionToLarge = HashMap<Int, Int>()
        val groupStarts = HashMap<Int, String>()
        val groupEnds = HashMap<Int, String>()
        if (rows != null) {
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val groupIdx = i + 1
                val secs = readIntArray(row.optJSONArray("secs"))
                val st = row.optString("st", "").trim()
                val et = row.optString("et", "").trim()
                if (st.isNotEmpty()) groupStarts[groupIdx] = st
                if (et.isNotEmpty()) groupEnds[groupIdx] = et
                for (sec in secs) {
                    sectionToLarge[sec] = groupIdx
                    slots.add(ParsedTimeSlot(sec, st, et, groupIdx))
                }
            }
        }
        val grouped = List(7) { mutableListOf<Course>() }
        val courses = boot.optJSONArray("courses")
        if (courses != null) {
            for (i in 0 until courses.length()) {
                val item = courses.optJSONObject(i) ?: continue
                // p == 1 marks partner-only course in couple mode; exclude it from personal widget/reminders
                if (item.optInt("p", 0) == 1) continue
                val weekday = item.optInt("d", 0)
                if (weekday !in 1..7) continue
                val sections = readIntArray(item.optJSONArray("s"))
                val weeks = readIntArray(item.optJSONArray("w")).toSet()
                grouped[weekday - 1].add(
                    Course(
                        weekday = weekday,
                        courseName = item.optString("n", "").trim(),
                        location = item.optString("l", "").trim(),
                        teacher = item.optString("t", "").trim(),
                        weeks = weeks,
                        sections = sections,
                        largeSections = toLargeSectionIndexes(sections, sectionToLarge),
                    ),
                )
            }
            grouped.forEach { dayList ->
                dayList.sortBy { it.largeSections.firstOrNull() ?: it.sections.firstOrNull() ?: Int.MAX_VALUE }
            }
        }
        val startDate = boot.optString("startDate", "")
        return PreparedTerm(
            termId = boot.optString("termId", ""),
            startDate = startDate,
            startTimeMs = parseDateUtcMs(startDate) ?: 0L,
            currentWeek = 0,
            totalWeeks = max(1, boot.optInt("totalWeeks", DEFAULT_TOTAL_WEEKS)),
            slotCount = slots.size,
            largeGroupCount = rows?.length() ?: 0,
            sectionStarts = slots.associate { it.section to it.start },
            sectionEnds = slots.associate { it.section to it.end },
            groupStarts = groupStarts,
            groupEnds = groupEnds,
            coursesByWeekday = grouped,
        )
    }

    private fun getTermWeekInfo(term: PreparedTerm, dateStr: String): TermWeekInfo? {
        val targetMs = parseDateUtcMs(dateStr) ?: return null
        val startMs = parseDateUtcMs(term.startDate) ?: return null
        val firstMondayMs = firstWeekMondayUtcMs(startMs)
        val diffDays = ((targetMs - firstMondayMs).toDouble() / DAY_MS.toDouble()).roundToInt()
        val week = Math.floorDiv(diffDays, 7) + 1
        val weekday = Math.floorMod(diffDays, 7) + 1
        return TermWeekInfo(
            week = week,
            weekday = weekday,
            outOfRange = week < 1 || week > term.totalWeeks,
        )
    }

    private fun parseDateUtcMs(dateStr: String?): Long? {
        if (dateStr.isNullOrBlank()) return null
        val parts = dateStr.trim().split("-")
        if (parts.size != 3) return null
        val y = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        val d = parts[2].toIntOrNull() ?: return null
        if (m !in 1..12 || d !in 1..31) return null
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            isLenient = false
            set(y, m - 1, d, 0, 0, 0)
        }
        return runCatching { cal.timeInMillis }.getOrNull()
    }

    private fun firstWeekMondayUtcMs(startMs: Long): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            timeInMillis = startMs
        }
        val dayOfWeek = cal.get(Calendar.DAY_OF_WEEK)
        val mondayOffset = if (dayOfWeek == Calendar.SUNDAY) -6 else Calendar.MONDAY - dayOfWeek
        cal.add(Calendar.DAY_OF_YEAR, mondayOffset)
        return cal.timeInMillis
    }

    private fun parseTimeSlots(array: JSONArray?): List<ParsedTimeSlot> {
        if (array == null) return emptyList()
        val list = mutableListOf<ParsedTimeSlot>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val section = obj.optInt("section", 0)
            if (section <= 0) continue
            list.add(
                ParsedTimeSlot(
                    section = section,
                    start = obj.optString("start", "").trim(),
                    end = obj.optString("end", "").trim(),
                    periodGroup = obj.optInt("periodGroup", section),
                ),
            )
        }
        list.sortBy { it.section }
        return list
    }

    private fun buildLargeGroups(
        term: JSONObject,
        slots: List<ParsedTimeSlot>,
    ): List<LargeGroup> {
        val slotBySection = slots.associateBy { it.section }
        val mergeable = term.optJSONArray("mergeableSections")
        val rawRanges = mutableListOf<List<Int>>()
        val covered = HashSet<Int>()

        if (mergeable != null && mergeable.length() > 0) {
            val strings = (0 until mergeable.length())
                .mapNotNull { mergeable.optString(it, "").trim().takeIf { s -> s.isNotEmpty() } }
                .sortedBy { it.substringBefore('-').toIntOrNull() ?: Int.MAX_VALUE }
            for (item in strings) {
                val parts = item.split('-')
                if (parts.size != 2) continue
                val startSec = parts[0].trim().toIntOrNull() ?: continue
                val endSec = parts[1].trim().toIntOrNull() ?: continue
                if (startSec <= 0 || endSec < startSec) continue
                val secs = (startSec..endSec).toList()
                secs.forEach { covered.add(it) }
                rawRanges.add(secs)
            }
            if (rawRanges.isNotEmpty()) {
                for (slot in slots) {
                    if (slot.section !in covered) {
                        rawRanges.add(listOf(slot.section))
                    }
                }
            }
        }

        if (rawRanges.isEmpty() && slots.isNotEmpty()) {
            val byGroup = LinkedHashMap<Int, MutableList<Int>>()
            for (slot in slots) {
                val key = if (slot.periodGroup > 0) slot.periodGroup else slot.section
                byGroup.getOrPut(key) { mutableListOf() }.add(slot.section)
            }
            rawRanges.addAll(byGroup.values)
        }

        rawRanges.sortBy { it.firstOrNull() ?: Int.MAX_VALUE }
        return rawRanges.mapIndexed { idx, secs ->
            val firstSlot = slotBySection[secs.first()]
            val lastSlot = slotBySection[secs.last()]
            LargeGroup(
                index = idx + 1,
                sections = secs,
                startTime = firstSlot?.start.orEmpty(),
                endTime = lastSlot?.end.orEmpty(),
            )
        }
    }

    private fun buildSectionToLargeMap(
        groups: List<LargeGroup>,
        slots: List<ParsedTimeSlot>,
    ): Map<Int, Int> {
        val map = HashMap<Int, Int>()
        for (g in groups) {
            for (sec in g.sections) {
                map[sec] = g.index
            }
        }
        for (slot in slots) {
            if (slot.section !in map) {
                map[slot.section] = if (slot.periodGroup > 0) slot.periodGroup else slot.section
            }
        }
        return map
    }

    private fun parseCoursesForTerm(
        grouped: List<MutableList<Course>>,
        termId: String,
        remoteCourses: List<JSONObject>,
        customCourses: List<JSONObject>,
        sectionToLarge: Map<Int, Int>,
    ) {
        val overrides = HashMap<String, JSONObject>()
        val additions = mutableListOf<JSONObject>()
        for (item in customCourses) {
            if (termId.isNotEmpty() && item.optString("termId", "") != termId) continue
            val type = item.optString("type", "add")
            val targetHash = item.optString("targetHash", "")
            if (type == "override" && targetHash.isNotEmpty()) {
                overrides[targetHash] = item
            } else if (type == "add") {
                additions.add(item)
            }
        }

        for (base in remoteCourses) {
            if (termId.isNotEmpty() && base.optString("termId", "") != termId) continue
            val id = base.optString("id", "")
            val override = if (id.isNotEmpty()) overrides[id] else null
            if (override != null) {
                val baseSecs = readIntArray(base.optJSONArray("sections"))
                val ovSecs = readIntArray(override.optJSONArray("sections"))
                val keepDirectTimes = baseSecs == ovSecs
                addCourseObject(
                    grouped = grouped,
                    obj = override,
                    sectionToLarge = sectionToLarge,
                    startTime = if (keepDirectTimes) base.optString("startTime", "").ifBlank { null } else null,
                    endTime = if (keepDirectTimes) base.optString("endTime", "").ifBlank { null } else null,
                )
            } else {
                addCourseObject(
                    grouped = grouped,
                    obj = base,
                    sectionToLarge = sectionToLarge,
                    startTime = base.optString("startTime", "").ifBlank { null },
                    endTime = base.optString("endTime", "").ifBlank { null },
                )
            }
        }

        for (added in additions) {
            addCourseObject(grouped, added, sectionToLarge, startTime = null, endTime = null)
        }
    }

    private fun addCourseObject(
        grouped: List<MutableList<Course>>,
        obj: JSONObject,
        sectionToLarge: Map<Int, Int>,
        startTime: String?,
        endTime: String?,
    ) {
        val weekday = obj.optInt("weekday", 0)
        if (weekday !in 1..7) return
        val sections = readIntArray(obj.optJSONArray("sections"))
        val weeks = readIntArray(obj.optJSONArray("weeks")).toSet()
        val largeSections = toLargeSectionIndexes(sections, sectionToLarge)
        grouped[weekday - 1].add(
            Course(
                weekday = weekday,
                courseName = obj.optString("name", "").trim(),
                location = obj.optString("location", "").trim(),
                teacher = obj.optString("teacher", "").trim(),
                weeks = weeks,
                sections = sections,
                largeSections = largeSections,
                startTime = startTime,
                endTime = endTime,
            ),
        )
    }

    private fun toLargeSectionIndexes(
        sections: List<Int>,
        sectionToLarge: Map<Int, Int>,
    ): List<Int> {
        val result = sortedSetOf<Int>()
        for (sec in sections) {
            result.add(sectionToLarge[sec] ?: sec)
        }
        return result.toList()
    }

    private fun readObjectList(array: JSONArray?): List<JSONObject> {
        if (array == null) return emptyList()
        val list = ArrayList<JSONObject>(array.length())
        for (i in 0 until array.length()) {
            array.optJSONObject(i)?.let { list.add(it) }
        }
        return list
    }

    private fun readIntArray(array: JSONArray?): List<Int> {
        if (array == null) return emptyList()
        val list = sortedSetOf<Int>()
        for (i in 0 until array.length()) {
            val value = array.optInt(i, 0)
            if (value > 0) list.add(value)
        }
        return list.toList()
    }

    private fun timeOnDate(date: Calendar, rawTime: String?): Calendar? {
        if (rawTime.isNullOrBlank()) return null
        val parts = rawTime.trim().split(':')
        if (parts.size < 2) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return (date.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
    }

    private fun firstNonBlank(vararg values: String): String =
        values.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
}

object CourseDataManager {
    fun prepare(context: Context): CourseScheduleEngine.PreparedSchedule =
        CourseDataStore.readPrepared(context)
}
