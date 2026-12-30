package org.ovirt.engine.core.uutils.crypto;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Random;

import org.apache.commons.codec.binary.Base64;
import org.junit.jupiter.api.Test;

public class EnvelopePBETest {

    private static final String DEFAULT_ALGORITHM = "PBKDF2WithHmacSHA256";
    /**
     * Kept low to keep the tests fast; the iteration count is stored within the
     * blob itself, so it does not affect the validity of the checks below.
     * The previous production default was 4000 iterations.
     */
    private static final int TEST_ITERATIONS = 4000;

    @Test
    public void test1() throws Exception {

        Random random = new Random();

        for (int i = 1; i < 100; i++) {
            byte[] r = new byte[i];
            random.nextBytes(r);
            String password = new Base64(0).encodeToString(r);
            String encoded = EnvelopePBE.encode(DEFAULT_ALGORITHM, 256, TEST_ITERATIONS, null, password);
            assertTrue(
                EnvelopePBE.check(
                    encoded,
                    password
                )
            );
            assertFalse(
                EnvelopePBE.check(
                    encoded,
                    password + "A"
                )
            );
        }
    }

    @Test
    public void test2() throws Exception {
        String encoded = "eyJhcnRpZmFjdCI6IkVudmVsb3BlUEJFIiwiaXRlcmF0aW9ucyI6IjQwMDAiLCJzZWNyZXQiOiJNWE5nZVlwNUxSWFNRZmRMYzNDOHRVNWRINFZOODExb0czNjlrU0FLOHAwPSIsInNhbHQiOiJudXFaa2M3dlMrNUNkRzVQaEMvWE5ycDMzd0luTnNnZGZIVXlQRE5RS05rPSIsImFsZ29yaXRobSI6IlBCS0RGMldpdGhIbWFjU0hBMSIsInZlcnNpb24iOiIxIn0=";
        assertTrue(
            EnvelopePBE.check(
                encoded,
                "password"
            )
        );
        assertFalse(
            EnvelopePBE.check(
                encoded,
                "bad"
            )
        );
    }

    @Test
    public void test3() throws Exception {
        String password = "password";

        assertNotEquals(EnvelopePBE.encode(DEFAULT_ALGORITHM, 256, TEST_ITERATIONS, null, password),
                EnvelopePBE.encode(DEFAULT_ALGORITHM, 256, TEST_ITERATIONS, null, password));
    }

    /**
     * Blobs created by previous versions using PBKDF2WithHmacSHA1 with the old
     * default iteration count must remain verifiable, as the algorithm and the
     * iteration count are stored within the blob itself.
     */
    @Test
    public void testLegacyAlgorithm() throws Exception {
        String password = "password";
        String encoded = EnvelopePBE.encode("PBKDF2WithHmacSHA1", 256, TEST_ITERATIONS, null, password);

        assertTrue(
            EnvelopePBE.check(
                encoded,
                password
            )
        );
        assertFalse(
            EnvelopePBE.check(
                encoded,
                password + "A"
            )
        );
    }

    /**
     * The derived secret must depend on the salt, and must never contain the
     * password itself: guard against algorithm names whose SecretKeyFactory
     * returns the raw password bytes instead of a derived key (e.g. the
     * PBEWithHmacSHA512AndAES_256 PBES2 cipher names).
     */
    @Test
    public void testDerivedSecret() throws Exception {
        String password = "SuperSecret123";

        String encoded1 = EnvelopePBE.encode(DEFAULT_ALGORITHM, 256, TEST_ITERATIONS, null, password);
        String encoded2 = EnvelopePBE.encode(DEFAULT_ALGORITHM, 256, TEST_ITERATIONS, null, password);

        assertNotEquals(encoded1, encoded2);
        String decodedBlob = new String(Base64.decodeBase64(encoded1), StandardCharsets.UTF_8);
        assertFalse(decodedBlob.contains(password));
        assertFalse(decodedBlob.contains(
            Base64.encodeBase64String(password.getBytes(StandardCharsets.UTF_8)).replace("=", "")));
    }
}
