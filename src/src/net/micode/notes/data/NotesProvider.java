/*
 * Copyright (c) 2010-2011, The MiCode Open Source Community (www.micode.net)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *        http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package net.micode.notes.data;


import android.app.SearchManager;
import android.content.ContentProvider;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Intent;
import android.content.UriMatcher;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.text.TextUtils;
import android.util.Log;

import net.micode.notes.R;
import net.micode.notes.data.Notes.DataColumns;
import net.micode.notes.data.Notes.HistoryColumns;
import net.micode.notes.data.Notes.NoteColumns;
import net.micode.notes.data.NotesDatabaseHelper.TABLE;
import net.micode.notes.tool.HistoryPolicy;
import net.micode.notes.tool.VersionSqlBuilder;


/**
 * 小米便签内容提供者（ContentProvider），对外封装本地 SQLite 数据库的增删改查接口。
 * 支持对 note 表、data 表的集合与单条记录操作，同时提供关键字模糊搜索与系统搜索建议
 * （SearchManager）查询能力，并在数据变更时通过 ContentResolver 通知观察者刷新界面。
 */
public class NotesProvider extends ContentProvider {
    // URI 路由匹配器，用于解析外部传入的 Content URI 类型
    private static final UriMatcher mMatcher;

    // 底层 SQLite 数据库管理辅助类实例
    private NotesDatabaseHelper mHelper;

    private static final String TAG = "NotesProvider";

    // URI 匹配码常量：1-note 全表，2-单条 note，3-data 全表，4-单条 data
    private static final int URI_NOTE            = 1;
    private static final int URI_NOTE_ITEM       = 2;
    private static final int URI_DATA            = 3;
    private static final int URI_DATA_ITEM       = 4;

    // URI 匹配码常量：5-便签关键字搜索，6-系统搜索框实时联想建议
    private static final int URI_SEARCH          = 5;
    private static final int URI_SEARCH_SUGGEST  = 6;

    // URI 匹配码常量：7-历史版本表 note_history 集合
    private static final int URI_HISTORY         = 7;

    // URI 匹配码常量：9-历史版本表中的单条版本（支持按版本删除 / 清空历史）
    private static final int URI_HISTORY_ITEM    = 9;

    // URI 匹配码常量：8-便签全文搜索（同时匹配摘要与正文，返回完整的 note 列供列表使用）
    private static final int URI_SEARCH_TEXT     = 8;

    // 静态初始化代码块：注册 NotesProvider 支持的所有 URI 路径匹配规则
    static {
        mMatcher = new UriMatcher(UriMatcher.NO_MATCH);
        mMatcher.addURI(Notes.AUTHORITY, "note", URI_NOTE);
        mMatcher.addURI(Notes.AUTHORITY, "note/#", URI_NOTE_ITEM);
        mMatcher.addURI(Notes.AUTHORITY, "data", URI_DATA);
        mMatcher.addURI(Notes.AUTHORITY, "data/#", URI_DATA_ITEM);
        mMatcher.addURI(Notes.AUTHORITY, "search", URI_SEARCH);
        mMatcher.addURI(Notes.AUTHORITY, SearchManager.SUGGEST_URI_PATH_QUERY, URI_SEARCH_SUGGEST);
        mMatcher.addURI(Notes.AUTHORITY, SearchManager.SUGGEST_URI_PATH_QUERY + "/*", URI_SEARCH_SUGGEST);
        mMatcher.addURI(Notes.AUTHORITY, "history", URI_HISTORY);
        mMatcher.addURI(Notes.AUTHORITY, "history/#", URI_HISTORY_ITEM);
        mMatcher.addURI(Notes.AUTHORITY, "search_text", URI_SEARCH_TEXT);
    }

    /**
     * x'0A' represents the '\n' character in sqlite. For title and content in the search result,
     * we will trim '\n' and white space in order to show more information.
     */
    // 搜索建议查询列投影：去除摘要中的换行符(x'0A')和首尾空白，映射为 SearchManager 标准列
    private static final String NOTES_SEARCH_PROJECTION = NoteColumns.ID + ","
        + NoteColumns.ID + " AS " + SearchManager.SUGGEST_COLUMN_INTENT_EXTRA_DATA + ","
        + "TRIM(REPLACE(" + NoteColumns.SNIPPET + ", x'0A','')) AS " + SearchManager.SUGGEST_COLUMN_TEXT_1 + ","
        + "TRIM(REPLACE(" + NoteColumns.SNIPPET + ", x'0A','')) AS " + SearchManager.SUGGEST_COLUMN_TEXT_2 + ","
        + R.drawable.search_result + " AS " + SearchManager.SUGGEST_COLUMN_ICON_1 + ","
        + "'" + Intent.ACTION_VIEW + "' AS " + SearchManager.SUGGEST_COLUMN_INTENT_ACTION + ","
        + "'" + Notes.TextNote.CONTENT_TYPE + "' AS " + SearchManager.SUGGEST_COLUMN_INTENT_DATA;

    // 便签内容模糊搜索 SQL：在非回收站的普通便签中按 LIKE 匹配 snippet 字段
    private static String NOTES_SNIPPET_SEARCH_QUERY = "SELECT " + NOTES_SEARCH_PROJECTION
        + " FROM " + TABLE.NOTE
        + " WHERE " + NoteColumns.SNIPPET + " LIKE ?"
        + " AND " + NoteColumns.PARENT_ID + "<>" + Notes.ID_TRASH_FOLER
        + " AND " + NoteColumns.TYPE + "=" + Notes.TYPE_NOTE;

    /**
     * 本次维护新增：便签全文搜索 SQL。与上面的 suggest 搜索不同，本查询返回 note 表的完整列
     * （与列表页 projection 一致），并通过 LEFT JOIN data 表把正文一起纳入匹配范围，
     * 这样摘要没出现、正文中出现的关键词同样能命中。结果按"置顶优先 + 修改时间倒序"排列。
     */
    private static final String NOTES_TEXT_SEARCH_QUERY = "SELECT "
        + "n." + NoteColumns.ID + ", n." + NoteColumns.ALERTED_DATE + ", n." + NoteColumns.BG_COLOR_ID
        + ", n." + NoteColumns.CREATED_DATE + ", n." + NoteColumns.HAS_ATTACHMENT
        + ", n." + NoteColumns.MODIFIED_DATE + ", n." + NoteColumns.NOTES_COUNT
        + ", n." + NoteColumns.PARENT_ID + ", n." + NoteColumns.SNIPPET + ", n." + NoteColumns.TYPE
        + ", n." + NoteColumns.WIDGET_ID + ", n." + NoteColumns.WIDGET_TYPE
        // 缺陷修复：本查询为 rawQuery，返回列不经过调用方投影而由此处决定，因此列的个数与
        // 顺序必须与 NoteItemData.PROJECTION 完全一致；原实现缺 PASSWORD 列且
        // DELETED_DATE/PINNED/TAG_LABEL 顺序错位，导致列表读取第 15 列时越界闪退
        + ", n." + NoteColumns.PINNED + ", n." + NoteColumns.PASSWORD
        + ", n." + NoteColumns.DELETED_DATE + ", n." + NoteColumns.TAG_LABEL
        // 本次维护 V8 新增：收藏列追加在最后，与 NoteItemData.PROJECTION 末尾保持一致
        + ", n." + NoteColumns.FAVORITE
        + " FROM " + TABLE.NOTE + " n LEFT JOIN " + TABLE.DATA + " d ON d."
        + DataColumns.NOTE_ID + "=n." + NoteColumns.ID
        + " AND d." + DataColumns.MIME_TYPE + "='" + Notes.TextNote.CONTENT_ITEM_TYPE + "'"
        + " WHERE n." + NoteColumns.TYPE + "=" + Notes.TYPE_NOTE
        + " AND (n." + NoteColumns.SNIPPET + " LIKE ? OR d." + DataColumns.CONTENT + " LIKE ?)";

    /**
     * 本次维护新增：全文搜索 SQL 的固定尾部。
     * 目录、收藏夹、回收站的范围条件由调用方通过 selection 传入，需拼在 WHERE 之后、GROUP BY 之前，因此把固定的分组与排序部分单独拆出来。
     */
    private static final String NOTES_TEXT_SEARCH_TAIL = " GROUP BY n." + NoteColumns.ID
            + " ORDER BY n." + NoteColumns.PINNED + " DESC, n." + NoteColumns.MODIFIED_DATE + " DESC";

    @Override
    /**
     * 初始化 ContentProvider，获取 NotesDatabaseHelper 数据库单例。
     *
     * @return 初始化成功始终返回 true
     */
    public boolean onCreate() {
        mHelper = NotesDatabaseHelper.getInstance(getContext());
        return true;
    }

    @Override
    /**
     * 根据 URI 执行数据库查询操作，支持便签/文件夹查询、便签详情数据查询及全文摘要搜索。
     *
     * @param uri           查询目标 URI
     * @param projection    需要返回的列名数组
     * @param selection     WHERE 过滤条件
     * @param selectionArgs WHERE 占位符参数数组
     * @param sortOrder     排序规则字符串
     * @return 查询结果 Cursor 游标（已绑定 URI 变更通知）；无匹配搜索词时返回 null
     */
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs,
            String sortOrder) {
        Cursor c = null;
        SQLiteDatabase db = mHelper.getReadableDatabase();
        String id = null;
        switch (mMatcher.match(uri)) {
            // 查询 note 表集合记录
            case URI_NOTE:
                c = db.query(TABLE.NOTE, projection, selection, selectionArgs, null, null,
                        sortOrder);
                break;
            // 按路径中的 ID 查询 note 表中的单条便签或文件夹记录
            case URI_NOTE_ITEM:
                id = uri.getPathSegments().get(1);
                c = db.query(TABLE.NOTE, projection, NoteColumns.ID + "=" + id
                        + parseSelection(selection), selectionArgs, null, null, sortOrder);
                break;
            // 查询 data 表集合记录
            case URI_DATA:
                c = db.query(TABLE.DATA, projection, selection, selectionArgs, null, null,
                        sortOrder);
                break;
            // 按路径中的 ID 查询 data 表中的单条数据记录
            case URI_DATA_ITEM:
                id = uri.getPathSegments().get(1);
                c = db.query(TABLE.DATA, projection, DataColumns.ID + "=" + id
                        + parseSelection(selection), selectionArgs, null, null, sortOrder);
                break;
            // 查询便签历史版本表，通常附带 note_id 条件以取出某条便签的版本链
            case URI_HISTORY:
                c = db.query(TABLE.HISTORY, projection, selection, selectionArgs, null, null,
                        sortOrder);
                break;
            // 处理便签内容搜索与搜索框下拉建议请求
            case URI_SEARCH:
            case URI_SEARCH_SUGGEST:
                if (sortOrder != null || projection != null) {
                    throw new IllegalArgumentException(
                            "do not specify sortOrder, selection, selectionArgs, or projection" + "with this query");
                }

                String searchString = null;
                // 搜索建议从 URI 路径段提取关键词；普通搜索从查询参数 pattern 提取关键词
                if (mMatcher.match(uri) == URI_SEARCH_SUGGEST) {
                    if (uri.getPathSegments().size() > 1) {
                        searchString = uri.getPathSegments().get(1);
                    }
                } else {
                    searchString = uri.getQueryParameter("pattern");
                }

                if (TextUtils.isEmpty(searchString)) {
                    return null;
                }

                try {
                    // 构造前后通配符 %keyword% 执行 SQL LIKE 模糊查询
                    searchString = String.format("%%%s%%", searchString);
                    c = db.rawQuery(NOTES_SNIPPET_SEARCH_QUERY,
                            new String[] { searchString });
                } catch (IllegalStateException ex) {
                    Log.e(TAG, "got exception: " + ex.toString());
                }
                break;
            // 本次维护新增：列表页全文搜索，返回完整 note 列，摘要与正文同时参与匹配。
            // 范围条件（目录 / 收藏夹 / 回收站）由调用方通过 selection 传入并拼入 WHERE。
            case URI_SEARCH_TEXT:
                String textPattern = uri.getQueryParameter("pattern");
                if (TextUtils.isEmpty(textPattern)) {
                    return null;
                }
                String like = String.format("%%%s%%", textPattern);
                String sql = NOTES_TEXT_SEARCH_QUERY
                        + (TextUtils.isEmpty(selection) ? "" : " AND (" + selection + ")")
                        + NOTES_TEXT_SEARCH_TAIL;
                int extra = (selectionArgs == null) ? 0 : selectionArgs.length;
                String[] args = new String[extra + 2];
                args[0] = like;
                args[1] = like;
                if (extra > 0) {
                    System.arraycopy(selectionArgs, 0, args, 2, extra);
                }
                try {
                    c = db.rawQuery(sql, args);
                } catch (IllegalStateException ex) {
                    Log.e(TAG, "got exception: " + ex.toString());
                }
                break;

            default:
                throw new IllegalArgumentException("Unknown URI " + uri);
        }
        // 为结果游标注册内容观察通知 URI，底层数据变化时可自动通知 UI 刷新
        if (c != null) {
            c.setNotificationUri(getContext().getContentResolver(), uri);
        }
        return c;
    }

    @Override
    /**
     * 向 note 表或 data 表插入新记录，并触发对应的 ContentResolver 数据变更通知。
     *
     * @param uri    插入目标表 URI（仅支持 URI_NOTE 和 URI_DATA）
     * @param values 待插入的字段键值对集合
     * @return 包含新插入行主键 ID 的完整记录 URI
     */
    public Uri insert(Uri uri, ContentValues values) {
        SQLiteDatabase db = mHelper.getWritableDatabase();
        long dataId = 0, noteId = 0, insertedId = 0;
        switch (mMatcher.match(uri)) {
            case URI_NOTE:
                insertedId = noteId = db.insert(TABLE.NOTE, null, values);
                break;
            case URI_DATA:
                if (values.containsKey(DataColumns.NOTE_ID)) {
                    noteId = values.getAsLong(DataColumns.NOTE_ID);
                } else {
                    Log.d(TAG, "Wrong data format without note id:" + values.toString());
                }
                insertedId = dataId = db.insert(TABLE.DATA, null, values);
                break;
            case URI_HISTORY:
                insertedId = db.insert(TABLE.HISTORY, null, values);
                Long historyNoteId = values.getAsLong(HistoryColumns.NOTE_ID);
                noteId = historyNoteId == null ? 0 : historyNoteId.longValue();
                // 写入新版本后立即裁剪：先按便签淘汰超限的旧版本，再清理全局过期版本
                trimHistory(db, noteId);
                break;
            default:
                throw new IllegalArgumentException("Unknown URI " + uri);
        }
        // Notify the note uri
        // 通知监听该 note 记录 URI 的观察者数据已发生变更
        if (noteId > 0) {
            getContext().getContentResolver().notifyChange(
                    ContentUris.withAppendedId(Notes.CONTENT_NOTE_URI, noteId), null);
        }

        // Notify the data uri
        // 通知监听该 data 记录 URI 的观察者数据已发生变更
        if (dataId > 0) {
            getContext().getContentResolver().notifyChange(
                    ContentUris.withAppendedId(Notes.CONTENT_DATA_URI, dataId), null);
        }

        // Notify the history uri
        // 通知监听历史版本 URI 的观察者，历史列表与版本数已发生变化
        if (insertedId > 0 && mMatcher.match(uri) == URI_HISTORY) {
            getContext().getContentResolver().notifyChange(Notes.CONTENT_HISTORY_URI, null);
        }

        return ContentUris.withAppendedId(uri, insertedId);
    }

    /**
     * 按保留策略裁剪历史版本：删除指定便签超出上限的最旧版本，并清理超出保留天数的全局过期版本。
     * 保留条数上限与保留天数统一由 {@link HistoryPolicy} 提供，避免规则散落在多处。
     *
     * @param db     可写的 SQLiteDatabase 实例
     * @param noteId 刚写入历史版本的便签 ID（<=0 表示无需按便签裁剪）
     */
    private void trimHistory(SQLiteDatabase db, long noteId) {
        if (noteId > 0) {
            int excess = HistoryPolicy.excessCount(
                    countHistory(db, noteId), HistoryPolicy.MAX_VERSIONS_PER_NOTE);
            if (excess > 0) {
                // 先按归档时间升序取出最旧的 excess 条记录 ID，再按 ID 批量删除
                Cursor oldest = db.query(TABLE.HISTORY,
                        new String[] { HistoryColumns.ID },
                        HistoryColumns.NOTE_ID + "=?",
                        new String[] { String.valueOf(noteId) },
                        null, null,
                        HistoryColumns.SAVED_DATE + " ASC," + HistoryColumns.ID + " ASC");
                int deleted = 0;
                if (oldest != null) {
                    try {
                        while (oldest.moveToNext() && deleted < excess) {
                            db.delete(TABLE.HISTORY, HistoryColumns.ID + "=?",
                                    new String[] { String.valueOf(oldest.getLong(0)) });
                            deleted++;
                        }
                    } finally {
                        oldest.close();
                    }
                }
            }
        }
        // 清理超过保留期的历史版本，控制数据库体积
        long boundary = HistoryPolicy.retentionBoundary(System.currentTimeMillis(),
                HistoryPolicy.RETENTION_DAYS);
        db.delete(TABLE.HISTORY, HistoryColumns.SAVED_DATE + "< CAST(? AS INTEGER)",
                new String[] { String.valueOf(boundary) });
    }

    /**
     * 统计指定便签已存在的历史版本条数。
     *
     * @param db     可读的 SQLiteDatabase 实例
     * @param noteId 便签 ID
     * @return 历史版本条数
     */
    private int countHistory(SQLiteDatabase db, long noteId) {
        Cursor cursor = db.query(TABLE.HISTORY, new String[] { HistoryColumns.ID },
                HistoryColumns.NOTE_ID + "=?",
                new String[] { String.valueOf(noteId) }, null, null, null);
        int count = 0;
        if (cursor != null) {
            try {
                count = cursor.getCount();
            } finally {
                cursor.close();
            }
        }
        return count;
    }

    @Override
    /**
     * 根据 URI 和条件删除 note 表或 data 表记录，内置保护机制防止系统文件夹（ID<=0）被误删。
     *
     * @param uri           删除目标 URI
     * @param selection     WHERE 过滤条件
     * @param selectionArgs WHERE 参数数组
     * @return 实际被删除的数据库记录行数
     */
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        int count = 0;
        String id = null;
        SQLiteDatabase db = mHelper.getWritableDatabase();
        boolean deleteData = false;
        switch (mMatcher.match(uri)) {
            case URI_NOTE:
                // 强制附加 _id > 0 条件，防止批量删除时误删根目录或系统文件夹
                selection = "(" + selection + ") AND " + NoteColumns.ID + ">0 ";
                count = db.delete(TABLE.NOTE, selection, selectionArgs);
                break;
            case URI_NOTE_ITEM:
                id = uri.getPathSegments().get(1);
                /**
                 * ID that smaller than 0 is system folder which is not allowed to
                 * trash
                 */
                long noteId = Long.valueOf(id);
                // 单条删除时若 ID <= 0，说明是系统内置文件夹，直接跳过不允许删除
                if (noteId <= 0) {
                    break;
                }
                count = db.delete(TABLE.NOTE,
                        NoteColumns.ID + "=" + id + parseSelection(selection), selectionArgs);
                break;
            case URI_HISTORY:
                // 清空某条便签的历史版本，selection 通常为 note_id=?，由调用方保证不越界
                count = db.delete(TABLE.HISTORY, selection, selectionArgs);
                break;
            case URI_HISTORY_ITEM:
                id = uri.getPathSegments().get(1);
                count = db.delete(TABLE.HISTORY,
                        Notes.HistoryColumns.ID + "=" + id + parseSelection(selection),
                        selectionArgs);
                break;
            case URI_DATA:
                count = db.delete(TABLE.DATA, selection, selectionArgs);
                deleteData = true;
                break;
            case URI_DATA_ITEM:
                id = uri.getPathSegments().get(1);
                count = db.delete(TABLE.DATA,
                        DataColumns.ID + "=" + id + parseSelection(selection), selectionArgs);
                deleteData = true;
                break;
            default:
                throw new IllegalArgumentException("Unknown URI " + uri);
        }
        // 若有记录被删除，通知对应 URI（删除 data 时同步通知 note URI 刷新列表摘要）
        if (count > 0) {
            if (deleteData) {
                getContext().getContentResolver().notifyChange(Notes.CONTENT_NOTE_URI, null);
            }
            getContext().getContentResolver().notifyChange(uri, null);
        }
        return count;
    }

    @Override
    /**
     * 根据 URI 和条件更新 note 表或 data 表记录；更新 note 表前会自动递增其 version 版本号。
     *
     * @param uri           更新目标 URI
     * @param values        待更新的字段键值对
     * @param selection     WHERE 过滤条件
     * @param selectionArgs WHERE 参数数组
     * @return 实际受影响的数据库记录行数
     */
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        int count = 0;
        String id = null;
        SQLiteDatabase db = mHelper.getWritableDatabase();
        boolean updateData = false;
        switch (mMatcher.match(uri)) {
            case URI_NOTE:
                increaseNoteVersion(-1, selection, selectionArgs);
                count = db.update(TABLE.NOTE, values, selection, selectionArgs);
                break;
            case URI_NOTE_ITEM:
                id = uri.getPathSegments().get(1);
                increaseNoteVersion(Long.valueOf(id), selection, selectionArgs);
                count = db.update(TABLE.NOTE, values, NoteColumns.ID + "=" + id
                        + parseSelection(selection), selectionArgs);
                break;
            case URI_DATA:
                count = db.update(TABLE.DATA, values, selection, selectionArgs);
                updateData = true;
                break;
            case URI_DATA_ITEM:
                id = uri.getPathSegments().get(1);
                count = db.update(TABLE.DATA, values, DataColumns.ID + "=" + id
                        + parseSelection(selection), selectionArgs);
                updateData = true;
                break;
            default:
                throw new IllegalArgumentException("Unknown URI " + uri);
        }

        if (count > 0) {
            if (updateData) {
                getContext().getContentResolver().notifyChange(Notes.CONTENT_NOTE_URI, null);
            }
            getContext().getContentResolver().notifyChange(uri, null);
        }
        return count;
    }

    /**
     * 辅助拼接附加 WHERE 子句：若 selection 非空则包装为 " AND (selection)"，否则返回空串。
     *
     * @param selection 原始过滤条件字符串
     * @return 拼接后的 SQL 条件片段
     */
    private String parseSelection(String selection) {
        return (!TextUtils.isEmpty(selection) ? " AND (" + selection + ')' : "");
    }

    /**
     * 将满足指定 ID 及过滤条件的 note 表记录的 version 版本号自增 1。
     * <p>
     * 代码质量重构（对应质量分析报告人工走查缺陷 4）：原实现以字符串拼接 SQL，
     * 并用 {@code replaceFirst("\\?", args)} 把过滤参数原文手工替换进语句，存在 SQL 注入
     * 隐患且参数值含 {@code $}、{@code \} 等正则特殊字符时会出错；现改用
     * {@link VersionSqlBuilder} 生成仅含 {@code ?} 占位符的参数化语句，
     * 参数经 {@code execSQL(sql, bindArgs)} 交由数据库安全绑定。
     *
     * @param id            目标便签 ID（传入 <=0 表示按 selection 批量递增）
     * @param selection     附加过滤条件
     * @param selectionArgs 过滤条件占位参数数组
     */
    private void increaseNoteVersion(long id, String selection, String[] selectionArgs) {
        VersionSqlBuilder builder = VersionSqlBuilder.buildVersionIncrease(
                TABLE.NOTE, NoteColumns.VERSION, NoteColumns.ID, id, selection, selectionArgs);
        mHelper.getWritableDatabase().execSQL(builder.sql(), builder.args());
    }

    @Override
    /**
     * 返回指定 URI 对应的 MIME 类型（当前未实现，默认返回 null）。
     *
     * @param uri 待查询的 URI
     * @return MIME 类型字符串
     */
    public String getType(Uri uri) {
        // TODO Auto-generated method stub
        return null;
    }

}
