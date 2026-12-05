package net.micode.notes.gtask.data;

/**
 * 本次维护新增：Google Task 云同步动作决策策略（纯逻辑类，不依赖 Android 运行环境，便于单元测试）。
 * <p>
 * 重构自 {@code Node} 中的同步动作常量与 {@code TaskList.getSyncAction} 的分支决策：
 * 原实现的冲突处理分支中 if 与 else 均返回 SYNC_ACTION_UPDATE_REMOTE（质量分析报告人工走查
 * 缺陷 2），条件判断形同虚设、冲突策略被掩盖。现将"本地记录与云端任务的同步决策"提取为
 * 本类的纯函数 {@link #decide}，以明确的入参描述双端状态，并在注释中固化文件夹级冲突的
 * 处理策略（以本地修改为准推送云端，行为与原实现完全一致），便于阅读与回归测试。
 * <p>
 * 同步动作常量也统一收归本类定义，{@link Node} 中的同名常量改为引用本类，
 * 保持对 {@code Task}/{@code TaskList}/{@code GTaskManager} 等既有调用方完全兼容。
 */
public final class SyncActionPolicy {

    // 同步动作常量：本地与云端均无变化，无需同步
    public static final int ACTION_NONE = 0;

    // 同步动作常量：本地新增节点，需在云端创建对应节点
    public static final int ACTION_ADD_REMOTE = 1;

    // 同步动作常量：云端新增节点，需在本地数据库插入记录
    public static final int ACTION_ADD_LOCAL = 2;

    // 同步动作常量：本地已删除节点，需同步删除云端节点
    public static final int ACTION_DEL_REMOTE = 3;

    // 同步动作常量：云端已删除节点，需同步删除本地记录
    public static final int ACTION_DEL_LOCAL = 4;

    // 同步动作常量：仅本地有修改，需将本地内容推送更新至云端
    public static final int ACTION_UPDATE_REMOTE = 5;

    // 同步动作常量：仅云端有修改，需将云端内容拉取覆盖至本地
    public static final int ACTION_UPDATE_LOCAL = 6;

    // 同步动作常量：本地与云端同时发生修改，产生双向更新冲突
    public static final int ACTION_UPDATE_CONFLICT = 7;

    // 同步动作常量：同步校验异常或发生错误
    public static final int ACTION_ERROR = 8;

    private SyncActionPolicy() {
    }

    /**
     * 依据本地记录与云端节点的状态判定下一步同步动作（与原 TaskList.getSyncAction 行为一致）。
     * <p>
     * 决策表：
     * <ul>
     * <li>本地无修改且 sync_id 等于云端最后修改时间 → 云端无变化，返回 NONE；</li>
     * <li>本地无修改但 sync_id 不同 → 云端已更新，返回 UPDATE_LOCAL（云端拉取到本地）；</li>
     * <li>本地有修改但 gtask_id 与云端节点不匹配 → 记录与云端任务错位，返回 ERROR；</li>
     * <li>本地有修改、gtask_id 匹配且 sync_id 等于云端最后修改时间 → 仅本地修改，
     * 返回 UPDATE_REMOTE（推送本地到云端）；</li>
     * <li>本地有修改且云端也已更新（双端冲突）→ 文件夹级冲突沿用既有策略：以本地修改为准，
     * 返回 UPDATE_REMOTE 将本地内容推送覆盖云端。</li>
     * </ul>
     *
     * @param localModified   本地记录是否存在未同步的修改
     * @param localSyncId     本地记录保存的最近一次同步时间（sync_id）
     * @param remoteModified  云端节点当前的最后修改时间
     * @param gtaskIdMatched  本地记录的 gtask_id 是否与当前云端节点的 gid 一致
     * @return Node 定义的同步动作常量之一
     */
    public static int decide(boolean localModified, long localSyncId, long remoteModified,
            boolean gtaskIdMatched) {
        if (!localModified) {
            // 本地无修改：sync_id 与云端最后修改时间一致则双端无变化，否则应用云端更新
            return localSyncId == remoteModified ? ACTION_NONE : ACTION_UPDATE_LOCAL;
        }

        // 本地有修改：先校验 gtask id，不一致说明记录与云端任务错位，视为同步错误
        if (!gtaskIdMatched) {
            return ACTION_ERROR;
        }

        if (localSyncId == remoteModified) {
            // 仅本地修改：推送本地到云端
            return ACTION_UPDATE_REMOTE;
        }
        // 双端同时修改（冲突）：文件夹级冲突以本地修改为准，推送本地覆盖云端
        return ACTION_UPDATE_REMOTE;
    }
}
