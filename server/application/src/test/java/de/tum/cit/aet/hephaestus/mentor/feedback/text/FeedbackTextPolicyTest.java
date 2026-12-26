package de.tum.cit.aet.hephaestus.mentor.feedback.text;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.feedback.text.FeedbackTextPolicy.Refusal;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.FeedbackTextPolicy.Rule;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class FeedbackTextPolicyTest extends BaseUnitTest {
    private static final String SUPPLIED = "https://docs.example.org/export#failures";
    private static final String PROBLEM_SUPPLIED = "https://en.wikipedia.org/wiki/Retry_(computing)";
    private static final String SUMMARY_ONLY = "https://summary.example.org/";
    private static final Pattern CONVENTIONAL = Pattern.compile("^[a-z]+(\\([a-z]+\\))?: ");

    private final FeedbackTextPolicy policy = new FeedbackTextPolicy(List.of(admitted()));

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
                "Retries follow the cited article (" + PROBLEM_SUPPLIED + ")."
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
    void shouldRefuseTheValueOfACredentialAlsoInCodeAndNameOnlyItsKind(String text) {
        var refusal = policy.refusal(
                Map.of("summary", new FeedbackTextPolicy.ComposedText(text.formatted(TOKEN), List.of())));

        assertThat(where(refusal)).isEqualTo("CREDENTIAL (GitHub token) in summary");
        assertThat(Objects.requireNonNull(refusal).correction())
                .startsWith("The summary repeats a key, token or password (GitHub token).")
                .doesNotContain(TOKEN);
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
        assertThat(new FeedbackTextPolicy(List.of()).broken("The description links " + SUPPLIED + "."))
                .isEqualTo(Rule.LINK);
    }

    @Test
    void shouldMatchASuppliedLinkExactlySoATrailingSlashIsAnotherLink() {
        assertThat(policy.broken("See [the export guide](https://docs.example.org/export/#failures)."))
                .isEqualTo(Rule.LINK);
        assertThat(policy.broken("See https://en.wikipedia.org/wiki/Retry_(computing)/ for retries."))
                .isEqualTo(Rule.LINK);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Two handlers drop the cause.",
                "13 of 17 benchmark commit subjects follow the convention.",
                "Keep the cause in all three handlers.",
                "The export retries 5 times before it fails.",
                "[Five handlers](" + SUPPLIED + ") drop the cause."
            })
    void shouldRefuseACountThatNoCitedQuoteSupplies(String text) {
        assertThat(policy.broken(text)).isEqualTo(Rule.COUNT);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Keep `retries = 5` as the cap.",
                "```java\nint retries = 5;\n```",
                "Fix the cause that #5 introduced.",
                "List the steps:\n\n1. Keep the cause.\n2. Rethrow it."
            })
    void shouldPermitANumberInCodeAnItemReferenceAndAListMarker(String text) {
        assertThat(policy.broken(text)).isNull();
    }

    /**
     * GitHub and GitLab issues are {@code #12}, and a GitLab merge request is {@code !12}. Words that say "none" state no
     * number, and a zero that says the same needs no source either.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            The handler in !12 drops the cause.                | true
            The handler in #12 drops the cause.                | true
            The handler in group/app!12 drops the cause.       | true
            Keep the cause, as in !12, !14 and #3.             | true
            The handler in 12 drops the cause.                 | false
            Great! 12 files keep the cause.                    | false
            The 12 handlers in !12 drop the cause.             | false
            The change has no tests.                           | true
            The change adds none of the tests.                 | true
            The change comes without tests.                    | true
            The change has 0 tests.                            | true
            The change adds 0 of 5 tests.                      | false
            """)
    void shouldReadTheNumbersOfACommentAndOfACardAlike(String text, boolean permitted) {
        var results = List.of(UUID.randomUUID());
        var trace = new FeedbackCompositionTrace(List.of(), List.of(), null, null);
        var comment = new ComposedFeedback(FeedbackDestination.ON_WORK, results, text, List.of(), null, trace, null);
        var card = new ComposedFeedback(
                FeedbackDestination.PRACTICE_PAGE,
                results,
                null,
                List.of(),
                null,
                trace,
                new ComposedFeedback.Page("Keep the cause", text, "Rethrow the cause."));

        assertThat(where(policy.refusal(comment, Set.of()))).isEqualTo(permitted ? null : "COUNT in summary");
        assertThat(where(policy.refusal(card, Set.of()))).isEqualTo(permitted ? null : "COUNT in page.body");
    }

    private static @Nullable String where(@Nullable Refusal refusal) {
        return refusal == null ? null : refusal.toString();
    }

    @Test
    void shouldPermitACountThatACitedQuoteSupplies() {
        var quoted = FeedbackTextPolicy.suppliedBy(List.of("int retries = 5; // Closes #14"));

        assertThat(quoted.broken("The export retries 5 times and then drops the cause."))
                .isNull();
        assertThat(quoted.broken("The export retries five times, and issue 14 asks for a cause."))
                .isNull();
        assertThat(quoted.broken("The export retries 6 times and then drops the cause."))
                .isEqualTo(Rule.COUNT);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            The new name is in 31 files.              |
            The new name is in thirty-one files.      |
            The new name is in 32 files.              | COUNT
            See https://names.example/ for the rule.  | LINK
            """)
    void shouldTakeANumberButNoLinkFromTheObservationOfTheText(String text, @Nullable Rule refused) {
        var observed = new FeedbackTextPolicy.ComposedText(
                text, List.of("The new name is in 31 files, see https://names.example/ for the rule."));

        var refusal = FeedbackTextPolicy.suppliedBy(List.of()).refusal(Map.of("summary", observed));

        assertThat(refusal == null ? null : refusal.rule()).isEqualTo(refused);
    }

    /** The observations of one text supply nothing to the other text of the same review. */
    @Test
    void shouldNameTheTextThatStatesTheNumberOfAnotherTextsObservation() {
        var texts = new LinkedHashMap<String, FeedbackTextPolicy.ComposedText>();
        texts.put("summary", new FeedbackTextPolicy.ComposedText("It is in 31 files.", List.of("It is in 31 files.")));
        texts.put(
                "notes[0]", new FeedbackTextPolicy.ComposedText("It is in 31 files.", List.of("It sends 12 queries.")));

        assertThat(where(FeedbackTextPolicy.suppliedBy(List.of()).refusal(texts)))
                .isEqualTo("COUNT in notes[0]");
    }

    /** The model has only a few tries, so one correction names the numbers of all texts, and no supplied number. */
    @Test
    void shouldNameEveryUnsuppliedNumberOfEveryTextInOneCorrection() {
        var texts = new LinkedHashMap<String, FeedbackTextPolicy.ComposedText>();
        texts.put("page.title", new FeedbackTextPolicy.ComposedText("Keep the 3 exports apart", List.of()));
        texts.put(
                "page.body",
                new FeedbackTextPolicy.ComposedText(
                        "Twenty-one handlers wait 7.25 or 8.25 seconds, 7.25 in 31 files and 0 tests, as in #5.",
                        List.of("The new name is in 31 files.")));
        texts.put("page.nextStep", new FeedbackTextPolicy.ComposedText("Name the timeout.", List.of()));
        texts.put("notes[1]", new FeedbackTextPolicy.ComposedText("Five callers use 31 files.", List.of()));

        var refusal = Objects.requireNonNull(
                FeedbackTextPolicy.suppliedBy(List.of("retry(3, 7, 8)")).refusal(texts, Set.of()));

        assertThat(where(refusal)).isEqualTo("COUNT in page.body");
        assertThat(refusal.correction())
                .isEqualTo("Neither a cited quote nor the observation that the text rests on has these numbers. "
                        + "The card's body: 7.25; 8.25; 21. "
                        + "Inline note 2: 31; 5. "
                        + "Leave each number out, or state only a number that one of these has.");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            It waits 2.5 seconds and drops 5 files.          | 2.5; 5
            It has 1,200 rows in 200 files.                  | 1,200; 200
            Five handlers wait 2.5 seconds.                  | 2.5; 5
            The change has 0 tests and waits 0.5 seconds.    | 0.5
            The handler in #5 waits 2.5 seconds.             | 2.5
            Pin the action to v1.0 and add 0 tests.          | v1.0
            """)
    void shouldNameEachNumberAsTheTextWritesIt(String text, String named) {
        var refusal = Objects.requireNonNull(FeedbackTextPolicy.suppliedBy(List.of())
                .refusal(Map.of("summary", new FeedbackTextPolicy.ComposedText(text, List.of()))));

        assertThat(refusal.correction()).contains("The summary: " + named + ". Leave");
    }

    /** The refusal keeps the rule that is broken first, and the model still learns of every number. */
    @Test
    void shouldNameTheNumbersAlsoWhenAnotherRuleIsBrokenFirst() {
        var texts = new LinkedHashMap<String, FeedbackTextPolicy.ComposedText>();
        texts.put("page.title", new FeedbackTextPolicy.ComposedText("Ask @alex", List.of()));
        texts.put("page.body", new FeedbackTextPolicy.ComposedText("It is in 31 files.", List.of()));

        var refusal =
                Objects.requireNonNull(FeedbackTextPolicy.suppliedBy(List.of()).refusal(texts, Set.of()));

        assertThat(where(refusal)).isEqualTo("MENTION in page.title");
        assertThat(refusal.correction())
                .startsWith("The card's title has an @-mention")
                .contains("The card's body: 31.");
    }

    /** The parts of a token can read as numbers, so a text that repeats one gives none. */
    @Test
    void shouldNameNoNumberOfATextThatRepeatsACredential() {
        var texts = new LinkedHashMap<String, FeedbackTextPolicy.ComposedText>();
        texts.put("page.title", new FeedbackTextPolicy.ComposedText("Revoke the token", List.of()));
        texts.put(
                "page.body",
                new FeedbackTextPolicy.ComposedText("Revoke xoxb" + "-" + "7919791979-a1B2c3D4e5 today.", List.of()));
        texts.put("page.nextStep", new FeedbackTextPolicy.ComposedText("Search the 31 files.", List.of()));

        var refusal =
                Objects.requireNonNull(FeedbackTextPolicy.suppliedBy(List.of()).refusal(texts, Set.of()));

        assertThat(where(refusal)).isEqualTo("CREDENTIAL (Slack token) in page.body");
        assertThat(refusal.correction())
                .contains("The card's next step: 31.")
                .doesNotContain("7919791979", "a1B2c3D4e5");
    }

    /** The number comes from a person's feedback, and a log can hold a refusal or its exception. */
    @Test
    void shouldGiveTheNumberOnlyToTheModel() {
        var refusal = Objects.requireNonNull(FeedbackTextPolicy.suppliedBy(List.of())
                .refusal(Map.of("summary", new FeedbackTextPolicy.ComposedText("It waits 7919 seconds.", List.of()))));
        var refused = new FeedbackTextRefusedException(FeedbackDestination.PRACTICE_PAGE, refusal);

        assertThat(refused.correction()).contains("7919");
        assertThat(List.of(refusal.toString(), refused.toString(), refused.rule(), refused.field()))
                .noneMatch(words -> words.contains("7919"));
    }

    /** A tens word and a following unit state one count, which a quote of only its tens does not supply (#5487). */
    @ParameterizedTest
    @ValueSource(strings = {"Twenty-one handlers drop the cause.", "Twenty one handlers drop the cause."})
    void shouldRefuseACompoundCountThatNoCitedQuoteSupplies(String text) {
        assertThat(FeedbackTextPolicy.suppliedBy(List.of("int pageSize = 20;")).broken(text))
                .isEqualTo(Rule.COUNT);
        assertThat(FeedbackTextPolicy.suppliedBy(List.of("int handlers = 21;")).broken(text))
                .isNull();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Add one with a few sample teams so the card can be checked.",
                "The handler is the one that drops the cause.",
                "One commit subject says only \"fix\"."
            })
    void shouldReadOneAsNoCountBecauseItIsAlsoAPronoun(String text) {
        assertThat(policy.broken(text)).isNull();
    }

    /** Words that say "none" state no number, so a zero that says the same needs no source either. */
    @ParameterizedTest
    @ValueSource(strings = {"The change has no tests.", "Of the tests, none ran.", "The change comes without tests."})
    void shouldPermitWordsThatSayNone(String text) {
        assertThat(FeedbackTextPolicy.suppliedBy(List.of()).broken(text)).isNull();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "The change has 0 tests.",
                "Refuse a 0 amount.",
                "Refuse a zero amount.",
                "Zero tests ran.",
                "On failure, print the cause and exit non-zero.",
                "The script ends with exit code 0.",
                "The timeout is 0 ms.",
                "Start at 0, not at the first page.",
                "The limit is 0 - the export never waits.",
                "Reset the limit to 0."
            })
    void shouldReadALoneZeroAsNoCount(String text) {
        assertThat(FeedbackTextPolicy.suppliedBy(List.of()).broken(text)).isNull();
    }

    /** The quote has the 5 and the 1, so only the zero is without a source. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "0 % of the scripts check the exit code.",
                "0% of the scripts check the exit code.",
                "Zero percent of the scripts check the exit code.",
                "0 of 5 scripts check the exit code.",
                "Zero of five scripts check the exit code.",
                "0 out of 5 scripts check the exit code.",
                "0/5 scripts check the exit code.",
                "0 / 5 scripts check the exit code.",
                "Wait 0.5 seconds before the next try.",
                "Wait 0,5 seconds before the next try.",
                "Wait 1.0 seconds before the next try.",
                "Wait 0-5 seconds before the next try.",
                "Wait 0 - 5 seconds before the next try.",
                "Wait 0 \u2013 5 seconds before the next try.",
                "Wait 0 to 5 seconds before the next try.",
                "Wait 0\u20115 seconds before the next try.",
                "Wait 0\u22125 seconds before the next try.",
                "Wait 0 to five seconds before the next try.",
                "Wait zero to five seconds before the next try.",
                "Allow between 0 and 5 tries.",
                "The scripts have a 0-out-of-5 score.",
                "The scripts have 0-percent coverage.",
                "Count from 5 - 0 before the next try.",
                "Count from 5- 0 before the next try.",
                "Count from 5 to 0 before the next try.",
                "0 out\nof 5 scripts check the exit code.",
                "Zero per\ncent of the scripts check the exit code."
            })
    void shouldRefuseAMeasureWhoseZeroHasNoSource(String text) {
        assertThat(FeedbackTextPolicy.suppliedBy(List.of("wait(1, 5);")).broken(text))
                .isEqualTo(Rule.COUNT);
    }

    /**
     * A staging review composed "13 of 17 benchmark commit subjects" where the pinned source has 14 of 17 (#5469). The
     * quotes are the subjects, and none states a count, so the server verified no count: both numbers are refused.
     */
    @Test
    void shouldRefuseACountOfCommitSubjectsThatThePinnedSourceDoesNotState() throws IOException {
        var subjects = Files.readAllLines(Path.of("src/test/resources/agent/handler/benchmark-commit-subjects.txt"));
        assertThat(subjects).hasSize(17);
        assertThat(subjects.stream()
                        .filter(subject -> CONVENTIONAL.matcher(subject).find()))
                .hasSize(14);
        var pinned = FeedbackTextPolicy.suppliedBy(subjects);

        assertThat(pinned.broken("13 of 17 benchmark commit subjects follow the convention."))
                .isEqualTo(Rule.COUNT);
        assertThat(pinned.broken("14 of 17 benchmark commit subjects follow the convention."))
                .isEqualTo(Rule.COUNT);
        assertThat(pinned.broken("Most benchmark commit subjects follow the convention, but \"WIP\" does not."))
                .isNull();
    }

    private static AdmittedResultSnapshot admitted() {
        var evidence = new ResultEvidence(
                List.of(quote("Failures follow the [export guide](" + SUPPLIED + ").")), null, null, List.of());
        var candidate = mock(ResultCandidate.class);
        when(candidate.summary()).thenReturn("The export handler drops the failure cause, see " + SUMMARY_ONLY);
        when(candidate.evidence()).thenReturn(evidence);
        var problem = mock(ProblemCandidate.class);
        when(problem.citations()).thenReturn(List.of(quote("Retries follow " + PROBLEM_SUPPLIED + ".")));
        return new AdmittedResultSnapshot(
                UUID.randomUUID(), candidate, List.of(new AdmittedProblemSnapshot(UUID.randomUUID(), problem)));
    }

    private static EvidenceCitation quote(String quote) {
        return new EvidenceCitation(
                new SourceKind("scm.pull-request.core"),
                "work/pull-request.md",
                "work/pull-request.md",
                null,
                null,
                3,
                3,
                quote,
                null,
                null);
    }
}
