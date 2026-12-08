package net.micode.notes.tool;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 历史版本预览时的行差异统计（纯 Java 实现，不依赖 Android 框架，便于单元测试）。
 *
 * <p>用户点击某个历史版本时，界面需要先告诉用户"这个版本跟当前正文差多少"，
 * 再让用户决定是否恢复。这里不追求字符级的 diff 算法，只按行做多重集合比较：
 * 目标版本里有、当前正文里没有的行记为新增；当前正文有、目标版本没有的记为删除。
 * 行数统计与行序无关，因此同一份内容换行顺序不同也不会产生虚假差异。
 *
 * <p>除了给出行数统计，{@link #diffLines(String, String, int)} 还会给出可直接展示的
 * 差异行文本（"-" 开头表示恢复后会删掉的行，"+" 开头表示恢复后会新增的行），
 * 供预览界面逐行着色显示。
 */
public final class HistoryDiffPolicy {

    /** 差异行前缀：恢复后会消失的行 */
    public static final String PREFIX_REMOVED = "- ";

    /** 差异行前缀：恢复后会出现的行 */
    public static final String PREFIX_ADDED = "+ ";

    /** 预览界面默认最多展示的差异行数，避免超长便签把弹窗撑爆 */
    public static final int DEFAULT_MAX_DIFF_LINES = 12;

    /**
     * 行差异结果：相对当前正文，目标版本新增与删除了多少行。
     */
    public static final class Diff {
        private final int added;
        private final int removed;

        Diff(int added, int removed) {
            this.added = added;
            this.removed = removed;
        }

        /** @return 目标版本比当前正文多出的行数 */
        public int getAdded() {
            return added;
        }

        /** @return 当前正文比目标版本多出的行数（即恢复后会减少的行） */
        public int getRemoved() {
            return removed;
        }

        /** @return 两份内容按行比较是否完全一致 */
        public boolean isIdentical() {
            return added == 0 && removed == 0;
        }
    }

    // 工具类禁止实例化
    private HistoryDiffPolicy() {
    }

    /**
     * 按行比较当前正文与目标历史版本。
     *
     * @param current 当前正文
     * @param target  目标历史版本正文
     * @return 行差异统计，入参为空时按空内容处理
     */
    public static Diff compare(String current, String target) {
        String[] currentLines = splitLines(current);
        String[] targetLines = splitLines(target);

        // 先把当前正文的每一行计入"剩余配额"，目标版本逐行消耗；消耗不到的行即新增行
        Map<String, Integer> pool = new HashMap<String, Integer>();
        for (String line : currentLines) {
            Integer count = pool.get(line);
            pool.put(line, count == null ? 1 : count + 1);
        }

        int added = 0;
        for (String line : targetLines) {
            Integer count = pool.get(line);
            if (count != null && count > 0) {
                pool.put(line, count - 1);
            } else {
                added++;
            }
        }

        // 配额里剩下的就是当前正文独有的行，即恢复后会消失的行
        int removed = 0;
        for (Integer count : pool.values()) {
            if (count != null && count > 0) {
                removed += count;
            }
        }
        return new Diff(added, removed);
    }

    /**
     * 生成可逐行展示的差异文本，供预览界面着色显示。
     *
     * <p>返回的每一行都已经带好前缀：{@link #PREFIX_REMOVED} 表示恢复后会删掉的行，
     * {@link #PREFIX_ADDED} 表示恢复后会新增的行，没有差异的行不会出现在结果里。
     * 空内容按空行处理，超过 {@code maxLines} 的部分直接截断（界面自行提示还有多少行）。
     *
     * @param current  当前正文
     * @param target   目标历史版本正文
     * @param maxLines 最多返回多少行，小于等于 0 时取 {@link #DEFAULT_MAX_DIFF_LINES}
     * @return 差异行列表，两份内容一致时返回空列表
     */
    public static List<String> diffLines(String current, String target, int maxLines) {
        int limit = maxLines > 0 ? maxLines : DEFAULT_MAX_DIFF_LINES;
        List<String> result = new ArrayList<String>();

        String[] currentLines = splitLines(current);
        String[] targetLines = splitLines(target);

        // 目标版本的每一行先计配额，当前正文逐行消耗：消耗不到的当前行就是"删除行"
        Map<String, Integer> pool = new HashMap<String, Integer>();
        for (String line : targetLines) {
            Integer count = pool.get(line);
            pool.put(line, count == null ? 1 : count + 1);
        }

        for (String line : currentLines) {
            Integer count = pool.get(line);
            if (count != null && count > 0) {
                pool.put(line, count - 1);
            } else {
                result.add(PREFIX_REMOVED + line);
                if (result.size() >= limit) {
                    return result;
                }
            }
        }

        // 配额里还没被消耗掉的目标版本行，就是恢复后会新增的行，按原文顺序输出
        for (String line : targetLines) {
            Integer count = pool.get(line);
            if (count == null) {
                continue;
            }
            if (count > 0) {
                pool.put(line, count - 1);
                result.add(PREFIX_ADDED + line);
                if (result.size() >= limit) {
                    return result;
                }
            }
        }
        return result;
    }

    /**
     * 把正文切分成行，统一 CRLF / CR / LF 三种换行，空内容返回空数组。
     *
     * @param text 正文
     * @return 行数组
     */
    private static String[] splitLines(String text) {
        if (text == null || text.length() == 0) {
            return new String[0];
        }
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        return normalized.split("\n", -1);
    }
}