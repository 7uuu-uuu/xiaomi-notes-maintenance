package net.micode.notes.tool;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.text.TextUtils;
import android.util.Log;

import net.micode.notes.R;
import net.micode.notes.data.Notes;
import net.micode.notes.data.Notes.DataColumns;
import net.micode.notes.data.Notes.DataConstants;
import net.micode.notes.data.Notes.NoteColumns;

import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 本次维护新增：把全部非回收站便签导出为 Markdown 文件。
 *
 * <p>只负责取数与写盘，文本结构交给 {@link MarkdownExportPolicy}，
 * 目标文件交给 {@link ExportTarget}（分区存储 / 旧版本路径统一处理）。</p>
 */
public final class MarkdownExporter {

    private static final String TAG = "MarkdownExporter";

    private MarkdownExporter() {
    }

    /**
     * 导出结果，只带跨线程需要的信息。
     */
    public static class Result {
        public boolean success;
        public int noteCount;
        public String fileName = "";
        public String directory = "";
        public String error = "";
    }

    /**
     * 导出全部便签到“下载/MIUINotes”目录。
     *
     * @param context 上下文
     * @return 导出结果；失败时 {@link Result#error} 带具体原因
     */
    public static Result export(Context context) {
        Result result = new Result();
        ContentResolver resolver = context.getContentResolver();
        try {
            List<MarkdownExportPolicy.Entry> entries = collectEntries(context, resolver);
            if (entries.isEmpty()) {
                result.error = context.getString(R.string.markdown_export_empty);
                return result;
            }

            long now = System.currentTimeMillis();
            String docTitle = context.getString(R.string.app_name);
            String folderPrefix = context.getString(R.string.markdown_folder_prefix);
            String rootSection = context.getString(R.string.markdown_root_section);
            String pinnedLabel = context.getString(R.string.markdown_pinned_label);
            String metaLine = context.getString(R.string.markdown_meta_line, entries.size(),
                    new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date(now)));

            String markdown = MarkdownExportPolicy.build(docTitle, rootSection, folderPrefix,
                    pinnedLabel, metaLine, entries);

            ExportTarget target = new ExportTarget(context,
                    MarkdownExportPolicy.buildFileName(now), ExportTarget.MIME_MARKDOWN);
            OutputStream os = target.open();
            if (os == null) {
                result.error = context.getString(R.string.markdown_export_failed,
                        context.getString(R.string.error_sdcard_export));
                return result;
            }
            try {
                os.write(markdown.getBytes("UTF-8"));
                os.flush();
            } finally {
                ExportTarget.closeQuietly(os);
            }
            target.finish();

            result.success = true;
            result.noteCount = entries.size();
            result.fileName = target.getFileName();
            result.directory = target.getDirectory();
            return result;
        } catch (Exception e) {
            Log.e(TAG, "export markdown failed", e);
            result.error = context.getString(R.string.markdown_export_failed,
                    String.valueOf(e.getMessage()));
            return result;
        }
    }

    /**
     * 一次读完 note 与 data 两张表后在内存里组装，避免逐条便签查一次库（N+1 查询）。
     */
    private static List<MarkdownExportPolicy.Entry> collectEntries(Context context,
            ContentResolver resolver) {
        Map<String, String> folderNames = new HashMap<String, String>();
        Map<String, String> contents = new HashMap<String, String>();
        List<MarkdownExportPolicy.Entry> notes = new ArrayList<MarkdownExportPolicy.Entry>();

        String[] noteProjection = {
                NoteColumns.ID,
                NoteColumns.PARENT_ID,
                NoteColumns.SNIPPET,
                NoteColumns.MODIFIED_DATE,
                NoteColumns.PINNED,
                NoteColumns.TAG_LABEL,
                NoteColumns.TYPE
        };
        Cursor noteCursor = resolver.query(Notes.CONTENT_NOTE_URI, noteProjection, null, null, null);
        if (noteCursor == null) {
            return notes;
        }
        List<String[]> rawNotes = new ArrayList<String[]>();
        try {
            while (noteCursor.moveToNext()) {
                String id = noteCursor.getString(0);
                String parentId = noteCursor.getString(1);
                int type = noteCursor.getInt(6);
                if (type == Notes.TYPE_FOLDER) {
                    folderNames.put(id, noteCursor.getString(2));
                } else if (type == Notes.TYPE_NOTE && !TextUtils.equals(parentId,
                        String.valueOf(Notes.ID_TRASH_FOLER))) {
                    rawNotes.add(new String[]{
                            id, parentId, noteCursor.getString(2),
                            String.valueOf(noteCursor.getLong(3)),
                            String.valueOf(noteCursor.getInt(4)),
                            noteCursor.getString(5)
                    });
                }
            }
        } finally {
            noteCursor.close();
        }
        if (rawNotes.isEmpty()) {
            return notes;
        }

        Cursor dataCursor = resolver.query(Notes.CONTENT_DATA_URI,
                new String[]{DataColumns.NOTE_ID, DataColumns.CONTENT},
                DataColumns.MIME_TYPE + "=?", new String[]{DataConstants.NOTE}, null);
        if (dataCursor != null) {
            try {
                while (dataCursor.moveToNext()) {
                    String noteId = dataCursor.getString(0);
                    String content = dataCursor.getString(1);
                    if (noteId == null || content == null) {
                        continue;
                    }
                    String existing = contents.get(noteId);
                    contents.put(noteId, existing == null ? content : existing + "\n" + content);
                }
            } finally {
                dataCursor.close();
            }
        }

        String callFolderName = context.getString(R.string.call_record_folder_name);
        for (String[] raw : rawNotes) {
            MarkdownExportPolicy.Entry entry = new MarkdownExportPolicy.Entry();
            entry.content = contents.get(raw[0]);
            entry.snippet = raw[2];
            entry.modifiedAt = Long.parseLong(raw[3]);
            entry.pinned = "1".equals(raw[4]);
            entry.tag = raw[5];

            String parentId = raw[1];
            if (!TextUtils.equals(parentId, "0")) {
                String folderName = folderNames.get(parentId);
                if (TextUtils.isEmpty(folderName)
                        && TextUtils.equals(parentId, String.valueOf(Notes.ID_CALL_RECORD_FOLDER))) {
                    folderName = callFolderName;
                }
                entry.folderName = folderName;
            }
            notes.add(entry);
        }
        return notes;
    }
}