/*
 * 本次维护新增：图片附件的扫描与清理（数据库 + 文件系统）。
 *
 * 分工：ImageMarkerPolicy 负责“谁是孤儿”的纯逻辑判断，本类负责查正文、遍历目录、删文件。
 */

package net.micode.notes.tool;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.util.Log;

import net.micode.notes.data.Notes;
import net.micode.notes.data.Notes.DataColumns;
import net.micode.notes.data.Notes.DataConstants;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 图片附件存储的统计与清理入口。
 */
public final class ImageStore {

    private static final String TAG = "ImageStore";

    private ImageStore() {
    }

    /** 一次扫描的结果：已用空间、孤儿空间各自的数量与字节数。 */
    public static class Stats {
        /** 磁盘上的图片总数。 */
        public int totalCount = 0;
        /** 磁盘上图片占用的总字节数。 */
        public long totalBytes = 0L;
        /** 没有任何正文引用的图片数量。 */
        public int orphanCount = 0;
        /** 孤儿图片占用的字节数（即清理后可回收的空间）。 */
        public long orphanBytes = 0L;

        public boolean hasOrphan() {
            return orphanCount > 0;
        }
    }

    /**
     * 扫描图片目录并与全部便签正文比对。
     *
     * <p>注意：回收站里的便签同样算“引用有效”——它们随时可能被恢复，
     * 如果按回收站状态过滤，会把还能救回来的图片误删。</p>
     *
     * @param context  上下文
     * @param resolver 内容解析器
     * @return 统计结果；目录为空时返回全 0 的结果而不是 null
     */
    public static Stats scan(Context context, ContentResolver resolver) {
        Stats stats = new Stats();
        File[] files = NoteImageUtils.getImageDir(context).listFiles();
        if (files == null || files.length == 0) {
            return stats;
        }
        Set<String> referenced = ImageMarkerPolicy.collectReferencedNames(readAllContents(resolver));
        for (File file : files) {
            if (file == null || !file.isFile()
                    || !ImageMarkerPolicy.isImageFile(file.getName())) {
                continue;
            }
            stats.totalCount++;
            stats.totalBytes += file.length();
            if (!referenced.contains(file.getName())) {
                stats.orphanCount++;
                stats.orphanBytes += file.length();
            }
        }
        return stats;
    }

    /**
     * 删除所有未被正文引用的图片文件。
     *
     * @param context  上下文
     * @param resolver 内容解析器
     * @return 实际删除的文件数量
     */
    public static int deleteOrphans(Context context, ContentResolver resolver) {
        File[] files = NoteImageUtils.getImageDir(context).listFiles();
        if (files == null || files.length == 0) {
            return 0;
        }
        Set<String> referenced = ImageMarkerPolicy.collectReferencedNames(readAllContents(resolver));
        int deleted = 0;
        for (File file : files) {
            if (file == null || !file.isFile()
                    || !ImageMarkerPolicy.isImageFile(file.getName())) {
                continue;
            }
            if (referenced.contains(file.getName())) {
                continue;
            }
            if (file.delete()) {
                deleted++;
            } else {
                Log.w(TAG, "delete orphan image failed: " + file.getAbsolutePath());
            }
        }
        return deleted;
    }

    /**
     * 读出全部便签正文（含回收站中的便签），作为“哪些图片仍被引用”的判定依据。
     *
     * @param resolver 内容解析器
     * @return 正文列表，读取失败时返回空列表
     */
    private static List<String> readAllContents(ContentResolver resolver) {
        List<String> contents = new ArrayList<String>();
        Cursor cursor = resolver.query(Notes.CONTENT_DATA_URI,
                new String[]{DataColumns.CONTENT},
                DataColumns.MIME_TYPE + "=?", new String[]{DataConstants.NOTE}, null);
        if (cursor == null) {
            Log.w(TAG, "read note contents failed: cursor is null");
            return contents;
        }
        try {
            while (cursor.moveToNext()) {
                contents.add(cursor.getString(0));
            }
        } finally {
            cursor.close();
        }
        return contents;
    }
}