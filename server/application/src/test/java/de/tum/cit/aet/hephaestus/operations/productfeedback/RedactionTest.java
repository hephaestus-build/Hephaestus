package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The secrets are joined here, so that no scanner reads them as committed keys. */
@Tag("unit")
class RedactionTest {
    private static String redacted(String text) {
        return Redaction.redact(text, Redaction.Identities.NONE, "hephaestus-build/Hephaestus")
                .text();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "ghp" + "_" + "abcdefghijklmnopqrst",
                "ghp" + "_" + "xxxxxxxxxxxxxxxxxxxx",
                "glpat" + "-" + "a1B2c3D4e5F6g7H8i9J0",
                "xoxb" + "-" + "abcdefghijkl",
                "sk" + "-" + "abcdefghijklmnopqrst",
                "sk" + "_live_" + "a1B2c3D4e5F6g7H8i9J0",
                "AKIA" + "ABCDEFGH12345678",
                "eyJhbGciOiJI.eyJzdWIiOiIx.a1B2c3D4e5F6",
                "0123456789abcdef0123456789abcdef",
                "-----BEGIN PRIVATE KEY-----\nabc\n-----END PRIVATE KEY-----"
            })
    void shouldRemoveASecretFromAReport(String secret) {
        assertThat(redacted("The page shows " + secret + " in the log."))
                .isEqualTo("The page shows [secret removed] in the log.");
    }

    @Test
    void shouldKeepTheOrdinaryWordsOfAReport() {
        String report = "The basic view asks for a token twice, and the sk-loading row stays.";
        assertThat(redacted(report)).isEqualTo(report);
    }
}
