package net.micode.notes.tool;

import net.micode.notes.data.Notes;

import org.junit.Test;

import static org.junit.Assert.*;

/**
 * 本次维护新增收藏夹策略 {@link FavoritePolicy} 的本地单元测试。
 * 覆盖“普通便签 / 文件夹”“已收藏 / 未收藏”“是否位于回收站”三个维度的组合判定，
 * 以及收藏夹查询条件的 SQL 片段是否包含必要约束。
 */
public class FavoritePolicyTest {

    @Test
    public void favoritePlainNoteBelongsToFavorites() {
        assertTrue(FavoritePolicy.belongsToFavorites(Notes.TYPE_NOTE, 1, Notes.ID_ROOT_FOLDER));
        assertTrue(FavoritePolicy.belongsToFavorites(Notes.TYPE_NOTE, 1, 12L));
    }

    @Test
    public void notFavoritedNoteDoesNotBelongToFavorites() {
        assertFalse(FavoritePolicy.belongsToFavorites(Notes.TYPE_NOTE, 0, Notes.ID_ROOT_FOLDER));
    }

    @Test
    public void favoritedFolderDoesNotBelongToFavorites() {
        // 文件夹即便被标记收藏，也只是目录本身，不应出现在收藏夹里
        assertFalse(FavoritePolicy.belongsToFavorites(Notes.TYPE_FOLDER, 1, Notes.ID_ROOT_FOLDER));
        assertFalse(FavoritePolicy.belongsToFavorites(Notes.TYPE_SYSTEM, 1, Notes.ID_ROOT_FOLDER));
    }

    @Test
    public void favoritedNoteInTrashDoesNotBelongToFavorites() {
        assertFalse(FavoritePolicy.belongsToFavorites(Notes.TYPE_NOTE, 1, Notes.ID_TRASH_FOLER));
    }

    @Test
    public void selectionRequiresFavoriteNoteAndExcludesTrash() {
        String selection = FavoritePolicy.buildSelection();
        assertTrue(selection.contains("favorite=1"));
        assertTrue(selection.contains("type=" + Notes.TYPE_NOTE));
        assertTrue(selection.contains("parent_id<>" + Notes.ID_TRASH_FOLER));
        // 收藏夹必须跨目录聚合，不能出现 parent_id=? 之类的目录等值约束
        assertFalse(selection.contains("parent_id=?"));
    }
}
