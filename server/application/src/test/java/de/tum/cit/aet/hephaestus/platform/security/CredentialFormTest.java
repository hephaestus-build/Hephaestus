package de.tum.cit.aet.hephaestus.platform.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** {@code RedactionContractTest} covers the masks through the shipped log encoder. */
@Tag("unit")
class CredentialFormTest {

    private static final int LENGTH = 3 * 1024 * 1024;

    /** Far above the linear time on a busy runner, and far below the quadratic time, which is hours. */
    private static final Duration LIMIT = Duration.ofSeconds(30);

    /**
     * Every pattern must take time linear in the text. One that rescans a run of its own characters from every start
     * position takes quadratic time and cannot finish these inputs within the limit.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "|a",
                "|a1",
                "|eyJ",
                "|-eyJ",
                "|_eyJ",
                "eyJ|a",
                "|a:",
                "|x://",
                "https://|u",
                "https://u:|p",
                "Bearer|' '",
                "|glpat-",
                "|glpatglpat-",
                "|a-",
                "|?token=",
                "|Basic a",
                "|Bearer 1",
                "|-----BEGIN PRIVATE KEY-----",
                "|ghp_",
                "|xoxb-",
                "|&token=",
                "|eyJ\\\\",
                "|sk-",
                "|sk_live_",
                "|AIza",
                "|-----BEGIN ",
                "-----BEGIN PRIVATE KEY-----|a1"
            })
    void shouldReadAVeryLongTextInLinearTimeWhenItRepeatsOneRulesCharacters(@Nullable String prefix, String unit) {
        String text = (prefix == null ? "" : prefix) + unit.repeat(LENGTH / unit.length()) + ".";
        assertTimeoutPreemptively(LIMIT, () -> {
            CredentialForm.mask(text);
            CredentialForm.in(text);
            CredentialForm.withoutValues(text);
        });
    }

    /** The anchored JWT and URL rules start at the beginning of a run but mask the same text as before. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "1https://bot:secret@git.example.test|1https://***@git.example.test",
                "+git://bot:secret@git.example.test|+git://***@git.example.test",
                "a1b2://bot:secret@git.example.test|a1b2://***@git.example.test",
                "123://bot:secret@git.example.test|123://bot:secret@git.example.test",
                "https://bot@git.example.test|https://bot@git.example.test",
                "x-eyJhbGciOi.eyJzdWIi.c2ln|x-***",
                "eyJeyJ.eyJ.sig|***",
                "token eyJhbGciOi.eyJzdWIi. tail|token *** tail",
                "aeyJ.b.c|aeyJ.b.c",
                "eyJhbGciOi.eyJzdWIi|eyJhbGciOi.eyJzdWIi"
            })
    void shouldMaskTheSameTextWhenACredentialFollowsOtherCharactersOfItsRun(String text, String masked) {
        assertEquals(masked, CredentialForm.mask(text));
    }

    @ParameterizedTest
    @ValueSource(strings = {"plain words: a, b and c", "a:b:c", "x://y", "eyJ only"})
    void shouldLeaveTextWithoutACredentialUnchanged(String text) {
        assertEquals(text, CredentialForm.mask(text));
    }

    /** One real-looking value for each form. They are joined here, so that no scanner reads them as committed keys. */
    static Stream<Arguments> values() {
        String key = "a1B2c3D4e5F6g7H8i9J0";
        return Stream.of(
                arguments(CredentialForm.AUTHORIZATION_HEADER, "Authorization: Bearer " + key),
                arguments(CredentialForm.AUTHORIZATION_HEADER, "Authorization: Bearer " + "abcdefGhijklmnop7Qrstuvwx"),
                arguments(CredentialForm.AUTHORIZATION_HEADER, "authorization: bearer " + key),
                arguments(CredentialForm.GITLAB_TOKEN, "glpat" + "-" + key),
                arguments(CredentialForm.GITHUB_TOKEN, "ghp" + "_" + key),
                arguments(CredentialForm.GITHUB_TOKEN, "github" + "_pat_" + key),
                arguments(CredentialForm.GITHUB_TOKEN, "\\n" + "ghp" + "_" + key),
                arguments(CredentialForm.GITLAB_TOKEN, "glpat" + "-" + "aBcDeFgHiJkLmNoPqRsT"),
                arguments(CredentialForm.SLACK_TOKEN, "xoxb" + "-1234567890-" + key),
                arguments(CredentialForm.AUTHORIZATION_HEADER, "Basic " + "dXNlcjpwYXNzd29yZA=="),
                arguments(CredentialForm.SIGNED_TOKEN, "eyJhbGciOiJI.eyJzdWIiOiIx." + key),
                arguments(CredentialForm.SIGNED_TOKEN, "eyJhbGciOiJI\\.eyJzdWIiOiIx\\." + key),
                arguments(CredentialForm.SIGNED_TOKEN, "abceyJhbGciOiJI.eyJzdWIiOiIx." + key),
                arguments(CredentialForm.PASSWORD_IN_ADDRESS, "postgres://app:hunter@db.internal/app"),
                arguments(CredentialForm.TOKEN_IN_ADDRESS, "/callback?state=1&access_token=" + key),
                arguments(
                        CredentialForm.PRIVATE_KEY,
                        "-----BEGIN RSA PRIVATE KEY-----\n" + key.repeat(3) + "\n-----END RSA PRIVATE KEY-----"),
                arguments(CredentialForm.PRIVATE_KEY, "-----BEGIN PRIVATE KEY-----\\n" + key.repeat(3)),
                arguments(
                        CredentialForm.PRIVATE_KEY,
                        "\"-----BEGIN PRIVATE KEY-----\\n\"\n  + \"" + key.repeat(3) + "\\n\""),
                arguments(CredentialForm.MODEL_PROVIDER_KEY, "sk" + "-proj-" + key),
                arguments(CredentialForm.AWS_KEY, "AKIA" + "ABCDEFGH12345678"),
                arguments(CredentialForm.AWS_KEY, "ASIA" + "ABCDEFGH12345678"),
                arguments(CredentialForm.GOOGLE_KEY, "AIza" + key + key),
                arguments(CredentialForm.STRIPE_KEY, "sk" + "_live_" + key),
                // A search for a key often starts with a word boundary.
                arguments(CredentialForm.AUTHORIZATION_HEADER, "\\bBearer " + key),
                arguments(CredentialForm.GITLAB_TOKEN, "\\b" + "glpat" + "-" + key),
                arguments(CredentialForm.SIGNED_TOKEN, "\\b" + "eyJhbGciOiJI.eyJzdWIiOiIx." + key),
                arguments(CredentialForm.MODEL_PROVIDER_KEY, "\\b" + "sk" + "-proj-" + key),
                arguments(CredentialForm.AWS_KEY, "\\b" + "AKIA" + "ABCDEFGH12345678" + "\\b"),
                arguments(CredentialForm.GOOGLE_KEY, "\\b" + "AIza" + key + key),
                arguments(CredentialForm.STRIPE_KEY, "\\b" + "sk" + "_live_" + key));
    }

    @ParameterizedTest
    @MethodSource("values")
    void shouldFindTheKindInATextAndLeaveNothingOfTheValueInALogLine(CredentialForm form, String value) {
        String text = "The config holds " + value + " today.";
        assertEquals(Optional.of(form), CredentialForm.in(text));
        String masked = CredentialForm.mask(text);
        assertEquals(Optional.empty(), CredentialForm.in(masked), masked);
        assertFalse(
                masked.contains("a1B2c3D4")
                        || masked.contains("hunter")
                        || masked.contains("mnop7")
                        || masked.contains("12345678"),
                masked);
    }

    /** The words around the value stay: they are the reviewer's sentence. */
    @ParameterizedTest
    @MethodSource("values")
    void shouldTakeOnlyTheValueOutOfATextForPeople(CredentialForm form, String value) {
        String text = "Use basic validation: the config holds " + value + " today.";
        String shown = CredentialForm.withoutValues(text);
        assertEquals(Optional.empty(), CredentialForm.in(shown), shown);
        assertFalse(
                shown.contains("a1B2c3D4")
                        || shown.contains("hunter")
                        || shown.contains("mnop7")
                        || shown.contains("12345678"),
                shown);
        assertTrue(shown.startsWith("Use basic validation: the config holds "), shown);
        assertTrue(shown.contains("***") && shown.length() <= text.length(), shown);
        // A private key without its last line has no end, so everything after it goes too.
        assertTrue(form == CredentialForm.PRIVATE_KEY || shown.endsWith(" today."), shown);
    }

    @Test
    void shouldTakeTheValueOutOfEachTextInAJsonValueAndKeepTheRest() {
        var json = JsonMapper.shared();
        String key = "glpat" + "-" + "a1B2c3D4e5F6g7H8i9J0";
        var stored = json.readTree("""
            {"quote":"token is @;","startLine":3,"whole":true,"side":null,
             "nested":[{"note":"@"},"@",4.5]}""".replace("@", key));
        var before = stored.deepCopy();

        assertEquals(json.readTree("""
                    {"quote":"token is @;","startLine":3,"whole":true,"side":null,
                     "nested":[{"note":"@"},"@",4.5]}""".replace("@", "glpat-***")), CredentialForm.withoutValues(stored));
        assertEquals(before, stored, "the stored value stays exact");
    }

    @Test
    void shouldHaveAnExampleForEachForm() {
        assertEquals(
                Set.of(CredentialForm.values()),
                values().map(example -> example.get()[0]).collect(Collectors.toSet()));
    }

    /** What feedback about a committed key may say, and words that only look like the start of one. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "Config.java, line 12, holds a GitHub token. Revoke it and read the new one from the environment.",
                "The value starts with ghp_ and glpat- starts a GitLab token.",
                "Use basic validation before the bearer authentication filter runs.",
                "The link puts the token in ?token=${accessToken}, so it reaches the access log.",
                "The address https://${user}:${password}@host puts the password in a log.",
                "The file starts with -----BEGIN RSA PRIVATE KEY----- on line 1.",
                "The query highs_and_lows_per_day ignores github_pat_rotation_interval_days.",
                "Replace ghp_xxxxxxxxxxxxxxxxxxxx, glpat-xxxxxxxxxxxxxxxxxxxx and xoxb-your-bot-token-here.",
                "Add a basic src/test/java/LoginTest2.java first, then a basic RegistrationController2/list call.",
                "Add a basic OAuth2AuthorizationRequest check.",
                "Basic OAuth2AuthorizationRequest objects have no state.",
                "The bearer OAuth2ResourceServerConfigurer is not set up.",
                "The bearer src/main/java/App2.java reads the header.",
                "-----BEGIN RSA PRIVATE KEY----- appears in commit 465e5a182ada078f1a1c232e730d807a567520a5.",
                "Rename sk-loading-indicator-wide to match the other skeleton classes.",
                "Commit 465e5a182ada078f1a1c232e730d807a567520a5 changes src/main/java/de/tum/cit/aet/hephaestus/App.java."
            })
    void shouldFindNoValueInATextThatOnlySpeaksAboutOne(String text) {
        assertEquals(Optional.empty(), CredentialForm.in(text));
        assertEquals(text, CredentialForm.withoutValues(text));
    }
}
