/*
 * 本次维护新增：BackupCodec / MiniJson 的纯 JVM 单元测试。
 * 覆盖正常往返、可选字段缺省、版本兼容、脏数据容错、特殊字符转义等关键路径。
 */

package net.micode.notes.tool;

import org.junit.Test;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class BackupCodecTest {

    private static BackupCodec.Document sampleDocument() {
        BackupCodec.Document document = new BackupCodec.Document();
        document.exportedAt = 1796544000000L;

        BackupCodec.Folder folder = new BackupCodec.Folder();
        folder.name = "工作";
        folder.createdAt = 1796000000000L;
        document.folders.add(folder);

        BackupCodec.NoteItem first = new BackupCodec.NoteItem();
        first.folder = "工作";
        first.content = "周报要点\n1. 完成备份模块\n2. 补单元测试";
        first.snippet = "周报要点";
        first.createdAt = 1796000000000L;
        first.modifiedAt = 1796500000000L;
        first.pinned = true;
        first.tag = "重要";
        document.notes.add(first);

        BackupCodec.NoteItem second = new BackupCodec.NoteItem();
        second.content = "根目录下的普通便签";
        second.createdAt = 1796100000000L;
        second.modifiedAt = 1796100000000L;
        second.favorite = true;
        document.notes.add(second);
        return document;
    }

    @Test
    public void roundTripKeepsAllFields() {
        BackupCodec.Document original = sampleDocument();
        BackupCodec.Document decoded = BackupCodec.decode(BackupCodec.encode(original));

        assertEquals(BackupCodec.SCHEMA_VERSION, decoded.schemaVersion);
        assertEquals(original.exportedAt, decoded.exportedAt);
        assertEquals(1, decoded.folderCount());
        assertEquals("工作", decoded.folders.get(0).name);
        assertEquals(2, decoded.noteCount());

        BackupCodec.NoteItem first = decoded.notes.get(0);
        assertEquals("工作", first.folder);
        assertTrue(first.pinned);
        assertEquals("重要", first.tag);
        assertEquals(original.notes.get(0).content, first.content);
        assertEquals(1796500000000L, first.modifiedAt);

        BackupCodec.NoteItem second = decoded.notes.get(1);
        assertEquals("", second.folder);
        assertTrue(second.favorite);
        assertFalse(second.pinned);
    }

    @Test
    public void encodeOmitsEmptyOptionalFields() {
        BackupCodec.NoteItem note = new BackupCodec.NoteItem();
        note.content = "只有正文";
        BackupCodec.Document document = new BackupCodec.Document();
        document.notes.add(note);

        String json = BackupCodec.encode(document);
        assertFalse(json.contains("\"tag\""));
        assertFalse(json.contains("\"folder\""));
        assertFalse(json.contains("\"pinned\""));
        assertFalse(json.contains("\"password\""));
    }

    @Test
    public void decodeFillsDefaultsForMissingOptionalFields() {
        String json = "{\"schemaVersion\":1,\"notes\":[{\"content\":\"内容\"}]}";
        BackupCodec.Document document = BackupCodec.decode(json);

        assertEquals(1, document.noteCount());
        BackupCodec.NoteItem note = document.notes.get(0);
        assertEquals("", note.folder);
        assertEquals("", note.tag);
        assertEquals("", note.password);
        assertEquals(0L, note.createdAt);
        assertFalse(note.pinned);
        assertFalse(note.favorite);
        assertEquals("内容", note.snippet);
    }

    @Test
    public void decodeRejectsMissingSchemaVersion() {
        assertDecodeFails("{\"notes\":[]}", "schemaVersion");
    }

    @Test
    public void decodeRejectsFutureSchemaVersion() {
        assertDecodeFails("{\"schemaVersion\":99,\"notes\":[]}", "版本");
    }

    @Test
    public void decodeRejectsMalformedJson() {
        assertDecodeFails("{\"schemaVersion\":1,\"notes\":[}", "JSON");
    }

    @Test
    public void decodeRejectsNonObjectRoot() {
        assertDecodeFails("[1,2,3]", "根节点");
    }

    @Test
    public void decodeRejectsNonObjectNote() {
        assertDecodeFails("{\"schemaVersion\":1,\"notes\":[\"裸字符串\"]}", "第 1 条便签");
    }

    @Test
    public void decodeRejectsEmptyText() {
        assertDecodeFails("   ", "为空");
    }

    @Test
    public void handlesUnicodeEmojiAndEscapes() {
        BackupCodec.Document document = new BackupCodec.Document();
        BackupCodec.NoteItem note = new BackupCodec.NoteItem();
        note.content = "引号\"与反斜杠\\以及换行\n制表符\t表情😀";
        document.notes.add(note);

        BackupCodec.Document decoded = BackupCodec.decode(BackupCodec.encode(document));
        assertEquals(note.content, decoded.notes.get(0).content);
    }

    @Test
    public void maskedBackupDropsPasswordPlaceholder() {
        String json = "{\"schemaVersion\":1,\"masked\":true,\"notes\":["
                + "{\"content\":\"加密便签\",\"password\":\"" + BackupCodec.PASSWORD_MASK + "\"}]}";
        BackupCodec.Document document = BackupCodec.decode(json);

        BackupCodec.NoteItem note = document.notes.get(0);
        assertTrue(note.maskedPassword);
        assertEquals("", note.password);
    }

    @Test
    public void deduplicatesFoldersWithSameName() {
        String json = "{\"schemaVersion\":1,\"folders\":[{\"name\":\"工作\"},{\"name\":\"工作\"}],"
                + "\"notes\":[]}";
        assertEquals(1, BackupCodec.decode(json).folderCount());
    }

    @Test
    public void skipsFolderWithoutName() {
        String json = "{\"schemaVersion\":1,\"folders\":[{\"name\":\"  \"},{\"name\":\"生活\"}],"
                + "\"notes\":[]}";
        BackupCodec.Document document = BackupCodec.decode(json);
        assertEquals(1, document.folderCount());
        assertEquals("生活", document.folders.get(0).name);
    }

    @Test
    public void firstLineTruncatesLongText() {
        assertEquals("abc", BackupCodec.firstLine("abc\ndef", 10));
        assertEquals("", BackupCodec.firstLine("", 10));
        String longLine = BackupCodec.firstLine("0123456789ABCDEF", 5);
        assertEquals("01234...", longLine);
    }

    @Test
    public void emptyDocumentRoundTrip() {
        BackupCodec.Document document = new BackupCodec.Document();
        BackupCodec.Document decoded = BackupCodec.decode(BackupCodec.encode(document));
        assertTrue(decoded.isEmpty());
    }

    @Test
    public void miniJsonParsesNestedStructures() {
        Object value = MiniJson.parse("{\"a\":[1,2,{\"b\":true}],\"c\":null,\"d\":-3.5}");
        assertTrue(value instanceof Map);

        Map<?, ?> map = (Map<?, ?>) value;
        List<?> list = (List<?>) map.get("a");
        assertEquals(3, list.size());
        assertEquals(Long.valueOf(1), list.get(0));
        assertEquals(Boolean.TRUE, ((Map<?, ?>) list.get(2)).get("b"));
        assertTrue(map.containsKey("c"));
        assertEquals(Double.valueOf(-3.5), map.get("d"));
    }

    @Test
    public void miniJsonRejectsTrailingGarbage() {
        try {
            MiniJson.parse("{}x");
            fail("多余的尾部内容应被拒绝");
        } catch (MiniJson.ParseException expected) {
            assertNotNull(expected.getMessage());
        }
    }

    private static void assertDecodeFails(String json, String expectedKeyword) {
        try {
            BackupCodec.decode(json);
            fail("期望抛出 BackupException：" + json);
        } catch (BackupCodec.BackupException e) {
            assertTrue("异常信息应包含关键词 " + expectedKeyword + "，实际：" + e.getMessage(),
                    e.getMessage() != null && e.getMessage().contains(expectedKeyword));
        }
    }
}