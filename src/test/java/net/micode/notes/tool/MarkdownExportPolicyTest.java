package net.micode.notes.tool;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 本次维护新增 Markdown 导出逻辑的本地单元测试。
 *
 * <p>全部基于纯 Java，不依赖 Android 资源，所以文案标签用英文占位即可——
 * 真正上线时的文案由 strings.xml 传入。</p>
 */
public class MarkdownExportPolicyTest {

    private static final String DOC_TITLE = "Notes";
    private static final String ROOT_SECTION = "Uncategorized";
    private static final String FOLDER_PREFIX = "Folder: ";
    private static final String PINNED = "Pinned";
    private static final String META = "2 notes · exported at 2026-12-08 10:00";

    private MarkdownExportPolicy.Entry entry(String folder, String snippet, String content,
            long modifiedAt, boolean pinned, String tag) {
        MarkdownExportPolicy.Entry e = new MarkdownExportPolicy.Entry();
        e.folderName = folder;
        e.snippet = snippet;
        e.content = content;
        e.modifiedAt = modifiedAt;
        e.pinned = pinned;
        e.tag = tag;
        return e;
    }

    private List<MarkdownExportPolicy.Entry> twoEntries() {
        List<MarkdownExportPolicy.Entry> entries = new ArrayList<MarkdownExportPolicy.Entry>();
        entries.add(entry("工作", "会议纪要", "会议纪要\n第一点\n第二点", 1796695200000L, true, "工作"));
        entries.add(entry(null, "周末", "周末洗外套", 1796608800000L, false, null));
        return entries;
    }

    @Test
    public void build_hasDocumentTitleAndMetaLine() {
        String md = MarkdownExportPolicy.build(DOC_TITLE, ROOT_SECTION, FOLDER_PREFIX, PINNED,
                META, twoEntries());
        assertTrue(md.startsWith("# Notes\n"));
        assertTrue("导出行应作为引用块", md.contains("> " + META));
    }

    @Test
    public void build_groupsFolderNotesBeforeRootNotes() {
        String md = MarkdownExportPolicy.build(DOC_TITLE, ROOT_SECTION, FOLDER_PREFIX, PINNED,
                META, twoEntries());
        int folderIndex = md.indexOf("## Folder: 工作");
        int rootIndex = md.indexOf("## Uncategorized");
        assertTrue("文件夹分节应存在", folderIndex >= 0);
        assertTrue("根目录便签应有兜底分节", rootIndex >= 0);
        assertTrue("根目录分节排在文件夹之后", rootIndex > folderIndex);
    }

    @Test
    public void build_singleRootNoteHasNoRedundantSection() {
        List<MarkdownExportPolicy.Entry> entries = new ArrayList<MarkdownExportPolicy.Entry>();
        entries.add(entry(null, "周末", "周末洗外套", 1796608800000L, false, null));
        String md = MarkdownExportPolicy.build(DOC_TITLE, ROOT_SECTION, FOLDER_PREFIX, PINNED,
                META, entries);
        assertFalse("只有根目录便签时不需要多余的分节标题", md.contains("## Uncategorized"));
        assertTrue(md.contains("### 周末洗外套"));
    }

    @Test
    public void noteTitle_usesFirstNonEmptyLine() {
        MarkdownExportPolicy.Entry e = entry(null, "摘自 snippet", "\n\n  第一行标题\n正文", 0L,
                false, null);
        assertEquals("第一行标题", MarkdownExportPolicy.noteTitle(e));
    }

    @Test
    public void noteTitle_fallsBackToSnippetWhenContentBlank() {
        MarkdownExportPolicy.Entry e = entry(null, "只有摘要", "   \n  ", 0L, false, null);
        assertEquals("只有摘要", MarkdownExportPolicy.noteTitle(e));
    }

    @Test
    public void noteTitle_stripsLeadingHashesToKeepStructure() {
        MarkdownExportPolicy.Entry e = entry(null, "", "### 看起来像标题", 0L, false, null);
        assertEquals("看起来像标题", MarkdownExportPolicy.noteTitle(e));
    }

    @Test
    public void noteTitle_truncatesTooLongTitle() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 80; i++) {
            sb.append('长');
        }
        MarkdownExportPolicy.Entry e = entry(null, "", sb.toString(), 0L, false, null);
        String title = MarkdownExportPolicy.noteTitle(e);
        assertTrue("超长标题需要截断", title.length() <= 49);
        assertTrue("截断后带省略号", title.endsWith("…"));
    }

    @Test
    public void noteTitle_neverEmpty() {
        MarkdownExportPolicy.Entry e = entry(null, "", null, 0L, false, null);
        assertEquals("Untitled", MarkdownExportPolicy.noteTitle(e));
    }

    @Test
    public void noteMeta_containsTimePinnedAndTag() {
        MarkdownExportPolicy.Entry e = entry(null, "", "x", 1796695200000L, true, "读书");
        String meta = MarkdownExportPolicy.noteMeta(e, PINNED);
        // 具体日期受运行环境时区影响，这里用实现导出的同一时间串做对照
        assertTrue(meta.contains(MarkdownExportPolicy.formatTime(1796695200000L)));
        assertTrue(meta.contains("Pinned"));
        assertTrue(meta.contains("#读书"));
        assertTrue("各项之间用中点分隔", meta.contains(" · "));
    }

    @Test
    public void formatTime_hasMinutePrecision() {
        String text = MarkdownExportPolicy.formatTime(1796695200000L);
        assertEquals("yyyy-MM-dd HH:mm", 16, text.length());
        assertTrue(text.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}"));
    }

    @Test
    public void noteMeta_skipsPinnedWhenLabelMissing() {
        MarkdownExportPolicy.Entry e = entry(null, "", "x", 1796695200000L, true, null);
        String meta = MarkdownExportPolicy.noteMeta(e, "");
        assertFalse("没有本地化文案时不能落下空项", meta.contains(" ·  · "));
        assertFalse(meta.trim().endsWith("·"));
    }

    @Test
    public void normalizeContent_keepsUserMarkdownSyntax() {
        String md = MarkdownExportPolicy.build(DOC_TITLE, ROOT_SECTION, FOLDER_PREFIX, PINNED,
                META, twoEntries());
        List<MarkdownExportPolicy.Entry> entries = new ArrayList<MarkdownExportPolicy.Entry>();
        entries.add(entry(null, "", "这是**粗体文字**测试", 0L, false, null));
        String out = MarkdownExportPolicy.build(DOC_TITLE, ROOT_SECTION, FOLDER_PREFIX, PINNED,
                META, entries);
        assertTrue("便签自身的 Markdown 语法应原样保留", out.contains("这是**粗体文字**测试"));
        assertTrue("每条便签之间用分隔线断开", md.contains("---"));
    }

    @Test
    public void normalizeContent_emptyBecomesPlaceholder() {
        assertEquals("_(empty)_", MarkdownExportPolicy.normalizeContent(""));
        assertEquals("_(empty)_", MarkdownExportPolicy.normalizeContent(null));
        assertEquals("a\nb", MarkdownExportPolicy.normalizeContent("a\r\nb\r\n"));
    }

    @Test
    public void escapeInline_flattensNewlines() {
        assertEquals("a b c", MarkdownExportPolicy.escapeInline("a\nb\r\nc"));
        assertEquals("", MarkdownExportPolicy.escapeInline(null));
    }

    @Test
    public void buildFileName_usesDateAndMarkdownExtension() {
        String name = MarkdownExportPolicy.buildFileName(1796695200000L);
        assertTrue("文件名应为 notes_yyyyMMdd.md，实际：" + name,
                name.matches("notes_\\d{8}\\.md"));
    }

    @Test
    public void countLines_countsNormalizedLines() {
        assertEquals(3, MarkdownExportPolicy.countLines("a\nb\nc"));
        assertEquals(0, MarkdownExportPolicy.countLines(null));
    }
}