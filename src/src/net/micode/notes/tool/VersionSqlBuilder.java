package net.micode.notes.tool;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 本次维护新增：便签版本号自增 SQL 构建器（纯逻辑工具类，不依赖 Android 运行环境，便于单元测试）。
 * <p>
 * 重构自 {@code NotesProvider.increaseNoteVersion}：原实现先以字符串拼接生成 SQL，
 * 再通过 {@code String.replaceFirst("\\?", args)} 把过滤条件中的 {@code ?} 占位符手工替换为
 * 参数原文，存在两类隐患：
 * <ol>
 * <li>参数值未经转义直接拼入 SQL，属于潜在的 SQL 注入风险（质量分析报告人工走查缺陷 4）；</li>
 * <li>{@code replaceFirst} 的替换串把 {@code $} 与 {@code \} 当作正则特殊字符，
 * 参数值一旦包含这些字符便会抛出异常或产生错误的 SQL。</li>
 * </ol>
 * 本类改为生成"仅含 {@code ?} 占位符"的参数化 SQL 与与之等长的绑定参数数组，
 * 由调用方通过 {@code SQLiteDatabase.execSQL(sql, bindArgs)} 交给数据库驱动安全绑定，
 * 从根本上消除上述隐患。
 */
public final class VersionSqlBuilder {

    /** 构建完成的参数化 SQL 语句，仅以 ? 作为占位符，不含任何参数原文 */
    private final String mSql;

    /** 与 mSql 中占位符一一对应的绑定参数数组 */
    private final String[] mBindArgs;

    private VersionSqlBuilder(String sql, String[] bindArgs) {
        mSql = sql;
        mBindArgs = bindArgs;
    }

    /**
     * 构建"指定表版本号字段自增 1"的参数化 SQL 与绑定参数。
     * 过滤条件的拼接规则与原实现保持一致：
     * 仅传 id 时按主键过滤；仅传 selection 时按过滤条件过滤；
     * 两者同时传入时先按主键再以 AND 连接过滤条件。
     *
     * @param table          目标表名（如 NotesProvider 中的 note 表）
     * @param versionColumn  版本号列名（如 version）
     * @param idColumn       主键列名（如 _id）
     * @param id             目标记录主键，<= 0 表示不按主键过滤（配合 selection 批量更新）
     * @param selection      附加过滤条件，可含 ? 占位符；为 null 或空串表示无附加条件
     * @param selectionArgs  与 selection 中占位符对应的参数数组
     * @return 携带参数化 SQL 与绑定参数的构建器实例
     * @throws IllegalArgumentException 当 selection 中占位符数量与 selectionArgs 长度不匹配时
     */
    public static VersionSqlBuilder buildVersionIncrease(String table, String versionColumn,
            String idColumn, long id, String selection, String[] selectionArgs) {
        StringBuilder sql = new StringBuilder(120);
        List<String> bindArgs = new ArrayList<String>();

        sql.append("UPDATE ").append(table)
                .append(" SET ").append(versionColumn)
                .append('=').append(versionColumn).append("+1");

        boolean hasId = id > 0;
        // 与原实现中 TextUtils.isEmpty 的判定语义一致：null 或长度为 0 均视为无附加条件
        boolean hasSelection = selection != null && selection.length() > 0;

        if (hasId || hasSelection) {
            sql.append(" WHERE ");
        }
        if (hasId) {
            sql.append(idColumn).append("=?");
            bindArgs.add(String.valueOf(id));
        }
        if (hasSelection) {
            if (selectionArgs == null) {
                selectionArgs = new String[0];
            }
            int placeholders = countPlaceholders(selection);
            if (placeholders != selectionArgs.length) {
                throw new IllegalArgumentException(
                        "selection 中的占位符数量(" + placeholders + ")与 selectionArgs 长度("
                                + selectionArgs.length + ")不匹配: " + selection);
            }
            // 与原 parseSelection 拼接规则一致：已有主键条件时以 AND (selection) 连接
            if (hasId) {
                sql.append(" AND (").append(selection).append(')');
            } else {
                sql.append(selection);
            }
            bindArgs.addAll(Arrays.asList(selectionArgs));
        }

        return new VersionSqlBuilder(sql.toString(), bindArgs.toArray(new String[0]));
    }

    /**
     * 统计过滤条件中 ? 占位符的数量。
     *
     * @param selection 含占位符的过滤条件
     * @return 占位符个数
     */
    static int countPlaceholders(String selection) {
        int count = 0;
        for (int i = 0; i < selection.length(); i++) {
            if (selection.charAt(i) == '?') {
                count++;
            }
        }
        return count;
    }

    /**
     * 获取构建完成的参数化 SQL 语句。
     *
     * @return 仅含 ? 占位符的 SQL 字符串
     */
    public String sql() {
        return mSql;
    }

    /**
     * 获取与 SQL 中占位符一一对应的绑定参数数组。
     *
     * @return 绑定参数数组，长度恒等于占位符个数
     */
    public String[] args() {
        return mBindArgs.clone();
    }
}
