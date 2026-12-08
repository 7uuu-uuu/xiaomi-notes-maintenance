package net.micode.notes.tool;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;

import java.util.Locale;

/**
 * 本次维护新增：应用内中英文切换。
 *
 * <p>和跟随系统语言不同，这里允许用户在当前系统语言之外单独给本应用指定界面语言：
 * 用户在列表中选过一次之后就记住（存 SharedPreferences），之后不管系统语言怎么变都按用户的选择走。
 * 没选过时仍然跟随系统，避免覆盖用户原本的偏好。</p>
 *
 * <p>实现方式是最小侵入的：各 Activity 在 {@code attachBaseContext} 里用
 * {@link #wrap(Context)} 包一层带指定 Locale 的 Context，系统在加载资源时自然就会
 * 命中对应的 {@code values-*} 目录，不需要重启应用、也不改任何业务代码。</p>
 */
public final class AppLanguage {

    /** 英文标签。 */
    public static final String ENGLISH = "en";

    /** 中文标签（简体、繁体由系统地区决定，见 {@link #toLocale(String, Locale)}）。 */
    public static final String CHINESE = "zh";

    private static final String PREFS_NAME = "app_language";
    private static final String KEY_TAG = "language_tag";

    private AppLanguage() {
    }

    /**
     * 判断一个 Locale 是不是中文（{@code zh}、{@code zh-CN}、{@code zh-TW} 都算）。
     *
     * @param locale 待判断的 Locale，可为 null
     * @return 是中文返回 true
     */
    public static boolean isChinese(Locale locale) {
        return locale != null && CHINESE.equals(locale.getLanguage());
    }

    /**
     * 计算实际生效的语言：用户手动选过就听用户的，没选过跟随系统。
     *
     * @param stored        已保存的语言标签，未选择时为 null 或非法值
     * @param systemLocale  系统当前语言
     * @return {@link #ENGLISH} 或 {@link #CHINESE}
     */
    public static String resolve(String stored, Locale systemLocale) {
        if (ENGLISH.equals(stored) || CHINESE.equals(stored)) {
            return stored;
        }
        return isChinese(systemLocale) ? CHINESE : ENGLISH;
    }

    /**
     * 在中文和英文之间切换一次。
     *
     * @param current 当前生效语言，可为 null（视为英文，切到中文）
     * @return 切换后的语言标签
     */
    public static String toggle(String current) {
        return CHINESE.equals(current) ? ENGLISH : CHINESE;
    }

    /**
     * 把语言标签换成具体 Locale。
     *
     * <p>中文保留系统原有的地区：系统是 zh-TW / zh-HK 就继续用繁体，否则用简体，
     * 这样从繁体系统切回中文时不会突然变成简体。</p>
     *
     * @param tag           语言标签
     * @param systemLocale  系统当前语言，用于推断中文地区
     * @return 用于构造 Configuration 的 Locale
     */
    public static Locale toLocale(String tag, Locale systemLocale) {
        if (CHINESE.equals(tag)) {
            if (isChinese(systemLocale)) {
                return systemLocale;
            }
            return Locale.SIMPLIFIED_CHINESE;
        }
        return Locale.ENGLISH;
    }

    /**
     * 读取当前生效的语言标签。
     */
    public static String current(Context context) {
        SharedPreferences sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return resolve(sp.getString(KEY_TAG, null), systemLocale());
    }

    /**
     * 取“真正的系统语言”。
     *
     * <p>不能用 {@link Locale#getDefault()}：{@link #wrap(Context)} 为了日期/时间格式也跟着界面语言走
     * 会把默认 Locale 改掉，再读默认值就会把自己上次的选择当成系统语言，陷入自我确认。
     * {@link Resources#getSystem()} 拿到的是系统级资源，其配置始终是系统语言，不受应用内覆盖影响。</p>
     */
    public static Locale systemLocale() {
        return Resources.getSystem().getConfiguration().getLocales().get(0);
    }

    /**
     * 保存用户选择的语言。
     */
    public static void save(Context context, String tag) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_TAG, tag).apply();
    }

    /**
     * 清除用户选择，恢复成跟随系统。
     */
    public static void clear(Context context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().remove(KEY_TAG).apply();
    }

    /**
     * 包一层带指定 Locale 的 Context，供 Activity 的 {@code attachBaseContext} 使用。
     *
     * @param base 原始 Context
     * @return 已套用界面语言的 Context；base 为 null 时原样返回
     */
    public static Context wrap(Context base) {
        if (base == null) {
            return null;
        }
        Locale locale = toLocale(current(base), systemLocale());
        // 日期、相对时间（“3 小时前”）等格式化用的是默认 Locale，只改 resources 会出现
        // “中文菜单 + 英文日期”的混排，所以默认 Locale 也要一起切
        Locale.setDefault(locale);
        Configuration config = new Configuration(base.getResources().getConfiguration());
        config.setLocale(locale);
        return base.createConfigurationContext(config);
    }
}