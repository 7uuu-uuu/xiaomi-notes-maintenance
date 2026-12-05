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

package net.micode.notes.ui;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;

import net.micode.notes.data.Notes;
import net.micode.notes.data.Notes.NoteColumns;


/**
 * 开机闹钟重新初始化广播接收器，继承自 BroadcastReceiver。
 * 监听系统启动完成广播（ACTION_BOOT_COMPLETED）；由于 Android 关机重启后 AlarmManager 中的
 * 定时任务会被清空，本类负责扫描数据库中所有尚未过期的便签提醒并重新向系统注册定时闹钟。
 */
public class AlarmInitReceiver extends BroadcastReceiver {

    // 查询未过期提醒便签所需的字段投影（便签主键 ID 与闹钟提醒时间戳）及对应列索引
    private static final String [] PROJECTION = new String [] {
        NoteColumns.ID,
        NoteColumns.ALERTED_DATE
    };

    private static final int COLUMN_ID                = 0;
    private static final int COLUMN_ALERTED_DATE      = 1;

    @Override
    /**
     * 接收到系统开机完成广播后回调：查询所有 alert_date 大于当前时间的普通便签，
     * 逐条封装指向 AlarmReceiver 的 PendingIntent 并通过 AlarmManager.set(RTC_WAKEUP) 重新注册。
     *
     * @param context 广播上下文
     * @param intent  接收到的开机广播 Intent
     */
    public void onReceive(Context context, Intent intent) {
        long currentDate = System.currentTimeMillis();
        Cursor c = context.getContentResolver().query(Notes.CONTENT_NOTE_URI,
                PROJECTION,
                NoteColumns.ALERTED_DATE + ">? AND " + NoteColumns.TYPE + "=" + Notes.TYPE_NOTE,
                new String[] { String.valueOf(currentDate) },
                null);

        if (c != null) {
            if (c.moveToFirst()) {
                do {
                    long alertDate = c.getLong(COLUMN_ALERTED_DATE);
                    Intent sender = new Intent(context, AlarmReceiver.class);
                    sender.setData(ContentUris.withAppendedId(Notes.CONTENT_NOTE_URI, c.getLong(COLUMN_ID)));
                    // 缺陷修复：Android 12（API 31）起 PendingIntent 必须显式声明可变性标志，
                    // 原代码 flags 传 0 会在 Android 12+ 上直接抛异常导致崩溃；
                    // 同时原代码未带 FLAG_UPDATE_CURRENT，多条便签依次注册闹钟时因
                    // requestCode 相同而复用首个 PendingIntent 且 Intent 数据不更新，
                    // 导致除第一条外的便签提醒全部失效，现补齐该标志使每条便签正确注册
                    PendingIntent pendingIntent = PendingIntent.getBroadcast(context, 0, sender,
                            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                    AlarmManager alermManager = (AlarmManager) context
                            .getSystemService(Context.ALARM_SERVICE);
                    alermManager.set(AlarmManager.RTC_WAKEUP, alertDate, pendingIntent);
                } while (c.moveToNext());
            }
            c.close();
        }
    }
}
