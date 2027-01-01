package de.tum.cit.aet.hephaestus.context.connections.connection.encryption;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.AppInstallationCredential;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.OAuthToken;
import de.tum.cit.aet.hephaestus.platform.security.EncryptionException;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.UUID;
import javax.crypto.AEADBadTagException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class CredentialBundleConverterTest extends BaseUnitTest {

    private static final String KEY = "0123456789abcdef0123456789abcdef";
    private static final String OTHER_KEY = "ABCDEFabcdef0123ABCDEFabcdef0123";

    private static final EncryptionContext CTX_A =
            new EncryptionContext(42L, "GITHUB", "installation-100", "connection.credentials_encrypted");
    private static final EncryptionContext CTX_B =
            new EncryptionContext(42L, "GITHUB", "installation-999", "connection.credentials_encrypted");

    private static CredentialBundleConverter enabled() {
        return new CredentialBundleConverter(KEY);
    }

    @Nested
    class RoundTrips {

        @Test
        void shouldKeepTheAppAndBothTokensTogetherThroughEncryption() {
            var converter = enabled();
            var token = new OAuthToken(
                    UUID.randomUUID(), "access-example", "refresh-example", Instant.parse("2030-01-01T10:20:30Z"));
            var encrypted = converter.encrypt(token, CTX_A);
            assertThat(converter.decrypt(encrypted, CTX_A)).isEqualTo(token);
            assertThat(token.toString()).doesNotContain(token.accessToken(), token.refreshToken());
            assertThatThrownBy(() -> converter.decrypt(encrypted, CTX_B)).isInstanceOf(EncryptionException.class);
        }

        @Test
        void bearerToken_roundTrips() {
            CredentialBundleConverter c = enabled();
            BearerToken withExpiry = new BearerToken("glpat-Q1w2E3r4T5y6", Instant.parse("2030-01-01T00:00:00Z"));
            BearerToken withoutExpiry = new BearerToken("xoxb-12345-67890-abcdef", null);

            assertThat(c.decrypt(c.encrypt(withExpiry, CTX_A), CTX_A)).isEqualTo(withExpiry);
            assertThat(c.decrypt(c.encrypt(withoutExpiry, CTX_A), CTX_A)).isEqualTo(withoutExpiry);
        }

        @Test
        void bearerToken_specialChars_roundTrips() {
            CredentialBundleConverter c = enabled();
            String weird = "xoxb-\"backslash\\quote\" \tTAB\u202bRTL\u202c 🚀 \\(notSwiftInterp)";
            BearerToken tok = new BearerToken(weird, null);

            BearerToken decoded = (BearerToken) c.decrypt(c.encrypt(tok, CTX_A), CTX_A);
            assertThat(decoded.token()).isEqualTo(weird);
        }

        @Test
        void installationCredential_roundTrips() {
            CredentialBundleConverter c = enabled();
            AppInstallationCredential bundle = new AppInstallationCredential(987654L, "12345");
            assertThat(c.decrypt(c.encrypt(bundle, CTX_A), CTX_A)).isEqualTo(bundle);
        }

        @Test
        void polymorphism_preservesVariant() {
            CredentialBundleConverter c = enabled();
            CredentialBundle asInterface = new AppInstallationCredential(42L, "appid");

            CredentialBundle decoded = c.decrypt(c.encrypt(asInterface, CTX_A), CTX_A);
            assertThat(decoded).isInstanceOf(AppInstallationCredential.class).isEqualTo(asInterface);
        }

        @Test
        void encryptIsNonDeterministic() {
            CredentialBundleConverter c = enabled();
            BearerToken bundle = new BearerToken("same-input-twice", null);

            byte[] first = c.encrypt(bundle, CTX_A);
            byte[] second = c.encrypt(bundle, CTX_A);

            assertThat(first).isNotEqualTo(second);
            assertThat(c.decrypt(first, CTX_A)).isEqualTo(bundle);
            assertThat(c.decrypt(second, CTX_A)).isEqualTo(bundle);
        }

        @Test
        void ivIsUniqueAcrossOneThousandEncryptions() {
            CredentialBundleConverter c = enabled();
            var ciphertexts = new HashSet<String>();
            for (int i = 0; i < 1_000; i++) {
                ciphertexts.add(Arrays.toString(c.encrypt(new BearerToken("same-input", null), CTX_A)));
            }
            assertThat(ciphertexts).hasSize(1_000);
        }

        @Test
        void emptyAssociatedData_roundTrips() {
            CredentialBundleConverter c = enabled();
            EncryptionContext pending = new EncryptionContext(42L, "GITHUB", "", "connection.credentials_encrypted");
            BearerToken bundle = new BearerToken("pending-token", null);

            byte[] blob = c.encrypt(bundle, pending);
            assertThat(c.decrypt(blob, pending)).isEqualTo(bundle);
        }
    }

    @Nested
    class Format {

        @Test
        void encryptedBlob_isV2TaggedAndHasAuthTag() {
            CredentialBundleConverter c = enabled();
            byte[] blob = c.encrypt(new BearerToken("x", null), CTX_A);
            assertThat(blob[0]).isEqualTo(CredentialBundleConverter.FORMAT_VERSION_V2);
            assertThat(blob.length).isGreaterThan(1 + 12 + 16);
        }

        @Test
        void unknownVersion_throwsUnsupported() {
            CredentialBundleConverter c = enabled();
            byte[] blob = new byte[1 + 12 + 17];
            blob[0] = 0x04;

            assertThatThrownBy(() -> c.decrypt(blob, CTX_A))
                    .isInstanceOf(EncryptionException.class)
                    .hasMessageContaining("Unsupported");
        }

        @Test
        void v1_blob_rejected() {
            CredentialBundleConverter c = enabled();
            byte[] v1Shaped = new byte[1 + 12 + 17];
            v1Shaped[0] = 0x01;

            assertThatThrownBy(() -> c.decrypt(v1Shaped, CTX_A))
                    .isInstanceOf(EncryptionException.class)
                    .hasMessageContaining("Unsupported");
        }
    }

    @Nested
    class Security {

        @Test
        void wrongKey_throws() {
            CredentialBundleConverter writer = enabled();
            CredentialBundleConverter reader = new CredentialBundleConverter(OTHER_KEY);
            byte[] ciphertext = writer.encrypt(new BearerToken("secret", null), CTX_A);

            assertThatThrownBy(() -> reader.decrypt(ciphertext, CTX_A)).isInstanceOf(EncryptionException.class);
        }

        @Test
        void tamperedCiphertext_throws() {
            CredentialBundleConverter c = enabled();
            byte[] ciphertext = c.encrypt(new BearerToken("secret", null), CTX_A);
            byte[] tampered = Arrays.copyOf(ciphertext, ciphertext.length);
            tampered[tampered.length - 1] ^= 0x01;

            assertThatThrownBy(() -> c.decrypt(tampered, CTX_A)).isInstanceOf(EncryptionException.class);
        }

        @Test
        void tooShortCiphertext_throws() {
            CredentialBundleConverter c = enabled();
            byte[] tooShort = new byte[10];

            assertThatThrownBy(() -> c.decrypt(tooShort, CTX_A)).isInstanceOf(EncryptionException.class);
        }

        /**
         * AAD binds the ciphertext to {@code (workspaceId, kind, associatedData, columnFqn)}.
         * Substituting any one of those four into the decrypt context must fail.
         */
        @Test
        void crossRowSubstitution_throwsAead() {
            CredentialBundleConverter c = enabled();
            byte[] blobForA = c.encrypt(new BearerToken("ghp_secretRowA", null), CTX_A);

            // wrong associatedData
            assertThatThrownBy(() -> c.decrypt(blobForA, CTX_B))
                    .isInstanceOf(EncryptionException.class)
                    .hasRootCauseInstanceOf(AEADBadTagException.class);
            // wrong workspaceId
            assertThatThrownBy(() -> c.decrypt(
                            blobForA,
                            new EncryptionContext(99L, CTX_A.kind(), CTX_A.associatedData(), CTX_A.columnFqn())))
                    .isInstanceOf(EncryptionException.class);
            // wrong kind
            assertThatThrownBy(() -> c.decrypt(
                            blobForA,
                            new EncryptionContext(
                                    CTX_A.workspaceId(), "GITLAB", CTX_A.associatedData(), CTX_A.columnFqn())))
                    .isInstanceOf(EncryptionException.class);
            // wrong columnFqn
            assertThatThrownBy(() -> c.decrypt(
                            blobForA,
                            new EncryptionContext(
                                    CTX_A.workspaceId(),
                                    CTX_A.kind(),
                                    CTX_A.associatedData(),
                                    "connection.some_other_column")))
                    .isInstanceOf(EncryptionException.class);
        }
    }

    @Nested
    class KeyRotation {

        @Test
        void keyVersionColumnSelectsPriorAndActiveKeysDuringRotation() {
            CredentialBundleConverter old = new CredentialBundleConverter(KEY, 7, null, null);
            byte[] oldBlob = old.encrypt(new BearerToken("secret", null), CTX_A);
            CredentialBundleConverter rotating = new CredentialBundleConverter(OTHER_KEY, 8, KEY, 7);

            assertThat(rotating.decrypt(oldBlob, CTX_A, 7)).isEqualTo(new BearerToken("secret", null));
            byte[] newBlob = rotating.encrypt(new BearerToken("new", null), CTX_A);
            assertThat(rotating.decrypt(newBlob, CTX_A, 8)).isEqualTo(new BearerToken("new", null));
        }

        @Test
        void missingColumnKeyVersionFailsClosed() {
            CredentialBundleConverter c = enabled();
            byte[] blob = c.encrypt(new BearerToken("secret", null), CTX_A);
            assertThatThrownBy(() -> c.decrypt(blob, CTX_A, null))
                    .isInstanceOf(EncryptionException.class)
                    .hasMessageContaining("key version is missing");
        }

        @Test
        void unknownColumnKeyVersionFailsClosed() {
            CredentialBundleConverter c = enabled();
            byte[] blob = c.encrypt(new BearerToken("secret", null), CTX_A);
            assertThatThrownBy(() -> c.decrypt(blob, CTX_A, 99))
                    .isInstanceOf(MissingCredentialKeyException.class)
                    .hasMessageContaining("No encryption key configured");
        }
    }

    @Nested
    class MissingKey {

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   "})
        void missingKeyStopsTheStartInEveryProfile(@Nullable String key) {
            assertThatThrownBy(() -> new CredentialBundleConverter(key))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("hephaestus.security.credential-encryption-key");
        }

        @Test
        void wrongLengthKey_failsFast() {
            assertThatThrownBy(() -> new CredentialBundleConverter("short"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("exactly 32");
        }
    }
}
