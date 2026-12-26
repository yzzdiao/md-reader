/*
 * MD Reader (黑金版) — Android 本地 Markdown 阅读器
 * Copyright (c) 2026 YG. All rights reserved.
 * License: see LICENSE file in the project root (commercial use requires permission).
 *
 * 文件说明：
 *   MainActivity 是整个应用唯一的主界面，负责：
 *   1. 首页：黑金光感背景、最近打开记录、本机文件浏览器、文件选择器；
 *   2. 阅读页：使用 WebView 承载 MarkdownRenderer 生成的 HTML，提供苹果风毛玻璃顶栏、
 *      底部悬浮胶囊（目录 / 搜索 / 字号 / 复制 / 编辑）、目录与搜索面板；
 *   3. 编辑页：原生 EditText 编辑原文，支持复制原文、复制修改后内容、保存回原文件；
 *   4. 沉浸式全屏适配：edge-to-edge、透明系统栏、读取系统栏/键盘 insets 并避让；
 *   5. 文件打开关联：处理 ACTION_VIEW 传入的 .md / .markdown 文件 URI。
 *
 * 说明：为了兼容旧版 android.jar 编译（API 16 的 android.jar + D8），
 * 部分 API 21+/30+ 的能力通过反射调用，调用处均有 try/catch 兜底。
 */
package com.dsh.mdreader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int REQ_PICK = 1001;
    private static final String PREFS = "mdreader";
    private static final String KEY_FONT = "font";
    private static final String KEY_RECENT = "recent";
    private static final int MAX_BYTES = 12 * 1024 * 1024;
    private static final String SCHEME = "mdreader://";

    // 黑金配色
    private static final int GOLD = 0xFFD9B45E;
    private static final int GOLD_BRIGHT = 0xFFEBCB7E;
    private static final int GOLD_DARK = 0xFFB88A3B;
    private static final int IVORY = 0xFFF3EDE0;
    private static final int SUB = 0xFF9E9584;
    private static final int EDITOR_BG = 0xFF0E0E13;
    private static final int GOLD_LINE = 0x2ED4AF37;

    private SharedPreferences prefs;
    private int fontSize = 17;

    private FrameLayout root;
    private AmbientView ambient;
    private ScrollView home;
    private LinearLayout homeInner;
    private FrameLayout reader;
    private WebView web;
    private LinearLayout editor;
    private EditText editText;
    private TextView editTitle;
    private Button editCancel, editSave;
    private View editDivider1, editDivider2;
    private LinearLayout editTop, editBottom;
    private TextView copyRawBtn, copyEditedBtn;

    // 系统栏 / 键盘 insets（px）
    private int insetTop = 0, insetBottom = 0, insetLeft = 0, insetRight = 0;
    private boolean webLoaded = false;

    private String currentRaw = "";
    private String currentName = "";
    private String currentBase = "";
    private String currentFilePath = "";
    private Uri currentUri = null;
    private List<MarkdownRenderer.Heading> headings = new ArrayList<MarkdownRenderer.Heading>();
    private File browseDir;

    // ---------------- 生命周期 ----------------

    /** 应用入口：初始化偏好、窗口（沉浸式）、根布局、insets 监听，然后进入首页。 */
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        fontSize = prefs.getInt(KEY_FONT, 17);
        browseDir = Environment.getExternalStorageDirectory();
        setupWindow();
        buildRoot();
        attachInsets(root);
        showHome();
        handleIntent(getIntent());
    }

    /** singleTop 模式下再次收到外部文件打开请求时，直接切换到新文档。 */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    /** 返回键分层处理：编辑页 -> 放弃确认；阅读页 -> 首页；文件浏览器 -> 上一级目录。 */
    @Override
    public void onBackPressed() {
        if (editor.getVisibility() == View.VISIBLE) { requestCancelEdit(); return; }
        if (reader.getVisibility() == View.VISIBLE) { showHome(); return; }
        String rootPath = Environment.getExternalStorageDirectory().getAbsolutePath();
        if (browseDir != null && !browseDir.getAbsolutePath().equals(rootPath)) {
            File p = browseDir.getParentFile();
            if (p != null && p.getAbsolutePath().startsWith(rootPath)) {
                browseDir = p;
                renderHome();
                return;
            }
        }
        super.onBackPressed();
    }

    // ---------------- 尺寸 ----------------

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    // ---------------- 沉浸式系统栏 ----------------

    /**
     * 配置沉浸式全屏系统栏：
     * - API 30+ 通过 setDecorFitsSystemWindows(false) 让内容铺到状态栏/导航栏下方；
     * - 旧系统用 SYSTEM_UI_FLAG_LAYOUT_* 标志；
     * - 状态栏/导航栏透明，关闭导航栏对比度遮罩；
     * - 黑金深色背景固定使用浅色系统图标（清掉 LIGHT_STATUS/NAVIGATION 标志）。
     */
    private void setupWindow() {
        Window w = getWindow();
        try { w.addFlags(0x80000000); } catch (Throwable ignore) {} // FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS
        boolean edge = false;
        try {
            Window.class.getMethod("setDecorFitsSystemWindows", boolean.class).invoke(w, Boolean.FALSE);
            edge = true;
        } catch (Throwable ignore) {}
        if (!edge) {
            try {
                View d = w.getDecorView();
                d.setSystemUiVisibility(d.getSystemUiVisibility() | 0x100 | 0x400 | 0x200);
            } catch (Throwable ignore) {}
        }
        invokeWindow(w, "setStatusBarColor", Color.TRANSPARENT);
        invokeWindow(w, "setNavigationBarColor", Color.TRANSPARENT);
        invokeWindow(w, "setNavigationBarDividerColor", Color.TRANSPARENT);
        try {
            Window.class.getMethod("setNavigationBarContrastEnforced", boolean.class).invoke(w, Boolean.FALSE);
        } catch (Throwable ignore) {}
        // 黑金背景固定深色 → 状态栏/导航栏图标始终用浅色
        try {
            Object ctrl = Window.class.getMethod("getInsetsController").invoke(w);
            if (ctrl != null) {
                Class<?> wic = Class.forName("android.view.WindowInsetsController");
                wic.getMethod("setSystemBarsAppearance", int.class, int.class)
                        .invoke(ctrl, 0, 8 | 16);
            }
        } catch (Throwable ignore) {}
        try {
            View d = w.getDecorView();
            int vis = d.getSystemUiVisibility();
            vis &= ~0x2000; // 去掉 LIGHT_STATUS_BAR
            vis &= ~0x10;   // 去掉 LIGHT_NAVIGATION_BAR
            d.setSystemUiVisibility(vis);
        } catch (Throwable ignore) {}
    }

    private void invokeWindow(Window w, String method, int color) {
        try { Window.class.getMethod(method, int.class).invoke(w, color); } catch (Throwable ignore) {}
    }

    /**
     * 给根布局挂 WindowInsets 监听（android.jar 较旧时通过反射 + Proxy 实现）。
     * 回调里的 bottom 同时包含手势导航条高度与软键盘高度，用于底部安全区避让。
     */
    private void attachInsets(View rootView) {
        try {
            Class<?> lc = Class.forName("android.view.View$OnApplyWindowInsetsListener");
            Object proxy = Proxy.newProxyInstance(lc.getClassLoader(), new Class<?>[]{lc},
                    new InvocationHandler() {
                        public Object invoke(Object po, Method m, Object[] a) {
                            if ("onApplyWindowInsets".equals(m.getName()) && a != null && a.length >= 2 && a[1] != null) {
                                Object ins = a[1];
                                int t = insetOf(ins, "getSystemWindowInsetTop");
                                int b = insetOf(ins, "getSystemWindowInsetBottom");
                                int l = insetOf(ins, "getSystemWindowInsetLeft");
                                int r = insetOf(ins, "getSystemWindowInsetRight");
                                onInsets(t, b, l, r);
                                return ins;
                            }
                            return null;
                        }
                    });
            View.class.getMethod("setOnApplyWindowInsetsListener", lc).invoke(rootView, proxy);
            try { View.class.getMethod("requestApplyInsets").invoke(rootView); } catch (Throwable ignore) {}
        } catch (Throwable ignore) {
            // 兜底：按资源尺寸预留状态栏和导航栏
            try {
                int sb = resDim("status_bar_height");
                int nb = resDim("navigation_bar_height");
                onInsets(sb, nb, 0, 0);
            } catch (Throwable ignore2) {}
        }
    }

    private int insetOf(Object ins, String method) {
        try {
            Object v = ins.getClass().getMethod(method).invoke(ins);
            if (v instanceof Integer) return (Integer) v;
        } catch (Throwable ignore) {}
        return 0;
    }

    private int resDim(String name) {
        int id = getResources().getIdentifier(name, "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : 0;
    }

    /** insets 变化时同步给原生容器 padding 以及 WebView 页面的 CSS 变量。 */
    private void onInsets(int t, int b, int l, int r) {
        insetTop = Math.max(0, t);
        insetBottom = Math.max(0, b);
        insetLeft = Math.max(0, l);
        insetRight = Math.max(0, r);
        if (home != null) home.setPadding(insetLeft, insetTop, insetRight, insetBottom);
        if (editor != null) editor.setPadding(insetLeft, insetTop, insetRight, insetBottom);
        updateWebInsets();
    }

    /** 把最新 insets（px）写入网页 CSS 变量 --sat/--sab/--sal/--sar，实时更新遮罩与避让。 */
    private void updateWebInsets() {
        if (web == null || !webLoaded) return;
        try {
            String js = "(function(){var s=document.documentElement.style;"
                    + "s.setProperty('--sat','" + insetTop + "px');"
                    + "s.setProperty('--sab','" + insetBottom + "px');"
                    + "s.setProperty('--sal','" + insetLeft + "px');"
                    + "s.setProperty('--sar','" + insetRight + "px');})();";
            web.loadUrl("javascript:" + js);
        } catch (Throwable ignore) {}
    }

    // ---------------- 小工具 ----------------

    private GradientDrawable rd(int fill, float radius) {
        return rd(fill, radius, 0, 0);
    }

    private GradientDrawable rd(int fill, float radius, int strokeColor, float strokeW) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radius));
        if (strokeColor != 0) g.setStroke(Math.max(1, dp(strokeW)), strokeColor);
        return g;
    }

    private TextView tv(String s, float size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        return t;
    }

    private void press(View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View view, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) view.setAlpha(0.55f);
                else if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL) view.setAlpha(1f);
                return false;
            }
        });
    }

    // ---------------- 根布局 ----------------

    /** 构建根布局：氛围背景 -> 首页 ScrollView -> 阅读容器（WebView + 编辑层）。 */
    private void buildRoot() {
        root = new FrameLayout(this);
        ambient = new AmbientView(this);
        root.addView(ambient, new FrameLayout.LayoutParams(-1, -1));

        home = new ScrollView(this);
        home.setFillViewport(true);
        home.setVerticalScrollBarEnabled(false);
        home.setBackgroundColor(Color.TRANSPARENT);
        root.addView(home, new FrameLayout.LayoutParams(-1, -1));

        reader = new FrameLayout(this);
        reader.setVisibility(View.GONE);
        root.addView(reader, new FrameLayout.LayoutParams(-1, -1));

        web = new WebView(this);
        configureWeb();
        reader.addView(web, new FrameLayout.LayoutParams(-1, -1));

        editor = buildEditor();
        editor.setVisibility(View.GONE);
        reader.addView(editor, new FrameLayout.LayoutParams(-1, -1));

        setContentView(root);
    }

    /** 配置 WebView：JS、缩放、文件访问、自定义 mdreader:// 协议回调与外部链接跳转。 */
    private void configureWeb() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setUseWideViewPort(false);
        s.setLoadWithOverviewMode(false);
        s.setDefaultTextEncodingName("UTF-8");
        s.setTextZoom(100);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setVerticalScrollBarEnabled(false);
        web.setBackgroundColor(0xFF0B0B0F);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                if (url == null) return false;
                if (url.startsWith(SCHEME)) {
                    handleCommand(url.substring(SCHEME.length()));
                    return true;
                }
                if (url.startsWith("http://") || url.startsWith("https://") || url.startsWith("mailto:")) {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Throwable ignore) {}
                    return true;
                }
                return false;
            }
        });
    }

    // ---------------- 首页 ----------------

    /** 回到首页并刷新最近记录与本机文件列表。 */
    private void showHome() {
        reader.setVisibility(View.GONE);
        editor.setVisibility(View.GONE);
        web.setVisibility(View.VISIBLE);
        home.setVisibility(View.VISIBLE);
        webLoaded = false;
        renderHome();
    }

    /** 渲染首页：标题、打开按钮、最近打开分组卡片、本机文件浏览器分组卡片。 */
    private void renderHome() {
        home.removeAllViews();
        homeInner = new LinearLayout(this);
        homeInner.setOrientation(LinearLayout.VERTICAL);
        homeInner.setPadding(dp(18), dp(14), dp(18), dp(40));

        TextView big = tv("阅读器", 34, IVORY, true);
        homeInner.addView(big);
        TextView sub = tv("Markdown · 黑金典藏版", 13.5f, GOLD, false);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(-1, -2);
        subLp.topMargin = dp(2);
        subLp.bottomMargin = dp(18);
        homeInner.addView(sub, subLp);

        homeInner.addView(buildOpenCard(), wrapWithBottom(dp(26)));

        // 最近打开
        homeInner.addView(sectionLabel("最近打开"));
        LinearLayout recentCard = cardContainer();
        String saved = prefs.getString(KEY_RECENT, "");
        boolean hasRecent = false;
        if (!saved.isEmpty()) {
            for (String item : saved.split("\n")) {
                final String line = item.trim();
                if (line.isEmpty()) continue;
                int tab = line.indexOf('\t');
                final String name = tab >= 0 ? line.substring(0, tab) : line;
                final String uriStr = tab >= 0 ? line.substring(tab + 1) : "";
                if (hasRecent) recentCard.addView(divider(dp(48)));
                recentCard.addView(buildRow(name, null, new MDIcon(), new Runnable() {
                    public void run() {
                        try { openUri(Uri.parse(uriStr)); } catch (Throwable e) { toast("无法打开该记录"); }
                    }
                }));
                hasRecent = true;
            }
        }
        if (!hasRecent) {
            TextView empty = tv("还没有打开过文档，点上方按钮选择 .md 文件", 14, SUB, false);
            empty.setPadding(dp(14), dp(14), dp(14), dp(14));
            recentCard.addView(empty);
        }
        homeInner.addView(recentCard, wrapWithBottom(dp(22)));

        // 本机文件
        String path = browseDir.getAbsolutePath();
        homeInner.addView(sectionLabel("浏览本机文件"));
        TextView pv = tv(path, 11.5f, SUB, false);
        pv.setPadding(dp(4), 0, dp(4), dp(8));
        pv.setSingleLine(true);
        pv.setEllipsize(TextUtils.TruncateAt.START);
        homeInner.addView(pv);

        LinearLayout fileCard = cardContainer();
        boolean anyRow = false;
        final String rootPath = Environment.getExternalStorageDirectory().getAbsolutePath();
        if (!path.equals(rootPath)) {
            fileCard.addView(buildRow("返回上一级", null, new UpIcon(), new Runnable() {
                public void run() {
                    File p = browseDir.getParentFile();
                    if (p != null) { browseDir = p; renderHome(); }
                }
            }));
            anyRow = true;
        }
        File[] all = browseDir.listFiles();
        if (all != null) {
            List<File> dirs = new ArrayList<File>();
            List<File> mds = new ArrayList<File>();
            for (File f : all) {
                if (f.isDirectory() && !f.getName().startsWith(".")) dirs.add(f);
                else if (f.isFile() && isMd(f.getName())) mds.add(f);
            }
            Comparator<File> cmp = new Comparator<File>() {
                public int compare(File a, File b) {
                    return a.getName().toLowerCase(Locale.US).compareTo(b.getName().toLowerCase(Locale.US));
                }
            };
            Collections.sort(dirs, cmp);
            Collections.sort(mds, cmp);
            for (final File d : dirs) {
                if (anyRow) fileCard.addView(divider(dp(48)));
                fileCard.addView(buildRow(d.getName(), null, new FolderIcon(), new Runnable() {
                    public void run() { browseDir = d; renderHome(); }
                }));
                anyRow = true;
            }
            for (final File f : mds) {
                if (anyRow) fileCard.addView(divider(dp(48)));
                fileCard.addView(buildRow(f.getName(), null, new MDIcon(), new Runnable() {
                    public void run() { openFile(f); }
                }));
                anyRow = true;
            }
        }
        if (!anyRow) {
            TextView empty = tv("这个目录里没有 .md 文件", 14, SUB, false);
            empty.setPadding(dp(14), dp(14), dp(14), dp(14));
            fileCard.addView(empty);
        }
        homeInner.addView(fileCard);

        home.addView(homeInner, new ScrollView.LayoutParams(-1, -2));
    }

    private LinearLayout.LayoutParams wrapWithBottom(float mb) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(mb);
        return lp;
    }

    private TextView sectionLabel(String text) {
        TextView t = tv(text, 12.5f, GOLD_DARK, true);
        t.setPadding(dp(6), 0, 0, dp(7));
        return t;
    }

    private LinearLayout cardContainer() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackgroundDrawable(rd(0xCC17171E, 18, 0x38D4AF37, 0.5f));
        return c;
    }

    private View divider(int leftMargin) {
        View v = new View(this);
        v.setBackgroundColor(GOLD_LINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(0.5f)));
        lp.leftMargin = leftMargin;
        v.setLayoutParams(lp);
        return v;
    }

    /** 首页主按钮：金色渐变卡片，点击打开系统文件选择器。 */
    private View buildOpenCard() {
        LinearLayout open = new LinearLayout(this);
        open.setOrientation(LinearLayout.HORIZONTAL);
        open.setGravity(Gravity.CENTER_VERTICAL);
        open.setPadding(dp(16), dp(15), dp(16), dp(15));
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFFEBCB7E, 0xFFC39745, 0xFFA87A2C});
        g.setCornerRadius(dp(18));
        open.setBackgroundDrawable(g);
        press(open);

        TextView plus = tv("＋", 22, 0xFF1A140A, true);
        plus.setGravity(Gravity.CENTER);
        plus.setBackgroundDrawable(rd(0x261A140A, 20));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(dp(40), dp(40));
        plp.rightMargin = dp(14);
        open.addView(plus, plp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(tv("打开 Markdown 文件", 17, 0xFF1A140A, true));
        TextView s = tv("从手机里选择 .md 文档阅读", 12.5f, 0xCC1A140A, false);
        s.setPadding(0, dp(2), 0, 0);
        texts.addView(s);
        open.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView arrow = tv("›", 24, 0xB31A140A, false);
        open.addView(arrow);

        open.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { openPicker(); }
        });
        return open;
    }

    /** 通用列表行：前置图标 + 标题 + 右侧箭头，按压时降低透明度模拟 iOS 高亮。 */
    private View buildRow(String title, String subtitle, Drawable icon, final Runnable click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(11), dp(12), dp(11));
        row.setBackgroundColor(Color.TRANSPARENT);
        press(row);

        if (icon != null) {
            View iv = new View(this);
            iv.setBackgroundDrawable(icon);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(28), dp(28));
            ilp.rightMargin = dp(12);
            row.addView(iv, ilp);
        }
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = tv(title, 15.5f, IVORY, false);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        texts.addView(t, new LinearLayout.LayoutParams(-1, -2));
        if (subtitle != null) {
            TextView st = tv(subtitle, 12, SUB, false);
            st.setSingleLine(true);
            texts.addView(st);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView chev = tv("›", 22, 0xFF6B5A38, false);
        chev.setPadding(dp(6), 0, 0, 0);
        row.addView(chev);

        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { click.run(); }
        });
        return row;
    }

    private static boolean isMd(String name) {
        String n = name.toLowerCase(Locale.US);
        return n.endsWith(".md") || n.endsWith(".markdown") || n.endsWith(".mdown") || n.endsWith(".mkd");
    }

    // ---------------- 打开文件 ----------------

    /** 处理外部打开请求（ACTION_VIEW + file/content URI）。 */
    private void handleIntent(Intent intent) {
        if (intent == null) return;
        Uri uri = intent.getData();
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && uri != null) openUri(uri);
    }

    /** 调起系统文件选择器（ACTION_GET_CONTENT，任意类型，兼容各家文件管理器）。 */
    private void openPicker() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("*/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(Intent.createChooser(i, "选择 Markdown 文件"), REQ_PICK);
        } catch (Throwable e) { toast("打不开文件选择器"); }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_PICK && res == RESULT_OK && data != null && data.getData() != null) {
            openUri(data.getData());
        }
    }

    /** 打开本地 File 对象：按 UTF-8 读取（自动去 BOM），记录路径用于保存回原文件。 */
    private void openFile(File f) {
        try {
            byte[] data = readAll(new FileInputStream(f), MAX_BYTES);
            String text = new String(data, "UTF-8");
            if (text.length() > 0 && text.charAt(0) == '\uFEFF') text = text.substring(1);
            currentRaw = text;
            currentName = f.getName();
            currentFilePath = f.getAbsolutePath();
            currentBase = f.getParent() == null ? "" : f.getParent();
            currentUri = null;
            showDoc();
            addRecent(currentName, "file://" + currentFilePath);
        } catch (Throwable e) {
            toast("读取失败：" + e.getMessage());
        }
    }

    /** 打开 URI：file:// 直接读文件；content:// 通过 ContentResolver 读取并记住 URI 以便回写。 */
    private void openUri(Uri uri) {
        try {
            String name = queryName(uri);
            String text;
            String baseDir;
            String filePath = "";
            Uri saveUri = null;
            if ("file".equalsIgnoreCase(uri.getScheme())) {
                File f = new File(uri.getPath());
                text = new String(readAll(new FileInputStream(f), MAX_BYTES), "UTF-8");
                name = f.getName();
                baseDir = f.getParent() == null ? "" : f.getParent();
                filePath = f.getAbsolutePath();
            } else {
                InputStream in = getContentResolver().openInputStream(uri);
                if (in == null) throw new Exception("无法读取文件内容");
                text = new String(readAll(in, MAX_BYTES), "UTF-8");
                baseDir = getCacheDir().getAbsolutePath();
                saveUri = uri;
            }
            if (text.length() > 0 && text.charAt(0) == '\uFEFF') text = text.substring(1);
            currentRaw = text;
            currentName = name;
            currentBase = baseDir;
            currentFilePath = filePath;
            currentUri = saveUri;
            showDoc();
            addRecent(name, uri.toString());
        } catch (Throwable e) {
            toast("打开失败：" + e.getMessage());
            showHome();
        }
    }

    private static byte[] readAll(InputStream in, int max) throws Exception {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n, total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > max) throw new Exception("文件过大（上限 12MB）");
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        } finally {
            try { in.close(); } catch (Throwable ignore) {}
        }
    }

    private String queryName(Uri uri) {
        String name = null;
        try {
            Cursor c = getContentResolver().query(uri, null, null, null, null);
            if (c != null) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0 && c.moveToFirst()) name = c.getString(idx);
                c.close();
            }
        } catch (Throwable ignore) {}
        if (name == null) name = uri.getLastPathSegment();
        if (name == null || name.isEmpty()) name = "未命名.md";
        return name;
    }

    /** 写入“最近打开”列表（最多 20 条，去重并置顶）。 */
    private void addRecent(String name, String uriStr) {
        String entry = name + "\t" + uriStr;
        List<String> list = new ArrayList<String>();
        String saved = prefs.getString(KEY_RECENT, "");
        if (!saved.isEmpty()) {
            for (String s : saved.split("\n")) {
                if (!s.trim().isEmpty() && !s.trim().equals(entry)) list.add(s.trim());
            }
        }
        list.add(0, entry);
        while (list.size() > 20) list.remove(list.size() - 1);
        StringBuilder sb = new StringBuilder();
        for (String s : list) sb.append(s).append('\n');
        prefs.edit().putString(KEY_RECENT, sb.toString()).apply();
    }

    // ---------------- 阅读页 ----------------

    /** 显示阅读页并重新渲染当前 Markdown。 */
    private void showDoc() {
        home.setVisibility(View.GONE);
        editor.setVisibility(View.GONE);
        reader.setVisibility(View.VISIBLE);
        web.setVisibility(View.VISIBLE);
        reader.setBackgroundColor(0xFF0B0B0F);
        web.setBackgroundColor(0xFF0B0B0F);
        loadHtml();
    }

    private void loadHtml() {
        MarkdownRenderer.Result r = MarkdownRenderer.render(currentRaw, currentBase);
        headings = r.headings;
        String title = r.title.isEmpty() ? currentName : r.title;
        StringBuilder h = new StringBuilder(32768);
        h.append("<!DOCTYPE html><html><head>")
         .append("<meta charset=\"utf-8\"/>")
         .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1, user-scalable=yes\"/>")
         .append("<style>").append(pageCss()).append("</style></head><body>");
        // 顶栏
        h.append("<header class=\"topbar\"><button class=\"navbtn\" aria-label=\"返回\" onclick=\"md('back')\">")
         .append(ICON_CHEVRON_LEFT).append("</button><div class=\"ttl\">").append(esc(title)).append("</div>")
         .append("<div class=\"spacer\"></div></header>");
        // 正文
        h.append("<main><div class=\"meta\">").append(esc(currentName)).append(" · ")
         .append(r.lineCount).append(" 行 · ").append(currentRaw.length()).append(" 字符</div>");
        if (!r.frontMatter.isEmpty()) {
            h.append("<details class=\"fm\"><summary>文档信息</summary><pre>")
             .append(esc(r.frontMatter)).append("</pre></details>");
        }
        h.append("<article id=\"mdcontent\">").append(r.html).append("</article></main>");

        // 底部悬浮胶囊
        h.append("<nav class=\"bottombar\">");
        h.append(tbtn("目录", ICON_TOC, "openSheet('toc')"));
        h.append(tbtn("搜索", ICON_SEARCH, "openSheet('search')"));
        h.append(tbtn("Aa", "<span style=\"font-weight:700;font-size:17px;letter-spacing:-0.6px;line-height:22px\">Aa</span>", "openSheet('settings')"));
        h.append(tbtn("复制", ICON_COPY, "md('copy')"));
        h.append(tbtn("编辑", ICON_EDIT, "md('edit')"));
        h.append("</nav>");

        // 遮罩 + 面板
        h.append("<div class=\"overlay\" id=\"overlay\" onclick=\"closeSheets()\"></div>");

        // 目录
        h.append("<div class=\"sheet\" id=\"toc\"><div class=\"sheet-inner\"><div class=\"handle\"></div>")
         .append("<div class=\"sheet-title\">目录</div>");
        if (headings.isEmpty()) {
            h.append("<div class=\"searchinfo\" style=\"text-align:center;padding:14px\">此文档没有标题</div>");
        } else {
            for (MarkdownRenderer.Heading hd : headings) {
                int indent = 20 + (Math.min(hd.level, 4) - 1) * 16;
                h.append("<button class=\"toc-item\" style=\"padding-left:").append(indent).append("px;font-weight:")
                 .append(hd.level <= 2 ? "600" : "400").append("\" onclick=\"goTo('").append(hd.id).append("')\">")
                 .append(esc(hd.text)).append("</button>");
            }
        }
        h.append("</div></div>");

        // 搜索
        h.append("<div class=\"sheet\" id=\"search\"><div class=\"sheet-inner\"><div class=\"handle\"></div>")
         .append("<div class=\"searchrow\"><input id=\"q\" type=\"search\" placeholder=\"搜索文档\" autocomplete=\"off\" ")
         .append("oninput=\"onQ(this.value)\" onkeydown=\"if(event.keyCode===13){nextHit(1);return false;}\"/>")
         .append("<button onclick=\"nextHit(-1)\">↑</button><button onclick=\"nextHit(1)\">↓</button>")
         .append("<button class=\"wide\" onclick=\"closeSheets()\">完成</button></div>")
         .append("<div class=\"searchinfo\" id=\"searchCount\"></div></div></div>");

        // 阅读设置（字号）
        h.append("<div class=\"sheet\" id=\"settings\"><div class=\"sheet-inner\"><div class=\"handle\"></div>")
         .append("<div class=\"sheet-title\">阅读设置</div>")
         .append("<div class=\"srow\"><span>字号</span><div class=\"step\"><button onclick=\"fontStep(-1)\">A−</button><span id=\"fsv\">")
         .append(fontSize).append("</span><button onclick=\"fontStep(1)\">A+</button></div></div>")
         .append("<div class=\"searchinfo\" style=\"text-align:center;padding:6px 20px 2px\">黑金主题 · 毛玻璃阅读体验</div>")
         .append("</div></div>");

        h.append("<script>").append(pageJs(fontSize)).append("</script></body></html>");

        String base = (currentBase == null || currentBase.isEmpty()) ? "" :
                ("file://" + currentBase.replace(" ", "%20") + "/");
        webLoaded = true;
        web.loadDataWithBaseURL(base, h.toString(), "text/html", "UTF-8", null);
    }

    private String tbtn(String label, String icon, String onclick) {
        return "<button class=\"tbtn\" onclick=\"" + onclick + "\"><span class=\"ico\">" + icon
                + "</span><span class=\"lbl\">" + label + "</span></button>";
    }

    /**
     * 阅读页全部 CSS：黑金配色变量、毛玻璃顶栏/底部胶囊/面板、Markdown 排版、
     * 安全区变量（--sat/--sab/--sal/--sar）以及暗色玻璃高光。
     */
    private String pageCss() {
        StringBuilder c = new StringBuilder();
        c.append(":root{--fs:").append(fontSize).append("px;")
         .append("--sat:").append(insetTop).append("px;--sab:").append(insetBottom).append("px;")
         .append("--sal:").append(insetLeft).append("px;--sar:").append(insetRight).append("px;")
         .append("--bg:#0B0B0F;--fg:#F3EDE0;--sub:#9E9584;--tint:#D9B45E;--gold:#E8C976;")
         .append("--line:rgba(212,175,55,0.16);--card:rgba(255,255,255,0.045);")
         .append("--glass:rgba(15,15,20,0.62);--glassborder:rgba(212,175,55,0.20);")
         .append("--quotebg:rgba(212,175,55,0.07);--segbg:rgba(255,255,255,0.08);}")
         .append("*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}")
         .append("html,body{margin:0;padding:0;background:#0B0B0F}")
         .append("body{min-height:100vh;color:var(--fg);")
         .append("background:radial-gradient(120% 60% at 88% -6%,rgba(226,190,105,.20) 0%,rgba(226,190,105,.06) 32%,transparent 62%),")
         .append("radial-gradient(95% 55% at -12% 104%,rgba(190,150,75,.16) 0%,transparent 60%),")
         .append("radial-gradient(70% 42% at 50% 56%,rgba(78,84,104,.14) 0%,transparent 72%),")
         .append("linear-gradient(165deg,#13141B 0%,#0B0B10 48%,#0E0E14 100%);background-attachment:fixed;")
         .append("font-family:-apple-system,'SF Pro Text','SF Pro Display','PingFang SC','Noto Sans CJK SC','HarmonyOS Sans SC',system-ui,sans-serif;")
         .append("font-size:var(--fs);line-height:1.72;-webkit-text-size-adjust:100%;word-wrap:break-word;overflow-x:hidden}")
         // 顶栏毛玻璃
         .append(".topbar{position:fixed;top:0;left:0;right:0;height:calc(56px + var(--sat));padding:var(--sat) 6px 0 6px;display:flex;align-items:center;z-index:50;")
         .append("background:var(--glass);-webkit-backdrop-filter:saturate(170%) blur(22px);backdrop-filter:saturate(170%) blur(22px);")
         .append("border-bottom:0.5px solid var(--glassborder);box-shadow:0 1px 20px rgba(0,0,0,.35)}")
         .append(".topbar .ttl{flex:1;text-align:center;font-size:15px;font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;padding:0 4px;letter-spacing:.2px;")
         .append("background:linear-gradient(135deg,#FAF0D8,#E3BE72);-webkit-background-clip:text;background-clip:text;color:transparent}")
         .append(".navbtn{width:44px;height:44px;border:0;background:transparent;color:var(--tint);display:flex;align-items:center;justify-content:center;border-radius:22px;font-family:inherit}")
         .append(".navbtn:active{background:rgba(212,175,55,0.14)}")
         .append(".spacer{width:44px;height:44px}")
         .append("main{padding:calc(76px + var(--sat)) calc(22px + var(--sar)) calc(156px + var(--sab)) calc(22px + var(--sal));max-width:720px;margin:0 auto}")
         .append(".meta{font-size:12.5px;color:var(--sub);margin:0 0 16px;letter-spacing:.2px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}")
         // 正文排版
         .append("h1,h2,h3,h4,h5,h6{font-weight:700;letter-spacing:-0.02em;line-height:1.28;margin:1.55em 0 .55em;color:var(--fg)}")
         .append("h1{font-size:1.95em;margin-top:.45em;letter-spacing:-0.035em;line-height:1.22;")
         .append("background:linear-gradient(135deg,#FBF2DC 0%,#EDCF87 55%,#C99B4A 100%);-webkit-background-clip:text;background-clip:text;color:transparent}")
         .append("h2{font-size:1.45em;padding-bottom:.32em;border-bottom:0.5px solid rgba(212,175,55,0.28)}")
         .append("h3{font-size:1.22em;color:#F6EFDF}h4{font-size:1.08em}h5,h6{font-size:1em;color:var(--sub)}")
         .append("p{margin:.72em 0}")
         .append("a{color:var(--gold);text-decoration:none}")
         .append("strong{font-weight:700;color:#FCF6E7}")
         .append("ul,ol{padding-left:1.45em;margin:.6em 0}")
         .append("li{margin:.28em 0;padding-left:.08em}")
         .append("li::marker{color:var(--tint)}")
         .append("blockquote{margin:1em 0;padding:.65em 1em;background:var(--quotebg);border-left:3px solid var(--tint);border-radius:0 12px 12px 0;color:#D8CFBC}")
         .append("blockquote p:first-child{margin-top:0}blockquote p:last-child{margin-bottom:0}")
         .append("code{font-family:ui-monospace,'SF Mono',Menlo,monospace;font-size:.86em;padding:.16em .38em;color:#EBCB7E;background:rgba(212,175,55,0.09);border-radius:6px;border:0.5px solid rgba(212,175,55,0.16)}")
         .append("pre.code{margin:1em 0;padding:14px 16px;background:rgba(255,255,255,0.035);border:0.5px solid rgba(212,175,55,0.18);border-radius:14px;overflow-x:auto;line-height:1.55;box-shadow:inset 0 1px 0 rgba(255,255,255,0.04)}")
         .append("pre.code code{background:transparent;border:0;padding:0;font-size:.84em;color:#E6DDCB}")
         .append("img{max-width:100%;height:auto;border-radius:14px;display:block;margin:1em auto}")
         .append("hr{border:0;height:1px;background:linear-gradient(90deg,transparent,rgba(212,175,55,0.45),transparent);margin:1.8em 0}")
         .append(".tablewrap{margin:1em 0;border-radius:14px;border:0.5px solid rgba(212,175,55,0.20);overflow-x:auto;background:rgba(255,255,255,0.025)}")
         .append("table{border-collapse:collapse;width:100%;font-size:.92em}")
         .append("th,td{padding:9px 12px;text-align:left;border-bottom:0.5px solid var(--line);border-right:0.5px solid var(--line)}")
         .append("th{background:rgba(212,175,55,0.10);font-weight:600;color:#F0D89E}tr:last-child td{border-bottom:0}th:last-child,td:last-child{border-right:0}")
         .append("mark{background:#E8C976;color:#1A140A;border-radius:4px;padding:0 2px}")
         .append("del{color:var(--sub)}")
         .append("input[type=checkbox]{accent-color:#D9B45E;width:1.05em;height:1.05em;vertical-align:-0.16em;margin-right:.35em}")
         .append("details.fm{margin:0 0 16px;border:0.5px solid rgba(212,175,55,0.20);border-radius:14px;background:var(--card);font-size:.85em;overflow:hidden}")
         .append("details.fm summary{padding:10px 14px;color:var(--tint);font-weight:500}")
         .append("details.fm pre{margin:0;padding:0 14px 12px;white-space:pre-wrap;font-family:ui-monospace,Menlo,monospace;color:#E6DDCB}")
         // 底部胶囊
         .append(".bottombar{position:fixed;left:50%;transform:translateX(-50%);bottom:calc(20px + var(--sab));display:flex;z-index:50;")
         .append("background:linear-gradient(180deg,rgba(32,30,34,0.72),rgba(14,14,18,0.70));")
         .append("-webkit-backdrop-filter:saturate(170%) blur(26px);backdrop-filter:saturate(170%) blur(26px);")
         .append("border:0.5px solid rgba(212,175,55,0.34);border-radius:32px;padding:6px 8px;")
         .append("box-shadow:0 14px 44px rgba(0,0,0,.60),0 0 26px rgba(212,175,55,.12),inset 0 1px 0 rgba(255,255,255,.08)}")
         .append(".tbtn{border:0;background:transparent;color:#E4C173;min-width:54px;height:50px;padding:3px 5px;display:flex;flex-direction:column;align-items:center;justify-content:center;border-radius:24px;font-family:inherit}")
         .append(".tbtn:active{background:rgba(212,175,55,0.16)}")
         .append(".tbtn .ico{height:24px;display:flex;align-items:center;justify-content:center}")
         .append(".tbtn .lbl{font-size:10px;margin-top:1px;font-weight:500;letter-spacing:.3px;color:#C9B487}")
         .append(".tbtn svg{display:block}")
         // 面板
         .append(".overlay{position:fixed;left:0;top:0;right:0;bottom:0;background:rgba(0,0,0,.42);opacity:0;pointer-events:none;transition:opacity .25s;z-index:60}")
         .append(".overlay.show{opacity:1;pointer-events:auto}")
         .append(".sheet{position:fixed;left:0;right:0;bottom:0;z-index:70;transform:translateY(110%);transition:transform .34s cubic-bezier(.32,.72,0,1);padding:0 10px calc(12px + var(--sab));pointer-events:none}")
         .append(".sheet.show{transform:translateY(0);pointer-events:auto}")
         .append(".sheet-inner{background:linear-gradient(180deg,rgba(30,28,32,0.78),rgba(14,14,18,0.80));")
         .append("-webkit-backdrop-filter:saturate(170%) blur(30px);backdrop-filter:saturate(170%) blur(30px);")
         .append("border:0.5px solid rgba(212,175,55,0.28);border-radius:24px;padding:8px 0 14px;max-height:70vh;overflow-y:auto;")
         .append("box-shadow:0 -10px 46px rgba(0,0,0,.55),0 0 26px rgba(212,175,55,.08),inset 0 1px 0 rgba(255,255,255,.06)}")
         .append(".handle{width:36px;height:5px;border-radius:3px;background:var(--tint);opacity:.55;margin:2px auto 10px}")
         .append(".sheet-title{font-size:15px;font-weight:700;text-align:center;padding:0 0 8px;color:#F3E7CB}")
         .append(".srow{display:flex;align-items:center;justify-content:space-between;padding:11px 20px;font-size:15px;color:var(--fg)}")
         .append(".step{display:flex;align-items:center}")
         .append(".step button{border:0;background:var(--segbg);color:var(--tint);width:40px;height:32px;border-radius:9px;font-size:14px;font-weight:600;font-family:inherit}")
         .append(".step span{min-width:38px;text-align:center;font-weight:600;font-variant-numeric:tabular-nums;color:#F0D89E}")
         .append(".toc-item{display:block;width:100%;border:0;background:transparent;text-align:left;color:var(--fg);font-size:15px;padding:10px 20px;font-family:inherit;line-height:1.4}")
         .append(".toc-item:active{background:rgba(212,175,55,0.14)}")
         .append(".searchrow{display:flex;align-items:center;padding:4px 14px 8px}")
         .append(".searchrow input{flex:1;min-width:0;border:0;outline:none;background:var(--segbg);color:var(--fg);border-radius:11px;padding:10px 12px;font-size:15px;font-family:inherit;margin-right:6px}")
         .append(".searchrow button{border:0;background:var(--segbg);color:var(--tint);height:40px;min-width:38px;padding:0 8px;border-radius:11px;font-size:15px;font-weight:600;font-family:inherit;margin-left:4px}")
         .append(".searchrow button.wide{font-size:13px;padding:0 10px}")
         .append(".searchinfo{font-size:12px;color:var(--sub);padding:0 20px 6px}")
         .append("mark.md-hit{background:#E8C976;color:#1A140A;border-radius:3px;padding:0}")
         .append("mark.md-hit.active{background:#FF9F43}");
        return c.toString();
    }

    /**
     * 阅读页交互脚本：目录滚动、字号增减、搜索高亮与前后跳转、
     * 通过 mdreader:// 协议把复制/编辑/返回动作交回原生处理。
     */
    private String pageJs(int fs) {
        StringBuilder j = new StringBuilder();
        j.append("var fs=").append(fs).append(";")
         .append("function md(u){location.href='mdreader://'+u;}")
         .append("function openSheet(id){document.getElementById('overlay').classList.add('show');")
         .append("var e=document.querySelectorAll('.sheet');for(var i=0;i<e.length;i++)e[i].classList.remove('show');")
         .append("document.getElementById(id).classList.add('show');")
         .append("if(id==='search'){setTimeout(function(){document.getElementById('q').focus();},330);}}")
         .append("function closeSheets(){document.getElementById('overlay').classList.remove('show');")
         .append("if(document.getElementById('search').classList.contains('show')){clearHits();document.getElementById('q').value='';document.getElementById('searchCount').textContent='';}")
         .append("var e=document.querySelectorAll('.sheet');for(var i=0;i<e.length;i++)e[i].classList.remove('show');}")
         .append("function goTo(id){closeSheets();var el=document.getElementById(id);if(!el)return;")
         .append("var y=el.getBoundingClientRect().top+window.pageYOffset-72;window.scrollTo({top:y,behavior:'smooth'});}")
         .append("function fontStep(d){fs=Math.max(12,Math.min(26,fs+d));")
         .append("document.documentElement.style.setProperty('--fs',fs+'px');")
         .append("document.getElementById('fsv').textContent=fs;md('font?size='+fs);}")
         .append("var hits=[],curHit=-1,qt=null;")
         .append("function onQ(v){if(qt)clearTimeout(qt);qt=setTimeout(function(){doSearch(v);},220);}")
         .append("function clearHits(){var ms=document.querySelectorAll('mark.md-hit');")
         .append("for(var i=0;i<ms.length;i++){var m=ms[i],p=m.parentNode;p.replaceChild(document.createTextNode(m.textContent),m);}")
         .append("if(ms.length)document.getElementById('mdcontent').normalize();hits=[];curHit=-1;}")
         .append("function doSearch(q){clearHits();if(!q){document.getElementById('searchCount').textContent='';return;}")
         .append("var root=document.getElementById('mdcontent');var tw=document.createTreeWalker(root,NodeFilter.SHOW_TEXT,null,false);")
         .append("var nodes=[],n;while((n=tw.nextNode())){var pe=n.parentNode;if(pe&&pe.closest&&pe.closest('mark.md-hit'))continue;nodes.push(n);}")
         .append("var ql=q.toLowerCase();for(var i=0;i<nodes.length;i++){var node=nodes[i],text=node.nodeValue,lt=text.toLowerCase(),idx=lt.indexOf(ql);")
         .append("if(idx<0)continue;var frag=document.createDocumentFragment(),last=0;")
         .append("while(idx>=0){if(idx>last)frag.appendChild(document.createTextNode(text.slice(last,idx)));")
         .append("var mk=document.createElement('mark');mk.className='md-hit';mk.textContent=text.slice(idx,idx+q.length);")
         .append("frag.appendChild(mk);hits.push(mk);last=idx+q.length;idx=lt.indexOf(ql,last);}")
         .append("if(last<text.length)frag.appendChild(document.createTextNode(text.slice(last)));")
         .append("node.parentNode.replaceChild(frag,node);}")
         .append("document.getElementById('searchCount').textContent=hits.length?('1 / '+hits.length):'无结果';")
         .append("if(hits.length){curHit=0;showHit();}}")
         .append("function showHit(){if(curHit<0||curHit>=hits.length)return;")
         .append("for(var i=0;i<hits.length;i++)hits[i].classList.remove('active');var h=hits[curHit];h.classList.add('active');")
         .append("var y=h.getBoundingClientRect().top+window.pageYOffset-window.innerHeight*0.42;")
         .append("window.scrollTo({top:y,behavior:'smooth'});")
         .append("document.getElementById('searchCount').textContent=(curHit+1)+' / '+hits.length;}")
         .append("function nextHit(d){if(!hits.length)return;curHit=(curHit+d+hits.length)%hits.length;showHit();}");
        return j.toString();
    }

    // ---------------- 命令回调 ----------------

    /** 处理网页端通过 mdreader:// 协议发来的命令（字号、返回、复制原文、进入编辑）。 */
    private void handleCommand(String cmd) {
        if (cmd.startsWith("font?size=")) {
            try {
                fontSize = Math.max(12, Math.min(26, Integer.parseInt(cmd.substring(10).trim())));
                prefs.edit().putInt(KEY_FONT, fontSize).apply();
            } catch (Throwable ignore) {}
        } else if (cmd.equals("back")) {
            showHome();
        } else if (cmd.equals("copy")) {
            copyToClipboard("Markdown 原文", currentRaw, "已复制原文");
        } else if (cmd.equals("edit")) {
            openEditor();
        }
    }

    /** 把文本写入系统剪贴板并提示。 */
    private void copyToClipboard(String label, String text, String toastMsg) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText(label, text == null ? "" : text));
            toast(toastMsg);
        } catch (Throwable e) {
            toast("复制失败：" + e.getMessage());
        }
    }

    // ---------------- 编辑器 ----------------

    /** 构建编辑页：顶栏（取消/标题/保存）+ 多行 EditText + 底部（复制原文/复制修改后）。 */
    private LinearLayout buildEditor() {
        LinearLayout ed = new LinearLayout(this);
        ed.setOrientation(LinearLayout.VERTICAL);
        ed.setBackgroundColor(EDITOR_BG);

        editTop = new LinearLayout(this);
        editTop.setOrientation(LinearLayout.HORIZONTAL);
        editTop.setGravity(Gravity.CENTER_VERTICAL);
        editTop.setPadding(dp(6), dp(2), dp(6), dp(2));
        editTop.setBackgroundColor(EDITOR_BG);
        editCancel = textButton("取消");
        editSave = textButton("保存");
        editTitle = tv("编辑", 17, IVORY, true);
        editTitle.setGravity(Gravity.CENTER);
        editTop.addView(editCancel, new LinearLayout.LayoutParams(dp(64), dp(46)));
        editTop.addView(editTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        editTop.addView(editSave, new LinearLayout.LayoutParams(dp(64), dp(46)));
        ed.addView(editTop, new LinearLayout.LayoutParams(-1, dp(50)));

        editDivider1 = new View(this);
        editDivider1.setBackgroundColor(GOLD_LINE);
        ed.addView(editDivider1, new LinearLayout.LayoutParams(-1, Math.max(1, dp(0.5f))));

        editText = new EditText(this);
        editText.setBackgroundColor(Color.TRANSPARENT);
        editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        editText.setGravity(Gravity.TOP | Gravity.START);
        editText.setPadding(dp(18), dp(16), dp(18), dp(16));
        editText.setLineSpacing(dp(5), 1f);
        editText.setVerticalScrollBarEnabled(true);
        editText.setTextColor(IVORY);
        editText.setHintTextColor(SUB);
        editText.setHighlightColor(0x55D4AF37);
        ed.addView(editText, new LinearLayout.LayoutParams(-1, 0, 1f));

        editDivider2 = new View(this);
        editDivider2.setBackgroundColor(GOLD_LINE);
        ed.addView(editDivider2, new LinearLayout.LayoutParams(-1, Math.max(1, dp(0.5f))));

        editBottom = new LinearLayout(this);
        editBottom.setOrientation(LinearLayout.HORIZONTAL);
        editBottom.setBackgroundColor(EDITOR_BG);
        editBottom.setPadding(dp(16), dp(10), dp(16), dp(12));
        copyRawBtn = pillButton("复制原文");
        copyEditedBtn = pillButton("复制修改后");
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, dp(44), 1f);
        b1.rightMargin = dp(6);
        LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0, dp(44), 1f);
        b2.leftMargin = dp(6);
        editBottom.addView(copyRawBtn, b1);
        editBottom.addView(copyEditedBtn, b2);
        ed.addView(editBottom, new LinearLayout.LayoutParams(-1, -2));

        editCancel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { requestCancelEdit(); }
        });
        editSave.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { saveEdited(); }
        });
        copyRawBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { copyToClipboard("Markdown 原文", currentRaw, "已复制原文"); }
        });
        copyEditedBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                copyToClipboard("Markdown 修改内容", editText.getText().toString(), "已复制修改后的内容");
            }
        });
        return ed;
    }

    private Button textButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(16);
        b.setAllCaps(false);
        b.setTextColor(GOLD_BRIGHT);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setMinWidth(0);
        b.setMinHeight(0);
        b.setPadding(0, 0, 0, 0);
        if ("保存".equals(text)) b.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        return b;
    }

    private TextView pillButton(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(14.5f);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        t.setTextColor(GOLD_BRIGHT);
        t.setBackgroundDrawable(rd(0x1FD4AF37, 12, 0x33D4AF37, 0.5f));
        press(t);
        return t;
    }

    /** 进入编辑模式，用当前原文填充 EditText。 */
    private void openEditor() {
        editText.setTextColor(IVORY);
        editText.setTextSize(fontSize);
        editText.setText(currentRaw);
        editText.setSelection(0);
        editTop.setBackgroundColor(EDITOR_BG);
        home.setVisibility(View.GONE);
        web.setVisibility(View.GONE);
        editor.setVisibility(View.VISIBLE);
        reader.setVisibility(View.VISIBLE);
    }

    /** 取消编辑：若内容有改动则弹出确认框，避免误丢修改。 */
    private void requestCancelEdit() {
        String edited = editText.getText().toString();
        if (edited.equals(currentRaw)) { closeEditor(); return; }
        AlertDialog.Builder b = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog);
        b.setTitle("放弃修改？")
                .setMessage("修改的内容还没有保存。")
                .setPositiveButton("继续编辑", null)
                .setNegativeButton("放弃", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { closeEditor(); }
                }).show();
    }

    private void closeEditor() {
        editor.setVisibility(View.GONE);
        web.setVisibility(View.VISIBLE);
        showDoc();
    }

    /**
     * 保存修改：优先写回原 content URI，其次写回原文件；
     * 两者都失败时自动另存副本到 Download/DSH-Go/编辑副本/ 并更新当前路径。
     */
    private void saveEdited() {
        String text = editText.getText().toString();
        boolean ok = false;
        boolean fallback = false;
        String where = "";
        File savedFile = null;
        if (currentUri != null && !"file".equalsIgnoreCase(currentUri.getScheme())) {
            try {
                OutputStream os = getContentResolver().openOutputStream(currentUri, "wt");
                if (os != null) {
                    os.write(text.getBytes("UTF-8"));
                    os.flush();
                    os.close();
                    ok = true;
                    where = "已保存";
                }
            } catch (Throwable ignore) {}
        }
        if (!ok && currentFilePath != null && !currentFilePath.isEmpty()) {
            try {
                FileOutputStream fos = new FileOutputStream(new File(currentFilePath));
                fos.write(text.getBytes("UTF-8"));
                fos.close();
                ok = true;
                where = "已保存到原文件";
            } catch (Throwable ignore) {}
        }
        if (!ok) {
            try {
                File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                        "DSH-Go/编辑副本");
                if (!dir.exists()) dir.mkdirs();
                File f = new File(dir, currentName);
                FileOutputStream fos = new FileOutputStream(f);
                fos.write(text.getBytes("UTF-8"));
                fos.close();
                ok = true;
                fallback = true;
                savedFile = f;
                where = "已保存副本：" + f.getAbsolutePath();
            } catch (Throwable e) {
                where = "保存失败：" + e.getMessage();
            }
        }
        toast(where);
        if (!ok) return;
        if (fallback && savedFile != null) {
            currentFilePath = savedFile.getAbsolutePath();
            currentBase = savedFile.getParent();
            currentUri = null;
        }
        currentRaw = text;
        closeEditor();
    }

    // ---------------- 图标 ----------------

    private static final String ICON_CHEVRON_LEFT =
            "<svg width=\"22\" height=\"22\" viewBox=\"0 0 24 24\"><path d=\"M15 5l-7 7 7 7\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2.4\" stroke-linecap=\"round\" stroke-linejoin=\"round\"/></svg>";
    private static final String ICON_TOC =
            "<svg width=\"22\" height=\"22\" viewBox=\"0 0 24 24\"><path d=\"M8 6h12M8 12h12M8 18h12\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\"/>"
            + "<circle cx=\"4\" cy=\"6\" r=\"1.3\" fill=\"currentColor\"/><circle cx=\"4\" cy=\"12\" r=\"1.3\" fill=\"currentColor\"/><circle cx=\"4\" cy=\"18\" r=\"1.3\" fill=\"currentColor\"/></svg>";
    private static final String ICON_SEARCH =
            "<svg width=\"22\" height=\"22\" viewBox=\"0 0 24 24\"><circle cx=\"10.5\" cy=\"10.5\" r=\"6.5\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\"/>"
            + "<path d=\"M15.5 15.5L20 20\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\"/></svg>";
    private static final String ICON_COPY =
            "<svg width=\"22\" height=\"22\" viewBox=\"0 0 24 24\"><rect x=\"8\" y=\"8\" width=\"12\" height=\"12\" rx=\"3\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\"/>"
            + "<path d=\"M16 8V6a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v8a2 2 0 0 0 2 2h2\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\"/></svg>";
    private static final String ICON_EDIT =
            "<svg width=\"22\" height=\"22\" viewBox=\"0 0 24 24\"><path d=\"M4 20h4L19 9l-4-4L4 16v4z\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linejoin=\"round\"/>"
            + "<path d=\"M13.5 6.5l4 4\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\"/></svg>";

    // 首页图标：黑金 MD 文档
    private class MDIcon extends Drawable {
        public void draw(Canvas c) {
            int w = getBounds().width(), h = getBounds().height();
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(0xFF181922);
            c.drawRoundRect(new RectF(0, 0, w, h), w * 0.28f, w * 0.28f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, w * 0.045f));
            p.setColor(0x88D4AF37);
            c.drawRoundRect(new RectF(w * 0.04f, h * 0.04f, w * 0.96f, h * 0.96f), w * 0.25f, w * 0.25f, p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFFE8C976);
            p.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            p.setTextSize(w * 0.38f);
            p.setTextAlign(Paint.Align.CENTER);
            Paint.FontMetrics fm = p.getFontMetrics();
            c.drawText("MD", w / 2f, h / 2f - (fm.ascent + fm.descent) / 2f, p);
        }
        public void setAlpha(int a) {}
        public void setColorFilter(ColorFilter cf) {}
        public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    // 首页图标：金色文件夹
    private class FolderIcon extends Drawable {
        public void draw(Canvas c) {
            int w = getBounds().width(), h = getBounds().height();
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(0xFFB88A3B);
            c.drawRoundRect(new RectF(w * 0.06f, h * 0.20f, w * 0.46f, h * 0.50f), h * 0.1f, h * 0.1f, p);
            p.setColor(0xFFE8C976);
            c.drawRoundRect(new RectF(w * 0.06f, h * 0.32f, w * 0.94f, h * 0.84f), h * 0.13f, h * 0.13f, p);
            Paint lp = new Paint(Paint.ANTI_ALIAS_FLAG);
            lp.setColor(0x40FFFFFF);
            c.drawRoundRect(new RectF(w * 0.14f, h * 0.40f, w * 0.86f, h * 0.44f), h * 0.02f, h * 0.02f, lp);
        }
        public void setAlpha(int a) {}
        public void setColorFilter(ColorFilter cf) {}
        public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    // 首页图标：返回上级
    private class UpIcon extends Drawable {
        public void draw(Canvas c) {
            int w = getBounds().width(), h = getBounds().height();
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(0x26D4AF37);
            c.drawCircle(w / 2f, h / 2f, w * 0.46f, p);
            p.setColor(0xFFE8C976);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(w * 0.09f);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            android.graphics.Path path = new android.graphics.Path();
            path.moveTo(w * 0.5f, h * 0.68f);
            path.lineTo(w * 0.5f, h * 0.34f);
            path.moveTo(w * 0.34f, h * 0.49f);
            path.lineTo(w * 0.5f, h * 0.33f);
            path.lineTo(w * 0.66f, h * 0.49f);
            c.drawPath(path, p);
        }
        public void setAlpha(int a) {}
        public void setColorFilter(ColorFilter cf) {}
        public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    // ---------------- 带光感的黑金氛围背景 ----------------

    /**
     * 首页氛围背景：曜石黑渐变 + 暖金主光晕 + 冷调微光，营造“有光感的黑”。
     */
    private class AmbientView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        AmbientView(Context c) { super(c); }
        @Override protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
            bg.setShader(new LinearGradient(0, 0, w * 0.6f, h,
                    new int[]{0xFF15161D, 0xFF0C0C11, 0xFF08080B}, null, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, bg);
            // 暖金光晕（主光感来源）
            blob(canvas, w * 1.02f, h * 0.02f, w * 1.15f, 0x66E2BE69);
            blob(canvas, w * -0.12f, h * 0.42f, w * 1.0f, 0x38BE964B);
            // 冷调微光，让黑不发死
            blob(canvas, w * 0.92f, h * 0.94f, w * 1.05f, 0x3A5A6482);
            blob(canvas, w * 0.10f, h * 0.06f, w * 0.8f, 0x264A5670);
        }
        private void blob(Canvas canvas, float cx, float cy, float r, int color) {
            int transparent = color & 0x00FFFFFF;
            RadialGradient g = new RadialGradient(cx, cy, r, new int[]{color, transparent}, null, Shader.TileMode.CLAMP);
            paint.setShader(g);
            canvas.drawCircle(cx, cy, r, paint);
        }
    }

    // ---------------- 杂项 ----------------

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private void toast(final String msg) {
        runOnUiThread(new Runnable() {
            public void run() { Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show(); }
        });
    }
}
