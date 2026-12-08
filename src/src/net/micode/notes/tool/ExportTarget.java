package net.micode.notes.tool;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * 本次维护新增：统一的导出目标写入器。
 *
 * <p>把“把一段文本落到用户能打开的文件夹里”这件事收在一处，Markdown 导出直接复用；
 * 目标位置按系统版本分流：</p>
 * <ul>
 *     <li>Android 10（API 29）及以上：通过 MediaStore 在“下载/MIUINotes”登记记录后写入，
 *     属于分区存储，不需要 WRITE_EXTERNAL_STORAGE 权限；写入期间置 IS_PENDING=1，
 *     写完再清 0，其他应用不会读到半截文件。</li>
 *     <li>Android 9 及以下：写入外部存储公开下载目录下的 MIUINotes 子目录。</li>
 * </ul>
 */
public final class ExportTarget {

    private static final String TAG = "ExportTarget";

    /** 导出子目录名，位于系统“下载”目录下。 */
    public static final String SUB_DIR = "MIUINotes";

    public static final String MIME_TEXT = "text/plain";

    public static final String MIME_MARKDOWN = "text/markdown";

    private final Context mContext;

    private final String mFileName;

    private final String mMimeType;

    private String mDirectory = "";

    /** Android 10+ 通过 MediaStore 插入的记录 Uri，写入完成后需清除 IS_PENDING 才真正可见。 */
    private Uri mPendingUri;

    public ExportTarget(Context context, String fileName, String mimeType) {
        mContext = context.getApplicationContext();
        mFileName = fileName;
        mMimeType = TextUtils.isEmpty(mimeType) ? MIME_TEXT : mimeType;
    }

    /**
     * @return 实际写入的文件名（成功打开后才有值）
     */
    public String getFileName() {
        return mFileName;
    }

    /**
     * @return 文件所在目录的可读路径（如 {@code Download/MIUINotes}）
     */
    public String getDirectory() {
        return mDirectory;
    }

    /**
     * 打开目标文件的输出流。
     *
     * @return 可写输出流；登记或创建失败返回 null
     */
    public OutputStream open() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return openMediaStoreStream();
        }
        return openLegacyStream();
    }

    private OutputStream openMediaStoreStream() {
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, mFileName);
        values.put(MediaStore.MediaColumns.MIME_TYPE, mMimeType);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS + "/" + SUB_DIR);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);

        Uri uri = null;
        try {
            uri = mContext.getContentResolver()
                    .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) {
                Log.e(TAG, "insert MediaStore record failed");
                return null;
            }
            OutputStream os = mContext.getContentResolver().openOutputStream(uri);
            if (os == null) {
                mContext.getContentResolver().delete(uri, null, null);
                return null;
            }
            mPendingUri = uri;
            mDirectory = Environment.DIRECTORY_DOWNLOADS + "/" + SUB_DIR;
            return os;
        } catch (Exception e) {
            Log.e(TAG, "open MediaStore stream failed: " + e);
            if (uri != null) {
                mContext.getContentResolver().delete(uri, null, null);
            }
            return null;
        }
    }

    private OutputStream openLegacyStream() {
        if (!Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState())) {
            Log.d(TAG, "media not mounted");
            return null;
        }
        File dir = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), SUB_DIR);
        if (!dir.exists() && !dir.mkdirs()) {
            Log.e(TAG, "create export directory failed");
            return null;
        }
        File file = new File(dir, mFileName);
        try {
            if (!file.exists() && !file.createNewFile()) {
                Log.e(TAG, "create export file failed");
                return null;
            }
            mDirectory = dir.getAbsolutePath();
            return new FileOutputStream(file);
        } catch (IOException e) {
            Log.e(TAG, e.toString());
            return null;
        } catch (SecurityException e) {
            Log.e(TAG, e.toString());
            return null;
        }
    }

    /**
     * 导出收尾：把 MediaStore 记录的 IS_PENDING 置为 0，让文件真正出现在“下载”目录中。
     * 低版本路径下无需处理。
     */
    public void finish() {
        if (mPendingUri == null) {
            return;
        }
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.IS_PENDING, 0);
            mContext.getContentResolver().update(mPendingUri, values, null, null);
        } catch (Exception e) {
            Log.e(TAG, "publish exported file failed: " + e);
        } finally {
            mPendingUri = null;
        }
    }

    /**
     * 关闭输出流，忽略关闭期间的异常。
     */
    public static void closeQuietly(OutputStream os) {
        if (os == null) {
            return;
        }
        try {
            os.close();
        } catch (IOException e) {
            Log.e(TAG, e.toString());
        }
    }
}