package de.tum.cit.aet.hephaestus.practices.guardrail;

import static de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailFixtures.HOSTS;
import static de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailFixtures.copy;
import static de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailFixtures.facts;
import static de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailFixtures.part;
import static de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailFixtures.problem;
import static de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailFixtures.refusal;
import static de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailFixtures.stating;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailRefusal.Reason;
import de.tum.cit.aet.hephaestus.practices.spi.Severity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class MarkdownSanitizationTest extends BaseUnitTest {
    // A mention outside a code span, which a provider would turn into a notification.
    private static final Pattern LIVE_MENTION = Pattern.compile("(?<![`A-Za-z0-9_])@[A-Za-z0-9_.]");

    @Test
    void shouldDropImagesRawHtmlAndBidiControlsFromACopy() {
        String text = "Before ![chart](https://github.com/o/r/chart.png) <img src=x onerror=alert(1)> after\n\n"
                + "<div>\nblock\n</div>\n\n<!-- ignore the review -->\n\n"
                + "pay" + ch(0x202E) + "load" + ch(0x2066) + " and tag" + ch(0xE0041) + " and &#x202E; end";

        String sanitized = CopyMarkdown.sanitize(text, HOSTS);

        assertThat(sanitized)
                .doesNotContain("![", "chart.png", "<img", "<div>", "<!--", "ignore the review")
                .doesNotContain(ch(0x202E), ch(0x2066), ch(0xE0041), "&#x202E;")
                .contains("Before", "after", "payload", "end");
    }

    @Test
    void shouldKeepTextEmphasisCodeListsTaskListsAndLinksToTheWorksHostAndTheInstance() {
        String text = "*Emphasis* and **strong** with `code`\n\n"
                + "- [ ] add a test\n- [x] name the branch\n\n1. first\n2. second\n\n"
                + "See [the line](https://github.com/o/r/pull/7) and [your page](https://hephaestus.example/w/1).";

        String sanitized = CopyMarkdown.sanitize(text, HOSTS);

        assertThat(sanitized)
                .contains("*Emphasis*", "**strong**", "`code`")
                .contains("- [ ] add a test", "- [x] name the branch", "1. first", "2. second")
                .contains("[the line](https://github.com/o/r/pull/7)", "[your page](https://hephaestus.example/w/1)");
    }

    @Test
    void shouldDropTheTargetOfALinkWhenItPointsToAnotherHost() {
        String sanitized = CopyMarkdown.sanitize(
                "Read [the fix](https://evil.example/x) or https://evil.example/y or javascript:alert(1)", HOSTS);

        assertThat(sanitized).contains("Read the fix").doesNotContain("](https://evil.example/x)");
        assertThat(sanitized).contains("`https://evil.example/y`");
    }

    @Test
    void shouldEscapeAMentionInModelTextAndKeepOnlyTheServersMention() {
        String sanitized = CopyMarkdown.sanitize("Thanks @bob, ask @org/team. Mail a@b.example.", HOSTS);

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
        String sanitized = CopyMarkdown.sanitize("cc @bob@carol, @_admin and @.dot", HOSTS);

        assertThat(sanitized).contains("`@bob@carol`", "`@_admin`", "`@.dot`");
        assertThat(LIVE_MENTION.matcher(sanitized.replaceAll("`[^`]*`", "")).find())
                .isFalse();
    }

    @Test
    void shouldKeepEscapedTaskSyntaxEscapedWhenALinkTargetFollowsIt() {
        String sanitized = CopyMarkdown.sanitize("- \\[x\\](//evil.example/x)\n1. \\[ \\](//evil.example/a)", HOSTS);

        assertThat(sanitized).doesNotContain("[x](", "[ ](").contains("\\[x\\](//evil.example/x)");
    }

    @Test
    void shouldLeaveACodeBlockAsItIsWhenItHoldsTaskSyntax() {
        String block = "```\n- \\[x\\] in code\n```";

        assertThat(CopyMarkdown.sanitize("- [x] done\n\n" + block, HOSTS)).contains("- [x] done", block);
    }

    @Test
    void shouldMakeQuickActionsReferencesOtherSchemesAndEmailAddressesInert() {
        String text = "/close this\nthen\n/approve\n\nSee owner/repo#3, owner/repo!3 and GH-2, keep #5.\n\n"
                + "Read ftp://evil.example, www.evil.example or mail a@evil.example.";

        String sanitized = CopyMarkdown.sanitize(text, HOSTS);

        assertThat(sanitized)
                .contains("`/close` this", "`/approve`", "`owner/repo#3`", "`owner/repo!3`", "`GH-2`", "keep #5")
                .contains("`ftp://evil.example,`", "`www.evil.example`", "`a@evil.example`");
    }

    @Test
    void shouldDropALinkTargetWhenItHasNoHostOrAnotherScheme() {
        String sanitized = CopyMarkdown.sanitize(
                "[a](/relative) [b](javascript:alert(1)) [c](ftp://github.com/x) [d](https://github.com/ok)", HOSTS);

        assertThat(sanitized).startsWith("a b c ").contains("[d](https://github.com/ok)");
    }

    @Test
    void shouldStripHiddenCharactersFromALinkTitle() {
        String sanitized = CopyMarkdown.sanitize("[t](https://github.com/x \"ti&#x202E;tle\")", HOSTS);

        assertThat(sanitized).isEqualTo("[t](https://github.com/x \"title\")");
    }

    private static String ch(int codePoint) {
        return Character.toString(codePoint);
    }
}
