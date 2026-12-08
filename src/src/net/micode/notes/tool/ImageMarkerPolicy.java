/*
 * 本次维护新增：图片附件引用的纯逻辑计算（孤儿识别、体积格式化）。
 *
 * 该文件不引用 android.*，因此可以直接在 JVM 单元测试中运行（见 ImageMarkerPolicyTest）：
 * 扫描数据库、删除文件等 I/O 职责由 ImageStore 承担。
 */

package net.micode.notes.tool;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 图片标记（{@code [img:文件名]}）与文件占用之间的纯逻辑工具。
 *
 * <p>背景：正文只保存图片标记，真正的 jpg 存在私有目录里。用户删掉正文里的标记时，
 * 文件不会自动消失，长期使用会积累“谁都引用不到”的孤儿图片。本类负责算出这些孤儿。</p>
 */
public final class ImageMarkerPolicy {

    /** 与 NoteImageUtils 保持一致的标记格式：[img:img_xxx.jpg] / [img:img_xxx.png] */
    private static final Pattern MARKER_PATTERN =
            Pattern.compile("\\[img:([A-Za-z0-9_\\-]+(\\.jpg|\\.png))\\]");

    private static final String[] UNITS = {"B", "KB", "MB", "GB"};

    private ImageMarkerPolicy() {
    }

    /**
     * 从若干段正文里收集被引用到的图片文件名。
     *
     * @param contents 正文集合，元素可为 null
     * @return 去重后的文件名集合（保持首次出现的顺序）
     */
    public static Set<String> collectReferencedNames(Collection<String> contents) {
        Set<String> names = new LinkedHashSet<String>();
        if (contents == null) {
            return names;
        }
        for (String content : contents) {
            if (content == null || content.length() == 0) {
                continue;
            }
            Matcher matcher = MARKER_PATTERN.matcher(content);
            while (matcher.find()) {
                names.add(matcher.group(1));
            }
        }
        return names;
    }

    /**
     * 计算孤儿文件名：存在于磁盘、但没有任何正文引用。
     *
     * @param storedNames 磁盘上的文件名集合
     * @param referenced  被正文引用到的文件名集合
     * @return 孤儿文件名列表
     */
    public static List<String> findOrphans(Collection<String> storedNames,
            Set<String> referenced) {
        List<String> orphans = new ArrayList<String>();
        if (storedNames == null) {
            return orphans;
        }
        for (String name : storedNames) {
            if (name == null || name.length() == 0) {
                continue;
            }
            if (referenced == null || !referenced.contains(name)) {
                orphans.add(name);
            }
        }
        return orphans;
    }

    /**
     * 把字节数格式化为人类可读文本，例如 0 B / 968 B / 15.2 KB / 3.4 MB。
     *
     * @param bytes 字节数，负数按 0 处理
     * @return 带单位的文本
     */
    public static String formatSize(long bytes) {
        if (bytes <= 0) {
            return "0 B";
        }
        double value = bytes;
        int unit = 0;
        while (value >= 1024 && unit < UNITS.length - 1) {
            value /= 1024;
            unit++;
        }
        if (unit == 0) {
            // 字节档不显示小数，避免出现 "968.0 B" 这种怪读数
            return ((long) value) + " " + UNITS[unit];
        }
        return String.format(java.util.Locale.US, "%.1f %s", Double.valueOf(value), UNITS[unit]);
    }

    /**
     * 判断文件名是否为本应用管理的图片（jpg / png），用于扫描时过滤无关文件。
     */
    public static boolean isImageFile(String fileName) {
        if (fileName == null) {
            return false;
        }
        String lower = fileName.toLowerCase(java.util.Locale.US);
        return lower.endsWith(".jpg") || lower.endsWith(".png");
    }
}