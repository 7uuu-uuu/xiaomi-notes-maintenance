package net.micode.notes.tool;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 本次维护新增历史版本差异统计 {@link HistoryDiffPolicy} 的本地单元测试。
 * 覆盖空内容、完全相同、末尾换行、CRLF 归一化、行序无关与多行增删等场景，
 * 以及预览界面逐行着色所需的 {@link HistoryDiffPolicy#diffLines} 行为。
 */
public class HistoryDiffPolicyTest {

    @Test
    public void compare_bothEmpty_isIdentical() {
        HistoryDiffPolicy.Diff diff = HistoryDiffPolicy.compare(null, "");
        assertTrue(diff.isIdentical());
        assertEquals(0, diff.getAdded());
        assertEquals(0, diff.getRemoved());
    }

    @Test
    public void compare_sameContent_isIdentical() {
        HistoryDiffPolicy.Diff diff = HistoryDiffPolicy.compare("第一行\n第二行", "第一行\n第二行");
        assertTrue(diff.isIdentical());
    }

    @Test
    public void compare_onlyAddedLines() {
        HistoryDiffPolicy.Diff diff = HistoryDiffPolicy.compare("A", "A\nB\nC");
        assertEquals(2, diff.getAdded());
        assertEquals(0, diff.getRemoved());
        assertFalse(diff.isIdentical());
    }

    @Test
    public void compare_onlyRemovedLines() {
        HistoryDiffPolicy.Diff diff = HistoryDiffPolicy.compare("A\nB\nC", "A");
        assertEquals(0, diff.getAdded());
        assertEquals(2, diff.getRemoved());
    }

    @Test
    public void compare_replacedLine_countsOneAddOneRemove() {
        HistoryDiffPolicy.Diff diff = HistoryDiffPolicy.compare("旧内容", "新内容");
        assertEquals(1, diff.getAdded());
        assertEquals(1, diff.getRemoved());
    }

    @Test
    public void compare_crlfAndLfAreTreatedAsSameBreak() {
        HistoryDiffPolicy.Diff diff = HistoryDiffPolicy.compare("A\r\nB", "A\nB");
        assertTrue(diff.isIdentical());
    }

    @Test
    public void compare_duplicateLinesAreCountedByMultiplicity() {
        // 当前正文有 2 个 A，目标版本有 3 个 A：只多出 1 行，不能算成 3 行新增
        HistoryDiffPolicy.Diff diff = HistoryDiffPolicy.compare("A\nA", "A\nA\nA");
        assertEquals(1, diff.getAdded());
        assertEquals(0, diff.getRemoved());
    }

    @Test
    public void compare_trailingNewlineKeepsEmptyLine() {
        // 末尾换行会产生一个空行，两侧都有该空行时不算差异
        HistoryDiffPolicy.Diff diff = HistoryDiffPolicy.compare("A\n", "A\n");
        assertTrue(diff.isIdentical());
        // 只有一侧有末尾换行时，算作 1 行新增
        assertEquals(1, HistoryDiffPolicy.compare("A", "A\n").getAdded());
    }

    @Test
    public void compare_emptyCurrentAddsAllTargetLines() {
        HistoryDiffPolicy.Diff diff = HistoryDiffPolicy.compare("", "A\nB");
        assertEquals(2, diff.getAdded());
        assertEquals(0, diff.getRemoved());
    }

    @Test
    public void diffLines_identicalContentReturnsEmptyList() {
        List<String> lines = HistoryDiffPolicy.diffLines("同样内容", "同样内容", 0);
        assertTrue(lines.isEmpty());
    }

    @Test
    public void diffLines_removedThenAddedWithPrefixes() {
        // 当前正文比目标版本多一行，目标版本又比当前正文多一行
        List<String> lines = HistoryDiffPolicy.diffLines("保留\n当前独有", "保留\n版本独有", 0);
        assertEquals(2, lines.size());
        assertEquals(HistoryDiffPolicy.PREFIX_REMOVED + "当前独有", lines.get(0));
        assertEquals(HistoryDiffPolicy.PREFIX_ADDED + "版本独有", lines.get(1));
    }

    @Test
    public void diffLines_respectsMaxLines() {
        // 5 行全部被替换，限制 2 行时只返回前 2 行，界面据此提示剩余行数
        List<String> lines = HistoryDiffPolicy.diffLines("1\n2\n3\n4\n5", "a\nb\nc\nd\ne", 2);
        assertEquals(2, lines.size());
        assertTrue(lines.get(0).startsWith(HistoryDiffPolicy.PREFIX_REMOVED));
        assertTrue(lines.get(1).startsWith(HistoryDiffPolicy.PREFIX_REMOVED));
    }

    @Test
    public void diffLines_normalizesCrlf() {
        // 只有换行符不同时不应产生任何差异行
        assertTrue(HistoryDiffPolicy.diffLines("A\r\nB", "A\nB", 0).isEmpty());
    }

    @Test
    public void diffLines_addedLinesFollowTargetOrder() {
        List<String> lines = HistoryDiffPolicy.diffLines("头部", "头部\n第二\n第三", 0);
        assertEquals(2, lines.size());
        assertEquals(HistoryDiffPolicy.PREFIX_ADDED + "第二", lines.get(0));
        assertEquals(HistoryDiffPolicy.PREFIX_ADDED + "第三", lines.get(1));
    }
}