package de.tum.cit.aet.hephaestus.context.actions.text;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.actions.text.FeedbackTextPolicy.Refusal;
import de.tum.cit.aet.hephaestus.context.actions.text.FeedbackTextPolicy.Rule;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class FeedbackTextPolicyTest extends BaseUnitTest {
    private static final String SUPPLIED = "https://docs.example.org/export#failures";
    private static final String PROBLEM_SUPPLIED = "https://en.wikipedia.org/wiki/Retry_(computing)";
    private static final String SUMMARY_ONLY = "https://summary.example.org/";

    private final FeedbackTextPolicy policy = FeedbackTextPolicy.suppliedBy(List.of(
            "Failures follow the [export guide](" + SUPPLIED + ").", "Retries follow " + PROBLEM_SUPPLIED + "."));

    @Test
    void shouldPermitTheAnswerWhenEveryFieldPasses() {
        assertThat(policy.refusal(Map.of(
                        "text",
                        "Keep the failure cause.",
                        "notes[0].text",
                        "See the [export guide](" + SUPPLIED + ").")))
                .isNull();
    }

    @Test
    void shouldReportTheFirstUnsafeFieldAfterSafeText() {
        var texts = new LinkedHashMap<String, String>();
        texts.put("text", "Keep the failure cause.");
        texts.put("notes[0].text", "Ask @octocat to review.");
        texts.put("notes[1].text", "See https://other.example.net/fix.");

        assertThat(policy.refusal(texts)).isEqualTo(new Refusal(Rule.MENTION, "notes[0].text"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Keep the failure cause when the export handler returns.",
                "Add `@Override` to `close()` and keep `<T extends Closeable>` as declared.",
                "```java\n@Transactional\nvoid export() { call(\"https://api.example.com\"); }\n```",
                "Ask the owner at ops@example.com before you change the retry.",
                "Mention the [export guide](" + SUPPLIED + ") that the description already links.",
                "The description links " + SUPPLIED + ".",
                "Rename `List<@Nullable String>` only where it reads better.",
                "Thanks for the clear test \uD83D\uDC69\u200D\uD83D\uDCBB.",
                "Use **bold** sparingly, and a list:\n\n- first\n- second",
                "Retries follow [the article](" + PROBLEM_SUPPLIED + ") that the change cites.",
                "Retries follow the cited article (" + PROBLEM_SUPPLIED + ").",
                "/etc/hosts is read twice, and `/close` is a route.",
                "Call the route /close before the test ends."
            })
    void shouldPermitPlainFeedbackCodeAndSuppliedLinks(String text) {
        assertThat(policy.broken(text)).isNull();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            See [the fix](https://other.example.net/fix).                 | LINK
            See https://other.example.net/fix for the fix.                | LINK
            See www.other.example.net for the fix.                        | LINK
            See <https://other.example.net/fix>.                          | LINK
            See _https://other.example.net/fix for the fix.               | LINK
            See *www.other.example.net* for the fix.                      | LINK
            See [the guide](./docs/guide.md).                             | LINK
            Ask [the owner](mailto:owner@example.com).                    | LINK
            Read [https://docs.example.org/export#failures](https://x.io) | LINK
            ![diagram](https://docs.example.org/export#failures)          | IMAGE
            <details><summary>More</summary>Hidden words.</details>       | HTML
            Keep the cause. <!-- hidden words -->                         | HTML
            Keep the cause.<img src=x>                                    | HTML
            Return a List<String> from the handler.                       | HTML
            Ask @octocat to review.                                       | MENTION
            Add @Override to close() so the compiler checks it.           | MENTION
            Ask @octo-org/reviewers to review.                            | MENTION
            Ask @group/subgroup to review.                                | MENTION
            Ask (@all) to review.                                         | MENTION
            Ask \\@octocat to review.                                     | MENTION
            Ask &#64;octocat to review.                                   | MENTION
            Ask *@octocat* to review.                                     | MENTION
            Ask <@U012AB3CD> to review.                                   | MENTION
            Ask `<@U012AB3CD>` to review.                                 | MENTION
            Tell <!here> about it.                                        | MENTION
            Tell <!channel> about it.                                     | MENTION
            Tell <!subteam^S012AB3CD> about it.                           | MENTION
            Tell <#C012AB3CD> about it.                                   | MENTION
            """)
    void shouldRefuseLinksMarkupAndMentionsThatTheInputDidNotSupply(String text, Rule rule) {
        assertThat(policy.broken(text)).isEqualTo(rule);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/close",
                "Keep the cause.\n/merge when it is green",
                "Keep the cause.\r\n\t/Assign me",
                "Keep the cause.\r/approve",
                "```\n/close\n```"
            })
    void shouldRefuseALineThatGitLabRunsAsACommand(String text) {
        assertThat(policy.broken(text)).isEqualTo(Rule.COMMAND);
    }

    @ParameterizedTest
    @ValueSource(ints = {0x202E, 0x2066, 0x200B, 0x200E, 0xFEFF, 0x00AD, 0xE0041, 0x0007, 0x2028})
    void shouldRefuseHiddenAndBidirectionalCharacters(int codePoint) {
        assertThat(policy.broken("Keep the cause" + Character.toString(codePoint) + " in the error."))
                .isEqualTo(Rule.HIDDEN_CHARACTER);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Keep the cause&#x202E; in the error.",
                "Keep the cause&#8203; in the error.",
                "Keep [the cause&#x202E;](" + SUPPLIED + ") in the error."
            })
    void shouldRefuseHiddenCharactersThatACharacterReferenceRenders(String text) {
        assertThat(policy.broken(text)).isEqualTo(Rule.HIDDEN_CHARACTER);
    }

    @Test
    void shouldPermitACharacterReferenceInCodeBecauseCodeRendersItLiterally() {
        assertThat(policy.broken("Escape it as `&#x202E;` in the template.")).isNull();
    }

    /** Joined here, so that no scanner reads it as a committed key. */
    private static final String TOKEN = "ghp" + "_" + "a1B2c3D4e5F6g7H8i9J0";

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Revoke %s and read the new one from the environment.",
                "Revoke `%s`.",
                "```java\nvar token = \"%s\";\n```",
                "See [the call](https://docs.example.org/export?access_token=%s)."
            })
    void shouldRefuseTheValueOfACredentialEvenInCode(String text) {
        assertThat(policy.refusal(Map.of("text", text.formatted(TOKEN))))
                .isEqualTo(new Refusal(Rule.CREDENTIAL, "text"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ghp\\_", "ghp&#95;", "**ghp**_"})
    void shouldRefuseACredentialThatOnlyTheRenderedTextShows(String start) {
        assertThat(policy.broken("Revoke " + TOKEN.replace("ghp_", start) + " today."))
                .isEqualTo(Rule.CREDENTIAL);
    }

    /** A person who committed a key must still hear it: which kind, where, and what to do. */
    @Test
    void shouldPermitFeedbackThatNamesACommittedCredentialWithoutItsValue() {
        assertThat(policy.broken("`Config.java:12` holds a GitHub token (`ghp_…`). Revoke it, purge it from the"
                        + " history and read the new one from the environment."))
                .isNull();
    }

    @Test
    void shouldReadSuppliedLinksOnlyFromCitedQuotes() {
        assertThat(policy.broken("The result summary links " + SUMMARY_ONLY + "."))
                .isEqualTo(Rule.LINK);
        assertThat(FeedbackTextPolicy.suppliedBy(List.of()).broken("The description links " + SUPPLIED + "."))
                .isEqualTo(Rule.LINK);
    }

    @Test
    void shouldMatchASuppliedLinkExactlySoATrailingSlashIsAnotherLink() {
        assertThat(policy.broken("See [the export guide](https://docs.example.org/export/#failures)."))
                .isEqualTo(Rule.LINK);
        assertThat(policy.broken("See https://en.wikipedia.org/wiki/Retry_(computing)/ for retries."))
                .isEqualTo(Rule.LINK);
    }

    @Test
    void keepsReadableCitationsAndTheLabelsOfOtherLinksOnTheSecondAttempt() {
        var visible = Set.of(SUPPLIED);
        var text = "See [export](" + SUPPLIED
                + "), [the **decision**](https://elsewhere.test/hidden) and https://elsewhere.test/missing.";
        var policy = FeedbackTextPolicy.forReply(visible);
        assertThat(FeedbackTextPolicy.links(text))
                .containsExactlyInAnyOrder(SUPPLIED, "https://elsewhere.test/hidden", "https://elsewhere.test/missing");
        assertThat(policy.refusal(Map.of("comment", text))).isEqualTo(new Refusal(Rule.LINK, "comment"));
        var repaired = FeedbackTextPolicy.withoutUnreadableLinks(text, visible);
        assertThat(repaired)
                .contains("export", SUPPLIED, "decision", "link unavailable.")
                .doesNotContain("elsewhere.test");
        assertThat(policy.refusal(Map.of("comment", repaired))).isNull();
        assertThat(policy.refusal(Map.of("comment", "@someone " + repaired)))
                .isEqualTo(new Refusal(Rule.MENTION, "comment"));
    }
}
