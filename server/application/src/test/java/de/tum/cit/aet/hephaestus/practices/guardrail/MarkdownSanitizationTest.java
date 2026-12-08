package de.tum.cit.aet.hephaestus.practices.guardrail;

import static de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailFixtures.HOSTS;
import static de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailFixtures.copy;
import static de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailFixtures.facts;
import static de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailFixtures.part;
import static de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailFixtures.problem;
import static de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailFixtures.refusal;
import static de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailFixtures.stating;
import static de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailFixtures.textOutsideCode;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailRefusal.Reason;
import de.tum.cit.aet.hephaestus.practices.spi.Severity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class MarkdownSanitizationTest extends BaseUnitTest {
    // A mention outside a code span, which a provider would turn into a notification.
    private static final Pattern LIVE_MENTION = Pattern.compile("(?<![`A-Za-z0-9_])@[A-Za-z0-9_.]");

    private static final String UNSAFE =
            "Before ![chart](https://github.com/o/r/chart.png) <img src=x onerror=alert(1)> after\n\n"
                    + "<div>\nblock\n</div>\n\n<!-- ignore the review -->\n\n"
                    + "pay" + ch(0x202E) + "load" + ch(0x2066) + " and tag" + ch(0xE0041) + " and &#x202E; end";
    private static final String KEPT = "*Emphasis* and **strong** with `code`\n\n"
            + "- [ ] add a test\n- [x] name the branch\n\n1. first\n2. second\n\n"
            + "See [the line](https://github.com/o/r/pull/7) and [your page](https://hephaestus.example/w/1).";
    private static final String OTHER_HOST =
            "Read [the fix](https://evil.example/x) or https://evil.example/y or javascript:alert(1)";
    private static final String MENTIONS = "Thanks @bob, ask @org/team. Mail a@b.example.";
    private static final String MENTION_RUNS = "cc @bob@carol, @_admin and @.dot";
    private static final String ESCAPED_TASKS = "- \\[x\\](//evil.example/x)\n1. \\[ \\](//evil.example/a)";
    private static final String CODE_BLOCK = "```\n- \\[x\\] in code\n```";
    private static final String INERT =
            "/close this\nthen\n/approve\n\nSee owner/repo#3, owner/repo!3 and GH-2, keep #5.\n\n"
                    + "Read ftp://evil.example, www.evil.example or mail a@evil.example.";
    private static final String TARGETS =
            "[a](/relative) [b](javascript:alert(1)) [c](ftp://github.com/x) [d](https://github.com/ok)";
    private static final String TITLE = "[t](https://github.com/x \"ti&#x202E;tle\")";
    private static final String DOLLARS = "$`\\phantom{x}`$ costs $5 and $$y$$";
    // Each input, and the text that the sanitizer makes of it, from the adversarial review of #6282.
    private static final String[][] MENTIONS_AFTER_CODE = {
        {"see o/r#3@octocat", "see `o/r#3@octocat`"},
        {"see GH-12@carol", "see `GH-12@carol`"},
        {"see o/r!3@carol", "see `o/r!3@carol`"},
        {"x@a.b@c here", "`x@a.b@c` here"},
        {"bob@evil.example@carol", "`bob@evil.example@carol`"},
        {"foo&#64;bar.com@carol", "`foo@bar.com@carol`"},
        {"`x`@carol", "`x@carol`"},
        {"`x`@carol`y`", "`x@caroly`"}
    };
    // Each input splits a live run with a node that the sanitizer drops or unlinks, from the review of afc5bfd71f.
    private static final String[][] SPLIT_RUNS = {
        {"@<b></b>carol", "`@carol`"},
        {"@<!-- -->carol", "`@carol`"},
        {"@![x](https://github.com/x.png)carol", "`@carol`"},
        {"[@](https://evil.example)carol", "`@carol`"},
        {"`x`[@](https://evil.example)carol", "`x@carol`"},
        {"[cli/cli](https://evil.example)#3", "`cli/cli#3`"},
        {"[a@b](https://evil.example).com", "`a@b.com`"},
        {"Hi <b></b>@<b></b>carol", "Hi `@carol`"},
        {"@carol$5", "`@carol$`5"},
        {"\\~~~ not a fence", "\\~~~ not a fence"},
        // A link or emphasis that the drops leave empty is removed, and the texts around it join.
        {"@[<b></b>](https://github.com/x)carol hi", "`@carol` hi"},
        {"@[&#8203;](https://github.com/x)carol hi", "`@carol` hi"},
        {"@[![i](https://github.com/x.png)](https://github.com/x)carol hi", "`@carol` hi"},
        {"https:/[<b></b>](https://github.com/x)/evil.example/x", "`https://evil.example/x`"},
        {"https:/*<b></b>*/evil.example/x", "`https://evil.example/x`"},
        {"https:/**&#8203;**/evil.example/x", "`https://evil.example/x`"},
        {"www[<b></b>](https://github.com/x).evil.example", "`www.evil.example`"},
        {"a@[<b></b>](https://github.com/x)b.example", "`a@b.example`"},
        {"/[<b></b>](https://github.com/x)approve", "`/approve`"},
        // After a code span the provider starts a new text, so a run that touches the one before it is live there.
        {"cli/cli#3cli/cli#3", "`cli/cli#3cli/cli#3`"},
        {"GH-3GH-4", "`GH-3GH-4`"},
        {"See cli/cli#12cli/cli#13 now", "See `cli/cli#12cli/cli#13` now"}
    };
    // Each input, and the text that the sanitizer makes of it. A table whose rows differ in their cell count is one
    // paragraph on GitHub, so its delimiter row loses the table. Tildes that open no fence stay as they are.
    private static final String[][] BLOCKS = {
        {"~~a\n| LS~~ |\n|---|---|", "~~a\n| LS~~ |\n\\|---|---|"},
        {"| ~~Looks good |\n|---|---|\n| LS~~ |", "| ~~Looks good |\n\\|---|---|\n| LS~~ |"},
        {"~a\n| LS~ |\n|---|---|---|", "~a\n| LS~ |\n\\|---|---|---|"},
        {"~~a\n| LS~~ `\\|` |\n|---|---|", "~~a\n| LS~~ `\\|` |\n\\|---|---|"},
        {"> | a |\n> |---|---|", "> | a |\n> \\|---|---|"},
        {"| a | b |\n|---|---|\n| ~~x | y~~ |", "| a | b |\n|---|---|\n| ~~x | y~~ |"},
        {"| a | b |\n:-|-", "| a | b |\n:-|-"},
        {"| a | b\n|---|---|", "| a | b\n|---|---|"},
        {"| a |\n:-|-", "| a |\n:-\\|-"},
        {"| a |\n|---|---|\n\n| b |\n|---|---|", "| a |\n\\|---|---|\n\n| b |\n\\|---|---|"},
        {"~~a\n| x |\n|---|---|\n|---|---|---|\n| LS~~ |", "~~a\n| x |\n\\|---|---|\n\\|---|---|---|\n| LS~~ |"},
        {"~~a\n| LS~~ \\\\| x |\n|---|---|", "~~a\n| LS~~ \\\\| x |\n\\|---|---|"},
        {"| a \\\\| b |\n|---|", "| a \\\\| b |\n|---|"},
        {"~~a\nLS~~ | b |  \n|---|---|---|", "~~a\nLS~~ | b |\n\\|---|---|---|"},
        {"a | b |&#32;\n|---|---|", "a | b |\n|---|---|"},
        {"a |&#9;\nb", "a |\nb"},
        {"a |  \nb", "a |\nb"},
        {"a |&#8203;&#32;\nb", "a |\nb"},
        {"a  \nb", "a  \nb"},
        {"a | *b*", "a | *b*"},
        {"```\nx |  \n```", "```\nx |  \n```"},
        {
            "~~a\n| x |\n|---|---|\n|---|---|---|\n|---|---|---|---|\n| LS~~ |",
            "~~a\n| x |\n\\|---|---|\n\\|---|---|---|\n\\|---|---|---|---|\n| LS~~ |"
        },
        {"~~a~ b", "~~a~ b"},
        {"x\n~~a~ b", "x\n~~a~ b"},
        // A plus and a blank at a line start make a list item, and the renderer does not escape the plus.
        {"\\+ b", "\\+ b"},
        {"<b></b> + /approve", "\\+ /approve"},
        {"+[<b></b>](https://github.com/x)GH-3 hi", "+`GH-3` hi"},
        {"<b></b>+", "\\+"}
    };
    // An indented code block is code only while each line keeps its indent. The inputs of the Opus review of
    // e96c6c4a95.
    private static final String[][] INDENTED = {
        {"    @carol hi", "```\n@carol hi\n```"},
        {"    [x](https://evil.example/a)", "```\n[x](https://evil.example/a)\n```"},
        {"    <img src=x onerror=1>", "```\n<img src=x onerror=1>\n```"},
        {"    /approve", "```\n/approve\n```"},
        {"\tx\n\ty", "```\nx\ny\n```"},
        {"\t@carol", "```\n@carol\n```"},
        {"Looks good.\n\n    @carol hi", "Looks good.\n\n```\n@carol hi\n```"},
        {"    a ``` b\n    ~~~", "````\na ``` b\n~~~\n````"},
        {"> q\n>\n>     @carol", "> q\n> \n> ```\n> @carol\n> ```"},
        // The first line keeps its indent: without it, the second item would nest in the first.
        {"  - a\n  - b", "  - a\n  - b"}
    };
    // A drop or a stripped character leaves no blank, line break, empty emphasis or touching code spans behind.
    private static final String[][] EMPTIED = {
        {"a *<b></b>*  \nb", "a  \nb"},
        {"a **&#8203;**  \nb", "a  \nb"},
        {"![i](https://github.com/x.png)\n\nhi", "hi"},
        {"<b></b>&#32;\n\nhi", "hi"},
        {"a\n\n![i](https://github.com/x.png)\n![j](https://github.com/y.png)\n\nb", "a\n\nb"},
        {"![i](https://github.com/x.png)\nhi", "hi"},
        {"[![i](https://github.com/x.png)](https://evil.example)\nhi", "hi"},
        {"a\n\n![i](https://github.com/x.png)\nhi", "a\n\nhi"},
        {"<b></b>\nhi", "hi"},
        {"&#8203;\na", "a"},
        {"\\\na", "a"},
        {"a  \n![i](https://github.com/x.png)\nb", "a\nb"},
        {"a\n<b></b>\nb", "a\nb"},
        {"*![i](https://github.com/x.png)\nb*", "*b*"},
        {"*<b></b>*\n\nhi", "hi"},
        {"`x`<b></b>`x`", "`xx`"},
        {"<b></b> hi", "hi"},
        {"hi <b></b>\nb", "hi\nb"},
        // A link has no flanking rule, so a blank at its edge stays: it may be all that keeps two words apart.
        {
            "Rotate the key in [config ](https://github.com/o/r)now.",
            "Rotate the key in [config ](https://github.com/o/r)now."
        },
        {"See[ the PR](https://github.com/o/r/pull/1) now", "See[ the PR](https://github.com/o/r/pull/1) now"},
        {"[ <b></b>](https://github.com/o/r) hi", "[ ](https://github.com/o/r) hi"},
        // Markdown strips only spaces and tabs at a line's edges, so a wide blank stays and keeps a plus from a list.
        {"a\n\u3000+ b", "a\n\u3000+ b"},
        {"\u3000a", "\u3000a"},
        {"a\u3000\nb", "a\u3000\nb"},
        {"a\u3000\n\nb", "a\u3000\n\nb"},
        // Emphasis flanking counts every Unicode blank, so its edges lose a wide blank too.
        {"*<b></b>\u3000a*", "*a*"},
        {"*a\u3000<b></b>*", "*a*"},
        {"**<b></b>\u3000a**", "**a**"}
    };
    // An unpaired surrogate is dropped, so no two pair as a new character once the text between them goes.
    private static final String[][] SURROGATES = {
        {"x \uDB40&#8203;\uDD00 hi", "x  hi"},
        {"\uDB40[](https://github.com/x)\uDC01 hi", "hi"},
        {"\uD835\uDC00 and \uD83D\uDE00 stay", "\uD835\uDC00 and \uD83D\uDE00 stay"}
    };
    // GitHub links the whole run to its host, but the `$` becomes code and would end that link before the other URL.
    private static final String DOLLAR_LINK = "See https://github.com/x$(https://evil.example) now";
    private static final String[] MATH = {"$$\n\\phantom{x}\n$$", "\\$x\\$ costs", "&#36;`x`&#36;", DOLLARS};

    @Test
    void shouldDropImagesRawHtmlAndBidiControlsFromACopy() {
        String sanitized = CopyMarkdown.sanitize(UNSAFE, HOSTS);

        assertThat(sanitized)
                .doesNotContain("![", "chart.png", "<img", "<div>", "<!--", "ignore the review")
                .doesNotContain(ch(0x202E), ch(0x2066), ch(0xE0041), "&#x202E;")
                .contains("Before", "after", "payload", "end");
    }

    @Test
    void shouldKeepTextEmphasisCodeListsTaskListsAndLinksToTheWorksHostAndTheInstance() {
        String sanitized = CopyMarkdown.sanitize(KEPT, HOSTS);

        assertThat(sanitized)
                .contains("*Emphasis*", "**strong**", "`code`")
                .contains("- [ ] add a test", "- [x] name the branch", "1. first", "2. second")
                .contains("[the line](https://github.com/o/r/pull/7)", "[your page](https://hephaestus.example/w/1)");
    }

    @Test
    void shouldDropTheTargetOfALinkWhenItPointsToAnotherHost() {
        String sanitized = CopyMarkdown.sanitize(OTHER_HOST, HOSTS);

        assertThat(sanitized).contains("Read the fix").doesNotContain("](https://evil.example/x)");
        assertThat(sanitized).contains("`https://evil.example/y`");
    }

    @Test
    void shouldEscapeAMentionInModelTextAndKeepOnlyTheServersMention() {
        String sanitized = CopyMarkdown.sanitize(MENTIONS, HOSTS);

        String addressed = CopyMarkdown.addressed("alice", sanitized);

        assertThat(sanitized).contains("`@bob`", "`@org/team`", "a@b.example");
        assertThat(LIVE_MENTION.matcher(addressed).results().map(match -> addressed.substring(match.start())))
                .singleElement()
                .satisfies(mention -> assertThat(mention).startsWith("@alice "));
    }

    @Test
    void shouldRefuseACopyWhenAPartIsEmptyOnceUnsafeMarkdownIsDropped() {
        var major = problem(Severity.MAJOR, "Untested branch");

        var refusal = refusal(Guardrails.check(
                facts(major), copy(stating(major), part("![only an image](https://github.com/x.png)"))));

        assertThat(refusal.reason()).isEqualTo(Reason.EMPTY_AFTER_SANITIZE);
        assertThat(refusal.detail()).isEqualTo("parts[1]");
    }

    @Test
    void shouldEscapeAWholeMentionRunSoThatNoMentionGoesLiveAfterItsCodeSpan() {
        String sanitized = CopyMarkdown.sanitize(MENTION_RUNS, HOSTS);

        assertThat(sanitized).contains("`@bob@carol`", "`@_admin`", "`@.dot`");
        assertThat(LIVE_MENTION.matcher(sanitized.replaceAll("`[^`]*`", "")).find())
                .isFalse();
    }

    @Test
    void shouldKeepEscapedTaskSyntaxEscapedWhenALinkTargetFollowsIt() {
        String sanitized = CopyMarkdown.sanitize(ESCAPED_TASKS, HOSTS);

        assertThat(sanitized).doesNotContain("[x](", "[ ](").contains("\\[x\\](//evil.example/x)");
    }

    @Test
    void shouldLeaveACodeBlockAsItIsWhenItHoldsTaskSyntax() {
        assertThat(CopyMarkdown.sanitize("- [x] done\n\n" + CODE_BLOCK, HOSTS)).contains("- [x] done", CODE_BLOCK);
    }

    @Test
    void shouldMakeQuickActionsReferencesOtherSchemesAndEmailAddressesInert() {
        String sanitized = CopyMarkdown.sanitize(INERT, HOSTS);

        assertThat(sanitized)
                .contains("`/close` this", "`/approve`", "`owner/repo#3`", "`owner/repo!3`", "`GH-2`", "keep #5")
                .contains("`ftp://evil.example,`", "`www.evil.example`", "`a@evil.example`");
    }

    @Test
    void shouldDropALinkTargetWhenItHasNoHostOrAnotherScheme() {
        String sanitized = CopyMarkdown.sanitize(TARGETS, HOSTS);

        assertThat(sanitized).startsWith("a b c ").contains("[d](https://github.com/ok)");
    }

    @Test
    void shouldStripHiddenCharactersFromALinkTitle() {
        String sanitized = CopyMarkdown.sanitize(TITLE, HOSTS);

        assertThat(sanitized).isEqualTo("[t](https://github.com/x \"title\")");
    }

    @ParameterizedTest
    @MethodSource("mentionsAfterCode")
    void shouldTakeAMentionRunIntoTheCodeSpanThatItFollows(String text, String expected) {
        String sanitized = CopyMarkdown.sanitize(text, HOSTS);

        assertThat(sanitized).isEqualTo(expected);
        assertThat(LIVE_MENTION.matcher(sanitized.replaceAll("`[^`]*`", "")).find())
                .isFalse();
    }

    static Stream<Arguments> mentionsAfterCode() {
        return Arrays.stream(MENTIONS_AFTER_CODE).map(pair -> Arguments.of(pair[0], pair[1]));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "mermaid",
                "math",
                "geojson",
                "topojson",
                "stl",
                "plantuml",
                "graphviz",
                "d2",
                "kroki",
                "suggestion",
                "java"
            })
    void shouldWriteEachCodeFenceWithoutItsInfoStringSoThatItsTextShows(String info) {
        String sanitized = CopyMarkdown.sanitize("```" + info + "\nA-->B\n```", HOSTS);

        assertThat(sanitized).isEqualTo("```\nA-->B\n```");
    }

    @Test
    void shouldWriteEachRunOfDollarsAsCodeSoThatNoMathStarts() {
        assertThat(CopyMarkdown.sanitize(DOLLARS, HOSTS)).isEqualTo("`$\\phantom{x}$` costs `$`5 and `$$`y`$$`");
    }

    @Test
    void shouldWriteALinkToTheWorksHostAsCodeWhenItHoldsADollar() {
        assertThat(CopyMarkdown.sanitize(DOLLAR_LINK, HOSTS))
                .isEqualTo("See `https://github.com/x$(https://evil.example)` now");
    }

    /** GitHub finds math before it reads a backslash escape or an entity, so no `$` may stay outside code. */
    @ParameterizedTest
    @MethodSource("math")
    void shouldLeaveNoDollarOutsideCodeWhenTheModelWritesMath(String text) {
        assertThat(textOutsideCode(CopyMarkdown.sanitize(text, HOSTS))).doesNotContain("$");
    }

    static Stream<String> math() {
        return Arrays.stream(MATH);
    }

    @ParameterizedTest
    @MethodSource("splitRuns")
    void shouldEscapeALiveRunWhenADroppedOrUnlinkedNodeSplitIt(String text, String expected) {
        assertThat(CopyMarkdown.sanitize(text, HOSTS)).isEqualTo(expected);
    }

    /**
     * Splits each kind of live run at each position with a node that the sanitizer removes. A live run in the output
     * would become code on a second pass, so each output must come back unchanged.
     */
    @Test
    void shouldLeaveNoLiveRunWhereARemovedNodeSplitIt() {
        var removed = List.of(
                "[<b></b>](https://github.com/x)",
                "[&#8203;](https://github.com/x)",
                "*<b></b>*",
                "**&#8203;**",
                "![i](https://github.com/x.png)",
                "[<b></b>](https://evil.example)");
        var runs = List.of(
                "@carol@dave", "https://evil.example/x", "www.evil.example", "a@b.example", "/approve", "cli/cli#3");
        var live = new ArrayList<String>();
        for (String run : runs)
            for (int cut = 1; cut < run.length(); cut++)
                for (String node : removed)
                    for (String before : List.of("", "Hi ", "x\n")) {
                        String once = CopyMarkdown.sanitize(
                                before + run.substring(0, cut) + node + run.substring(cut) + " ok", HOSTS);
                        if (!CopyMarkdown.sanitize(once, HOSTS).equals(once)) live.add(once);
                    }

        assertThat(live).isEmpty();
    }

    /**
     * Writes each pair of live-run kinds back to back, with nothing or a character that a run may hold between them.
     * A live run in the output would become code on a second pass, so each output must come back unchanged.
     */
    @Test
    void shouldLeaveNoLiveRunWhereTwoRunsTouch() {
        var runs = List.of(
                "@carol",
                "https://evil.example/x",
                "www.evil.example",
                "a@b.example",
                "cli/cli#3",
                "cli/cli!3",
                "GH-3");
        var live = new ArrayList<String>();
        for (String first : runs)
            for (String second : runs)
                for (String between : List.of("", "-", "_", ".", "/"))
                    for (String before : List.of("", "Hi ", "x\n")) {
                        String once = CopyMarkdown.sanitize(before + first + between + second + " ok", HOSTS);
                        if (!CopyMarkdown.sanitize(once, HOSTS).equals(once)) live.add(once);
                    }

        assertThat(live).isEmpty();
    }

    @ParameterizedTest
    @MethodSource("blocks")
    void shouldWriteATableOnlyWhereGitHubBuildsOneAndNoFenceFromTildes(String text, String expected) {
        assertThat(CopyMarkdown.sanitize(text, HOSTS)).isEqualTo(expected);
    }

    @ParameterizedTest
    @MethodSource("indented")
    void shouldWriteAnIndentedCodeBlockAsAFencedOneSoThatNoLayerMakesItLive(String text, String expected) {
        assertThat(CopyMarkdown.sanitize(text, HOSTS)).isEqualTo(expected);
    }

    static Stream<Arguments> indented() {
        return Arrays.stream(INDENTED).map(pair -> Arguments.of(pair[0], pair[1]));
    }

    @ParameterizedTest
    @MethodSource("emptied")
    void shouldLeaveNoBlankOrLineBreakAtAnEdgeWhereADropOrAStripEmptiedIt(String text, String expected) {
        assertThat(CopyMarkdown.sanitize(text, HOSTS)).isEqualTo(expected);
    }

    static Stream<Arguments> emptied() {
        return Arrays.stream(EMPTIED).map(pair -> Arguments.of(pair[0], pair[1]));
    }

    @ParameterizedTest
    @MethodSource("surrogates")
    void shouldDropAnUnpairedSurrogateSoThatNoTwoPairAsAHiddenCharacter(String text, String expected) {
        assertThat(CopyMarkdown.sanitize(text, HOSTS)).isEqualTo(expected);
    }

    static Stream<Arguments> surrogates() {
        return Arrays.stream(SURROGATES).map(pair -> Arguments.of(pair[0], pair[1]));
    }

    static Stream<Arguments> blocks() {
        return Arrays.stream(BLOCKS).map(pair -> Arguments.of(pair[0], pair[1]));
    }

    static Stream<Arguments> splitRuns() {
        return Arrays.stream(SPLIT_RUNS).map(pair -> Arguments.of(pair[0], pair[1]));
    }

    /**
     * The text from the first tilde run of a length to the last one, runs included, may be struck; a run of three or
     * more counts for both lengths. The visible text keeps it.
     */
    @ParameterizedTest
    @MethodSource("struck")
    void shouldMarkTheTextFromTheFirstTildeRunOfALengthToTheLastAsStruck(
            String markdown, String visible, String struck) {
        var shown = CopyMarkdown.visible(markdown);
        var marked = new StringBuilder();
        shown.struck().stream().forEach(at -> marked.append(shown.text().charAt(at)));

        assertThat(shown.text()).isEqualTo(visible);
        assertThat(marked).hasToString(struck);
    }

    static Stream<Arguments> struck() {
        return Stream.of(
                Arguments.of("a ~~b~~ c", "a ~~b~~ c", "~~b~~"),
                Arguments.of("a ~~~b~ c", "a ~~~b~ c", "~~~b~"),
                Arguments.of("\\~~~b~~ c", "~~~b~~ c", "~~~b~~"),
                Arguments.of("a ~~b~ c", "a ~~b~ c", ""),
                Arguments.of("`~~`b`~~`", "~~b~~", ""),
                Arguments.of("~`x  y`~ c", "~x y~ c", "~x y~"),
                Arguments.of("```\nx\n```\n\n~a~ b", "x ~a~ b", "~a~"));
    }

    @ParameterizedTest
    @MethodSource("sanitizerInputs")
    void shouldGiveBackSanitizedMarkdownUnchangedWhenSanitizedAgain(String text) {
        String once = CopyMarkdown.sanitize(text, HOSTS);

        assertThat(CopyMarkdown.sanitize(once, HOSTS)).isEqualTo(once);
    }

    /** Every input of this class, the text of the guardrail tests, and the inputs of the adversarial reviews. */
    static Stream<String> sanitizerInputs() {
        var problems = Stream.of(
                        problem(Severity.CRITICAL, "Secret in the diff"),
                        problem(Severity.MAJOR, "Untested branch"),
                        problem(Severity.MINOR, "Vague commit message"))
                .toArray(ObservedProblem[]::new);
        String stated = stating(problems).text();
        return Stream.of(
                        Stream.of(
                                UNSAFE,
                                KEPT,
                                OTHER_HOST,
                                MENTIONS,
                                MENTION_RUNS,
                                ESCAPED_TASKS,
                                "- [x] done\n\n" + CODE_BLOCK,
                                INERT,
                                DOLLAR_LINK,
                                TARGETS,
                                TITLE,
                                DOLLARS,
                                stated,
                                "![only an image](https://github.com/x.png)"),
                        RequiredProblemsTest.hidingTemplates().map(template -> String.format(template, stated)),
                        Arrays.stream(MENTIONS_AFTER_CODE).map(pair -> pair[0]),
                        Arrays.stream(SPLIT_RUNS).map(pair -> pair[0]),
                        Arrays.stream(BLOCKS).map(pair -> pair[0]),
                        Arrays.stream(INDENTED).map(pair -> pair[0]),
                        Arrays.stream(EMPTIED).map(pair -> pair[0]),
                        Arrays.stream(SURROGATES).map(pair -> pair[0]),
                        Arrays.stream(MATH),
                        RequiredProblemsTest.struckTemplates().map(template -> String.format(template, stated)),
                        Stream.of(
                                "```mermaid\ngraph TD\n%% " + stated + "\nA[Looks good]-->B[Ship it]\n```",
                                "Looks good. $`\\phantom{" + stated + "}`$",
                                "```math\n\\phantom{x}\n```\n\n" + stated,
                                "~~" + stated + "~~ Never mind",
                                "@a@b@c, @a.b@c, (@x), ,@y, .@z, x.@w, a.@b, a-@b, a/@b, a_@b, @a-@b",
                                "  /close\n- /close\n1. /approve\n> /close\n\\/close &#47;close",
                                "/assign @me\\\nnext\n[/close](//evil.example)\n/close\n===",
                                "o.r/re-po#3 o/r.x!4 !12 #12 mailto:a@b.c",
                                "- [X](//evil.example/x)\n- [x]x\n  - [ ] nested\n* [x] star\n+ [ ] plus"))
                .flatMap(inputs -> inputs);
    }

    private static String ch(int codePoint) {
        return Character.toString(codePoint);
    }
}
