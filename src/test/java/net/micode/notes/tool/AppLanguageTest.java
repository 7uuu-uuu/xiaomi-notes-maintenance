package net.micode.notes.tool;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Locale;

/**
 * 本次维护新增：应用内语言切换的纯逻辑测试（不依赖 Android 框架）。
 */
public class AppLanguageTest {

    @Test
    public void resolve_followsSystemWhenNeverChosen() {
        assertEquals(AppLanguage.CHINESE, AppLanguage.resolve(null, Locale.SIMPLIFIED_CHINESE));
        assertEquals(AppLanguage.CHINESE, AppLanguage.resolve(null, Locale.TAIWAN));
        assertEquals(AppLanguage.ENGLISH, AppLanguage.resolve(null, Locale.US));
        assertEquals(AppLanguage.ENGLISH, AppLanguage.resolve(null, Locale.JAPAN));
    }

    @Test
    public void resolve_prefersUserChoiceOverSystem() {
        assertEquals(AppLanguage.ENGLISH, AppLanguage.resolve(AppLanguage.ENGLISH, Locale.SIMPLIFIED_CHINESE));
        assertEquals(AppLanguage.CHINESE, AppLanguage.resolve(AppLanguage.CHINESE, Locale.US));
    }

    @Test
    public void resolve_ignoresUnknownStoredValue() {
        assertEquals(AppLanguage.CHINESE, AppLanguage.resolve("xx", Locale.SIMPLIFIED_CHINESE));
        assertEquals(AppLanguage.ENGLISH, AppLanguage.resolve("", Locale.US));
    }

    @Test
    public void toggle_switchesBetweenChineseAndEnglish() {
        assertEquals(AppLanguage.ENGLISH, AppLanguage.toggle(AppLanguage.CHINESE));
        assertEquals(AppLanguage.CHINESE, AppLanguage.toggle(AppLanguage.ENGLISH));
        assertEquals(AppLanguage.CHINESE, AppLanguage.toggle(null));
    }

    @Test
    public void toggle_isReversible() {
        String first = AppLanguage.toggle(AppLanguage.CHINESE);
        assertEquals(AppLanguage.CHINESE, AppLanguage.toggle(first));
    }

    @Test
    public void isChinese_recognizesAllChineseRegions() {
        assertTrue(AppLanguage.isChinese(Locale.SIMPLIFIED_CHINESE));
        assertTrue(AppLanguage.isChinese(Locale.TAIWAN));
        assertTrue(AppLanguage.isChinese(new Locale("zh", "HK")));
        assertFalse(AppLanguage.isChinese(Locale.US));
        assertFalse(AppLanguage.isChinese(null));
    }

    @Test
    public void toLocale_keepsTraditionalRegionWhenSystemIsTraditional() {
        assertEquals(Locale.TAIWAN, AppLanguage.toLocale(AppLanguage.CHINESE, Locale.TAIWAN));
        assertEquals(Locale.SIMPLIFIED_CHINESE,
                AppLanguage.toLocale(AppLanguage.CHINESE, Locale.US));
        assertEquals(Locale.ENGLISH, AppLanguage.toLocale(AppLanguage.ENGLISH, Locale.TAIWAN));
        assertEquals(Locale.ENGLISH, AppLanguage.toLocale(null, Locale.TAIWAN));
    }

    @Test
    public void toLocale_languageCodeIsStable() {
        assertEquals("zh", AppLanguage.toLocale(AppLanguage.CHINESE, Locale.US).getLanguage());
        assertEquals("en", AppLanguage.toLocale(AppLanguage.ENGLISH, Locale.SIMPLIFIED_CHINESE).getLanguage());
    }
}