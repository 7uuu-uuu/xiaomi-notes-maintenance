/*
 * 本次维护新增：便签备份文件（JSON）的编解码与数据模型。
 *
 * 该文件只做“内存对象 ↔ JSON 文本”的转换与格式校验，不接触数据库和 Android API，
 * 因此可以在 src/test 里用纯 JVM 单元测试覆盖（见 BackupCodecTest）。
 * 真正读写数据库的职责放在 BackupRepository。
 */

package net.micode.notes.tool;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 便签 JSON 备份的编解码器。
 *
 * <p>备份文件结构（schemaVersion = 1）：</p>
 * <pre>
 * {
 *   "schemaVersion": 1,
 *   "generator": "xiaomi-notes-maintenance",
 *   "exportedAt": 1796544000000,
 *   "masked": true,
 *   "folders": [ {"name": "工作", "createdAt": 1796000000000} ],
 *   "notes": [
 *     {
 *       "folder": "工作",
 *       "snippet": "周报要点",
 *       "content": "周报要点\n1. ...",
 *       "createdAt": 1796000000000,
 *       "modifiedAt": 1796500000000,
 *       "pinned": true,
 *       "favorite": false,
 *       "tag": "重要",
 *       "password": "******",
 *       "hasAttachment": false
 *     }
 *   ]
 * }
 * </pre>
 *
 * <p>编码时遵循两条约定：<b>空值不落盘</b>（空字符串与 false 一律省略），
 * 使备份文件保持人类可读；解码时对缺失字段一律回退到安全默认值，
 * 从而在旧版本备份上保持向后兼容。</p>
 */
public final class BackupCodec {

    /** 当前备份格式版本号。以后新增字段时递增，并在 decode 中做兼容处理。 */
    public static final int SCHEMA_VERSION = 1;

    /** 生成者标识，便于用户区分本项目产出的备份文件。 */
    public static final String GENERATOR = "xiaomi-notes-maintenance";

    /** 密码脱敏后写入备份的占位文本。 */
    public static final String PASSWORD_MASK = "******";

    /** 便签摘要的默认截断长度（与列表页展示长度保持一致）。 */
    public static final int SNIPPET_LENGTH = 60;

    /**
     * 备份格式错误（文件损坏、版本过高、结构不符）。
     * 继承自 RuntimeException，避免在 UI 层层层声明受检异常。
     */
    public static class BackupException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public BackupException(String message) {
            super(message);
        }

        public BackupException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** 备份中的一个文件夹（只备份用户自建文件夹，系统目录不入档）。 */
    public static class Folder {
        public String name = "";
        public long createdAt = 0L;
    }

    /** 备份中的一条便签。 */
    public static class NoteItem {
        /** 所属文件夹名称；空串表示根目录。 */
        public String folder = "";
        /** 列表摘要（旧数据可能没有独立摘要，届时由正文首行推导）。 */
        public String snippet = "";
        /** 正文全文，含 Markdown 标记。 */
        public String content = "";
        public long createdAt = 0L;
        public long modifiedAt = 0L;
        public boolean pinned = false;
        public boolean favorite = false;
        public String tag = "";
        /** 明文密码；脱敏备份里是 {@link #PASSWORD_MASK}。 */
        public String password = "";
        public boolean hasAttachment = false;
        /** 该条密码是否为脱敏占位（恢复时应忽略，不能把 ****** 写成密码）。 */
        public boolean maskedPassword = false;
    }

    /** 一份完整备份。 */
    public static class Document {
        public int schemaVersion = SCHEMA_VERSION;
        public String generator = GENERATOR;
        public long exportedAt = System.currentTimeMillis();
        /** 是否对密码做了脱敏。 */
        public boolean masked = false;
        public final List<Folder> folders = new ArrayList<Folder>();
        public final List<NoteItem> notes = new ArrayList<NoteItem>();

        public int noteCount() {
            return notes.size();
        }

        public int folderCount() {
            return folders.size();
        }

        public boolean isEmpty() {
            return notes.isEmpty() && folders.isEmpty();
        }
    }

    private BackupCodec() {
        // 工具类，禁止实例化
    }

    /* ==================== 编码 ==================== */

    /**
     * 把备份对象序列化为 JSON 文本。
     *
     * @param document 备份内容，不能为 null
     * @return JSON 文本
     */
    public static String encode(Document document) {
        if (document == null) {
            throw new BackupException("待编码的备份对象为空");
        }
        Map<String, Object> root = new LinkedHashMap<String, Object>();
        root.put("schemaVersion", Integer.valueOf(document.schemaVersion));
        root.put("generator", document.generator);
        root.put("exportedAt", Long.valueOf(document.exportedAt));
        root.put("masked", Boolean.valueOf(document.masked));

        List<Object> folderList = new ArrayList<Object>(document.folders.size());
        for (Folder folder : document.folders) {
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("name", folder.name);
            if (folder.createdAt > 0) {
                item.put("createdAt", Long.valueOf(folder.createdAt));
            }
            folderList.add(item);
        }
        root.put("folders", folderList);

        List<Object> noteList = new ArrayList<Object>(document.notes.size());
        for (NoteItem note : document.notes) {
            noteList.add(encodeNote(note));
        }
        root.put("notes", noteList);
        return MiniJson.write(root);
    }

    private static Map<String, Object> encodeNote(NoteItem note) {
        Map<String, Object> item = new LinkedHashMap<String, Object>();
        // 约定：空字符串与 false 不写入，减小体积并提升可读性
        putIfNotEmpty(item, "folder", note.folder);
        putIfNotEmpty(item, "snippet", note.snippet);
        putIfNotEmpty(item, "content", note.content);
        if (note.createdAt > 0) {
            item.put("createdAt", Long.valueOf(note.createdAt));
        }
        if (note.modifiedAt > 0) {
            item.put("modifiedAt", Long.valueOf(note.modifiedAt));
        }
        if (note.pinned) {
            item.put("pinned", Boolean.TRUE);
        }
        if (note.favorite) {
            item.put("favorite", Boolean.TRUE);
        }
        putIfNotEmpty(item, "tag", note.tag);
        putIfNotEmpty(item, "password", note.password);
        if (note.hasAttachment) {
            item.put("hasAttachment", Boolean.TRUE);
        }
        return item;
    }

    private static void putIfNotEmpty(Map<String, Object> map, String key, String value) {
        if (value != null && value.length() > 0) {
            map.put(key, value);
        }
    }

    /* ==================== 解码 ==================== */

    /**
     * 把 JSON 文本解析为备份对象，并做结构与版本校验。
     *
     * @param json JSON 文本
     * @return 解析后的备份对象
     * @throws BackupException 文本为空、语法错误、结构不符或版本高于当前应用
     */
    public static Document decode(String json) {
        if (json == null || json.trim().length() == 0) {
            throw new BackupException("备份文件内容为空");
        }
        Object parsed;
        try {
            parsed = MiniJson.parse(json);
        } catch (MiniJson.ParseException e) {
            throw new BackupException("备份文件不是合法的 JSON：" + e.getMessage(), e);
        }
        if (!(parsed instanceof Map)) {
            throw new BackupException("备份文件根节点必须是 JSON 对象");
        }
        Map<?, ?> root = (Map<?, ?>) parsed;

        Object versionValue = root.get("schemaVersion");
        if (!(versionValue instanceof Number)) {
            throw new BackupException("备份文件缺少 schemaVersion 字段，无法确认格式版本");
        }
        int version = ((Number) versionValue).intValue();
        if (version <= 0) {
            throw new BackupException("备份文件 schemaVersion 非法：" + version);
        }
        if (version > SCHEMA_VERSION) {
            throw new BackupException("备份文件版本为 " + version
                    + "，高于当前应用支持的 " + SCHEMA_VERSION + "，请升级应用后再恢复");
        }

        Document document = new Document();
        document.schemaVersion = version;
        document.generator = MiniJson.optString(root, "generator", GENERATOR);
        document.exportedAt = MiniJson.optLong(root, "exportedAt", System.currentTimeMillis());
        document.masked = MiniJson.optBoolean(root, "masked", false);

        List<?> folderList = MiniJson.optList(root, "folders");
        if (folderList != null) {
            for (Object raw : folderList) {
                if (!(raw instanceof Map)) {
                    throw new BackupException("folders 数组内出现非对象元素");
                }
                Map<?, ?> item = (Map<?, ?>) raw;
                String name = MiniJson.optString(item, "name", "").trim();
                if (name.length() == 0) {
                    // 无名文件夹无法在手机上落位，直接跳过而不是让整份备份失败
                    continue;
                }
                Folder folder = new Folder();
                folder.name = name;
                folder.createdAt = MiniJson.optLong(item, "createdAt", 0L);
                if (!containsFolder(document, name)) {
                    document.folders.add(folder);
                }
            }
        }

        List<?> noteList = MiniJson.optList(root, "notes");
        if (noteList != null) {
            int index = 0;
            for (Object raw : noteList) {
                index++;
                if (!(raw instanceof Map)) {
                    throw new BackupException("第 " + index + " 条便签格式错误：应为 JSON 对象");
                }
                document.notes.add(decodeNote((Map<?, ?>) raw, document));
            }
        }
        return document;
    }

    private static boolean containsFolder(Document document, String name) {
        for (Folder folder : document.folders) {
            if (folder.name.equals(name)) {
                return true;
            }
        }
        return false;
    }

    private static NoteItem decodeNote(Map<?, ?> item, Document document) {
        NoteItem note = new NoteItem();
        note.folder = MiniJson.optString(item, "folder", "").trim();
        note.content = MiniJson.optString(item, "content", "");
        note.snippet = MiniJson.optString(item, "snippet", "");
        if (note.snippet.length() == 0) {
            // 兼容早期备份：没有独立摘要时按正文首行生成
            note.snippet = firstLine(note.content, SNIPPET_LENGTH);
        }
        note.createdAt = MiniJson.optLong(item, "createdAt", 0L);
        note.modifiedAt = MiniJson.optLong(item, "modifiedAt", 0L);
        note.pinned = MiniJson.optBoolean(item, "pinned", false);
        note.favorite = MiniJson.optBoolean(item, "favorite", false);
        note.tag = MiniJson.optString(item, "tag", "");
        note.password = MiniJson.optString(item, "password", "");
        note.hasAttachment = MiniJson.optBoolean(item, "hasAttachment", false);
        // 脱敏备份里的 ****** 不是真实密码，恢复时必须丢弃，否则用户会被“假装有密码”的便签锁死
        note.maskedPassword = document.masked || PASSWORD_MASK.equals(note.password);
        if (note.maskedPassword) {
            note.password = "";
        }
        return note;
    }

    /* ==================== 公共小工具 ==================== */

    /**
     * 取正文首行作为摘要，超长时截断并追加省略号。
     *
     * @param content 正文
     * @param maxLength 最大保留长度（不含省略号）
     * @return 摘要文本；正文为空时返回空串
     */
    public static String firstLine(String content, int maxLength) {
        if (content == null || content.length() == 0) {
            return "";
        }
        int end = content.length();
        int newline = content.indexOf('\n');
        if (newline >= 0 && newline < end) {
            end = newline;
        }
        String line = content.substring(0, end).trim();
        if (maxLength > 0 && line.length() > maxLength) {
            line = line.substring(0, maxLength) + "...";
        }
        return line;
    }
}