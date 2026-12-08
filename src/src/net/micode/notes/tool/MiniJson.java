/*
 * 本次维护新增：极简 JSON 编解码工具（无第三方依赖）。
 *
 * 设计目标：
 * 1. 零依赖——不引入 gson / org.json，避免给课程项目增加额外构建依赖；
 * 2. 纯 Java 实现——不引用任何 android.* 类，因此可以直接在 JVM 本地单元测试中运行；
 * 3. 覆盖面够用——支持 object / array / string / number / boolean / null 六种 JSON 值类型，
 *    满足便签备份文件的读写需要。
 */

package net.micode.notes.tool;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 极简 JSON 编解码器。
 *
 * <p>编码：{@link #write(Object)} 接收由 {@link Map}、{@link List}、{@link String}、
 * {@link Number}、{@link Boolean}、{@code null} 递归组成的值，输出紧凑 JSON 文本。</p>
 *
 * <p>解码：{@link #parse(String)} 把 JSON 文本解析为 {@link LinkedHashMap}、
 * {@link ArrayList}、{@link String}、{@link Long}/{@link Double}、{@link Boolean} 或 {@code null}。
 * 对象键顺序按出现顺序保留，便于人工阅读备份文件。</p>
 */
public final class MiniJson {

    /**
     * JSON 语法错误。继承自 RuntimeException，避免在业务代码中到处声明受检异常；
     * 调用方（如 BackupCodec）会把它转换成业务层的可读错误。
     */
    public static class ParseException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public ParseException(String message) {
            super(message);
        }
    }

    private MiniJson() {
        // 工具类，禁止实例化
    }

    /**
     * 把 Java 值序列化为 JSON 文本。
     *
     * @param value 待序列化的值，可为 Map / List / 数组 / 基本类型包装类 / String / null
     * @return 紧凑格式的 JSON 文本
     */
    public static String write(Object value) {
        StringBuilder sb = new StringBuilder(512);
        writeValue(sb, value);
        return sb.toString();
    }

    /**
     * 把 JSON 文本解析为 Java 值。
     *
     * @param text JSON 文本
     * @return LinkedHashMap / ArrayList / String / Long / Double / Boolean / null
     * @throws ParseException 文本为空或语法不合法时抛出
     */
    public static Object parse(String text) {
        if (text == null) {
            throw new ParseException("JSON 文本为空");
        }
        Parser parser = new Parser(text);
        parser.skipWhitespace();
        if (parser.atEnd()) {
            throw new ParseException("JSON 文本为空");
        }
        Object value = parser.readValue();
        parser.skipWhitespace();
        if (!parser.atEnd()) {
            throw new ParseException("JSON 结束后仍存在多余内容（位置 " + parser.pos + "）");
        }
        return value;
    }

    /* ==================== 类型安全取值辅助方法 ==================== */

    /**
     * 读取字符串字段；字段缺失或类型不符时返回默认值。
     */
    public static String optString(Map<?, ?> map, String key, String defaultValue) {
        Object value = map == null ? null : map.get(key);
        return value instanceof String ? (String) value : defaultValue;
    }

    /**
     * 读取整型字段；字段缺失、类型不符时返回默认值。
     */
    public static long optLong(Map<?, ?> map, String key, long defaultValue) {
        Object value = map == null ? null : map.get(key);
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        if (value instanceof String) {
            try {
                return Long.parseLong(((String) value).trim());
            } catch (NumberFormatException ignored) {
                return defaultValue;
            }
        }
        return defaultValue;
    }

    /**
     * 读取布尔字段；字段缺失、类型不符时返回默认值。
     */
    public static boolean optBoolean(Map<?, ?> map, String key, boolean defaultValue) {
        Object value = map == null ? null : map.get(key);
        return value instanceof Boolean ? ((Boolean) value).booleanValue() : defaultValue;
    }

    /**
     * 读取对象字段；字段缺失或类型不符时返回 {@code null}。
     */
    public static Map<?, ?> optMap(Map<?, ?> map, String key) {
        Object value = map == null ? null : map.get(key);
        return value instanceof Map ? (Map<?, ?>) value : null;
    }

    /**
     * 读取数组字段；字段缺失或类型不符时返回 {@code null}。
     */
    public static List<?> optList(Map<?, ?> map, String key) {
        Object value = map == null ? null : map.get(key);
        return value instanceof List ? (List<?>) value : null;
    }

    /* ==================== 编码实现 ==================== */

    @SuppressWarnings("unchecked")
    private static void writeValue(StringBuilder sb, Object value) {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof String) {
            writeString(sb, (String) value);
        } else if (value instanceof Boolean) {
            sb.append(((Boolean) value).booleanValue() ? "true" : "false");
        } else if (value instanceof Number) {
            writeNumber(sb, (Number) value);
        } else if (value instanceof Map) {
            writeObject(sb, (Map<Object, Object>) value);
        } else if (value instanceof Iterable) {
            writeArray(sb, (Iterable<Object>) value);
        } else if (value.getClass().isArray()) {
            writeArray(sb, java.util.Arrays.asList((Object[]) value));
        } else {
            // 兜底：其它类型统一按字符串写出，保证不会抛异常打断整个备份流程
            writeString(sb, value.toString());
        }
    }

    private static void writeObject(StringBuilder sb, Map<Object, Object> map) {
        sb.append('{');
        boolean first = true;
        for (Map.Entry<Object, Object> entry : map.entrySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            writeString(sb, String.valueOf(entry.getKey()));
            sb.append(':');
            writeValue(sb, entry.getValue());
        }
        sb.append('}');
    }

    private static void writeArray(StringBuilder sb, Iterable<Object> iterable) {
        sb.append('[');
        boolean first = true;
        for (Object item : iterable) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            writeValue(sb, item);
        }
        sb.append(']');
    }

    private static void writeNumber(StringBuilder sb, Number number) {
        if (number instanceof Double || number instanceof Float) {
            double d = number.doubleValue();
            // JSON 不支持 NaN / Infinity，降级为 null 由调用方按默认值处理
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                sb.append("null");
                return;
            }
            if (d == Math.rint(d) && Math.abs(d) < 1e15) {
                sb.append((long) d);
                return;
            }
            sb.append(d);
        } else {
            sb.append(number.toString());
        }
    }

    /**
     * 按 JSON 规范转义字符串：引号、反斜杠、控制字符必须转义；其余字符（含中文、emoji）原样输出。
     */
    private static void writeString(StringBuilder sb, String text) {
        sb.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\b':
                    sb.append("\\b");
                    break;
                case '\f':
                    sb.append("\\f");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                    break;
            }
        }
        sb.append('"');
    }

    /* ==================== 解码实现 ==================== */

    /** 递归下降解析器：持有原文与当前读取位置。 */
    private static final class Parser {
        private final String text;
        private int pos;

        Parser(String text) {
            this.text = text;
            this.pos = 0;
        }

        boolean atEnd() {
            return pos >= text.length();
        }

        void skipWhitespace() {
            while (pos < text.length()) {
                char c = text.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    pos++;
                } else {
                    break;
                }
            }
        }

        Object readValue() {
            skipWhitespace();
            if (atEnd()) {
                throw new ParseException("JSON 在位置 " + pos + " 意外结束");
            }
            char c = text.charAt(pos);
            switch (c) {
                case '{':
                    return readObject();
                case '[':
                    return readArray();
                case '"':
                    return readString();
                case 't':
                    expect("true");
                    return Boolean.TRUE;
                case 'f':
                    expect("false");
                    return Boolean.FALSE;
                case 'n':
                    expect("null");
                    return null;
                default:
                    return readNumber();
            }
        }

        private Map<String, Object> readObject() {
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            pos++; // 跳过 '{'
            skipWhitespace();
            if (!atEnd() && text.charAt(pos) == '}') {
                pos++;
                return map;
            }
            while (true) {
                skipWhitespace();
                if (atEnd() || text.charAt(pos) != '"') {
                    throw new ParseException("对象键缺失，位置 " + pos);
                }
                String key = readString();
                skipWhitespace();
                if (atEnd() || text.charAt(pos) != ':') {
                    throw new ParseException("对象键 " + key + " 后缺少冒号，位置 " + pos);
                }
                pos++;
                map.put(key, readValue());
                skipWhitespace();
                if (atEnd()) {
                    throw new ParseException("对象未闭合，位置 " + pos);
                }
                char c = text.charAt(pos);
                if (c == ',') {
                    pos++;
                    continue;
                }
                if (c == '}') {
                    pos++;
                    return map;
                }
                throw new ParseException("对象中出现非法字符 '" + c + "'，位置 " + pos);
            }
        }

        private List<Object> readArray() {
            List<Object> list = new ArrayList<Object>();
            pos++; // 跳过 '['
            skipWhitespace();
            if (!atEnd() && text.charAt(pos) == ']') {
                pos++;
                return list;
            }
            while (true) {
                list.add(readValue());
                skipWhitespace();
                if (atEnd()) {
                    throw new ParseException("数组未闭合，位置 " + pos);
                }
                char c = text.charAt(pos);
                if (c == ',') {
                    pos++;
                    continue;
                }
                if (c == ']') {
                    pos++;
                    return list;
                }
                throw new ParseException("数组中出现非法字符 '" + c + "'，位置 " + pos);
            }
        }

        private String readString() {
            pos++; // 跳过起始引号
            StringBuilder sb = new StringBuilder();
            while (true) {
                if (atEnd()) {
                    throw new ParseException("字符串未闭合，位置 " + pos);
                }
                char c = text.charAt(pos++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c != '\\') {
                    sb.append(c);
                    continue;
                }
                if (atEnd()) {
                    throw new ParseException("字符串转义符后意外结束");
                }
                char escape = text.charAt(pos++);
                switch (escape) {
                    case '"':
                        sb.append('"');
                        break;
                    case '\\':
                        sb.append('\\');
                        break;
                    case '/':
                        sb.append('/');
                        break;
                    case 'b':
                        sb.append('\b');
                        break;
                    case 'f':
                        sb.append('\f');
                        break;
                    case 'n':
                        sb.append('\n');
                        break;
                    case 'r':
                        sb.append('\r');
                        break;
                    case 't':
                        sb.append('\t');
                        break;
                    case 'u':
                        sb.append(readUnicodeEscape());
                        break;
                    default:
                        throw new ParseException("非法转义符 \\" + escape + "，位置 " + pos);
                }
            }
        }

        /** 读取反斜杠加 u 的四位十六进制转义，并转成字符（代理对按两个 char 自然拼接）。 */
        private char readUnicodeEscape() {
            if (pos + 4 > text.length()) {
                throw new ParseException("\\u 转义序列不完整，位置 " + pos);
            }
            String hex = text.substring(pos, pos + 4);
            pos += 4;
            try {
                return (char) Integer.parseInt(hex, 16);
            } catch (NumberFormatException e) {
                throw new ParseException("\\u 转义序列非法：" + hex);
            }
        }

        private Object readNumber() {
            int start = pos;
            while (pos < text.length()
                    && "+-0123456789.eE".indexOf(text.charAt(pos)) >= 0) {
                pos++;
            }
            if (start == pos) {
                throw new ParseException("无法识别的值，位置 " + pos);
            }
            String token = text.substring(start, pos);
            try {
                if (token.indexOf('.') < 0 && token.indexOf('e') < 0 && token.indexOf('E') < 0) {
                    return Long.valueOf(token);
                }
                return Double.valueOf(token);
            } catch (NumberFormatException e) {
                throw new ParseException("数字格式非法：" + token);
            }
        }

        private void expect(String literal) {
            if (!text.startsWith(literal, pos)) {
                throw new ParseException("位置 " + pos + " 期望 " + literal);
            }
            pos += literal.length();
        }
    }
}