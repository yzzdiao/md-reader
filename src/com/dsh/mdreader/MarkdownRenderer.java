/*
 * MD Reader (黑金版) — 轻量 Markdown 渲染器
 * Copyright (c) 2026 YG. All rights reserved.
 * License: see LICENSE file in the project root (commercial use requires permission).
 *
 * 文件说明：
 *   不依赖任何第三方库，把 Markdown 文本转换成 HTML 片段，供 WebView 展示。
 *   支持：YAML front matter、ATX/Setext 标题、段落、加粗/斜体/删除线/高亮、
 *   有序/无序/任务列表（含嵌套）、引用、围栏代码块、表格（对齐）、分隔线、
 *   行内代码、链接、图片、自动链接；并输出标题列表供“目录”跳转使用。
 *
 * 安全：所有原始文本都经过 HTML 转义，链接协议做了白名单过滤。
 */
package com.dsh.mdreader;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 轻量 Markdown -> HTML 渲染器，无第三方依赖，支持常用 GFM 语法。 */
public class MarkdownRenderer {
    public static class Heading {
        public final String text;
        public final String id;
        public final int level;
        Heading(String text, String id, int level) {
            this.text = text;
            this.id = id;
            this.level = level;
        }
    }

    public static class Result {
        public String html = "";
        public String title = "";
        public String frontMatter = "";
        public List<Heading> headings = new ArrayList<Heading>();
        public int lineCount = 0;
    }

    private static final Pattern ATX = Pattern.compile("^\\s{0,3}(#{1,6})\\s+(.*?)\\s*#*\\s*$");
    private static final Pattern HR = Pattern.compile("^\\s{0,3}([-*_])(?:\\s*\\1){2,}\\s*$");
    private static final Pattern FENCE = Pattern.compile("^\\s{0,3}(`{3,}|~{3,})\\s*([^`~]*)$");
    private static final Pattern QUOTE = Pattern.compile("^\\s{0,3}>\\s?(.*)$");
    private static final Pattern UL = Pattern.compile("^(\\s*)([-*+])\\s+(.*)$");
    private static final Pattern OL = Pattern.compile("^(\\s*)(\\d+)[.)]\\s+(.*)$");
    private static final Pattern TABLE_SEP = Pattern.compile("^\\s*\\|?\\s*:?-{3,}:?\\s*(\\|\\s*:?-{3,}:?\\s*)+\\|?\\s*$");
    private static final Pattern TASK = Pattern.compile("^\\[([ xX])\\]\\s+(.*)$");
    private static final Pattern CODE_SPAN = Pattern.compile("(`+)(.+?)\\1");
    private static final Pattern IMG = Pattern.compile("!\\[([^\\]]*)\\]\\(([^)\\s]+)(?:\\s+\"[^\"]*\")?\\)");
    private static final Pattern LINK = Pattern.compile("\\[([^\\]]+)\\]\\(([^)\\s]+)(?:\\s+\"[^\"]*\")?\\)");
    private static final Pattern AUTOLINK = Pattern.compile("<(https?://[^>]+)>");
    private static final Pattern BARE_URL = Pattern.compile("(?<![>=\"'(])(https?://[^\\s<>\"'\\)]+)");

    private final List<Heading> headings = new ArrayList<Heading>();
    private String imageBase = "";

    /** 无图片基准目录的渲染入口。 */
    public static Result render(String markdown) {
        return new MarkdownRenderer().renderDoc(markdown, "");
    }

    /** 渲染入口；imageBaseDir 为 md 所在目录，用于解析相对路径图片。 */
    public static Result render(String markdown, String imageBaseDir) {
        return new MarkdownRenderer().renderDoc(markdown, imageBaseDir);
    }

    /** 主解析循环：逐行扫描 Markdown 并拼装 HTML，同时收集标题。 */
    private Result renderDoc(String markdown, String imageBaseDir) {
        this.imageBase = imageBaseDir == null ? "" : imageBaseDir;
        Result r = new Result();
        String src = markdown == null ? "" : markdown.replace("\r\n", "\n").replace('\r', '\n');
        r.lineCount = src.isEmpty() ? 0 : src.split("\n", -1).length;

        // YAML front matter
        if (src.startsWith("---\n")) {
            int end = src.indexOf("\n---", 4);
            if (end > 0) {
                int lineEnd = src.indexOf('\n', end + 1);
                String closeLine = (lineEnd < 0 ? src.substring(end + 1) : src.substring(end + 1, lineEnd)).trim();
                if (closeLine.equals("---")) {
                    String fm = src.substring(4, end);
                    r.frontMatter = fm.trim();
                    src = lineEnd < 0 ? "" : src.substring(lineEnd + 1);
                    Matcher tm = Pattern.compile("(?m)^title\\s*:\\s*[\"']?(.+?)[\"']?\\s*$").matcher(fm);
                    if (tm.find()) r.title = tm.group(1).trim();
                }
            }
        }

        String[] lines = src.split("\n", -1);
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < lines.length) {
            String line = lines[i];

            // 空行
            if (line.trim().isEmpty()) { i++; continue; }

            // 代码块
            Matcher fm = FENCE.matcher(line);
            if (fm.matches()) {
                String marker = fm.group(1);
                char ch = marker.charAt(0);
                int len = marker.length();
                String lang = fm.group(2).trim();
                i++;
                StringBuilder code = new StringBuilder();
                while (i < lines.length) {
                    String cl = lines[i];
                    if (cl.trim().startsWith(String.valueOf(ch)) && cl.trim().replace(String.valueOf(ch), "").length() == 0
                            && cl.trim().length() >= len) { i++; break; }
                    code.append(cl).append('\n');
                    i++;
                }
                out.append("<pre class=\"code\"><code");
                if (!lang.isEmpty()) out.append(" class=\"lang-").append(esc(lang.replaceAll("[^a-zA-Z0-9_-]", ""))).append('"');
                out.append('>').append(esc(code.toString())).append("</code></pre>\n");
                continue;
            }

            // ATX 标题
            Matcher hm = ATX.matcher(line);
            if (hm.matches()) {
                int level = hm.group(1).length();
                String raw = hm.group(2).trim();
                String id = "h" + headings.size();
                String plain = stripInline(raw);
                headings.add(new Heading(plain, id, level));
                if (r.title.isEmpty() && level == 1) r.title = plain;
                out.append("<h").append(level).append(" id=\"").append(id).append("\">")
                   .append(inline(raw)).append("</h").append(level).append(">\n");
                i++;
                continue;
            }

            // 水平线
            if (HR.matcher(line).matches()) { out.append("<hr/>\n"); i++; continue; }

            // 引用块
            if (QUOTE.matcher(line).matches()) {
                StringBuilder q = new StringBuilder();
                while (i < lines.length) {
                    Matcher qm = QUOTE.matcher(lines[i]);
                    if (!qm.matches()) break;
                    q.append(qm.group(1)).append('\n');
                    i++;
                }
                Result sub = new MarkdownRenderer().renderDoc(q.toString(), imageBase);
                headings.addAll(sub.headings);
                out.append("<blockquote>").append(sub.html).append("</blockquote>\n");
                continue;
            }

            // 表格
            if (i + 1 < lines.length && line.contains("|") && TABLE_SEP.matcher(lines[i + 1]).matches()) {
                String[] cols = splitRow(line);
                String[] aligns = splitRow(lines[i + 1]);
                i += 2;
                out.append("<div class=\"tablewrap\"><table><thead><tr>");
                for (int c = 0; c < cols.length; c++) {
                    String a = c < aligns.length ? aligns[c].trim() : "";
                    String style = a.startsWith(":") && a.endsWith(":") ? " style=\"text-align:center\""
                            : (a.endsWith(":") ? " style=\"text-align:right\"" : "");
                    out.append("<th").append(style).append('>').append(inline(cols[c].trim())).append("</th>");
                }
                out.append("</tr></thead><tbody>\n");
                while (i < lines.length && !lines[i].trim().isEmpty() && lines[i].contains("|")) {
                    String[] cells = splitRow(lines[i]);
                    out.append("<tr>");
                    for (int c = 0; c < cols.length; c++) {
                        String cell = c < cells.length ? cells[c].trim() : "";
                        String a = c < aligns.length ? aligns[c].trim() : "";
                        String style = a.startsWith(":") && a.endsWith(":") ? " style=\"text-align:center\""
                                : (a.endsWith(":") ? " style=\"text-align:right\"" : "");
                        out.append("<td").append(style).append('>').append(inline(cell)).append("</td>");
                    }
                    out.append("</tr>\n");
                    i++;
                }
                out.append("</tbody></table></div>\n");
                continue;
            }

            // 列表
            Matcher lm = UL.matcher(line);
            Matcher om = OL.matcher(line);
            if (lm.matches() || om.matches()) {
                boolean isUlStart = lm.matches();
                StringBuilder listHtml = new StringBuilder();
                int baseIndent = lm.matches() ? lm.group(1).length() : om.group(1).length();
                while (i < lines.length) {
                    String cur = lines[i];
                    Matcher ulm = UL.matcher(cur);
                    Matcher olm = OL.matcher(cur);
                    boolean isUl = ulm.matches();
                    boolean isOl = olm.matches();
                    if (!isUl && !isOl) {
                        // 续行（缩进比基准深且不是新列表项）
                        if (!cur.trim().isEmpty() && indentOf(cur) > baseIndent && listHtml.length() > 0) {
                            listHtml.append(" ").append(inline(cur.trim()));
                            i++;
                            continue;
                        }
                        break;
                    }
                    int ind = isUl ? ulm.group(1).length() : olm.group(1).length();
                    if (ind > baseIndent + 3) {
                        // 嵌套列表：把当前行起的子列表递归渲染，附到上一条 li 内
                        StringBuilder nb = new StringBuilder();
                        while (i < lines.length && indentOf(lines[i]) > baseIndent) {
                            nb.append(lines[i]).append('\n');
                            i++;
                        }
                        Result sub = new MarkdownRenderer().renderDoc(nb.toString(), imageBase);
                        headings.addAll(sub.headings);
                        int pos = listHtml.lastIndexOf("</li>");
                        if (pos >= 0) listHtml.insert(pos, sub.html);
                        continue;
                    }
                    if (ind < baseIndent) break;
                    String body = isUl ? ulm.group(3) : olm.group(3);
                    Matcher tm = TASK.matcher(body);
                    String prefix = "";
                    if (tm.matches()) {
                        boolean checked = tm.group(1).equalsIgnoreCase("x");
                        prefix = "<input type=\"checkbox\" disabled" + (checked ? " checked" : "") + "/> ";
                        body = tm.group(2);
                    }
                    listHtml.append("<li>").append(prefix).append(inline(body)).append("</li>\n");
                    i++;
                }
                // 简易包裹：若上次是同类型列表则追加，否则新建
                String tag = isUlStart ? "ul" : "ol";
                boolean sameList = out.length() >= 5 && out.toString().endsWith("</" + tag + ">\n");
                if (sameList) {
                    String close = "</" + tag + ">\n";
                    out.setLength(out.length() - close.length());
                    out.append(listHtml).append(close);
                } else {
                    out.append("<").append(tag).append(">\n").append(listHtml)
                       .append("</").append(tag).append(">\n");
                }
                continue;
            }

            // Setext 标题 / 段落
            StringBuilder para = new StringBuilder();
            int startLine = i;
            while (i < lines.length && !lines[i].trim().isEmpty()) {
                String cur = lines[i];
                if (i > startLine && para.length() > 0) {
                    if (ATX.matcher(cur).matches() || HR.matcher(cur).matches() || FENCE.matcher(cur).matches()
                            || QUOTE.matcher(cur).matches() || UL.matcher(cur).matches() || OL.matcher(cur).matches()
                            || (i + 1 < lines.length && cur.contains("|") && TABLE_SEP.matcher(lines[i + 1]).matches())) {
                        break;
                    }
                    if (cur.matches("^\\s*={2,}\\s*$") || cur.matches("^\\s*-{2,}\\s*$")) {
                        int level = cur.trim().charAt(0) == '=' ? 1 : 2;
                        String raw = para.toString().trim();
                        String id = "h" + headings.size();
                        String plain = stripInline(raw);
                        headings.add(new Heading(plain, id, level));
                        if (r.title.isEmpty() && level == 1) r.title = plain;
                        out.append("<h").append(level).append(" id=\"").append(id).append("\">")
                           .append(inline(raw)).append("</h").append(level).append(">\n");
                        para.setLength(0);
                        i++;
                        break;
                    }
                }
                if (para.length() > 0) para.append("<br/>");
                para.append(inline(cur.trim()));
                i++;
            }
            if (para.length() > 0) out.append("<p>").append(para).append("</p>\n");
        }

        r.html = out.toString();
        r.headings = headings;
        return r;
    }

    /** 统计行首空白数量，用于判断列表缩进层级。 */
    private static int indentOf(String line) {
        int n = 0;
        while (n < line.length() && (line.charAt(n) == ' ' || line.charAt(n) == '\t')) n++;
        return n;
    }

    /** 把 Markdown 表格行拆成单元格（去掉首尾竖线）。 */
    private static String[] splitRow(String line) {
        String s = line.trim();
        if (s.startsWith("|")) s = s.substring(1);
        if (s.endsWith("|")) s = s.substring(0, s.length() - 1);
        return s.split("\\|", -1);
    }

    /** 行内语法渲染：先保护行内代码，再转义 HTML，处理图片/链接/强调/删除线/高亮。 */
    private String inline(String s) {
        if (s == null || s.isEmpty()) return "";
        List<String> codes = new ArrayList<String>();
        // 保护行内代码
        Matcher cm = CODE_SPAN.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (cm.find()) {
            String code = cm.group(2);
            codes.add("<code>" + esc(code) + "</code>");
            cm.appendReplacement(sb, Matcher.quoteReplacement("\u0000C" + (codes.size() - 1) + "\u0000"));
        }
        cm.appendTail(sb);
        String t = esc(sb.toString());

        // 图片
        t = replaceAll(IMG, t, new MatchReplacer() {
            public String repl(Matcher m) { return "<img alt=\"" + m.group(1) + "\" src=\"" + safeUrl(m.group(2)) + "\"/>"; }
        });
        // 链接
        t = replaceAll(LINK, t, new MatchReplacer() {
            public String repl(Matcher m) { return "<a href=\"" + safeUrl(m.group(2)) + "\">" + m.group(1) + "</a>"; }
        });
        // 自动链接
        t = replaceAll(AUTOLINK, t, new MatchReplacer() {
            public String repl(Matcher m) { return "<a href=\"" + m.group(1) + "\">" + m.group(1) + "</a>"; }
        });
        t = replaceAll(BARE_URL, t, new MatchReplacer() {
            public String repl(Matcher m) { return "<a href=\"" + m.group(1) + "\">" + m.group(1) + "</a>"; }
        });
        // 强调
        t = t.replaceAll("(?s)\\*\\*(.+?)\\*\\*", "<strong>$1</strong>");
        t = t.replaceAll("(?s)__(.+?)__", "<strong>$1</strong>");
        t = t.replaceAll("(?s)~~(.+?)~~", "<del>$1</del>");
        t = t.replaceAll("(?s)==(.+?)==", "<mark>$1</mark>");
        t = t.replaceAll("(?s)\\*([^*\\n]+)\\*", "<em>$1</em>");
        t = t.replaceAll("(?s)(?<![A-Za-z0-9])_([^_\\n]+)_(?![A-Za-z0-9])", "<em>$1</em>");

        // 还原代码
        for (int i = 0; i < codes.size(); i++) {
            t = t.replace("\u0000C" + i + "\u0000", codes.get(i));
        }
        return t;
    }

    /** 链接协议白名单，并处理相对路径图片为 file:// 绝对地址。 */
    private String safeUrl(String raw) {
        String u = raw == null ? "" : raw.trim();
        if (u.startsWith("javascript:") || u.startsWith("vbscript:") || u.startsWith("data:text/html")) return "#";
        if (!u.startsWith("http:") && !u.startsWith("https:") && !u.startsWith("data:image")
                && !u.startsWith("file:") && !u.startsWith("#") && !u.startsWith("mailto:")) {
            // 相对路径图片：基于 md 所在目录
            if (imageBase != null && !imageBase.isEmpty()) {
                String base = imageBase.endsWith("/") ? imageBase : imageBase + "/";
                try {
                    u = "file://" + java.net.URLEncoder.encode(base + u, "UTF-8").replace("%2F", "/");
                } catch (Exception e) {
                    u = "file://" + base + u;
                }
            }
        }
        return esc(u);
    }

    /** 去掉行内标记，得到纯文本标题（用于目录与文档标题）。 */
    private static String stripInline(String s) {
        String t = s.replaceAll("`([^`]+)`", "$1")
                    .replaceAll("!\\[([^\\]]*)\\]\\([^)]*\\)", "$1")
                    .replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1")
                    .replaceAll("<[^>]+>", "")
                    .replace("**", "").replace("__", "").replace("~~", "")
                    .replace("*", "").replace("==", "");
        return t.trim();
    }

    /** HTML 特殊字符转义，防止文档内容注入脚本或破坏结构。 */
    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    /** 正则替换回调基类（API 21 的 replaceAll(Function) 不可用）。 */
    private abstract static class MatchReplacer {
        abstract String repl(Matcher m);
    }

    // replaceAll(Function<MatchResult,String>) 在 API 21 不可用，这里用静态包装
    private static String replaceAll(Pattern p, String input, final MatchReplacer r) {
        Matcher m = p.matcher(input);
        StringBuffer sb = new StringBuffer();
        while (m.find()) m.appendReplacement(sb, Matcher.quoteReplacement(r.repl(m)));
        m.appendTail(sb);
        return sb.toString();
    }
}
