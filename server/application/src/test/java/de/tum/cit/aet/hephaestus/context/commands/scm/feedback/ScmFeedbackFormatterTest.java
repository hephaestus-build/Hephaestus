package de.tum.cit.aet.hephaestus.context.commands.scm.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryComment;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.web.ApplicationProperties;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class ScmFeedbackFormatterTest extends BaseUnitTest {

    @Test
    void shouldUseTheFinalAppendedKeyWhenFeedbackQuotesAnotherTag() {
        String body = "Quoted <!-- hephaestus-diff-note-ck=wrong -->\n<!-- hephaestus-diff-note-ck=actual-copy -->";
        assertThat(body).endsWith("<!-- hephaestus-diff-note-ck=actual-copy -->");
        assertThat(ScmCommentFormatter.lastDeliveryKey(body)).isEqualTo("actual-copy");
        assertThat(ScmCommentFormatter.lastDeliveryKey("no delivery tag")).isNull();
    }

    @Test
    void shouldKeepTheIdentityAndTheLinkOfACopyThatAnIntegrationActionEdits() {
        String key = "act:v1:" + "a".repeat(40);
        String edit = DeliveryKeys.actionMarker("act:v1:" + "b".repeat(40));
        String link = "**[View src/App.java](https://github.com/owner/repo/blob/main/src/App.java)**";
        var footer = formatter("https://hephaestus.example").footer(item());
        String posted = footer.summary(new SummaryComment(
                UUID.randomUUID(), "First words", "key", DeliveryKeys.actionMarker(key, "summary"), link, "a.b.c"));

        String edited = footer.edited(posted, "Other words", true, edit, "d.e.f");

        assertThat(edited)
                .startsWith(link + "\n\nOther words")
                .doesNotContain("First words", "a.b.c")
                .contains(ScmCommentFormatter.DISCLOSURE)
                .containsOnlyOnce(ScmCommentFormatter.provenanceLine("d.e.f"));
        assertThat(ScmCommentFormatter.lastDeliveryKey(edited)).isEqualTo(key + ":summary");
        assertThat(ScmCommentFormatter.carries(edited, edit)).isTrue();
        assertThat(footer.edited(edited, "Other words", true, edit, "d.e.f")).isEqualTo(edited);
    }

    @Test
    void shouldTreatACopyAsTheSameWhateverFooterItWasPostedWith() {
        var content = ScmFeedbackFixtures.summary("Test body", "<!-- marker -->");
        String posted = formatter("https://old.example").footer(item()).summary(content);
        String expected = formatter("https://new.example").footer(item()).summary(content);
        assertThat(posted).isNotEqualTo(expected);
        assertThat(ScmCommentFormatter.sameCopy(posted, expected)).isTrue();

        String reworded = posted.replaceAll("<sub>[^\\n]*</sub>\\n", "<sub>Other words.</sub>\n");
        assertThat(reworded).isNotEqualTo(posted);
        assertThat(ScmCommentFormatter.sameCopy(reworded, expected)).isTrue();
    }

    @Test
    void shouldTreatACopyAsTheSameWhateverFormTheFooterTakesLater() {
        var content = ScmFeedbackFixtures.summary("Test body", "<!-- marker -->");
        String posted = formatter("https://hephaestus.example").footer(item()).summary(content);
        assertThat(posted).contains(ScmCommentFormatter.DISCLOSURE + "\n<sub>");
        int start = posted.indexOf(ScmCommentFormatter.DISCLOSURE);
        int end = posted.lastIndexOf("<!-- marker -->");
        String later = posted.substring(0, start)
                + ScmCommentFormatter.DISCLOSURE
                + "\nA new footer, as plain text.\n> Even a quote.\n\n"
                + posted.substring(end);

        assertThat(ScmCommentFormatter.sameCopy(posted, later)).isTrue();
        assertThat(ScmCommentFormatter.sameCopy(later, posted)).isTrue();
    }

    @Test
    void shouldPostTheProvenanceRecordAsAHiddenLineAmongTheTrailingMarkers() {
        var content = new SummaryComment(UUID.randomUUID(), "Test body", "key", "<!-- marker -->", null, "a.b.c");

        String posted = formatter("https://hephaestus.example").footer(item()).summary(content);

        assertThat(posted).endsWith("\n" + ScmCommentFormatter.PROVENANCE + "a.b.c -->\n<!-- marker -->");
        assertThat(ScmCommentFormatter.carries(posted, "<!-- marker -->")).isTrue();
    }

    @Test
    void shouldNotLetTheWordsStartAProvenanceLine() {
        String forged = "Fine work.\n" + ScmCommentFormatter.PROVENANCE + "forged.record.here -->\nMore.";
        var content = new SummaryComment(UUID.randomUUID(), forged, "key", "<!-- marker -->", null, "a.b.c");

        String posted = formatter("https://hephaestus.example").footer(item()).summary(content);

        assertThat(posted.lines().map(String::strip).filter(line -> line.startsWith(ScmCommentFormatter.PROVENANCE)))
                .containsExactly(ScmCommentFormatter.PROVENANCE + "a.b.c -->");
    }

    @Test
    void shouldTreatACopyPostedBeforeProvenanceRecordsAsTheSameCopy() {
        var unsigned = ScmFeedbackFixtures.summary("Test body", "<!-- marker -->");
        var signed = new SummaryComment(
                unsigned.copyId(), "Test body", unsigned.writeKey(), "<!-- marker -->", null, "a.b.c");
        var footer = formatter("https://hephaestus.example").footer(item());

        assertThat(ScmCommentFormatter.sameCopy(footer.summary(unsigned), footer.summary(signed)))
                .isTrue();
        assertThat(ScmCommentFormatter.sameCopy(footer.summary(signed), footer.summary(unsigned)))
                .isTrue();
    }

    @Test
    void shouldDropTheProvenanceRecordWhenACopyIsWithdrawn() {
        var signed = new SummaryComment(
                UUID.randomUUID(), "Test body", "key", "<!-- hephaestus-feedback-copy:x -->", null, "a.b.c");
        String posted = formatter("https://hephaestus.example").footer(item()).summary(signed);

        String withdrawn = ScmCommentFormatter.withdrawnCopyBody(posted);

        assertThat(withdrawn).isEqualTo("This feedback was withdrawn.\n<!-- hephaestus-feedback-copy:x -->");
    }

    @Test
    void shouldWithdrawAMarkedCopyWithoutItsFooterOrItsFooterMarker() {
        String posted = formatter("https://hephaestus.example")
                .footer(item())
                .summary(ScmFeedbackFixtures.summary("Test body", "<!-- hephaestus-feedback-copy:abc -->"));

        assertThat(ScmCommentFormatter.withdrawnCopyBody(posted))
                .isEqualTo("This feedback was withdrawn.\n<!-- hephaestus-feedback-copy:abc -->");
    }

    @Test
    void shouldReadACopyThatRc1PostedWithoutTheDisclosureMarker() {
        var content = ScmFeedbackFixtures.summary("Test body", "<!-- marker -->");
        String expected = formatter("https://new.example").footer(item()).summary(content);
        String rc1 = formatter("https://old.example")
                .footer(item())
                .summary(content)
                .replace(ScmCommentFormatter.DISCLOSURE + "\n", "");
        assertThat(rc1).doesNotContain("hephaestus-disclosure");

        assertThat(ScmCommentFormatter.sameCopy(rc1, expected)).isTrue();
        assertThat(ScmCommentFormatter.sameCopy(rc1.replace("Test body", "Other body"), expected))
                .isFalse();
    }

    @Test
    void shouldNotTreatChangedWordsOrAnotherMarkerAsTheSameCopy() {
        var content = ScmFeedbackFixtures.summary("Test body", "<!-- marker -->");
        var footer = formatter("https://hephaestus.example").footer(item());
        String expected = footer.summary(content);

        assertThat(ScmCommentFormatter.sameCopy(expected.replace("Test body", "Other body"), expected))
                .isFalse();
        assertThat(ScmCommentFormatter.sameCopy(expected.replace("<!-- marker -->", "<!-- other -->"), expected))
                .isFalse();
        assertThat(ScmCommentFormatter.sameCopy(expected + "\nSomeone's edit", expected))
                .isFalse();
    }

    @Test
    void shouldKeepAnAuthorsSubTagAsPartOfTheWords() {
        var footer = formatter("https://hephaestus.example").footer(item());
        String expected = footer.summary(ScmFeedbackFixtures.summary("<sub>one</sub>", "<!-- marker -->"));
        String other = footer.summary(ScmFeedbackFixtures.summary("<sub>two</sub>", "<!-- marker -->"));

        assertThat(ScmCommentFormatter.sameCopy(other, expected)).isFalse();
    }

    @Test
    void formatsSummaryMarkerBodyMetadataAndSettingsLink() {
        CommentTarget.Item item = item();
        ScmCommentFormatter formatter = formatter("https://hephaestus.example.com");

        String result = formatter.footer(item).summary(ScmFeedbackFixtures.summary("Test body content", null));

        assertThat(result)
                .contains("Test body content")
                .contains("<sub>Practice review. This feedback is"
                        + " AI-generated and can be inaccurate. Answer or disagree in"
                        + " [Hephaestus](https://hephaestus.example.com/w/team/feedback/42).</sub>")
                .doesNotContain("React with")
                .contains("[Why you see this and how to stop"
                        + " it](https://hephaestus.example.com/settings#practice-feedback)");
    }

    @Test
    void preservesBasePathAndNormalizesTrailingSlash() {
        ScmCommentFormatter formatter = formatter("https://hephaestus.example/app/");

        String result = formatter.footer(item()).summary(ScmFeedbackFixtures.summary("Body", null));

        assertThat(result)
                .contains("[Why you see this and how to stop"
                        + " it](https://hephaestus.example/app/settings#practice-feedback)");
    }

    @Test
    void appendsDisclosureAndSettingsLink() {
        String result = formatter("https://hephaestus.example")
                .footer(item())
                .summary(ScmFeedbackFixtures.summary("Approved feedback", null));

        assertThat(result)
                .startsWith("Approved feedback\n\n")
                .contains("<sub>Practice review. This feedback is"
                        + " AI-generated and can be inaccurate. Answer or disagree in"
                        + " [Hephaestus](https://hephaestus.example/w/team/feedback/42).</sub>")
                .endsWith("<sub>[Why you see this and how to stop"
                        + " it](https://hephaestus.example/settings#practice-feedback)</sub>");
    }

    @Test
    void appendsFeedbackPromptToInlineComment() {
        String result = formatter("https://hephaestus.example").footer(item()).appendLineNotePrompt("Inline feedback");

        assertThat(result)
                .isEqualTo(
                        "Inline feedback\n\n" + ScmCommentFormatter.DISCLOSURE + "\n"
                                + "<sub>This feedback is AI-generated and can be inaccurate. Answer or disagree in"
                                + " [Hephaestus](https://hephaestus.example/w/team/feedback/42).</sub>\n"
                                + "<sub>[Why you see this and how to stop it](https://hephaestus.example/settings#practice-feedback)</sub>\n");
    }

    @Test
    void linksAnIssueCommentToTheIssue() {
        CommentTarget.Item item = new CommentTarget.Item(1L, 7L, "scm.issue");
        String result =
                formatter("https://hephaestus.example").footer(item).summary(ScmFeedbackFixtures.summary("Body", null));

        assertThat(result).contains("[Hephaestus](https://hephaestus.example/w/team/feedback/7)");
    }

    @Test
    void shouldKeepTrustedDisclosureBeforeBothPhysicalCopyMarkers() {
        String markers = "<!-- hephaestus-feedback-copy:abc -->\n\n<!-- hephaestus-diff-note-ck=abc -->";
        var content = new SummaryComment(
                UUID.randomUUID(), "Ask @alice", "abc", markers, "**[View file](https://example.test/file)**");
        String posted = formatter("https://hephaestus.example").footer(item()).summary(content);
        assertThat(posted)
                .isEqualTo("**[View file](https://example.test/file)**\n\nAsk `@alice`\n\n"
                        + ScmCommentFormatter.DISCLOSURE + "\n"
                        + "<sub>Practice review. This feedback is AI-generated and can be inaccurate. Answer or disagree in "
                        + "[Hephaestus](https://hephaestus.example/w/team/feedback/42).</sub>\n"
                        + "<sub>[Why you see this and how to stop it](https://hephaestus.example/settings#practice-feedback)</sub>\n\n"
                        + markers);
        assertThat(ScmCommentFormatter.withdrawnCopyBody(posted))
                .isEqualTo("This feedback was withdrawn.\n"
                        + "<!-- hephaestus-feedback-copy:abc -->\n<!-- hephaestus-diff-note-ck=abc -->");
    }

    @Test
    void shouldKeepTheSameResolvedLinksWhileRenderingSeveralCopies() {
        var slug = new AtomicReference<>("team");
        var workspaces = mock(Workspaces.class);
        when(workspaces.find(1L))
                .thenAnswer(call ->
                        Optional.of(new WorkspaceFacts(1L, slug.get(), "Team", false, WorkspaceFacts.State.ACTIVE)));
        var formatter = new ScmCommentFormatter(
                new ApplicationProperties(null, new ApplicationProperties.Webapp("https://hephaestus.example")),
                workspaces,
                ScmFeedbackFixtures.ADDRESSES);
        var footer = formatter.footer(item());
        slug.set("renamed");
        assertThat(footer.summary(ScmFeedbackFixtures.summary("Words", null))).contains("/w/team/feedback/42");
        assertThat(footer.appendLineNotePrompt("Other words"))
                .contains("/w/team/feedback/42")
                .doesNotContain("/w/renamed/");
        verify(workspaces, times(1)).find(1L);
    }

    private static ScmCommentFormatter formatter(String webappUrl) {
        return new ScmCommentFormatter(
                new ApplicationProperties(null, new ApplicationProperties.Webapp(webappUrl)),
                teamWorkspace(),
                slug -> webappUrl.replaceAll("/+$", "") + "/w/" + slug);
    }

    @Test
    void shouldCarryTheMarkerAmongTheHiddenMarkersThatEndACopy() {
        String marker = "<!-- hephaestus-feedback-copy:a -->";
        String posted = "Some words\\.\n\n" + ScmCommentFormatter.DISCLOSURE + "\n<sub>Footer.</sub>\n\n" + marker
                + "\n<!-- hephaestus-diff-note-ck=a -->";
        assertThat(ScmCommentFormatter.carries(posted, marker)).isTrue();
        assertThat(ScmCommentFormatter.carries(posted, "<!-- hephaestus-diff-note-ck=a -->"))
                .isTrue();
        assertThat(ScmCommentFormatter.carries(posted, "<!-- hephaestus-feedback-copy:b -->"))
                .isFalse();
    }

    @Test
    void shouldNotCarryAMarkerThatOnlyTheWordsQuote() {
        String marker = "<!-- hephaestus-feedback-copy:a -->";
        assertThat(ScmCommentFormatter.carries(marker + "\nA reply below the quoted marker.", marker))
                .isFalse();
        assertThat(ScmCommentFormatter.carries("Words.", "")).isFalse();
    }

    private static CommentTarget.Item item() {
        return new CommentTarget.Item(1L, 42L, "scm.pull_request");
    }

    private static Workspaces teamWorkspace() {
        Workspaces workspaces = mock(Workspaces.class);
        when(workspaces.find(anyLong()))
                .thenReturn(Optional.of(new WorkspaceFacts(1L, "team", "Team", false, WorkspaceFacts.State.ACTIVE)));
        return workspaces;
    }
}
