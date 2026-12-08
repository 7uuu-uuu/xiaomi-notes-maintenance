package net.micode.notes.tool;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 本次维护新增：把便签拼成 Markdown 文档的纯逻辑部分（不依赖 Android，可直接单测）。
 *
 * <p>输出结构固定为：文档标题 → 导出信息 → 每个文件夹一节 → 每条便签一个三级标题，
 * 标题下方用斜体列出修改时间、置顶、标签，正文原样保留（便签自身支持 Markdown 语法，
 * 所以不做二次转义，避免把用户写的 {@code **加粗**} 变成 {@code \*\*加粗\*\*}）。</p>
 */
public class MarkdownExportPolicy {

    /** 便签标题最长保留字符数，超长截断并补省略号。 */
    private static final int MAX_TITLE_LENGTH = 48;

    private static final String EMPTY_CONTENT = "_(empty)_";

    /**
     * 一条待导出的便签。
     */
    public static class Entry {
        /** 所属文件夹名；null 或空串表示不在任何文件夹里（根目录）。 */
        public String folderName;

        /** 便签摘要（note 表的 snippet），用于在正文为空时兜底当标题。 */
        public String snippet;

        /** 正文（data 表的 content）。 */
        public String content;

        public long modifiedAt;

        public boolean pinned;

        /** 标签名，可为空。 */
        public String tag;
    }

    /**
     * 生成整篇 Markdown。
     *
     * @param documentTitle 文档一级标题
     * @param rootSection   根目录便签所在分节的标题
     * @param folderPrefix  文件夹分节标题前缀，例如 "文件夹"
     * @param metaLine      导出信息行（时间、条数等，由调用方本地化后传入）
     * @param entries       待导出便签，顺序即输出顺序
     */
    public static String build(String documentTitle, String rootSection, String folderPrefix,
            String pinnedLabel, String metaLine, List<Entry> entries) {
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(escapeInline(documentTitle)).append("\n\n");
        if (metaLine != null && metaLine.length() > 0) {
            sb.append("> ").append(escapeInline(metaLine)).append("\n\n");
        }

        // 文件夹分组：按首次出现顺序输出，根目录便签固定排在最后
        Map<String, List<Entry>> groups = new LinkedHashMap<String, List<Entry>>();
        List<Entry> rootEntries = new ArrayList<Entry>();
        for (Entry entry : entries) {
            String folder = entry.folderName;
            if (folder == null || folder.trim().length() == 0) {
                rootEntries.add(entry);
                continue;
            }
            List<Entry> bucket = groups.get(folder);
            if (bucket == null) {
                bucket = new ArrayList<Entry>();
                groups.put(folder, bucket);
            }
            bucket.add(entry);
        }

        for (Map.Entry<String, List<Entry>> group : groups.entrySet()) {
            // 前缀原样保留（英文 "Folder: " 的尾空格有意义），只有文件夹名需要单行化
            sb.append("## ").append(folderPrefix == null ? "" : escapeInlineKeepTail(folderPrefix))
                    .append(escapeInline(group.getKey())).append("\n\n");
            for (Entry entry : group.getValue()) {
                appendNote(sb, entry, pinnedLabel);
            }
        }
        if (!rootEntries.isEmpty()) {
            if (!groups.isEmpty()) {
                sb.append("## ").append(escapeInline(rootSection)).append("\n\n");
            }
            for (Entry entry : rootEntries) {
                appendNote(sb, entry, pinnedLabel);
            }
        }
        return sb.toString();
    }

    private static void appendNote(StringBuilder sb, Entry entry, String pinnedLabel) {
        sb.append("### ").append(noteTitle(entry)).append("\n");
        String meta = noteMeta(entry, pinnedLabel);
        if (meta.length() > 0) {
            sb.append("*").append(meta).append("*\n");
        }
        sb.append("\n").append(normalizeContent(entry.content)).append("\n\n");
        sb.append("---\n\n");
    }

    /**
     * 便签标题：优先正文第一个非空行，其次 snippet，最后兜底 "Untitled"。
     * 标题里不能出现换行和行首 #，否则会把文档结构撑坏。
     */
    public static String noteTitle(Entry entry) {
        String candidate = firstLine(entry.content);
        if (candidate.length() == 0) {
            candidate = escapeInline(entry.snippet);
        }
        candidate = candidate.replaceAll("^#+\\s*", "");
        candidate = escapeInline(candidate);
        if (candidate.length() == 0) {
            return "Untitled";
        }
        if (candidate.length() > MAX_TITLE_LENGTH) {
            candidate = candidate.substring(0, MAX_TITLE_LENGTH) + "…";
        }
        return candidate;
    }

    /**
     * 标题下方的斜体元信息：时间 · 置顶 · 标签，空项自动省略。
     */
    public static String noteMeta(Entry entry, String pinnedLabel) {
        List<String> parts = new ArrayList<String>();
        parts.add(formatTime(entry.modifiedAt));
        if (entry.pinned && pinnedLabel != null && escapeInline(pinnedLabel).length() > 0) {
            parts.add(escapeInline(pinnedLabel));
        }
        if (entry.tag != null && entry.tag.trim().length() > 0) {
            parts.add("#" + escapeInline(entry.tag.trim()));
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) {
                sb.append(" · ");
            }
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    /**
     * 正文规范化：统一换行、去掉首尾空白；空正文给出占位符，避免出现空的三级标题。
     */
    public static String normalizeContent(String content) {
        if (content == null) {
            return EMPTY_CONTENT;
        }
        String normalized = content.replace("\r\n", "\n").replace('\r', '\n').trim();
        return normalized.length() == 0 ? EMPTY_CONTENT : normalized;
    }

    /**
     * 单行化：把换行压成空格，避免破坏 Markdown 的段落与标题结构。
     */
    public static String escapeInline(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ').trim();
    }

    /**
     * 单行化但保留首尾空格的版本，用于 "Folder: " 这类需要尾空格的前缀。
     */
    public static String escapeInlineKeepTail(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ');
    }

    private static String firstLine(String content) {
        if (content == null) {
            return "";
        }
        String[] lines = content.replace("\r\n", "\n").split("\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.length() > 0) {
                return trimmed;
            }
        }
        return "";
    }

    public static String formatTime(long millis) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date(millis));
    }

    /**
     * 生成导出文件名，形如 notes_20261208.md。
     */
    public static String buildFileName(long now) {
        return "notes_" + new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date(now)) + ".md";
    }

    /**
     * 除链接与换行外不做处理的正文行数统计，便于导出结果里说明规模。
     */
    public static int countLines(String content) {
        if (content == null || content.length() == 0) {
            return 0;
        }
        return content.replace("\r\n", "\n").split("\n").length;
    }
}