package net.micode.notes.tool;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import org.junit.Test;

/**
 * 本次维护新增：便签版本号自增 SQL 构建器 {@link VersionSqlBuilder} 的本地单元测试。
 * 覆盖仅按主键更新、仅按条件批量更新、主键与条件组合更新、无条件全表更新、
 * 占位符数量校验以及特殊字符参数的安全绑定等场景。
 */
public class VersionSqlBuilderTest {
    private static final String TABLE = "note";
    private static final String VERSION_COLUMN = "version";
    private static final String ID_COLUMN = "_id";

    @Test
    public void byId_onlyPrimaryKeyPlaceholder() {
        VersionSqlBuilder builder = VersionSqlBuilder.buildVersionIncrease(
                TABLE, VERSION_COLUMN, ID_COLUMN, 25L, null, null);
        assertEquals("UPDATE note SET version=version+1 WHERE _id=?", builder.sql());
        assertArrayEquals(new String[] { "25" }, builder.args());
    }

    @Test
    public void byId_zeroIdIgnoresPrimaryKeyFilter() {
        // 原实现语义：id <= 0 时不按主键过滤
        VersionSqlBuilder builder = VersionSqlBuilder.buildVersionIncrease(
                TABLE, VERSION_COLUMN, ID_COLUMN, -1L, null, null);
        assertEquals("UPDATE note SET version=version+1", builder.sql());
        assertEquals(0, builder.args().length);
    }

    @Test
    public void bySelection_bindsArgsInsteadOfConcatenation() {
        VersionSqlBuilder builder = VersionSqlBuilder.buildVersionIncrease(
                TABLE, VERSION_COLUMN, ID_COLUMN, -1L,
                "parent_id=? AND type=?", new String[] { "1", "vnd.android.cursor.item/note" });
        assertEquals("UPDATE note SET version=version+1 WHERE parent_id=? AND type=?",
                builder.sql());
        assertArrayEquals(new String[] { "1", "vnd.android.cursor.item/note" }, builder.args());
    }

    @Test
    public void byIdAndSelection_combinesWithAnd() {
        // 与原 parseSelection 拼接规则一致：主键条件后以 AND (selection) 连接
        VersionSqlBuilder builder = VersionSqlBuilder.buildVersionIncrease(
                TABLE, VERSION_COLUMN, ID_COLUMN, 7L,
                "widget_id=?", new String[] { "3" });
        assertEquals("UPDATE note SET version=version+1 WHERE _id=? AND (widget_id=?)",
                builder.sql());
        assertArrayEquals(new String[] { "7", "3" }, builder.args());
    }

    @Test
    public void specialRegexChars_areBoundSafely() {
        // 原实现用 replaceFirst 把参数原文拼进 SQL，$ 与 \ 属于正则特殊字符会直接抛异常或拼出错误 SQL；
        // 参数化绑定后应原样进入参数数组，且 SQL 保持仅含占位符
        String danger = "a$b\\c";
        VersionSqlBuilder builder = VersionSqlBuilder.buildVersionIncrease(
                TABLE, VERSION_COLUMN, ID_COLUMN, -1L, "snippet=?", new String[] { danger });
        assertEquals("UPDATE note SET version=version+1 WHERE snippet=?", builder.sql());
        assertArrayEquals(new String[] { danger }, builder.args());
    }

    @Test
    public void placeholderCountMismatch_failsFast() {
        try {
            VersionSqlBuilder.buildVersionIncrease(
                    TABLE, VERSION_COLUMN, ID_COLUMN, -1L, "parent_id=? AND type=?",
                    new String[] { "1" });
            fail("占位符数量与参数长度不匹配时应抛出 IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // 快速失败，避免生成错误的 SQL
        }
    }

    @Test
    public void nullSelectionArgs_treatedAsNoArgs() {
        // selection 不含占位符时允许 selectionArgs 为 null
        VersionSqlBuilder builder = VersionSqlBuilder.buildVersionIncrease(
                TABLE, VERSION_COLUMN, ID_COLUMN, -1L, "type=note", null);
        assertEquals("UPDATE note SET version=version+1 WHERE type=note", builder.sql());
        assertEquals(0, builder.args().length);
    }

    @Test
    public void countPlaceholders_countsAllQuestionMarks() {
        assertEquals(0, VersionSqlBuilder.countPlaceholders("parent_id=1"));
        assertEquals(2, VersionSqlBuilder.countPlaceholders("a=? AND b=?"));
        assertEquals(1, VersionSqlBuilder.countPlaceholders("a = ?"));
    }
}
