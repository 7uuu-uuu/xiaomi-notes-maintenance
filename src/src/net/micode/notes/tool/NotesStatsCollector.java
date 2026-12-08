package net.micode.notes.tool;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.text.TextUtils;
import android.util.Log;

import net.micode.notes.data.Notes;
import net.micode.notes.data.Notes.DataColumns;
import net.micode.notes.data.Notes.DataConstants;
import net.micode.notes.data.Notes.NoteColumns;

import java.util.ArrayList;
import java.util.List;

/**
 * 本次维护新增：统计面板的数据采集层。
 *
 * <p>一次性把 note、data、history 三张表和图片目录扫完，再交给
 * {@link NotesStatsPolicy} 算排行与直方图；全程在后台线程执行。</p>
 */
public final class NotesStatsCollector {

    private static final String TAG = "NotesStatsCollector";

    private NotesStatsCollector() {
    }

    /**
     * 采集并汇总统计数据。
     *
     * @param context   上下文
     * @param imageScan 已完成的图片统计；传 null 则跳过图片占用
     */
    public static NotesStatsPolicy.Report collect(Context context,
            ImageStore.Stats imageScan) {
        ContentResolver resolver = context.getContentResolver();
        NotesStatsPolicy.Counts counts = new NotesStatsPolicy.Counts();
        List<String> tags = new ArrayList<String>();
        List<Long> modifiedDates = new ArrayList<Long>();

        String[] noteProjection = {
                NoteColumns.ID,
                NoteColumns.PARENT_ID,
                NoteColumns.TYPE,
                NoteColumns.PINNED,
                NoteColumns.PASSWORD,
                NoteColumns.HAS_ATTACHMENT,
                NoteColumns.TAG_LABEL,
                NoteColumns.MODIFIED_DATE,
                NoteColumns.FAVORITE
        };
        Cursor noteCursor = null;
        List<String> activeNoteIds = new ArrayList<String>();
        try {
            noteCursor = resolver.query(Notes.CONTENT_NOTE_URI, noteProjection, null, null, null);
            if (noteCursor != null) {
                String trashId = String.valueOf(Notes.ID_TRASH_FOLER);
                while (noteCursor.moveToNext()) {
                    String id = noteCursor.getString(0);
                    String parentId = noteCursor.getString(1);
                    int type = noteCursor.getInt(2);
                    if (type == Notes.TYPE_FOLDER) {
                        // 用户文件夹：排除回收站与通话记录等系统项，避免把系统目录算成人建的
                        if (!TextUtils.equals(id, trashId)
                                && !TextUtils.equals(id, String.valueOf(
                                        Notes.ID_CALL_RECORD_FOLDER))) {
                            counts.folders++;
                        }
                        continue;
                    }
                    if (type != Notes.TYPE_NOTE) {
                        continue;
                    }
                    if (TextUtils.equals(parentId, trashId)) {
                        counts.trashed++;
                        continue;
                    }
                    counts.notes++;
                    activeNoteIds.add(id);
                    if (noteCursor.getInt(3) == 1) {
                        counts.pinned++;
                    }
                    if (noteCursor.getInt(8) == 1) {
                        counts.favorite++;
                    }
                    String password = noteCursor.getString(4);
                    if (!TextUtils.isEmpty(password)) {
                        counts.locked++;
                    }
                    if (noteCursor.getInt(5) == 1) {
                        counts.withImages++;
                    }
                    String tag = noteCursor.getString(6);
                    if (!TextUtils.isEmpty(tag)) {
                        tags.add(tag);
                    }
                    modifiedDates.add(Long.valueOf(noteCursor.getLong(7)));
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "query notes failed", e);
        } finally {
            if (noteCursor != null) {
                noteCursor.close();
            }
        }

        ContentStats contentStats = countContent(resolver, activeNoteIds);
        counts.chars = contentStats.chars;
        // 图片以正文里的 [img:xxx.png] 标记为准：老数据不一定维护 has_attachment，只靠该列会漏统计
        counts.withImages = Math.max(counts.withImages, contentStats.imageNotes);
        counts.historyVersions = countHistory(resolver);
        if (imageScan != null) {
            counts.imageBytes = imageScan.totalBytes;
        }
        return NotesStatsPolicy.build(counts, tags, modifiedDates, System.currentTimeMillis());
    }

    /**
     * 正文扫描结果：正文字符总数 + 正文里带图片标记的便签数。
     */
    private static class ContentStats {
        long chars;
        int imageNotes;
    }

    /**
     * 统计非回收站便签的正文总字符数，并顺带找出正文里带 [img:] 标记的便签。
     */
    private static ContentStats countContent(ContentResolver resolver, List<String> noteIds) {
        ContentStats stats = new ContentStats();
        if (noteIds.isEmpty()) {
            return stats;
        }
        // 用 note_id 集合做一次查询，避免逐条便签查一次库
        StringBuilder selection = new StringBuilder();
        selection.append(DataColumns.MIME_TYPE).append("=? AND ")
                .append(DataColumns.NOTE_ID).append(" IN (");
        for (int i = 0; i < noteIds.size(); i++) {
            if (i > 0) {
                selection.append(',');
            }
            selection.append('?');
        }
        selection.append(')');

        String[] args = new String[noteIds.size() + 1];
        args[0] = DataConstants.NOTE;
        for (int i = 0; i < noteIds.size(); i++) {
            args[i + 1] = noteIds.get(i);
        }

        java.util.Set<String> imageNoteIds = new java.util.HashSet<String>();
        Cursor cursor = null;
        try {
            cursor = resolver.query(Notes.CONTENT_DATA_URI,
                    new String[]{DataColumns.NOTE_ID, DataColumns.CONTENT},
                    selection.toString(), args, null);
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    String content = cursor.getString(1);
                    if (content == null) {
                        continue;
                    }
                    stats.chars += content.length();
                    if (content.contains("[img:")) {
                        imageNoteIds.add(cursor.getString(0));
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "count content failed", e);
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        stats.imageNotes = imageNoteIds.size();
        return stats;
    }

    /**
     * 统计历史版本总条数；表不存在时按 0 处理（不弹错，静默降级）。
     */
    private static int countHistory(ContentResolver resolver) {
        Cursor cursor = null;
        try {
            cursor = resolver.query(Notes.CONTENT_HISTORY_URI, new String[]{"_id"}, null, null, null);
            return cursor == null ? 0 : cursor.getCount();
        } catch (Exception e) {
            Log.e(TAG, "count history failed", e);
            return 0;
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
    }
}