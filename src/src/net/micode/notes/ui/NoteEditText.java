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

import android.app.SearchManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.net.Uri;
import android.provider.ContactsContract;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.Layout;
import android.text.Selection;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.URLSpan;
import android.text.util.Linkify;
import android.util.AttributeSet;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.EditText;
import android.app.Dialog;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import android.widget.Toast;

import net.micode.notes.R;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import android.text.TextPaint;
import android.text.style.CharacterStyle;
import android.view.inputmethod.BaseInputConnection;


/**
 * 清单模式（CheckList）专用的自定义便签文本编辑框控件，继承自 Android EditText。
 * 扩展支持触摸坐标精确定位光标、拦截回车键（ENTER）自动拆分新建下一行清单项、
 * 在行首按退格键（DEL）删除合并当前清单项，以及长按识别电话/网址/邮箱/地图超链接弹出快捷操作菜单。
 * 点击识别文字时自动选中该段并弹出底部动作面板（拨号 / 短信 / 联系人 / 邮件 / 网址 / 搜索 / 编辑）。
 */
public class NoteEditText extends EditText {
    private static final String TAG = "NoteEditText";
    // 当前编辑框在清单模式线性容器中的行号索引（从 0 开始）
    private int mIndex;
    // 按下退格删除键前记录的光标起始位置（为 0 说明位于行首）
    private int mSelectionStartBeforeDelete;
    private boolean mMarkdownEnabled = false;

    // Markdown regex patterns
    private static final Pattern BOLD_PATTERN = Pattern.compile("\\*\\*(.+?)\\*\\*");
    private static final Pattern ITALIC_PATTERN = Pattern.compile("(?<!\\*)\\*(?!\\*)(.+?)(?<!\\*)\\*(?!\\*)");
    private static final Pattern STRIKETHROUGH_PATTERN = Pattern.compile("~~(.+?)~~");
    private static final Pattern HIGHLIGHT_PATTERN = Pattern.compile("==(.+?)==");

    // 支持识别的超链接协议前缀常量（电话 tel:、网页 http:、邮件 mailto:）
    private static final String SCHEME_TEL = "tel:" ;
    private static final String SCHEME_HTTP = "http:" ;
    private static final String SCHEME_EMAIL = "mailto:" ;
    private static final Map<String, Integer> sSchemaActionResMap = new HashMap<>();
    static {
        sSchemaActionResMap.put(SCHEME_TEL, R.string.note_link_tel);
        sSchemaActionResMap.put(SCHEME_HTTP, R.string.note_link_web);
        sSchemaActionResMap.put(SCHEME_EMAIL, R.string.note_link_email);
    }

    // 菜单项 ID 从 0x00FF0001 起，避开系统占用的 1、2、3（复制/剪切/全选）
    private static final int ITEM_ID_DIAL       = 0x00FF0001;
    private static final int ITEM_ID_SMS        = 0x00FF0002;
    private static final int ITEM_ID_CONTACT    = 0x00FF0003;
    private static final int ITEM_ID_OPEN_URL   = 0x00FF0004;
    private static final int ITEM_ID_EDIT       = 0x00FF0007;

    private static final int ITEM_ID_WEB_SEARCH = 0x00FF0005;
    private static final int ITEM_ID_MAIL       = 0x00FF0006;

    // 链接视觉样式：只重写绘制，不参与点击与选区，避免 autoLink / URLSpan 破坏选区
    private static final int LINK_TEXT_COLOR = 0xFF1E88E5;
    // 样式重算延迟：连续输入时只在停顿后再扫一次全文，避免每个按键都跑一遍识别
    private static final long LINK_STYLE_DELAY_MS = 250;

    private final Runnable mApplyLinkStyleRunnable = new Runnable() {
        @Override
        public void run() {
            applyLinkStyle();
        }
    };

    // 点击命中识别文本时记录的原始按下点与命中结果（用于区分“点一下”和“拖动选字”）
    private float mTouchDownX;
    private float mTouchDownY;
    private String[] mHitLink;

    /**
     * 编辑态标记：点过“编辑”后为 true，此时点击识别文字只挪光标、不弹动作面板；
     * 点击识别文字以外的位置即复位为 false。用于让光标能够进入识别文字内部进行修改。
     */
    private boolean mLinkTapSuppressed = false;

    private String mSystemLink;
    // 选中文本原文，作为“浏览器搜索”的查询词
    private String mSelectedText;


    /**
     * Call by the {@link NoteEditActivity} to delete or add edit text
     */
    /**
     * 清单行文本编辑事件回调接口，通知 NoteEditActivity 动态增删清单行或显隐复选框。
     */
    public interface OnTextViewChangeListener {
        void onEditTextDelete(int index, String text);
        void onEditTextEnter(int index, String text);
        void onTextChange(int index, boolean hasText);
    }

    // 清单文本变化事件回调监听器
    private OnTextViewChangeListener mOnTextViewChangeListener;

    /**
     * TextWatcher that applies Markdown styles as the user types.
     * Only runs when Markdown mode is enabled.
     */
    private final TextWatcher mMarkdownTextWatcher = new TextWatcher() {
        private boolean mIsUpdating = false;

        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {
        }

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {
        }

        @Override
        public void afterTextChanged(Editable s) {
            if (mIsUpdating) return;
            if (!mMarkdownEnabled) return;
            if (TextUtils.isEmpty(s)) return;

            mIsUpdating = true;

            // Use post() to defer span application, avoid text flashing during paste
            post(() -> {
                if (!mMarkdownEnabled) {
                    mIsUpdating = false;
                    return;
                }

                // Remove existing markdown spans
                removeMarkdownSpans(s);

                // Apply new markdown spans
                applySpans(s);

                mIsUpdating = false;
            });
        }
    };

    // 代码动态创建时使用的单参构造方法，默认行索引为 0
    public NoteEditText(Context context) {
        super(context, null);
        mIndex = 0;
        // 构建缺陷修复：与其余两个构造器保持一致，统一在构造器中注册 Markdown 监听器，
        // 避免依赖 setter 注册导致重复 addTextChangedListener（文本变化回调会触发两次）
        initMarkdown();
        initLinkActions();
    }

    // 更新当前编辑框在清单列表中的行号索引
    public void setIndex(int index) {
        mIndex = index;
    }

    // XML 布局解析时调用的双参构造方法
    public NoteEditText(Context context, AttributeSet attrs) {
        super(context, attrs, android.R.attr.editTextStyle);
        initMarkdown();
        initLinkActions();
    }

    // 带默认样式属性的三参构造方法
    public NoteEditText(Context context, AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
        initMarkdown();
        initLinkActions();
    }

    private void initMarkdown() {
        addTextChangedListener(mMarkdownTextWatcher);
    }

    // 构建缺陷修复：此处原有与上方重复定义的 setIndex 方法（合并冲突时两侧均被保留），已删除

    public void setMarkdownEnabled(boolean enabled) {
        if (mMarkdownEnabled == enabled) return;
        mMarkdownEnabled = enabled;
        if (mMarkdownEnabled) {
            // Apply styles to current text
            applySpans(getText());
        } else {
            // Remove all markdown spans
            removeMarkdownSpans(getText());
        }
    }

    public boolean isMarkdownEnabled() {
        return mMarkdownEnabled;
    }

    /**
     * Remove all markdown-related spans from the Editable text.
     */
    private void removeMarkdownSpans(Editable text) {
        // Remove StyleSpan (bold/italic)
        StyleSpan[] styleSpans = text.getSpans(0, text.length(), StyleSpan.class);
        for (StyleSpan span : styleSpans) {
            if (span.getStyle() == Typeface.BOLD || span.getStyle() == Typeface.ITALIC) {
                text.removeSpan(span);
            }
        }
        // Remove StrikethroughSpan
        StrikethroughSpan[] strikeSpans = text.getSpans(0, text.length(), StrikethroughSpan.class);
        for (StrikethroughSpan span : strikeSpans) {
            text.removeSpan(span);
        }
        // Remove BackgroundColorSpan (highlight)
        BackgroundColorSpan[] bgSpans = text.getSpans(0, text.length(), BackgroundColorSpan.class);
        for (BackgroundColorSpan span : bgSpans) {
            text.removeSpan(span);
        }
        // Remove ForegroundColorSpan (transparent markers)
        ForegroundColorSpan[] fgSpans = text.getSpans(0, text.length(), ForegroundColorSpan.class);
        for (ForegroundColorSpan span : fgSpans) {
            text.removeSpan(span);
        }
    }

    /**
     * Apply Markdown spans to the Editable text.
     * Modifies spans in-place without replacing text content.
     */
    private void applySpans(Editable text) {
        String fullText = text.toString();

        // Bold: **text**
        Matcher m = BOLD_PATTERN.matcher(fullText);
        while (m.find()) {
            int start = m.start();
            int end = m.end();
            int cs = start + 2;
            int ce = end - 2;
            if (cs < ce) {
                text.setSpan(new StyleSpan(Typeface.BOLD), cs, ce, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                text.setSpan(new ForegroundColorSpan(0x00000000), start, cs, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                text.setSpan(new ForegroundColorSpan(0x00000000), ce, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }

        // Italic: *text* (not inside **)
        m = ITALIC_PATTERN.matcher(fullText);
        while (m.find()) {
            int start = m.start();
            int end = m.end();
            int cs = start + 1;
            int ce = end - 1;
            if (cs < ce) {
                text.setSpan(new StyleSpan(Typeface.ITALIC), cs, ce, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                text.setSpan(new ForegroundColorSpan(0x00000000), start, cs, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                text.setSpan(new ForegroundColorSpan(0x00000000), ce, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }

        // Strikethrough: ~~text~~
        m = STRIKETHROUGH_PATTERN.matcher(fullText);
        while (m.find()) {
            int start = m.start();
            int end = m.end();
            int cs = start + 2;
            int ce = end - 2;
            if (cs < ce) {
                text.setSpan(new StrikethroughSpan(), cs, ce, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                text.setSpan(new ForegroundColorSpan(0x00000000), start, cs, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                text.setSpan(new ForegroundColorSpan(0x00000000), ce, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }

        // Highlight: ==text==
        m = HIGHLIGHT_PATTERN.matcher(fullText);
        while (m.find()) {
            int start = m.start();
            int end = m.end();
            int cs = start + 2;
            int ce = end - 2;
            if (cs < ce) {
                text.setSpan(new BackgroundColorSpan(0xFFFFFF00), cs, ce, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                text.setSpan(new ForegroundColorSpan(0x00000000), start, cs, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                text.setSpan(new ForegroundColorSpan(0x00000000), ce, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
    }

    private void initLinkActions() {
        initLinkStyle();

    }

    /**
     * 判断指定字符偏移是否落在识别出的电话、邮箱或网址区间内。
     *
     * @param offset 触摸点换算得到的字符偏移
     * @return 命中返回 {起始偏移, 结束偏移, 规范化地址} 三元素数组，未命中返回 {@code null}
     */
    private String[] findLinkAt(int offset) {
        CharSequence text = getText();
        if (text == null || text.length() == 0 || offset < 0) {
            return null;
        }
        SpannableString probe = new SpannableString(text.toString());
        Linkify.addLinks(probe, Linkify.PHONE_NUMBERS
                | Linkify.EMAIL_ADDRESSES | Linkify.WEB_URLS);
        URLSpan[] links = probe.getSpans(0, probe.length(), URLSpan.class);

        for (URLSpan link : links) {
            int start = probe.getSpanStart(link);
            int end = probe.getSpanEnd(link);
            if (offset >= start && offset < end) {
                return new String[] { String.valueOf(start), String.valueOf(end), link.getURL() };
            }
        }
        return null;
    }

    /**
     * 点击命中识别文本后弹出动作面板（从屏幕底部中间滑入）。
     * Dialog + Gravity.BOTTOM 的自绘面板，并在弹出前先收起键盘。
     *   —— 电话：拨号 / 发短信 / 添加到联系人 / 编辑
     *   —— 邮箱：发邮件 / 编辑
     *   —— 网址：打开网址 / 浏览器搜索 / 编辑
     */
    private void showLinkActionsPopup() {
        final Context ctx = getContext();
        // 先收起软键盘：底部面板会被键盘遮住，收起来后位置才稳定可见
        InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(getWindowToken(), 0);
        }

        int[] itemIds;
        String[] itemTitles;
        if (mSystemLink.startsWith(SCHEME_TEL)) {
            itemIds = new int[] { ITEM_ID_DIAL, ITEM_ID_SMS, ITEM_ID_CONTACT, ITEM_ID_EDIT };
            itemTitles = new String[] { "拨号", "发短信", "添加到联系人", "编辑" };
        } else if (mSystemLink.startsWith(SCHEME_EMAIL)) {
            itemIds = new int[] { ITEM_ID_MAIL, ITEM_ID_EDIT };
            itemTitles = new String[] { "发邮件", "编辑" };
        } else {
            itemIds = new int[] { ITEM_ID_OPEN_URL, ITEM_ID_WEB_SEARCH, ITEM_ID_EDIT };
            itemTitles = new String[] { "打开网址", "浏览器搜索", "编辑" };
        }

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(8), dp(16), dp(16));

        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(0xFFFFFFFF);
        cardBg.setCornerRadius(dp(18));
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(cardBg);
        if (Build.VERSION.SDK_INT >= 21) {
            card.setElevation(dp(12));
        }
        root.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final Dialog dialog = new Dialog(ctx);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(root);
        dialog.setCanceledOnTouchOutside(true);

        for (int i = 0; i < itemIds.length; i++) {
            final int actionId = itemIds[i];
            TextView row = new TextView(ctx);
            row.setText(itemTitles[i]);
            row.setTextSize(16);
            row.setTextColor(0xFF333333);
            row.setGravity(Gravity.CENTER);
            row.setPadding(dp(16), dp(15), dp(16), dp(15));
            TypedValue tv = new TypedValue();
            if (ctx.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
                    && tv.resourceId != 0) {
                row.setBackgroundResource(tv.resourceId);
            }
            row.setClickable(true);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dialog.dismiss();
                    handleLinkAction(actionId);
                }
            });
            card.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        View divider = new View(ctx);
        divider.setBackgroundColor(0x11000000);
        card.addView(divider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        TextView cancel = new TextView(ctx);
        cancel.setText("取消");
        cancel.setTextSize(16);
        cancel.setTextColor(0xFF888888);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(dp(16), dp(15), dp(16), dp(15));
        cancel.setClickable(true);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });
        card.addView(cancel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(0x00000000));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.BOTTOM);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.dimAmount = 0.35f;
            window.setAttributes(lp);
        }

        root.setTranslationY(dp(60));
        root.setAlpha(0f);
        dialog.show();
        root.animate().translationY(0f).alpha(1f).setDuration(180).start();
    }

    /** 把 dp 换算成像素（自绘面板用） */
    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    /**
     * 执行动作面板选中的快捷动作，面板各项统一由此分发。
     *
     * @param itemId 动作面板的菜单项 ID
     * @return 已处理返回 {@code true}；ID 不属于识别动作时返回 {@code false}
     */
    private boolean handleLinkAction(int itemId) {
        boolean handled = true;
        String number = (mSystemLink != null && mSystemLink.startsWith(SCHEME_TEL))
                ? mSystemLink.substring(SCHEME_TEL.length()) : "";
        switch (itemId) {
            case ITEM_ID_DIAL:
                handled = startLinkIntent(new Intent(Intent.ACTION_DIAL,
                        Uri.parse(mSystemLink)));
                break;
            case ITEM_ID_SMS:
                handled = startLinkIntent(new Intent(Intent.ACTION_SENDTO,
                        Uri.parse("smsto:" + number)));
                break;
            case ITEM_ID_CONTACT:
                handled = addContact(number);
                break;
            case ITEM_ID_MAIL:
                handled = startLinkIntent(new Intent(Intent.ACTION_SENDTO,
                        Uri.parse(mSystemLink)));
                break;
            case ITEM_ID_OPEN_URL:
                handled = startLinkIntent(new Intent(Intent.ACTION_VIEW,
                        Uri.parse(mSystemLink)));
                break;
            case ITEM_ID_EDIT:
                editCurrentLink();
                break;
            case ITEM_ID_WEB_SEARCH:
                handled = webSearch(mSelectedText);
                break;

            default:
                handled = false;
                break;
        }
        return handled;
    }

    /**
     * 进入编辑态：把光标移到识别区间的末尾，并唤起软键盘。
     *
     * <p>进入编辑态后点击该区间只移动光标，不再弹出动作面板；点击区间以外的位置即退出编辑态。
     */
    private void editCurrentLink() {
        int start = Math.min(getSelectionStart(), getSelectionEnd());
        int end = Math.max(getSelectionStart(), getSelectionEnd());

        Editable text = getText();
        if (text == null || start < 0 || end <= start || end > text.length()) {
            return;
        }
        mLinkTapSuppressed = true;
        Selection.setSelection(text, end);
        requestFocus();
        postDelayed(new Runnable() {
            @Override
            public void run() {
                InputMethodManager imm = (InputMethodManager) getContext()
                        .getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showSoftInput(NoteEditText.this, InputMethodManager.SHOW_IMPLICIT);
                }
            }
        }, 120);
    }

    /**
     * 注册正文样式监听：文本变化后延迟重算链接样式。
     */
    private void initLinkStyle() {
        addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                removeCallbacks(mApplyLinkStyleRunnable);
                postDelayed(mApplyLinkStyleRunnable, LINK_STYLE_DELAY_MS);
            }
        });
    }

    /**
     * 为正文中识别到的电话、邮箱、网址绘制蓝色下划线的链接样式。
     *
     * <p>识别由系统 {@link Linkify} 完成；与输入法拼字区间重叠的部分暂不着色。
     */
    private void applyLinkStyle() {
        Editable text = getText();
        if (text == null || text.length() == 0) {
            return;
        }

        LinkStyleSpan[] oldSpans = text.getSpans(0, text.length(), LinkStyleSpan.class);
        for (LinkStyleSpan span : oldSpans) {
            text.removeSpan(span);
        }

        SpannableString probe = new SpannableString(text.toString());

        Linkify.addLinks(probe, Linkify.PHONE_NUMBERS
                | Linkify.EMAIL_ADDRESSES | Linkify.WEB_URLS);
        URLSpan[] links = probe.getSpans(0, probe.length(), URLSpan.class);
        if (links.length == 0) {
            return;
        }

        int composingStart = BaseInputConnection.getComposingSpanStart(text);
        int composingEnd = BaseInputConnection.getComposingSpanEnd(text);
        for (URLSpan link : links) {
            int start = probe.getSpanStart(link);
            int end = probe.getSpanEnd(link);
            if (composingStart >= 0 && composingEnd > composingStart
                    && start < composingEnd && end > composingStart) {
                continue;
            }
            text.setSpan(new LinkStyleSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }


    /**
     * 链接样式的绘制单元：只改颜色与下划线，不声明任何点击能力。
     * 与 URLSpan 相比，它不会被 Editor 当作可点击区间处理，因此不会破坏选区。
     */
    private static class LinkStyleSpan extends CharacterStyle {
        @Override
        public void updateDrawState(TextPaint tp) {
            tp.setColor(LINK_TEXT_COLOR);
            tp.setUnderlineText(true);
        }
    }

    /** 打开新建联系人页面并预填号码；写入动作由系统通讯录应用完成，本应用不需要任何权限 */
    private boolean addContact(String number) {
        Intent intent = new Intent(Intent.ACTION_INSERT);
        intent.setType(ContactsContract.Contacts.CONTENT_TYPE);
        intent.putExtra(ContactsContract.Intents.Insert.PHONE, number);
        return startLinkIntent(intent);
    }

    /** 优先用 ACTION_WEB_SEARCH；国内 ROM 常无默认搜索应用，退化为浏览器打开必应 */
    private boolean webSearch(String query) {
        Intent search = new Intent(Intent.ACTION_WEB_SEARCH);
        search.putExtra(SearchManager.QUERY, query);
        if (search.resolveActivity(getContext().getPackageManager()) != null) {
            try {
                getContext().startActivity(search);
                return true;
            } catch (Exception e) {
                Log.e(TAG, "web search failed", e);
            }
        }
        return startLinkIntent(new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://www.bing.com/search?q=" + Uri.encode(query))));
    }

    /** 统一兜底：先确认有应用能处理，再捕获异常，避免国内 ROM 上直接闪退 */
    private boolean startLinkIntent(Intent intent) {
        if (intent.resolveActivity(getContext().getPackageManager()) == null) {
            Toast.makeText(getContext(), "没有可处理该操作的应用", Toast.LENGTH_SHORT).show();
            return false;
        }
        try {
            getContext().startActivity(intent);
            return true;
        } catch (Exception e) {
            Log.e(TAG, "start link intent failed", e);
            Toast.makeText(getContext(), "没有可处理该操作的应用", Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    // 注册文本行增删与内容变化监听器
    public void setOnTextViewChangeListener(OnTextViewChangeListener listener) {
        mOnTextViewChangeListener = listener;
    }

    @Override
    /**
     * 重写触摸事件：在手指按下（ACTION_DOWN）时根据触摸坐标换算文本行与字符偏移量，精准定位输入光标。
     *
     * 本次维护改动（原有“点哪插哪”逻辑完整保留，只是加了前置判断）：
     *   按下：先判断按点是否落在系统识别出的电话/邮箱/网址上。
     *         —— 不在识别区：照原样把光标插到该处（原来的行为，一字未改）。
     *         —— 在识别区且非编辑态：先不折叠选区，等抬起时再决定。
     *         —— 在识别区且处于编辑态：按普通文字处理，让光标落进这一段内部。
     *   抬起：若全程是一次短按（位移小于 touchSlop、时长不超过长按阈值），
     *         则视作“点了这条识别文本”：选中该段并弹出底部动作面板。
     *   长按：交给系统走原生选择工具栏，这里不弹菜单，避免两个菜单同时出现。
     */
    public boolean onTouchEvent(MotionEvent event) {
        int x = (int) event.getX();
        int y = (int) event.getY();
        x -= getTotalPaddingLeft();
        y -= getTotalPaddingTop();
        x += getScrollX();
        y += getScrollY();
        Layout layout = getLayout();
        if (layout == null) {
            return super.onTouchEvent(event);
        }
        int line = layout.getLineForVertical(y);
        int off = layout.getOffsetForHorizontal(line, x);

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mTouchDownX = event.getX();
                mTouchDownY = event.getY();
                // 本次维护新增：按下点若落在已识别的文本上，先不折叠选区，等抬起时再判断
                mHitLink = findLinkAt(off);
                if (mLinkTapSuppressed) {
                    if (mHitLink == null) {
                        mLinkTapSuppressed = false;
                    } else {
                        mHitLink = null;
                    }
                }
                if (mHitLink == null) {
                    Selection.setSelection(getText(), off);
                }
                break;

            case MotionEvent.ACTION_UP:
                int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
                boolean isLongPress = event.getEventTime() - event.getDownTime()
                        > ViewConfiguration.getLongPressTimeout();
                boolean isTap = Math.abs(event.getX() - mTouchDownX) < slop
                        && Math.abs(event.getY() - mTouchDownY) < slop;
                if (mHitLink != null && isTap && !isLongPress) {
                    // 本次维护新增：点一下识别文本 = 选中该段并弹出动作面板
                    mSystemLink = mHitLink[2];
                    mSelectedText = getText()
                            .subSequence(Integer.parseInt(mHitLink[0]),
                                    Integer.parseInt(mHitLink[1])).toString();
                    Selection.setSelection(getText(),
                            Integer.parseInt(mHitLink[0]), Integer.parseInt(mHitLink[1]));
                    showLinkActionsPopup();
                    mHitLink = null;
                    return true;
                }
                mHitLink = null;
                break;

            case MotionEvent.ACTION_CANCEL:
                mHitLink = null;
                break;

            default:
                break;
        }
        return super.onTouchEvent(event);
    }

    @Override
    /**
     * 重写按键按下事件：拦截回车键交由 onKeyUp 拆分清单项，并在按下删除键时记录删除前的光标位置。
     */
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_ENTER:
                if (mOnTextViewChangeListener != null) {
                    return false;
                }
                break;
            case KeyEvent.KEYCODE_DEL:
                mSelectionStartBeforeDelete = getSelectionStart();
                break;
            default:
                break;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    /**
     * 重写按键抬起事件：
     * - 非首行且光标在行首按 DEL 时，回调 onEditTextDelete 删除当前行并将剩余文字合并到上一行；
     * - 按 ENTER 时，截断光标后半段文本并回调 onEditTextEnter 在下方插入新清单行。
     */
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DEL:
                if (mOnTextViewChangeListener != null) {
                    if (0 == mSelectionStartBeforeDelete && mIndex != 0) {
                        mOnTextViewChangeListener.onEditTextDelete(mIndex, getText().toString());
                        return true;
                    }
                }
                break;
            case KeyEvent.KEYCODE_ENTER:
                if (mOnTextViewChangeListener != null) {
                    int selectionStart = getSelectionStart();
                    String text = getText().subSequence(selectionStart, length()).toString();
                    setText(getText().subSequence(0, selectionStart));
                    mOnTextViewChangeListener.onEditTextEnter(mIndex + 1, text);
                }
                break;
            default:
                break;
        }
        return super.onKeyUp(keyCode, event);
    }

    @Override
    /**
     * 焦点变化回调：失去焦点且文本为空时通知隐藏左侧复选框，获得焦点或有内容时显示复选框。
     */
    protected void onFocusChanged(boolean focused, int direction, Rect previouslyFocusedRect) {
        if (mOnTextViewChangeListener != null) {
            if (!focused && TextUtils.isEmpty(getText())) {
                mOnTextViewChangeListener.onTextChange(mIndex, false);
            } else {
                mOnTextViewChangeListener.onTextChange(mIndex, true);
            }
        }
        super.onFocusChanged(focused, direction, previouslyFocusedRect);
    }
}