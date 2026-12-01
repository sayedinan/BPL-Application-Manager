package com.bpl.orderapp.admin.common;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.encrypt.Encryptors;
import org.springframework.security.crypto.encrypt.TextEncryptor;
import org.springframework.stereotype.Component;

/**
 * Encrypts the secrets Watchtower must be able to read again. Despite the class name, there are two
 * kinds: <strong>SSH passwords</strong> of applications and their <strong>health API keys</strong>.
 * (Users' own passwords are different: they are hashed and can never be read back.)
 *
 * <p>The key comes from {@code SSH_CIPHER_KEY} ({@code ssh.cipher.key}). <strong>If it changes, nothing
 * already stored can be decrypted</strong>: start, stop and log reading fail, and health checks that
 * use an API key fail, which marks those applications offline and can send alerts.
 *
 * <p>Encryption is AES-256-GCM ({@code Encryptors.delux}). Encrypting the same text twice gives
 * different results, and a changed stored value fails to decrypt instead of giving wrong text. This
 * class logs nothing, so no secret or key can reach a log from here. Keep it that way.
 */
@Component
public class SshCredentialCipher {

    /**
     * A fixed value used together with the key to derive the encryption key. It is not a secret; the key
     * is what protects the data. Changing it has the same effect as changing the key.
     */
    private static final String SALT = "b0fa7cb3";

    private final TextEncryptor delegate;

    public SshCredentialCipher(@Value("${ssh.cipher.key}") String masterKey) {
        if (masterKey == null || masterKey.length() < 32) {
            throw new IllegalStateException("ssh.cipher.key must be at least 32 characters (SPEC §8.3); "
                    + "got length=" + (masterKey == null ? "null" : masterKey.length()));
        }
        this.delegate = Encryptors.delux(masterKey, SALT);
    }

    /**
     * @return the encrypted text, safe to store
     * @throws IllegalArgumentException if {@code plaintext} is null
     */
    public String encrypt(String plaintext) {
        if (plaintext == null) {
            throw new IllegalArgumentException("plaintext must not be null");
        }
        String ciphertext = delegate.encrypt(plaintext);
        if (ciphertext == null) {
            throw new IllegalStateException("cipher returned null ciphertext");
        }
        return ciphertext;
    }

    /**
     * @return the original secret
     * @throws IllegalArgumentException if {@code ciphertext} is null
     * @throws RuntimeException if it cannot be decrypted: wrong key, or the stored value was changed
     */
    public String decrypt(String ciphertext) {
        if (ciphertext == null) {
            throw new IllegalArgumentException("ciphertext must not be null");
        }
        String plaintext = delegate.decrypt(ciphertext);
        if (plaintext == null) {
            throw new IllegalStateException("cipher returned null plaintext");
        }
        return plaintext;
    }
}
