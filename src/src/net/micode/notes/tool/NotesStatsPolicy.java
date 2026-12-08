package net.micode.notes.tool;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 本次维护新增：便签统计面板的纯计算部分（不依赖 Android，可直接单测）。
 *
 * <p>输入是采集层拿到的原始计数、标签列表和修改时间列表，输出可以直接排版的数字：
 * 标签排行（前 {@link #MAX_TAGS} 名）与最近 {@link #WEEK_DAYS} 天的每日修改条数。
 * 文案本地化放在界面层，这里只算数。</p>
 */
public class NotesStatsPolicy {

    /** 标签排行展示条数。 */
    public static final int MAX_TAGS = 5;

    /** 统计窗口天数（含今天）。 */
    public static final int WEEK_DAYS = 7;

    /** 条形图最大宽度（字符数）。 */
    private static final int BAR_WIDTH = 12;

    /**
     * 采集到的原始计数。
     */
    public static class Counts {
        /** 非回收站便签数。 */
        public int notes;
        /** 用户文件夹数（不含回收站、通话记录等系统项）。 */
        public int folders;
        /** 回收站内便签数。 */
        public int trashed;
        /** 置顶便签数。 */
        public int pinned;
        /** 收藏便签数（favorite 列，与置顶相互独立）。 */
        public int favorite;
        /** 设置了密码锁的便签数。 */
        public int locked;
        /** 正文里带图片的便签数。 */
        public int withImages;
        /** 历史版本总条数。 */
        public int historyVersions;
        /** 非回收站便签正文字符总数。 */
        public long chars;
        /** 图片附件占用字节数。 */
        public long imageBytes;
    }

    public static class TagCount {
        public final String tag;

        public final int count;

        TagCount(String tag, int count) {
            this.tag = tag;
            this.count = count;
        }
    }

    public static class Report {
        public final Counts counts;
        public final List<TagCount> topTags;
        /** 长度 7，索引 0 是 6 天前，索引 6 是今天。 */
        public final int[] weekCounts;
        /** 与 {@link #weekCounts} 对应的当天 0 点时间戳。 */
        public final long[] dayStarts;
        public final int weekTotal;
        public final int weekMax;

        Report(Counts counts, List<TagCount> topTags, int[] weekCounts, long[] dayStarts) {
            this.counts = counts;
            this.topTags = topTags;
            this.weekCounts = weekCounts;
            this.dayStarts = dayStarts;
            int total = 0;
            int max = 0;
            for (int value : weekCounts) {
                total += value;
                if (value > max) {
                    max = value;
                }
            }
            this.weekTotal = total;
            this.weekMax = max;
        }
    }

    /**
     * 汇总统计结果。
     *
     * @param counts        基础计数
     * @param tags          每个非空标签一项（重复即代表出现多次）
     * @param modifiedDates 非回收站便签的最后修改时间
     * @param now           当前时间，作为“今天”的锚点
     */
    public static Report build(Counts counts, List<String> tags, List<Long> modifiedDates,
            long now) {
        Counts safeCounts = counts == null ? new Counts() : counts;
        return new Report(safeCounts, topTags(tags), weekHistogram(modifiedDates, now),
                weekDayStarts(now));
    }

    /**
     * 标签排行：按出现次数降序，次数相同按名称升序，取前 {@link #MAX_TAGS} 个。
     */
    public static List<TagCount> topTags(List<String> tags) {
        Map<String, Integer> counter = new HashMap<String, Integer>();
        if (tags != null) {
            for (String tag : tags) {
                if (tag == null) {
                    continue;
                }
                String trimmed = tag.trim();
                if (trimmed.length() == 0) {
                    continue;
                }
                Integer old = counter.get(trimmed);
                counter.put(trimmed, old == null ? 1 : old + 1);
            }
        }
        List<TagCount> all = new ArrayList<TagCount>();
        for (Map.Entry<String, Integer> entry : counter.entrySet()) {
            all.add(new TagCount(entry.getKey(), entry.getValue()));
        }
        Collections.sort(all, new Comparator<TagCount>() {
            public int compare(TagCount left, TagCount right) {
                if (left.count != right.count) {
                    return right.count - left.count;
                }
                return left.tag.compareTo(right.tag);
            }
        });
        if (all.size() > MAX_TAGS) {
            return new ArrayList<TagCount>(all.subList(0, MAX_TAGS));
        }
        return all;
    }

    /**
     * 计算最近 7 天每天被修改的便签数，索引 6 是今天。
     */
    public static int[] weekHistogram(List<Long> modifiedDates, long now) {
        int[] buckets = new int[WEEK_DAYS];
        long[] starts = weekDayStarts(now);
        if (modifiedDates == null) {
            return buckets;
        }
        for (Long date : modifiedDates) {
            if (date == null) {
                continue;
            }
            long value = date.longValue();
            if (value >= starts[WEEK_DAYS - 1]) {
                buckets[WEEK_DAYS - 1]++;
            } else if (value < starts[0]) {
                continue;
            } else {
                for (int i = 0; i < WEEK_DAYS - 1; i++) {
                    if (value >= starts[i] && value < starts[i + 1]) {
                        buckets[i]++;
                        break;
                    }
                }
            }
        }
        return buckets;
    }

    /**
     * 最近 7 天各自的 0 点时间戳，索引 6 是今天。
     * 用 Calendar 逐日回退而不是减 86400000，避免夏令时把“一天”算错。
     */
    public static long[] weekDayStarts(long now) {
        long[] starts = new long[WEEK_DAYS];
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(now);
        calendar.set(Calendar.HOUR_OF_DAY, 0);
        calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        starts[WEEK_DAYS - 1] = calendar.getTimeInMillis();
        for (int i = WEEK_DAYS - 2; i >= 0; i--) {
            calendar.add(Calendar.DAY_OF_YEAR, -1);
            starts[i] = calendar.getTimeInMillis();
        }
        return starts;
    }

    /**
     * 用方块字符画一条横向条形，宽度按当前窗口的最大值归一化；
     * 有数据时至少画一格，避免“只有 1 条却看不见”。
     */
    public static String bar(int value, int max) {
        if (value <= 0 || max <= 0) {
            return "";
        }
        int width = (int) Math.round((double) value * BAR_WIDTH / max);
        if (width < 1) {
            width = 1;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < width; i++) {
            sb.append('█');
        }
        return sb.toString();
    }
}