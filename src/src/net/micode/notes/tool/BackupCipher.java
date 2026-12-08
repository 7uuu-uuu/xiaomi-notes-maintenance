/*
 * 本次维护新增：便签备份文件的可选加密层（PBKDF2 + AES-GCM）。
 *
 * 设计目标：
 *   1. 加密后的备份仍然是一个自描述的 JSON 文本文件（“信封”），恢复时先看信封再决定是否要密码，
 *      这样同一个菜单既能读明文备份，也能读加密备份，不需要用户自己区分。
 *   2. 除 javax.crypto 外不依赖任何第三方库，也不依赖 android.util.Base64，
 *      因此可以在 src/test 里用纯 JVM 单元测试覆盖（见 BackupCipherTest）。
 *   3. 用 AES-GCM 而不是 AES-CBC：GCM 自带完整性校验，密码错误或文件被篡改都会抛出
 *      AEADBadTagException，不会把乱码当成正常正文恢复进数据库。
 */

package net.micode.notes.tool;

import java.io.UnsupportedEncodingException;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 备份文件的加密封装。
 *
 * <p>加密后的文件不再直接是 {@link BackupCodec} 的备份体，而是一个“信封”：</p>
 * <pre>
 * {
 *   "format": "miui-notes-encrypted-backup",
 *   "version": 1,
 *   "kdf": "PBKDF2WithHmacSHA256",
 *   "iterations": 120000,
 *   "salt": "base64...",
 *   "iv": "base64...",
 *   "cipher": "AES/GCM/NoPadding",
 *   "payload": "base64..."
 * }
 * </pre>
 *
 * <p>{@code payload} 是“原始 JSON 备份文本”用 AES-GCM 加密后的密文（含 128 位认证标签）。
 * 信封里只出现算法参数与随机盐、随机 IV，不出现任何可还原明文的材料。</p>
 */
public final class BackupCipher {

    /** 信封的格式标识，用来和明文备份区分。 */
    public static final String FORMAT = "miui-notes-encrypted-backup";

    /** 信封结构版本号。 */
    public static final int ENVELOPE_VERSION = 1;

    /** 优先使用的密钥派生算法（Android 8.0 / API 26 起支持）。 */
    public static final String KDF_SHA256 = "PBKDF2WithHmacSHA256";

    /** 低版本系统上的回退算法（API 24 只保证有 SHA1 版本的 PBKDF2）。 */
    public static final String KDF_SHA1 = "PBKDF2WithHmacSHA1";

    /** 变换算法：AES-GCM 同时提供机密性与完整性。 */
    public static final String TRANSFORMATION = "AES/GCM/NoPadding";

    /** 迭代次数：兼顾手机端耗时（约几十毫秒）与暴力破解成本。 */
    public static final int ITERATIONS = 120000;

    /** 盐长度（字节）。每次加密都重新生成，保证同样密码得到不同密钥。 */
    public static final int SALT_BYTES = 16;

    /** GCM 推荐的 IV 长度（字节），同样每次重新生成。 */
    public static final int IV_BYTES = 12;

    /** AES 密钥长度（位）。 */
    public static final int KEY_BITS = 256;

    /** 认证标签长度（位）。 */
    public static final int TAG_BITS = 128;

    /** 密码最短长度，太短的密码在备份文件离开手机后几乎没有保护意义。 */
    public static final int MIN_PASSWORD_LENGTH = 6;

    private static final String BASE64_ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

    private BackupCipher() {
        // 工具类，禁止实例化
    }

    /* ==================== 对外能力 ==================== */

    /**
     * 快速判断一段备份文本是不是加密信封。
     *
     * <p>只解析成 JSON 看 format 字段，不做解密，因此不需要密码。</p>
     *
     * @param text 备份文件文本
     * @return true 表示这是加密备份，需要密码才能读取
     */
    public static boolean isEncrypted(String text) {
        if (text == null) {
            return false;
        }
        String trimmed = text.trim();
        // 先做一次廉价的字符串检查，避免对普通备份文件反复解析
        if (!trimmed.startsWith("{")) {
            return false;
        }
        try {
            Object parsed = MiniJson.parse(trimmed);
            if (!(parsed instanceof Map)) {
                return false;
            }
            Object format = ((Map<?, ?>) parsed).get("format");
            return FORMAT.equals(format);
        } catch (MiniJson.ParseException e) {
            return false;
        }
    }

    /**
     * 把明文备份文本加密为信封 JSON 文本。
     *
     * @param plainText 明文备份（通常是 BackupCodec.encode 的结果）
     * @param password  用户口令
     * @return 信封 JSON 文本
     * @throws BackupCodec.BackupException 入参非法或加密失败
     */
    public static String encrypt(String plainText, String password) {
        if (plainText == null || plainText.length() == 0) {
            throw new BackupCodec.BackupException("待加密的备份内容为空");
        }
        checkPassword(password);

        byte[] salt = randomBytes(SALT_BYTES);
        byte[] iv = randomBytes(IV_BYTES);
        String kdf = kdfAlgorithm();
        try {
            SecretKey key = deriveKey(password, salt, kdf);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] cipherText = cipher.doFinal(plainText.getBytes("UTF-8"));

            Map<String, Object> envelope = new LinkedHashMap<String, Object>();
            envelope.put("format", FORMAT);
            envelope.put("version", Integer.valueOf(ENVELOPE_VERSION));
            envelope.put("kdf", kdf);
            envelope.put("iterations", Integer.valueOf(ITERATIONS));
            envelope.put("salt", encodeBase64(salt));
            envelope.put("iv", encodeBase64(iv));
            envelope.put("cipher", TRANSFORMATION);
            envelope.put("payload", encodeBase64(cipherText));
            return MiniJson.write(envelope);
        } catch (UnsupportedEncodingException e) {
            throw new BackupCodec.BackupException("备份内容编码失败：" + e.getMessage(), e);
        } catch (GeneralSecurityException e) {
            throw new BackupCodec.BackupException("备份加密失败：" + e.getMessage(), e);
        }
    }

    /**
     * 用密码解开加密信封，返回原始明文备份文本。
     *
     * @param envelopeText 信封 JSON 文本
     * @param password     用户口令
     * @return 明文备份文本
     * @throws BackupCodec.BackupException 结构错误、密码错误或文件被篡改
     */
    public static String decrypt(String envelopeText, String password) {
        if (envelopeText == null || envelopeText.trim().length() == 0) {
            throw new BackupCodec.BackupException("备份文件内容为空");
        }
        if (password == null || password.length() == 0) {
            throw new BackupCodec.BackupException("请输入备份密码");
        }
        Map<?, ?> envelope;
        try {
            Object parsed = MiniJson.parse(envelopeText.trim());
            if (!(parsed instanceof Map)) {
                throw new BackupCodec.BackupException("加密备份结构错误：根节点不是对象");
            }
            envelope = (Map<?, ?>) parsed;
        } catch (MiniJson.ParseException e) {
            throw new BackupCodec.BackupException("加密备份不是合法的 JSON：" + e.getMessage(), e);
        }

        if (!FORMAT.equals(envelope.get("format"))) {
            throw new BackupCodec.BackupException("这不是本应用的加密备份文件");
        }
        int version = (int) MiniJson.optLong(envelope, "version", 0L);
        if (version <= 0 || version > ENVELOPE_VERSION) {
            throw new BackupCodec.BackupException("加密备份版本 " + version
                    + " 不受支持，请升级应用后再试");
        }

        String kdf = MiniJson.optString(envelope, "kdf", KDF_SHA256);
        int iterations = (int) MiniJson.optLong(envelope, "iterations", ITERATIONS);
        if (iterations <= 0) {
            throw new BackupCodec.BackupException("加密备份的迭代次数非法");
        }
        byte[] salt = decodeBase64(MiniJson.optString(envelope, "salt", ""));
        byte[] iv = decodeBase64(MiniJson.optString(envelope, "iv", ""));
        byte[] payload = decodeBase64(MiniJson.optString(envelope, "payload", ""));
        if (salt.length == 0 || iv.length == 0 || payload.length == 0) {
            throw new BackupCodec.BackupException("加密备份缺少 salt / iv / payload 字段");
        }

        try {
            SecretKey key = deriveKey(password, salt, iterations, kdf);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] plain = cipher.doFinal(payload);
            return new String(plain, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new BackupCodec.BackupException("备份内容解码失败：" + e.getMessage(), e);
        } catch (GeneralSecurityException e) {
            // GCM 校验失败通常是密码错了，但也不排除文件被改过，两种情况都提示同一个可读原因
            throw new BackupCodec.BackupException("密码错误或备份文件已损坏，无法解密", e);
        }
    }

    /**
     * 校验用户设置的口令长度。
     *
     * @param password 口令
     * @throws BackupCodec.BackupException 口令为空或过短
     */
    public static void checkPassword(String password) {
        if (password == null || password.length() == 0) {
            throw new BackupCodec.BackupException("密码不能为空");
        }
        if (password.length() < MIN_PASSWORD_LENGTH) {
            throw new BackupCodec.BackupException("密码至少 " + MIN_PASSWORD_LENGTH + " 位");
        }
    }

    /* ==================== 密钥派生 ==================== */

    /**
     * 当前系统可用的 KDF 算法：优先 SHA256，低版本回退 SHA1。
     */
    private static String kdfAlgorithm() {
        try {
            SecretKeyFactory.getInstance(KDF_SHA256);
            return KDF_SHA256;
        } catch (GeneralSecurityException e) {
            return KDF_SHA1;
        }
    }

    private static SecretKey deriveKey(String password, byte[] salt, String kdf)
            throws GeneralSecurityException {
        return deriveKey(password, salt, ITERATIONS, kdf);
    }

    /**
     * 由口令 + 盐派生 AES 密钥。
     *
     * @param password   口令
     * @param salt       盐
     * @param iterations 迭代次数（从信封里读，保证旧文件仍能解开）
     * @param kdf        KDF 算法名（从信封里读）
     * @return AES 密钥
     */
    private static SecretKey deriveKey(String password, byte[] salt, int iterations, String kdf)
            throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, KEY_BITS);
        try {
            SecretKeyFactory factory = SecretKeyFactory.getInstance(kdf);
            byte[] keyBytes = factory.generateSecret(spec).getEncoded();
            return new SecretKeySpec(keyBytes, "AES");
        } finally {
            // 及时清掉口令副本，避免长时间留在堆里
            spec.clearPassword();
        }
    }

    private static byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        new SecureRandom().nextBytes(bytes);
        return bytes;
    }

    /* ==================== 内置 Base64 ==================== */

    /**
     * 标准 Base64 编码（带 = 填充）。
     *
     * <p>自己实现而不是用 android.util.Base64：一是纯 JVM 单测可直接运行，
     * 二是避免 java.util.Base64（API 26+）在新旧系统上的差异。</p>
     *
     * @param data 原始字节
     * @return Base64 文本
     */
    public static String encodeBase64(byte[] data) {
        if (data == null || data.length == 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder((data.length + 2) / 3 * 4);
        int i = 0;
        while (i + 2 < data.length) {
            int bits = ((data[i] & 0xff) << 16) | ((data[i + 1] & 0xff) << 8) | (data[i + 2] & 0xff);
            sb.append(BASE64_ALPHABET.charAt((bits >> 18) & 0x3f));
            sb.append(BASE64_ALPHABET.charAt((bits >> 12) & 0x3f));
            sb.append(BASE64_ALPHABET.charAt((bits >> 6) & 0x3f));
            sb.append(BASE64_ALPHABET.charAt(bits & 0x3f));
            i += 3;
        }
        int rest = data.length - i;
        if (rest == 1) {
            int bits = (data[i] & 0xff) << 16;
            sb.append(BASE64_ALPHABET.charAt((bits >> 18) & 0x3f));
            sb.append(BASE64_ALPHABET.charAt((bits >> 12) & 0x3f));
            sb.append("==");
        } else if (rest == 2) {
            int bits = ((data[i] & 0xff) << 16) | ((data[i + 1] & 0xff) << 8);
            sb.append(BASE64_ALPHABET.charAt((bits >> 18) & 0x3f));
            sb.append(BASE64_ALPHABET.charAt((bits >> 12) & 0x3f));
            sb.append(BASE64_ALPHABET.charAt((bits >> 6) & 0x3f));
            sb.append('=');
        }
        return sb.toString();
    }

    /**
     * 标准 Base64 解码，忽略换行与空格；非法字符直接返回空数组（由调用方按结构错误处理）。
     *
     * @param text Base64 文本
     * @return 原始字节；文本为空或非法时返回长度为 0 的数组
     */
    public static byte[] decodeBase64(String text) {
        if (text == null) {
            return new byte[0];
        }
        StringBuilder clean = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r' || c == ' ' || c == '\t') {
                continue;
            }
            if (c == '=') {
                break;
            }
            if (BASE64_ALPHABET.indexOf(c) < 0) {
                return new byte[0];
            }
            clean.append(c);
        }
        int length = clean.length();
        if (length == 0 || length % 4 == 1) {
            return new byte[0];
        }
        int padding = length % 4 == 0 ? 0 : 4 - length % 4;
        int byteLength = length * 3 / 4;
        byte[] out = new byte[byteLength];
        int outIndex = 0;
        int i = 0;
        while (i + 3 < length) {
            int bits = (BASE64_ALPHABET.indexOf(clean.charAt(i)) << 18)
                    | (BASE64_ALPHABET.indexOf(clean.charAt(i + 1)) << 12)
                    | (BASE64_ALPHABET.indexOf(clean.charAt(i + 2)) << 6)
                    | BASE64_ALPHABET.indexOf(clean.charAt(i + 3));
            out[outIndex++] = (byte) ((bits >> 16) & 0xff);
            out[outIndex++] = (byte) ((bits >> 8) & 0xff);
            out[outIndex++] = (byte) (bits & 0xff);
            i += 4;
        }
        int rest = length - i;
        if (rest == 2) {
            int bits = (BASE64_ALPHABET.indexOf(clean.charAt(i)) << 18)
                    | (BASE64_ALPHABET.indexOf(clean.charAt(i + 1)) << 12);
            out[outIndex++] = (byte) ((bits >> 16) & 0xff);
        } else if (rest == 3) {
            int bits = (BASE64_ALPHABET.indexOf(clean.charAt(i)) << 18)
                    | (BASE64_ALPHABET.indexOf(clean.charAt(i + 1)) << 12)
                    | (BASE64_ALPHABET.indexOf(clean.charAt(i + 2)) << 6);
            out[outIndex++] = (byte) ((bits >> 16) & 0xff);
            out[outIndex++] = (byte) ((bits >> 8) & 0xff);
        }
        if (outIndex == byteLength) {
            return out;
        }
        byte[] trimmed = new byte[outIndex];
        System.arraycopy(out, 0, trimmed, 0, outIndex);
        return trimmed;
    }
}