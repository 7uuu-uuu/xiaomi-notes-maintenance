/*
 * 本次维护新增：便签 JSON 备份 / 恢复的数据库读写层。
 *
 * 与 BackupCodec 的分工：
 *   BackupCodec    —— 纯内存模型与 JSON 文本互转（可纯 JVM 单测）
 *   BackupRepository —— 读 ContentResolver 组装 Document、按 Document 写回数据库
 *
 * 恢复采用“逐条写入 + 失败回滚”策略：NotesProvider 未重写 applyBatch，
 * 无法借助 ContentProvider.applyBatch 获得数据库事务，因此在本地记录本次新建的便签 ID，
 * 中途任意一条写入失败时按逆序删除，避免用户出现“恢复了一半”的残缺数据。
 */

package net.micode.notes.tool;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.text.TextUtils;
import android.util.Log;

import net.micode.notes.data.Notes;
import net.micode.notes.data.Notes.DataColumns;
import net.micode.notes.data.Notes.DataConstants;
import net.micode.notes.data.Notes.NoteColumns;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 便签备份 / 恢复的数据库读写层。
 */
public final class BackupRepository {

    private static final String TAG = "BackupRepository";

    /** 从 note 表读取的列投影。 */
    private static final String[] NOTE_PROJECTION = {
            NoteColumns.ID,
            NoteColumns.PARENT_ID,
            NoteColumns.TYPE,
            NoteColumns.SNIPPET,
            NoteColumns.CREATED_DATE,
            NoteColumns.MODIFIED_DATE,
            NoteColumns.PINNED,
            NoteColumns.TAG_LABEL,
            NoteColumns.PASSWORD,
            NoteColumns.FAVORITE,
            NoteColumns.HAS_ATTACHMENT
    };

    private static final int COL_ID = 0;
    private static final int COL_PARENT_ID = 1;
    private static final int COL_TYPE = 2;
    private static final int COL_SNIPPET = 3;
    private static final int COL_CREATED_DATE = 4;
    private static final int COL_MODIFIED_DATE = 5;
    private static final int COL_PINNED = 6;
    private static final int COL_TAG = 7;
    private static final int COL_PASSWORD = 8;
    private static final int COL_FAVORITE = 9;
    private static final int COL_HAS_ATTACHMENT = 10;

    /** 只备份“用户自己的”数据：id > 0 排除系统目录（-1 ~ -4），再排除回收站里的便签。 */
    private static final String BACKUP_SELECTION =
            NoteColumns.ID + ">0 AND ("
                    + NoteColumns.TYPE + "=" + Notes.TYPE_NOTE
                    + " OR " + NoteColumns.TYPE + "=" + Notes.TYPE_FOLDER + ")"
                    + " AND " + NoteColumns.PARENT_ID + "<>" + Notes.ID_TRASH_FOLER;

    private BackupRepository() {
        // 工具类，禁止实例化
    }

    /** 恢复结果统计，用于向用户报告“新建了几个文件夹、恢复了几条便签”。 */
    public static class RestoreReport {
        public int createdFolders = 0;
        public int insertedNotes = 0;
        public int skippedNotes = 0;
        public int removedNotes = 0;

        public int total() {
            return insertedNotes;
        }
    }

    /* ==================== 备份：数据库 → Document ==================== */

    /**
     * 读取当前全部用户便签与文件夹，组装为可直接编码的备份对象。
     *
     * @param resolver        内容解析器
     * @param maskPasswords   true 时把密码替换为 {@link BackupCodec#PASSWORD_MASK}
     * @return 备份对象
     */
    public static BackupCodec.Document capture(ContentResolver resolver, boolean maskPasswords) {
        BackupCodec.Document document = new BackupCodec.Document();
        document.exportedAt = System.currentTimeMillis();
        document.masked = maskPasswords;

        Cursor cursor = resolver.query(Notes.CONTENT_NOTE_URI, NOTE_PROJECTION,
                BACKUP_SELECTION, null, NoteColumns.CREATED_DATE + " ASC");
        if (cursor == null) {
            Log.w(TAG, "capture: note cursor is null");
            return document;
        }

        // 第一遍：先建立“文件夹 id → 名称”映射，第二遍才能把便签落到正确文件夹
        Map<Long, String> folderNames = new LinkedHashMap<Long, String>();
        List<Row> rows = new ArrayList<Row>();
        try {
            while (cursor.moveToNext()) {
                Row row = readRow(cursor);
                rows.add(row);
                if (row.type == Notes.TYPE_FOLDER) {
                    String name = row.snippet == null ? "" : row.snippet.trim();
                    if (name.length() > 0 && !folderNames.containsValue(name)) {
                        folderNames.put(Long.valueOf(row.id), name);
                        BackupCodec.Folder folder = new BackupCodec.Folder();
                        folder.name = name;
                        folder.createdAt = row.createdDate;
                        document.folders.add(folder);
                    }
                }
            }
        } finally {
            cursor.close();
        }

        for (Row row : rows) {
            if (row.type != Notes.TYPE_NOTE) {
                continue;
            }
            BackupCodec.NoteItem note = new BackupCodec.NoteItem();
            note.folder = row.parentId == 0 ? "" : safe(folderNames.get(Long.valueOf(row.parentId)));
            note.content = readNoteContent(resolver, row.id);
            note.snippet = row.snippet == null || row.snippet.length() == 0
                    ? BackupCodec.firstLine(note.content, BackupCodec.SNIPPET_LENGTH)
                    : row.snippet;
            note.createdAt = row.createdDate;
            note.modifiedAt = row.modifiedDate;
            note.pinned = row.pinned;
            note.favorite = row.favorite;
            note.tag = safe(row.tag);
            note.hasAttachment = row.hasAttachment;
            if (maskPasswords) {
                // 脱敏：只保留“有没有密码”这一位信息，不导出可被还原的明文
                note.password = TextUtils.isEmpty(row.password) ? "" : BackupCodec.PASSWORD_MASK;
            } else {
                note.password = safe(row.password);
            }
            document.notes.add(note);
        }
        return document;
    }

    /** note 表一行的临时载体，避免两次遍历游标。 */
    private static final class Row {
        long id;
        long parentId;
        int type;
        String snippet;
        long createdDate;
        long modifiedDate;
        boolean pinned;
        boolean favorite;
        String tag;
        String password;
        boolean hasAttachment;
    }

    private static Row readRow(Cursor cursor) {
        Row row = new Row();
        row.id = cursor.getLong(COL_ID);
        row.parentId = cursor.getLong(COL_PARENT_ID);
        row.type = cursor.getInt(COL_TYPE);
        row.snippet = cursor.getString(COL_SNIPPET);
        row.createdDate = cursor.getLong(COL_CREATED_DATE);
        row.modifiedDate = cursor.getLong(COL_MODIFIED_DATE);
        row.pinned = cursor.getInt(COL_PINNED) != 0;
        row.favorite = cursor.getInt(COL_FAVORITE) != 0;
        row.tag = cursor.getString(COL_TAG);
        row.password = cursor.getString(COL_PASSWORD);
        row.hasAttachment = cursor.getInt(COL_HAS_ATTACHMENT) != 0;
        return row;
    }

    /** 读取某条便签的正文（data 表里 mime=text_note 的那一行）。 */
    private static String readNoteContent(ContentResolver resolver, long noteId) {
        Cursor cursor = resolver.query(Notes.CONTENT_DATA_URI,
                new String[]{DataColumns.CONTENT},
                DataColumns.NOTE_ID + "=? AND " + DataColumns.MIME_TYPE + "=?",
                new String[]{String.valueOf(noteId), DataConstants.NOTE}, null);
        if (cursor == null) {
            return "";
        }
        try {
            if (cursor.moveToFirst()) {
                return safe(cursor.getString(0));
            }
            return "";
        } finally {
            cursor.close();
        }
    }

    private static String safe(String text) {
        return text == null ? "" : text;
    }

    /* ==================== 恢复：Document → 数据库 ==================== */

    /**
     * 把备份内容写回数据库。
     *
     * @param resolver  内容解析器
     * @param document  备份对象
     * @param overwrite true 表示先清空现有用户便签与文件夹（覆盖式恢复），false 表示合并追加
     * @return 恢复统计
     * @throws BackupCodec.BackupException 备份为空或写入中途失败（已回滚本次新建数据）
     */
    public static RestoreReport restore(ContentResolver resolver, BackupCodec.Document document,
            boolean overwrite) {
        if (document == null) {
            throw new BackupCodec.BackupException("备份内容为空，无法恢复");
        }
        RestoreReport report = new RestoreReport();
        long now = System.currentTimeMillis();

        if (overwrite) {
            // 仅清理用户数据（id > 0），系统目录与回收站触发器等结构保持不变
            report.removedNotes = resolver.delete(Notes.CONTENT_NOTE_URI,
                    NoteColumns.ID + ">0 AND (" + NoteColumns.TYPE + "=" + Notes.TYPE_NOTE
                            + " OR " + NoteColumns.TYPE + "=" + Notes.TYPE_FOLDER + ")", null);
        }

        Map<String, Long> folderIds = loadFolderIds(resolver);
        List<Long> createdNoteIds = new ArrayList<Long>();
        try {
            for (BackupCodec.Folder folder : document.folders) {
                if (TextUtils.isEmpty(folder.name) || folderIds.containsKey(folder.name)) {
                    continue;
                }
                long id = insertFolder(resolver, folder, now);
                folderIds.put(folder.name, Long.valueOf(id));
                report.createdFolders++;
            }

            for (BackupCodec.NoteItem note : document.notes) {
                long parentId = resolveParentId(resolver, note.folder, folderIds, report, now);
                Uri uri = insertNote(resolver, note, parentId, now);
                if (uri == null) {
                    throw new BackupCodec.BackupException("写入便签失败："
                            + BackupCodec.firstLine(note.content, 20));
                }
                long noteId = ContentUris.parseId(uri);
                createdNoteIds.add(Long.valueOf(noteId));
                insertNoteContent(resolver, noteId, note, now);
                report.insertedNotes++;
            }
        } catch (RuntimeException e) {
            rollback(resolver, createdNoteIds);
            if (e instanceof BackupCodec.BackupException) {
                throw e;
            }
            throw new BackupCodec.BackupException("恢复失败，已回滚本次写入：" + e.getMessage(), e);
        }
        return report;
    }

    /** 读取现有用户文件夹的名称 → id 映射，供合并式恢复复用同名文件夹。 */
    private static Map<String, Long> loadFolderIds(ContentResolver resolver) {
        Map<String, Long> map = new LinkedHashMap<String, Long>();
        Cursor cursor = resolver.query(Notes.CONTENT_NOTE_URI,
                new String[]{NoteColumns.ID, NoteColumns.SNIPPET},
                NoteColumns.TYPE + "=" + Notes.TYPE_FOLDER + " AND " + NoteColumns.ID + ">0",
                null, null);
        if (cursor == null) {
            return map;
        }
        try {
            while (cursor.moveToNext()) {
                String name = cursor.getString(1);
                if (!TextUtils.isEmpty(name) && !map.containsKey(name)) {
                    map.put(name, Long.valueOf(cursor.getLong(0)));
                }
            }
        } finally {
            cursor.close();
        }
        return map;
    }

    /**
     * 解析便签应落入的父目录 ID：空文件夹名 → 根目录；备份里出现但本地没有的文件夹 → 现建一个。
     */
    private static long resolveParentId(ContentResolver resolver, String folderName,
            Map<String, Long> folderIds, RestoreReport report, long now) {
        if (TextUtils.isEmpty(folderName)) {
            return Notes.ID_ROOT_FOLDER;
        }
        Long existing = folderIds.get(folderName);
        if (existing != null) {
            return existing.longValue();
        }
        BackupCodec.Folder folder = new BackupCodec.Folder();
        folder.name = folderName;
        long id = insertFolder(resolver, folder, now);
        folderIds.put(folderName, Long.valueOf(id));
        report.createdFolders++;
        return id;
    }

    private static long insertFolder(ContentResolver resolver, BackupCodec.Folder folder, long now) {
        ContentValues values = new ContentValues();
        values.put(NoteColumns.PARENT_ID, Notes.ID_ROOT_FOLDER);
        values.put(NoteColumns.TYPE, Notes.TYPE_FOLDER);
        values.put(NoteColumns.SNIPPET, folder.name);
        values.put(NoteColumns.CREATED_DATE, folder.createdAt > 0 ? folder.createdAt : now);
        values.put(NoteColumns.MODIFIED_DATE, now);
        Uri uri = resolver.insert(Notes.CONTENT_NOTE_URI, values);
        if (uri == null) {
            throw new BackupCodec.BackupException("创建文件夹失败：" + folder.name);
        }
        return ContentUris.parseId(uri);
    }

    private static Uri insertNote(ContentResolver resolver, BackupCodec.NoteItem note,
            long parentId, long now) {
        ContentValues values = new ContentValues();
        values.put(NoteColumns.PARENT_ID, parentId);
        values.put(NoteColumns.TYPE, Notes.TYPE_NOTE);
        values.put(NoteColumns.SNIPPET, note.snippet == null || note.snippet.length() == 0
                ? BackupCodec.firstLine(note.content, BackupCodec.SNIPPET_LENGTH)
                : note.snippet);
        values.put(NoteColumns.CREATED_DATE, note.createdAt > 0 ? note.createdAt : now);
        values.put(NoteColumns.MODIFIED_DATE, note.modifiedAt > 0 ? note.modifiedAt : now);
        values.put(NoteColumns.PINNED, note.pinned ? 1 : 0);
        values.put(NoteColumns.FAVORITE, note.favorite ? 1 : 0);
        values.put(NoteColumns.TAG_LABEL, safe(note.tag));
        // 脱敏备份里的密码已被清空，这里写入的就是空串，不会造成“有密码但不知道密码”的死锁
        values.put(NoteColumns.PASSWORD, safe(note.password));
        // 图片附件是本地文件，不随 JSON 迁移，恢复后标记为无附件，避免出现裂图
        values.put(NoteColumns.HAS_ATTACHMENT, 0);
        return resolver.insert(Notes.CONTENT_NOTE_URI, values);
    }

    private static void insertNoteContent(ContentResolver resolver, long noteId,
            BackupCodec.NoteItem note, long now) {
        // 即使正文为空也照常建 data 行：编辑器打开便签时会依赖该行存在，缺失会显示异常
        ContentValues values = new ContentValues();
        values.put(DataColumns.MIME_TYPE, DataConstants.NOTE);
        values.put(DataColumns.NOTE_ID, Long.valueOf(noteId));
        values.put(DataColumns.CONTENT, safe(note.content));
        values.put(NoteColumns.CREATED_DATE, note.createdAt > 0 ? note.createdAt : now);
        values.put(NoteColumns.MODIFIED_DATE, note.modifiedAt > 0 ? note.modifiedAt : now);
        Uri uri = resolver.insert(Notes.CONTENT_DATA_URI, values);
        if (uri == null) {
            throw new BackupCodec.BackupException("写入便签正文失败，noteId=" + noteId);
        }
    }

    /** 回滚：删除本次恢复过程中新建的便签（历史版本由数据库触发器级联清理）。 */
    private static void rollback(ContentResolver resolver, List<Long> createdNoteIds) {
        for (int i = createdNoteIds.size() - 1; i >= 0; i--) {
            try {
                resolver.delete(Notes.CONTENT_NOTE_URI,
                        NoteColumns.ID + "=?",
                        new String[]{String.valueOf(createdNoteIds.get(i))});
            } catch (RuntimeException e) {
                Log.e(TAG, "rollback failed for note " + createdNoteIds.get(i), e);
            }
        }
    }
}