package net.micode.notes.tool;

import org.junit.Test;

import java.util.Random;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * 本次维护新增备份加密层 {@link BackupCipher} 的本地单元测试。
 *
 * <p>覆盖：加解密往返、信封识别、随机盐 / IV、错误密码、密文篡改、口令长度校验
 * 以及内置 Base64 的各种长度对齐场景。</p>
 */
public class BackupCipherTest {

    /** 测试用口令，长度满足最低要求。 */
    private static final String PASSWORD = "zinnia2026";

    @Test
    public void encryptDecrypt_roundTripKeepsContent() {
        String plain = "{\"schemaVersion\":1,\"notes\":[{\"content\":\"周末洗外套\\n桂花很香😀\"}]}";
        String envelope = BackupCipher.encrypt(plain, PASSWORD);
        assertEquals(plain, BackupCipher.decrypt(envelope, PASSWORD));
    }

    @Test
    public void encrypt_sameInputTwiceProducesDifferentEnvelopes() {
        String plain = "同样的内容";
        String first = BackupCipher.encrypt(plain, PASSWORD);
        String second = BackupCipher.encrypt(plain, PASSWORD);
        // 每次都用新的随机盐和 IV，密文必须不同（否则等于暴露“两次内容相同”）
        assertFalse(first.equals(second));
        assertEquals(plain, BackupCipher.decrypt(first, PASSWORD));
        assertEquals(plain, BackupCipher.decrypt(second, PASSWORD));
    }

    @Test
    public void isEncrypted_detectsEnvelopeOnly() {
        String envelope = BackupCipher.encrypt("{}", PASSWORD);
        assertTrue(BackupCipher.isEncrypted(envelope));

        String plainJson = "{\"schemaVersion\":1,\"notes\":[]}";
        assertFalse("明文备份不能被误判成加密备份", BackupCipher.isEncrypted(plainJson));
        assertFalse(BackupCipher.isEncrypted("not json at all"));
        assertFalse(BackupCipher.isEncrypted(null));
    }

    @Test
    public void envelope_doesNotLeakPlainText() {
        String secret = "银行卡密码是123456";
        String envelope = BackupCipher.encrypt("{\"content\":\"" + secret + "\"}", PASSWORD);
        assertFalse("密文里不能出现明文片段", envelope.contains(secret));
        assertFalse(envelope.contains("content"));
    }

    @Test
    public void decrypt_wrongPasswordFails() {
        String envelope = BackupCipher.encrypt("{\"a\":1}", PASSWORD);
        try {
            BackupCipher.decrypt(envelope, "wrong-password");
            fail("错误密码不应解密成功");
        } catch (BackupCodec.BackupException expected) {
            assertNotNull(expected.getMessage());
        }
    }

    @Test
    public void decrypt_tamperedPayloadFails() {
        String envelope = BackupCipher.encrypt("{\"a\":1}", PASSWORD);
        // 改动 payload 中间的一个字符，模拟备份文件被编辑器/传输破坏
        int index = envelope.indexOf("\"payload\":\"") + "\"payload\":\"".length() + 4;
        char original = envelope.charAt(index);
        char replacement = original == 'A' ? 'B' : 'A';
        String tampered = envelope.substring(0, index) + replacement + envelope.substring(index + 1);
        try {
            BackupCipher.decrypt(tampered, PASSWORD);
            fail("密文被篡改时必须失败（GCM 认证标签校验）");
        } catch (BackupCodec.BackupException expected) {
            assertNotNull(expected.getMessage());
        }
    }

    @Test
    public void decrypt_rejectsForeignEnvelope() {
        String other = "{\"format\":\"some-other-tool\",\"payload\":\"AAAA\"}";
        try {
            BackupCipher.decrypt(other, PASSWORD);
            fail("非本应用的加密格式应被拒绝");
        } catch (BackupCodec.BackupException expected) {
            assertTrue(expected.getMessage().contains("加密备份"));
        }
    }

    @Test
    public void encrypt_rejectsShortOrEmptyPassword() {
        try {
            BackupCipher.encrypt("{}", "");
            fail("空密码必须被拒绝");
        } catch (BackupCodec.BackupException expected) {
            // 预期
        }
        try {
            BackupCipher.encrypt("{}", "123");
            fail("过短密码必须被拒绝");
        } catch (BackupCodec.BackupException expected) {
            assertTrue(expected.getMessage().contains(String.valueOf(
                    BackupCipher.MIN_PASSWORD_LENGTH)));
        }
    }

    @Test
    public void base64_roundTripForEveryRemainder() {
        Random random = new Random(20261207L);
        for (int length = 0; length <= 40; length++) {
            byte[] data = new byte[length];
            random.nextBytes(data);
            String encoded = BackupCipher.encodeBase64(data);
            assertArrayEquals("长度 " + length + " 的 Base64 往返不一致", data,
                    BackupCipher.decodeBase64(encoded));
        }
    }

    @Test
    public void base64_matchesKnownVector() {
        // RFC 4648 的经典测试向量，确认自实现的字母表与补位正确
        assertEquals("TWFu", BackupCipher.encodeBase64("Man".getBytes()));
        assertEquals("TWE=", BackupCipher.encodeBase64("Ma".getBytes()));
        assertEquals("TQ==", BackupCipher.encodeBase64("M".getBytes()));
        assertEquals("Man", new String(BackupCipher.decodeBase64("TWFu")));
    }

    @Test
    public void base64_decodeIgnoresLineBreaks() {
        byte[] data = "分行写入的密文".getBytes();
        String encoded = BackupCipher.encodeBase64(data);
        String withBreaks = encoded.substring(0, 4) + "\n" + encoded.substring(4);
        assertArrayEquals(data, BackupCipher.decodeBase64(withBreaks));
    }
}