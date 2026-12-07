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

package net.micode.notes.tool;

import net.micode.notes.data.Notes;
import net.micode.notes.data.Notes.NoteColumns;

/**
 * 收藏夹判定策略类（纯 Java 逻辑，不依赖 Android 框架，可直接做本地单元测试）。
 * <p>
 * 数据模型：收藏状态存在 note 表的 favorite 列（数据库 V8 新增，1 已收藏 / 0 未收藏），
 * 与置顶 pinned 列相互独立——取消置顶不会影响收藏，反之亦然。
 * <p>
 * 视图语义：收藏夹不是一个真实文件夹，而是把所有目录中“已收藏、且未进入回收站”的普通便签
 * 汇总到一个视图里展示，因此查询条件里不能出现 parent_id 的等值约束。
 */
public final class FavoritePolicy {

    // 工具类不允许实例化
    private FavoritePolicy() {
    }

    /**
     * 判断一条 note 表记录是否属于收藏夹。
     *
     * @param type     记录类型，取值见 {@link Notes#TYPE_NOTE} / {@link Notes#TYPE_FOLDER}
     * @param favorite 收藏标记，1 表示已收藏
     * @param parentId 记录所属目录 ID，回收站为 {@link Notes#ID_TRASH_FOLER}
     * @return 属于收藏夹返回 true
     */
    public static boolean belongsToFavorites(int type, int favorite, long parentId) {
        return type == Notes.TYPE_NOTE && favorite == 1 && parentId != Notes.ID_TRASH_FOLER;
    }

    /**
     * 构造收藏夹视图使用的 SQL 过滤条件：仅普通便签、仅已收藏、且不在回收站目录内。
     * 该条件不包含 parent_id 等值约束，因此天然跨文件夹聚合。
     *
     * @return 可直接传给 ContentResolver 查询的 selection 字符串
     */
    public static String buildSelection() {
        return "(" + NoteColumns.TYPE + "=" + Notes.TYPE_NOTE + ") AND "
                + NoteColumns.FAVORITE + "=1 AND "
                + NoteColumns.PARENT_ID + "<>" + Notes.ID_TRASH_FOLER;
    }
}
