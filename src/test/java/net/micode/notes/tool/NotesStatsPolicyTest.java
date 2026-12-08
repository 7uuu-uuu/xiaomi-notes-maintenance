package net.micode.notes.tool;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * 本次维护新增统计面板计算逻辑的本地单元测试。
 */
public class NotesStatsPolicyTest {

    private static final long HOUR = 3600 * 1000L;

    private static final long DAY = 24 * HOUR;

    private List<String> tags(String... values) {
        return new ArrayList<String>(Arrays.asList(values));
    }

    @Test
    public void topTags_ordersByCountThenName() {
        List<NotesStatsPolicy.TagCount> result = NotesStatsPolicy.topTags(
                tags("工作", "读书", "工作", "工作", "读书"));
        assertEquals(2, result.size());
        assertEquals("工作", result.get(0).tag);
        assertEquals(3, result.get(0).count);
        assertEquals("读书", result.get(1).tag);
        assertEquals(2, result.get(1).count);
    }

    @Test
    public void topTags_limitsToMaxAndIgnoresBlank() {
        List<NotesStatsPolicy.TagCount> result = NotesStatsPolicy.topTags(
                tags("a", "b", "c", "d", "e", "f", "  ", null, " a "));
        assertEquals(NotesStatsPolicy.MAX_TAGS, result.size());
        assertEquals("a", result.get(0).tag);
        assertEquals(2, result.get(0).count);
    }

    @Test
    public void topTags_sameCountSortedByName() {
        List<NotesStatsPolicy.TagCount> result = NotesStatsPolicy.topTags(tags("b", "a", "c"));
        assertEquals("a", result.get(0).tag);
        assertEquals("b", result.get(1).tag);
        assertEquals("c", result.get(2).tag);
    }

    @Test
    public void topTags_emptyInput() {
        assertTrue(NotesStatsPolicy.topTags(null).isEmpty());
        assertTrue(NotesStatsPolicy.topTags(tags()).isEmpty());
    }

    @Test
    public void weekDayStarts_lastIsTodayMidnightAndAscending() {
        long now = System.currentTimeMillis();
        long[] starts = NotesStatsPolicy.weekDayStarts(now);
        assertEquals(NotesStatsPolicy.WEEK_DAYS, starts.length);
        assertTrue("今天 0 点不能晚于当前时间", starts[6] <= now);
        for (int i = 1; i < starts.length; i++) {
            assertTrue("时间戳应逐日递增", starts[i] > starts[i - 1]);
        }
        // 相邻两天相差 23~25 小时（夏令时切换日会偏离 24 小时）
        long diff = starts[6] - starts[5];
        assertTrue("相邻两天应约为 24 小时，实际 " + diff, diff >= 23 * HOUR && diff <= 25 * HOUR);
    }

    @Test
    public void weekHistogram_countsTodayAndYesterday() {
        long now = System.currentTimeMillis();
        long[] starts = NotesStatsPolicy.weekDayStarts(now);
        List<Long> dates = new ArrayList<Long>();
        dates.add(Long.valueOf(starts[6] + HOUR));   // 今天
        dates.add(Long.valueOf(starts[6] - HOUR));   // 今天更早（若跨零点则算昨天）
        dates.add(Long.valueOf(starts[5] + HOUR));   // 昨天
        dates.add(Long.valueOf(starts[0] - DAY));    // 窗口外
        int[] buckets = NotesStatsPolicy.weekHistogram(dates, now);

        int total = 0;
        for (int value : buckets) {
            total += value;
        }
        assertEquals("窗口外的修改不应计入", 3, total);
        assertTrue("今天至少有 1 条", buckets[6] >= 1);
        assertTrue("昨天至少有 1 条", buckets[5] >= 1);
    }

    @Test
    public void weekHistogram_ignoresFutureBeyondTodayIntoToday() {
        long now = System.currentTimeMillis();
        long[] starts = NotesStatsPolicy.weekDayStarts(now);
        List<Long> dates = new ArrayList<Long>();
        dates.add(Long.valueOf(starts[6] + 1000));
        int[] buckets = NotesStatsPolicy.weekHistogram(dates, now);
        assertEquals(1, buckets[6]);
    }

    @Test
    public void weekHistogram_nullInputReturnsZeros() {
        int[] buckets = NotesStatsPolicy.weekHistogram(null, System.currentTimeMillis());
        assertEquals(NotesStatsPolicy.WEEK_DAYS, buckets.length);
        for (int value : buckets) {
            assertEquals(0, value);
        }
    }

    @Test
    public void report_computesTotalAndMax() {
        NotesStatsPolicy.Counts counts = new NotesStatsPolicy.Counts();
        counts.notes = 3;
        long now = System.currentTimeMillis();
        long[] starts = NotesStatsPolicy.weekDayStarts(now);
        List<Long> dates = new ArrayList<Long>();
        dates.add(Long.valueOf(starts[6] + HOUR));
        dates.add(Long.valueOf(starts[6] + 2 * HOUR));
        dates.add(Long.valueOf(starts[5] + HOUR));
        NotesStatsPolicy.Report report = NotesStatsPolicy.build(counts, tags("工作"), dates, now);
        assertEquals(3, report.weekTotal);
        assertEquals(2, report.weekMax);
        assertEquals(3, report.counts.notes);
        assertEquals(1, report.topTags.size());
    }

    @Test
    public void bar_scalesToOneRowMax() {
        String full = NotesStatsPolicy.bar(10, 10);
        assertEquals("最大值应画满整行", 12, full.length());
        assertTrue("只使用方块字符", full.replace("█", "").length() == 0);
        // 1/4 的值约为整行的四分之一
        assertEquals(3, NotesStatsPolicy.bar(1, 4).length());
    }

    @Test
    public void bar_keepsVisibleForSmallestValue() {
        assertEquals("至少画一格", 1, NotesStatsPolicy.bar(1, 100).length());
    }

    @Test
    public void bar_emptyWhenNoData() {
        assertEquals("", NotesStatsPolicy.bar(0, 5));
        assertEquals("", NotesStatsPolicy.bar(3, 0));
    }

    @Test
    public void counts_defaultsWhenNull() {
        NotesStatsPolicy.Report report = NotesStatsPolicy.build(null, null, null,
                System.currentTimeMillis());
        assertEquals(0, report.counts.notes);
        assertEquals(0, report.weekTotal);
    }
}