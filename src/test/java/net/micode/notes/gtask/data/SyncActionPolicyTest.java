package net.micode.notes.gtask.data;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * 本次维护新增：Google Task 同步动作决策策略 {@link SyncActionPolicy} 的本地单元测试。
 * 原实现中 TaskList.getSyncAction 的冲突分支 if/else 均返回 UPDATE_REMOTE（质量分析报告
 * 人工走查缺陷 2），本测试将重构后的决策表固化为回归基线：任何对冲突策略的改动都必须
 * 显式修改这些断言，防止同步语义被无意识地改变。
 */
public class SyncActionPolicyTest {
    private static final long SYNC_ID = 1000L;

    @Test
    public void noLocalChange_andRemoteUnchanged_returnsNone() {
        assertEquals(SyncActionPolicy.ACTION_NONE,
                SyncActionPolicy.decide(false, SYNC_ID, SYNC_ID, true));
    }

    @Test
    public void noLocalChange_butRemoteUpdated_returnsUpdateLocal() {
        assertEquals(SyncActionPolicy.ACTION_UPDATE_LOCAL,
                SyncActionPolicy.decide(false, SYNC_ID, SYNC_ID + 1, true));
    }

    @Test
    public void localChange_withMismatchedGtaskId_returnsError() {
        assertEquals(SyncActionPolicy.ACTION_ERROR,
                SyncActionPolicy.decide(true, SYNC_ID, SYNC_ID, false));
    }

    @Test
    public void localChangeOnly_returnsUpdateRemote() {
        assertEquals(SyncActionPolicy.ACTION_UPDATE_REMOTE,
                SyncActionPolicy.decide(true, SYNC_ID, SYNC_ID, true));
    }

    @Test
    public void bothSidesChanged_folderConflictKeepsLocalAsWinner() {
        // 原实现的既有策略：文件夹级冲突以本地修改为准，推送本地覆盖云端（UPDATE_REMOTE）。
        // 此断言固化该语义：若未来需要改为真正的冲突处理（如 UPDATE_CONFLICT），
        // 必须显式修改本测试并同步评审云端同步行为。
        assertEquals(SyncActionPolicy.ACTION_UPDATE_REMOTE,
                SyncActionPolicy.decide(true, SYNC_ID, SYNC_ID + 5, true));
    }
}
