package net.micode.notes.tool;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * 本次维护新增：便签密码锁工具类（纯逻辑类，不依赖 Android 运行环境，便于单元测试）。
 * <p>
 * 完成便签密码锁的存储设计：用户输入的明文密码不落库，仅保存 SHA-256 摘要，
 * 校验时对输入做同样摘要后比对。即使数据库文件被导出，也无法直接还原出明文密码。
 */
public final class NotePasswordUtils {

    private NotePasswordUtils() {
    }

    /**
     * 计算明文密码的 SHA-256 摘要（小写十六进制表示）。
     *
     * @param rawPassword 用户输入的明文密码，null 视为空串
     * @return 64 位十六进制摘要字符串
     */
    public static String hash(String rawPassword) {
        String raw = rawPassword != null ? rawPassword : "";
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 在 Android 支持的所有运行环境中必然提供，理论上不可达
            throw new IllegalStateException("SHA-256 algorithm not available", e);
        }
    }

    /**
     * 校验用户输入是否与存储的摘要匹配。
     *
     * @param rawInput   用户输入的明文密码
     * @param storedHash 数据库中存储的 SHA-256 摘要
     * @return 匹配返回 true；输入为 null 或该便签未设置密码（摘要为空）时返回 false
     */
    public static boolean verify(String rawInput, String storedHash) {
        if (rawInput == null || storedHash == null || storedHash.length() == 0) {
            return false;
        }
        // 逐字符常量时间比较，避免通过比较耗时推断摘要前缀
        char[] actual = hash(rawInput).toCharArray();
        char[] expected = storedHash.toCharArray();
        if (actual.length != expected.length) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < actual.length; i++) {
            diff |= actual[i] ^ expected[i];
        }
        return diff == 0;
    }
}
