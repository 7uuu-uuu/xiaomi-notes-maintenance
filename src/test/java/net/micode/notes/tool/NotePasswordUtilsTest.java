package net.micode.notes.tool;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 本次维护新增：便签密码锁工具 {@link NotePasswordUtils} 的本地单元测试。
 * 覆盖摘要算法正确性（对照标准向量）、校验通过/拒绝、空值与未设置密码等边界。
 */
public class NotePasswordUtilsTest {

    @Test
    public void hash_matchesSha256StandardVector() {
        // "123" 的 SHA-256 标准摘要值
        assertEquals("a665a45920422f9d417e4867efdc4fb8a04a1f3fff1fa07e998e86f7f7a27ae3",
                NotePasswordUtils.hash("123"));
    }

    @Test
    public void hash_isDeterministicAndCaseSafe() {
        assertEquals(NotePasswordUtils.hash("abc"), NotePasswordUtils.hash("abc"));
        // 大小写不同的密码必须产生不同摘要
        assertFalse(NotePasswordUtils.hash("abc").equals(NotePasswordUtils.hash("Abc")));
    }

    @Test
    public void hash_nullTreatedAsEmpty() {
        assertEquals(NotePasswordUtils.hash(null), NotePasswordUtils.hash(""));
        // 空串的 SHA-256 标准摘要值
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                NotePasswordUtils.hash(""));
    }

    @Test
    public void verify_acceptsCorrectPassword() {
        String stored = NotePasswordUtils.hash("woshimima");
        assertTrue(NotePasswordUtils.verify("woshimima", stored));
    }

    @Test
    public void verify_rejectsWrongPassword() {
        String stored = NotePasswordUtils.hash("woshimima");
        assertFalse(NotePasswordUtils.verify("wrong", stored));
        assertFalse(NotePasswordUtils.verify("", stored));
        assertFalse(NotePasswordUtils.verify(null, stored));
    }

    @Test
    public void verify_rejectsWhenNoteHasNoPassword() {
        // 未设置密码的便签（摘要为空串）不能被任何输入"解锁"
        assertFalse(NotePasswordUtils.verify("123", ""));
        assertFalse(NotePasswordUtils.verify("123", null));
    }
}
