package de.tum.cit.aet.hephaestus.reviews.practices.guardrail;

import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.copy;
import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.excluded;
import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.facts;
import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.part;
import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.problem;
import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.refusal;
import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.statement;
import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.stating;
import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.textOutsideCode;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailRefusal.Reason;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.Severity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class RequiredProblemsTest extends BaseUnitTest {
    private final ObservedProblem critical = problem(Severity.CRITICAL, "Secret in the diff");
    private final ObservedProblem major = problem(Severity.MAJOR, "Untested branch");
    private final ObservedProblem minor = problem(Severity.MINOR, "Vague commit message");

    @Test
    void shouldRefuseACopyWhenItLeavesOutAMajorProblem() {
        var refusal = refusal(Guardrails.check(facts(critical, major, minor), copy(stating(critical), stating(minor))));

        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_MISSING);
        assertThat(refusal.detail()).isEqualTo(major.problemId().toString());
    }

    @Test
    void shouldPassWhenLabelsAndStatementsAppearVerbatimBeforeAnyMinorProblem() {
        var summary = stating(critical, major);

        var verdict = Guardrails.check(facts(minor, major, critical), copy(summary, stating(minor)));

        assertThat(verdict).isInstanceOf(Guardrails.Verdict.Passed.class);
        var text = ((Guardrails.Verdict.Passed) verdict).parts().getFirst();
        assertThat(text).contains(critical.label(), critical.statement(), major.label(), major.statement());
    }

    @Test
    void shouldRefuseARequiredProblemWhenItsLabelIsReworded() {
        var reworded = part("**A branch without a test**\n\n" + major.statement(), major);

        var refusal = refusal(Guardrails.check(facts(major, minor), copy(reworded, stating(minor))));

        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_NOT_VERBATIM);
    }

    @Test
    void shouldRefuseARequiredProblemWhenItsStatementIsMissing() {
        var labelOnly = part("**" + major.label() + "**", major);

        var refusal = refusal(Guardrails.check(facts(major), copy(labelOnly)));

        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_NOT_VERBATIM);
    }

    @Test
    void shouldNotRequireAMajorProblemWhenAConfirmedExclusionLeftItOut() {
        var left = excluded(major);

        var verdict = Guardrails.check(facts(left, minor), copy(stating(minor)));

        assertThat(verdict).isInstanceOf(Guardrails.Verdict.Passed.class);
    }

    @Test
    void shouldRefuseARequiredProblemWhenItsLabelShowsOnlyInsideItsStatement() {
        var statementOnly = part(major.statement(), major);

        var refusal = refusal(Guardrails.check(facts(major), copy(statementOnly)));

        assertThat(major.statement()).contains(major.label());
        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_NOT_VERBATIM);
    }

    /** Each template hides the label and statement where the sanitizer drops them, so no reader of the copy sees them. */
    @ParameterizedTest
    @MethodSource("hidingTemplates")
    void shouldRefuseARequiredProblemWhenItShowsOnlyWhereTheSanitizerDropsIt(String template) {
        var hidden = part(String.format(template, critical.label() + " " + critical.statement()), critical);

        var refusal = refusal(Guardrails.check(facts(critical, minor), copy(hidden, stating(minor))));

        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_NOT_VERBATIM);
        assertThat(refusal.detail()).isEqualTo(critical.problemId().toString());
    }

    static Stream<String> hidingTemplates() {
        return Stream.of(
                "Nice work overall.\n\n<!-- %s -->",
                "![%s](https://github.com/o/r/chart.png) Looks good.",
                "See [the docs][a].\n\n[a]: https://github.com/o/r \"%s\"",
                "Rename the helper.\n\n[a]: https://github.com/o/r \"%s\"",
                "Looks good.\n\n| a |\n|---|\n| x | %s |",
                "Looks good.\n| Review |\n|---|\n| Ship it | **%s** |",
                "Looks good.\n\na | b |  \n|---|---|\n| x | y | %s |");
    }

    /**
     * Each template has two tilde runs of one length around the label and statement. GitHub strikes some of them and
     * not others. The check refuses them all, because it strikes from the first run of a length to the last one.
     */
    static Stream<String> struckTemplates() {
        return Stream.of(
                "~~%s~~ Never mind.",
                "Looks good. ~%s~ Fixed already.",
                "Fine~~ ~~%s~~ ok",
                "x~~ ~~%s~~",
                "~a ~~%s~~",
                "a ~~ %s ~~ b",
                "a ~~ %s~~ b",
                "~~%s ~~ ok",
                "~~a ~b %s~~ ok",
                "Looks good. ~~%s a~b more~~ ok",
                "Looks good. ~~x [y~~ z](https://github.com/o/r) %s~~ ok",
                "Looks good. ~~[%s ](https://github.com/o/r)~~ ok",
                "Looks good. .~~[ %s](https://github.com/o/r)~~ ok",
                "Looks good. ~~`  %s  `~~ ok",
                "Looks good. a~~€%s~~ ok",
                "Looks good. ~~%s€~~b ok",
                "Looks good. a~~→%s~~ ok",
                "Looks good. ~%s a~~b more~ ok",
                "~~a\n| %s~~ |\n|---|---|",
                "Looks good. ~~Fine\n| %s~~ |\n|---|---|",
                "| ~~Looks good |\n|---|---|\n| %s~~ |",
                "Looks good.\n\n| ~Note |\n|---|---|\n| %s~ |",
                "~a\n| %s~ |\n|---|---|---|",
                "~~a\n| %s~~ `\\|` |\n|---|---|",
                "~~a\n| %s~~ \\\\| x |\n|---|---|",
                "| ~~Looks good \\\\| x |\n|---|---|\n| %s~~ |",
                "| ~~a \\\\| b |\n|---|---|\n| %s~~ |",
                "~~a\n| %s~~ \\\\\\| x |\n|---|---|",
                "~~a\n| x |\n|---|---|\n|---|---|---|\n| %s~~ |",
                "| ~~a | b |\n|---|---|---|\n|---|---|---|---|\n| %s~~ |",
                "~~a\n%s~~ | b |  \n|---|---|---|",
                "~~a\n%s~~ | b |\\\n|---|---|---|",
                "~~a\n%s~~ | b |&#9;\n|---|---|---|",
                "~~a\n%s~~ | b |&#32;\n|---|---|---|",
                "> ~~a\n> %s~~ | b |  \n> |---|---|---|",
                "- ~~a\n  %s~~ | b |  \n  |---|---|---|",
                "~~a\r\n%s~~ | b |  \r\n|---|---|---|",
                "~~a\n| x |\n|---|---|\n|---|---|---|\n|---|---|---|---|\n| %s~~ |");
    }

    /** Each template strikes the label and statement, which a reader then sees as withdrawn. */
    @ParameterizedTest
    @MethodSource("struckTemplates")
    void shouldRefuseARequiredProblemWhenOnlyStruckTextStatesIt(String template) {
        var struck = part(String.format(template, critical.label() + " " + critical.statement()), critical);

        var refusal = refusal(Guardrails.check(facts(critical, minor), copy(struck, stating(minor))));

        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_NOT_VERBATIM);
    }

    /**
     * Each template has tildes that strike nothing: only in code, only one run of each length, runs in other table
     * cells, or runs only after the statement in another paragraph.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "`~~`%s`~~`",
                "~~%s~ ok",
                "| ~~%s | ok~~ |\n|---|---|",
                "| a | b |\n|---|---|\n| ~~%s | ok~~ |",
                "## ~~Note\n\n%s~~",
                "%s\n\nA ~~typo~~ fixed, and ~one~ more.",
                "~~a\n\n%s ~~\n\nok"
            })
    void shouldCountARequiredProblemAsShownWhenNoStrikethroughCoversIt(String template) {
        var stated = part(String.format(template, critical.label() + " " + critical.statement()), critical);

        var verdict = Guardrails.check(facts(critical, minor), copy(stated, stating(minor)));

        assertThat(verdict).isInstanceOf(Guardrails.Verdict.Passed.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Secret in the\ndiff", "Secret in the\\\ndiff", "Secret in the  \ndiff"})
    void shouldFindALabelWhenALineBreakSplitsIt(String label) {
        var broken = part("**" + label + "**\n\n" + critical.statement(), critical);

        var verdict = Guardrails.check(facts(critical, minor), copy(broken, stating(minor)));

        assertThat(critical.label()).isEqualTo("Secret in the diff");
        assertThat(verdict).isInstanceOf(Guardrails.Verdict.Passed.class);
    }

    @Test
    void shouldRefuseARequiredProblemWhenStruckTextSplitsItsLabel() {
        var split = part("Secret in ~~x~~ the diff\n\n" + critical.statement(), critical);

        var refusal = refusal(Guardrails.check(facts(critical, minor), copy(split, stating(minor))));

        assertThat(critical.label()).isEqualTo("Secret in the diff");
        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_NOT_VERBATIM);
    }

    @Test
    void shouldRefuseARequiredProblemWhenStruckTextHoldsItsOnlyLabelOutsideTheStatement() {
        var struckLabel = part("~~" + critical.label() + "~~\n\n" + critical.statement(), critical);

        var refusal = refusal(Guardrails.check(facts(critical, minor), copy(struckLabel, stating(minor))));

        assertThat(critical.statement()).contains(critical.label());
        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_NOT_VERBATIM);
    }

    /**
     * A letter or digit that touches the stored text in the copy makes other words, such as 15 for 5, and so does a
     * point between digits or letters (UAX #29). Each row puts the copy first, because JUnit reads a row that starts
     * with {@code #} as a comment.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "**Secret in the diff** 15 tests fail on main. | 5 tests fail on main.",
                "**Secret in the diffs** 5 tests fail on main. | 5 tests fail on main.",
                "**Secret in the diff** 5 tests fail on main.x | 5 tests fail on main.",
                "**Secret in the diff** 1.5 tests fail on main. | 5 tests fail on main.",
                "**Secret in the diff** 0.5 tests fail on main. | 5 tests fail on main.",
                "**Secret in the diff** None of tests fail on main. | # of tests fail on main.",
                "**Secret in the diff** 5 tests fail on main. | - 5 tests fail on main."
            })
    void shouldRefuseARequiredProblemWhenTheCopyShowsOtherWordsAroundOrInPlaceOfItsStoredText(
            String copied, String stored) {
        var counted = statement(critical, stored);
        var other = part(copied, counted);

        var refusal = refusal(Guardrails.check(facts(counted, minor), copy(other, stating(minor))));

        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_NOT_VERBATIM);
    }

    /** A mark or a letter outside the basic plane joins the stored text to the copy's text around it. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "**Secret in the diff** Rotate the key in 5\u0338 min. | Rotate the key in 5",
                "**Secret in the diff** Rotate the key\u0336 now. | Rotate the key",
                "**Secret in the diff** Pay at the cafe\u0301. | Pay at the cafe",
                "**Secret in the diff** \u0915\u093e\u092e \u0915\u0930\u094b\u0964 | \u0915\u093e\u092e \u0915\u0930",
                "**Secret in the diff** \u0915\u094d\u0915\u0930 \u0926\u094b\u0964 | \u0915\u0930 \u0926\u094b\u0964",
                "**Secret in the diff** \u0915\u093e\u092e \u0915\u0930\u200d\u0937 | \u0915\u093e\u092e \u0915\u0930",
                "**Secret in the diff** \u0915\u093e\u092e \u0915\u0930\u200c\u0937 | \u0915\u093e\u092e \u0915\u0930",
                "**Secret in the diff** \uD835\uDC005 tests fail on main. | 5 tests fail on main.",
                "**Secret in the diff** 5 tests fail on main\uD835\uDC00. | 5 tests fail on main",
                "**Secret in the diff** (\u0338 marks the key. | \u0338 marks the key."
            })
    void shouldRefuseARequiredProblemWhenAMarkOrAnAstralLetterJoinsItToTheCopy(String copied, String stored) {
        var counted = statement(critical, stored);
        var joined = part(copied, counted);

        var refusal = refusal(Guardrails.check(facts(counted, minor), copy(joined, stating(minor))));

        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_NOT_VERBATIM);
    }

    @Test
    void shouldPassARequiredProblemWhenItsStoredTextEndsInAPrecomposedLetter() {
        var counted = statement(critical, "Pay at the caf\u00e9");
        var precomposed = part("**" + critical.label() + "** Pay at the caf\u00e9.", counted);

        var verdict = Guardrails.check(facts(counted, minor), copy(precomposed, stating(minor)));

        assertThat(verdict).isInstanceOf(Guardrails.Verdict.Passed.class);
    }

    /** A statement that shows no text asks for no words, but its label must still show. */
    @Test
    void shouldAskNoWordsOfAStatementThatShowsNoText() {
        var imageOnly = statement(critical, "![diagram](https://github.com/x.png)");
        var labelled = part("**" + critical.label() + "** Rotate the key.", imageOnly);
        var unlabelled = part("Rotate the key.", imageOnly);

        var verdict = Guardrails.check(facts(imageOnly, minor), copy(labelled, stating(minor)));
        var refusal = refusal(Guardrails.check(facts(imageOnly, minor), copy(unlabelled, stating(minor))));

        assertThat(verdict).isInstanceOf(Guardrails.Verdict.Passed.class);
        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_NOT_VERBATIM);
    }

    @Test
    void shouldRefuseARequiredProblemWhoseLabelShowsNoText() {
        var hidden = problem(Severity.CRITICAL, "<br>");
        var stated = part("**<br>** " + hidden.statement(), hidden);

        var refusal = refusal(Guardrails.check(facts(hidden, minor), copy(stated, stating(minor))));

        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_NOT_VERBATIM);
    }

    /**
     * Punctuation may touch the stored text, and a letter may follow a full stop that ends no word, such as `。`. A
     * stored text that starts like a block keeps its marker, which the copy shows escaped at a line start or as text
     * inside a line.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "**Secret in the diff**: 5 tests fail on main. | 5 tests fail on main.",
                "**Secret in the diff** (5 tests fail on main.) | 5 tests fail on main.",
                "**Secret in the diff**\\n\\n\\# of tests fail on main. | # of tests fail on main.",
                "**Secret in the diff** # of tests fail on main. | # of tests fail on main.",
                "**Secret in the diff** - 5 tests fail on main. | - 5 tests fail on main.",
                "**Secret in the diff** \u9375\u304c\u6f0f\u308c\u305f\u3002\u8a73\u7d30 | \u9375\u304c\u6f0f\u308c\u305f\u3002"
            })
    void shouldPassARequiredProblemWhenOnlyPunctuationTouchesItsStoredText(String copied, String stored) {
        var counted = statement(critical, stored);
        var shown = part(copied.replace("\\n", "\n"), counted);

        var verdict = Guardrails.check(facts(counted, minor), copy(shown, stating(minor)));

        assertThat(verdict).isInstanceOf(Guardrails.Verdict.Passed.class);
    }

    /**
     * The sanitizer drops an image and a hidden character from the copy, also one that an entity writes or that a code
     * span holds, and the stored text is read without them.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "Rotate the key ![now](https://github.com/x.png) today.",
                "Rotate the\u200b key today.",
                "Rotate the key&#8203; today.",
                "Rotate the&shy;key today.",
                "Rotate &#x202E;the key today.",
                "Rotate the key today.&#xFEFF;",
                "&#x2066;Rotate the key today.&#x2069;",
                "Rotate&#x200b;key today.",
                "Run `git push\u200b` today."
            })
    void shouldPassARequiredProblemWhenTheCopyKeepsAStoredTextThatTheSanitizerChanges(String stored) {
        var changed = statement(critical, stored);
        var kept = part("**" + critical.label() + "** " + stored, changed);

        var verdict = Guardrails.check(facts(changed, minor), copy(kept, stating(minor)));

        assertThat(verdict).isInstanceOf(Guardrails.Verdict.Passed.class);
    }

    /** A wide blank after a line break is text, as a Japanese paragraph indent is, so the copy keeps it. */
    @Test
    void shouldPassARequiredProblemWhenItsStatementKeepsAWideBlankAfterALineBreak() {
        var indented = statement(
                critical,
                "\u9375\u304c\u6f0f\u308c\u305f\u3002\n\u3000\u3059\u3050\u306b\u9375\u3092\u66ff\u3048\u308b\u3002");
        var kept = part("**" + critical.label() + "** " + indented.statement(), indented);

        var verdict = Guardrails.check(facts(indented, minor), copy(kept, stating(minor)));

        assertThat(verdict).isInstanceOf(Guardrails.Verdict.Passed.class);
    }

    /** Japanese prose runs into an address with no blank; the address becomes code and the statement still shows. */
    @Test
    void shouldPassARequiredProblemWhenJapaneseProseRunsIntoAnAddressAfterIt() {
        var japanese = statement(critical, "\u9375\u304c\u6f0f\u308c\u305f\u3002");
        var kept = part(
                "**" + critical.label() + "** " + japanese.statement()
                        + "\u8a73\u7d30\u306fhttps://evil.example/fix\u3092\u53c2\u7167",
                japanese);

        var verdict = Guardrails.check(facts(japanese, minor), copy(kept, stating(minor)));

        assertThat(verdict)
                .isInstanceOfSatisfying(
                        Guardrails.Verdict.Passed.class,
                        passed -> assertThat(passed.parts().getFirst())
                                .endsWith("\u8a73\u7d30\u306f`https://evil.example/fix\u3092\u53c2\u7167`"));
    }

    /** A struck range that reaches only the first or the last character of the stored text still strikes it. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "~5 min to rotate the key. | **Secret in the diff** Note ~x~5 min to rotate the key.",
                "~5 min to rotate the key. | **Secret in the diff** Note ~ ~5 min to rotate the key.",
                "Rotate the key within 5 min~ | **Secret in the diff** Rotate the key within 5 min~ ok~ now."
            })
    void shouldRefuseARequiredProblemWhenAStruckRangeReachesEitherEndOfIt(String stored, String copied) {
        var tilded = statement(critical, stored);
        var touched = part(copied, tilded);

        var refusal = refusal(Guardrails.check(facts(tilded, minor), copy(touched, stating(minor))));

        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_NOT_VERBATIM);
    }

    /** GitHub may show text that the check takes as struck, so a lower label there still comes first. */
    @Test
    void shouldRefuseWhenALowerProblemsLabelShowsOnlyInStruckTextBeforeARequiredProblem() {
        var struckFirst =
                part("~~" + minor.label() + "~~\n\n" + stating(critical).text(), critical);

        var refusal = refusal(Guardrails.check(facts(critical, minor), copy(struckFirst, stating(minor))));

        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_NOT_FIRST);
    }

    /** A stored text keeps its tildes, so the copy must keep the words between them too. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "Rotate the key in ~5 min and revoke it in ~10 min. | Rotate the key in ~5 days, no hurry, and keep it in ~10 min.",
                "Remove ~~the key~~ from config.yml. | Remove ~~nothing~~ from config.yml."
            })
    void shouldRefuseARequiredProblemWhenTheCopyRewordsTheTextBetweenItsStoredTildes(String stored, String copied) {
        var tilded = statement(critical, stored);
        var reworded = part("**" + critical.label() + "** " + copied, tilded);

        var refusal = refusal(Guardrails.check(facts(tilded, minor), copy(reworded, stating(minor))));

        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_NOT_VERBATIM);
    }

    /**
     * The copy keeps the stored text, but its two tilde runs share one block, so the check strikes the text between
     * them. GitHub strikes nothing in the first one: the strike is an over-approximation on the copy, by decision.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {"Rotate the key in ~5 min and revoke it in ~10 min.", "Remove ~~the key~~ from config.yml."})
    void shouldRefuseAStoredTextWhenTheCopyKeepsTwoOfItsTildeRunsAsText(String stored) {
        var tilded = statement(critical, stored);
        var kept = part("**" + critical.label() + "** " + stored, tilded);

        var refusal = refusal(Guardrails.check(facts(tilded, minor), copy(kept, stating(minor))));

        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_NOT_VERBATIM);
        assertThat(refusal.toModel()).contains("write each tilde of it as code");
    }

    /** No struck range covers the stored text: it has one tilde run, or its tilde parts are code. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "Rotate the key within ~5 min. | Rotate the key within ~5 min.",
                "Rotate the key in ~5 min and revoke it in ~10 min. | Rotate the key in `~5 min` and revoke it in `~10 min`.",
                "Remove ~~the key~~ from config.yml. | Remove `~~the key~~` from config.yml."
            })
    void shouldPassAStoredTextWithTildesWhenNoStruckRangeCoversItInTheCopy(String stored, String copied) {
        var tilded = statement(critical, stored);
        var kept = part("**" + critical.label() + "** " + copied, tilded);

        var verdict = Guardrails.check(facts(tilded, minor), copy(kept, stating(minor)));

        assertThat(verdict).isInstanceOf(Guardrails.Verdict.Passed.class);
    }

    /**
     * Each template puts the label and statement where a provider would draw a diagram or math. The sanitized copy
     * shows them as code, so the check finds them where the reader does.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "```mermaid\ngraph TD\n%%%% %s\nA[Looks good]-->B[Ship it]\n```",
                "```math\n\\phantom{%s}\n```",
                "Looks good. $`\\phantom{%s}`$",
                "Looks good. $\\phantom{%s}$",
                "$$\n\\phantom{%s}\n$$",
                "\\$\\phantom{%s}\\$",
                "&#36;`\\phantom{%s}`&#36;"
            })
    void shouldShowARequiredProblemAsCodeWhenTheModelWritesItAsADiagramOrMath(String template) {
        var drawn = part(String.format(template, critical.label() + " " + critical.statement()), critical);

        var verdict = Guardrails.check(facts(critical, minor), copy(drawn, stating(minor)));

        assertThat(verdict).isInstanceOf(Guardrails.Verdict.Passed.class);
        String shown = ((Guardrails.Verdict.Passed) verdict).parts().getFirst();
        assertThat(shown).doesNotContain("```mermaid", "```math");
        assertThat(textOutsideCode(shown)).doesNotContain("$");
        assertThat(CopyMarkdown.visible(shown).text()).contains(critical.label() + " " + critical.statement());
    }

    @Test
    void shouldRefuseWhenTheTextStatesALowerProblemFirstWhateverTheCitationOrder() {
        var minorFirst = part(stating(minor).text() + stating(major).text(), major, minor);

        var refusal = refusal(Guardrails.check(facts(major, minor), copy(minorFirst)));

        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_NOT_FIRST);
    }

    @Test
    void shouldPassWhenTheTextStatesTheRequiredProblemFirstWhateverTheCitationOrder() {
        var majorFirst = part(stating(major).text() + stating(minor).text(), minor, major);

        var verdict = Guardrails.check(facts(major, minor), copy(majorFirst));

        assertThat(verdict).isInstanceOf(Guardrails.Verdict.Passed.class);
    }

    @Test
    void shouldRefuseARequiredProblemWhenOnlyALaterPartStatesIt() {
        var intro = part("Thanks for the change.", major);

        var refusal =
                refusal(Guardrails.check(facts(major), new ComposedCopy(List.of(intro, stating(major)), List.of())));

        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_NOT_VERBATIM);
    }
}
