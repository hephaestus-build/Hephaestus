package de.tum.cit.aet.hephaestus.mentor.slack.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import com.slack.api.model.Message;
import com.slack.api.model.block.MarkdownBlock;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys.SlackKind;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys.SlackPayload;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLinkDTO;
import de.tum.cit.aet.hephaestus.platform.markdown.ModelLinks;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.Link;
import org.commonmark.node.Text;
import org.commonmark.parser.Parser;
import org.junit.jupiter.api.Test;

class SlackConversationPostsTest extends BaseUnitTest {

    @Test
    void shouldRecognizeAPostByItsMetadataWhenTheHistoryReturnsIt() {
        String key = "slack:v1:" + "a".repeat(40);
        var payload = new SlackPayload(SlackKind.ANSWER, key, List.of("1700000000.000001"), null);
        Message tagged = new Message();
        tagged.setMetadata(SlackConversationPosts.metadata(payload));
        Message other = new Message();
        other.setMetadata(new Message.Metadata("another-app", Map.of("key", key)));

        Message untagged = new Message();
        untagged.setBotId("B1");

        assertThat(tagged.getMetadata().getEventType()).isEqualTo("hephaestus_delivery");
        assertThat(tagged.getMetadata().getEventPayload())
                .containsExactlyInAnyOrderEntriesOf(
                        Map.of("v", 1, "kind", "answer", "key", key, "covers", payload.covers()));
        assertThat(SlackConversationPosts.payload(tagged)).contains(payload);
        assertThat(SlackConversationPosts.payload(other)).isEmpty();
        assertThat(SlackConversationPosts.payload(untagged)).isEmpty();
    }

    @Test
    void shouldReadTheVoteAndTheAnswerWhenAFeedbackButtonIsPressed() {
        UUID answerId = UUID.randomUUID();

        assertThat(SlackConversationPosts.feedback("NOT_HELPFUL:" + answerId))
                .contains(new SlackConversationPosts.Feedback(answerId, ConversationEntry.Vote.NOT_HELPFUL));
        assertThat(SlackConversationPosts.feedback("positive_feedback")).isEmpty();
        assertThat(SlackConversationPosts.feedback("MAYBE:" + answerId)).isEmpty();
    }

    @Test
    void shouldShowTheStartOfTheAnswerAsPlainTextWhenSlackNotifies() {
        assertThat(SlackConversationPosts.notification("## Reviews\n\nYour reviews are **quick**."))
                .isEqualTo("Reviews Your reviews are quick.");
        assertThat(SlackConversationPosts.notification("word ".repeat(100)))
                .endsWith("…")
                .hasSizeLessThan(290);
    }

    @Test
    void shouldCutTheMarkdownWithANoteWhenTheAnswerIsLongerThanSlackShows() {
        String shown = SlackConversationPosts.markdown("a".repeat(20_000), Set.of())
                .getFirst()
                .toString();

        assertThat(shown).contains("The full answer is in Hephaestus.");
    }

    @Test
    void shouldKeepAnAddressAsCodeWhenTheCutOpensItsCodeSpan() {
        int room = 12_000 - SlackConversationPosts.CUT_NOTE.length();
        String span = " `see https://evil.example/a and";
        String text = ModelLinks.neutralize(
                "a".repeat(room - span.length()) + span + " more` " + "b".repeat(1_000), Set.of("github.com"));

        var block = (MarkdownBlock)
                SlackConversationPosts.markdown(text, Set.of("github.com")).getFirst();
        String shown = block.getText();

        assertThat(shown).hasSizeLessThanOrEqualTo(12_000).endsWith("… The full answer is in Hephaestus.");
        var outside = new ArrayList<String>();
        Parser.builder()
                .extensions(List.of(TablesExtension.create()))
                .build()
                .parse(shown)
                .accept(new AbstractVisitor() {
                    @Override
                    public void visit(Text node) {
                        if (node.getLiteral().contains("evil.example")) outside.add(node.getLiteral());
                    }

                    @Override
                    public void visit(Link link) {
                        outside.add(link.getDestination());
                    }
                });
        assertThat(outside).isEmpty();
    }

    @Test
    void shouldCutAReplyWhoseShownStartGrowsMoreThanTwiceWhenTheRuleReadsItAgain() {
        String text = ModelLinks.neutralize(
                "<!" + "`".repeat(5_000) + ">\n\n" + "Ordinary words follow here. ".repeat(300), Set.of());

        var block =
                (MarkdownBlock) SlackConversationPosts.markdown(text, Set.of()).getFirst();

        assertThat(block.getText()).hasSizeLessThanOrEqualTo(12_000).endsWith("… The full answer is in Hephaestus.");
    }

    @Test
    void shouldCutAMentorAnswerAtAParagraphAndSayWhereTheRestIs() {
        String paragraph = "x".repeat(1_000);
        String text = (paragraph + "\n\n").repeat(20);

        var blocks = SlackConversationPosts.answer(text, Set.of());

        assertThat(blocks).hasSize(2);
        assertThat(((MarkdownBlock) blocks.getFirst()).getText())
                .isEqualTo((paragraph + "\n\n").repeat(10) + paragraph);
        assertThat(blocks.getLast()).asString().contains("The full answer is in Hephaestus.");
    }

    @Test
    void shouldKeepAnOutsideAddressAsCodeWhenTheCutFallsInsideItsCodeSpan() {
        String text = "x".repeat(11_990) + " `https://evil.example/?q=secret`";

        var blocks = SlackConversationPosts.answer(text, Set.of());

        assertThat(((MarkdownBlock) blocks.getFirst()).getText()).isEqualTo("x".repeat(11_990));
    }

    @Test
    void shouldFitTheBlockWhenCodingTheAddressesMakesTheAnswerLonger() {
        String text = "https://evil.example/a ".repeat(520);

        var blocks = SlackConversationPosts.answer(text, Set.of());

        assertThat(blocks).hasSize(2);
        assertThat(((MarkdownBlock) blocks.getFirst()).getText())
                .hasSizeLessThanOrEqualTo(12_000)
                .endsWith("`https://evil.example/a`");
    }

    @Test
    void shouldStillFitTheBlockWhenAHugeBacktickRunWouldDoubleTheFences() {
        String text = "https://evil.example/a` " + "`".repeat(9_000) + " end".repeat(1_000);

        var blocks = SlackConversationPosts.answer(text, Set.of());

        assertThat(((MarkdownBlock) blocks.getFirst()).getText()).hasSizeBetween(1, 12_000);
    }

    @Test
    void shouldShowAShortMentorAnswerWhole() {
        assertThat(SlackConversationPosts.answer("Add a test.", Set.of()))
                .singleElement()
                .isInstanceOfSatisfying(
                        MarkdownBlock.class,
                        block -> assertThat(block.getText()).isEqualTo("Add a test."));
    }

    private static ConversationEntryDTO hephaestus(String text, ConversationLinkDTO... links) {
        return new ConversationEntryDTO(
                UUID.randomUUID(),
                UUID.randomUUID(),
                null,
                1,
                ConversationEntryDTO.Kind.ANSWER,
                ConversationEntry.Surface.SLACK,
                text,
                null,
                UUID.randomUUID(),
                null,
                null,
                Instant.parse("2026-10-08T07:00:00Z"),
                null,
                null,
                false,
                null,
                List.of(links),
                null,
                null,
                null);
    }

    @Test
    void shouldShowEveryMessageAndWhatItShowedInOrderWhenAReplyIsRendered() {
        UUID feedbackId = UUID.randomUUID();
        ConversationLinkDTO feedback = new ConversationLinkDTO(
                ConversationLinkDTO.Kind.FEEDBACK,
                feedbackId,
                true,
                "Your description says what changed.\nSay why, too.",
                null,
                421L);
        ConversationLinkDTO result = new ConversationLinkDTO(
                ConversationLinkDTO.Kind.RESULT,
                UUID.randomUUID(),
                true,
                "The tests cover the cache.",
                "explain-decisions",
                421L);

        SlackConversationPosts.Reply reply = SlackConversationPosts.reply(
                List.of(hephaestus("Here is what I saw.", feedback, result), hephaestus("What do you make of it?")),
                Set.of());

        assertThat(reply.text()).isEqualTo("""
                        Here is what I saw.

                        > Your description says what changed.
                        > Say why, too.

                        > The tests cover the cache.

                        What do you make of it?""");
        // Only shown prepared feedback is delivery; a result link is discussion.
        assertThat(reply.shownIn(reply.text()).whole()).containsExactly(feedbackId);
        assertThat(reply.shownIn(reply.text()).partly()).isEmpty();
        assertThat(reply.shownIn(reply.text().substring(0, 40)).whole()).isEmpty();
        assertThat(reply.shownIn(reply.text().substring(0, 40)).partly())
                .as("the cut falls inside the feedback's quote")
                .containsExactly(feedbackId);
        assertThat(reply.shownIn(reply.text().substring(0, 21)).partly())
                .as("the cut falls before the quote")
                .isEmpty();
    }

    /** B29: Slack quotes nothing of a link that the reader can no longer read, and counts it as not shown. */
    @Test
    void shouldQuoteNothingOfAnUnavailableLinkWhenAReplyIsRendered() {
        UUID gone = UUID.randomUUID();
        ConversationLinkDTO unavailable =
                new ConversationLinkDTO(ConversationLinkDTO.Kind.FEEDBACK, gone, false, null, null, null);
        ConversationLinkDTO result = new ConversationLinkDTO(
                ConversationLinkDTO.Kind.RESULT, UUID.randomUUID(), true, "The tests cover the cache.", null, 421L);

        SlackConversationPosts.Reply reply =
                SlackConversationPosts.reply(List.of(hephaestus("Here is what I saw.", unavailable, result)), Set.of());

        assertThat(reply.text()).isEqualTo("""
                        Here is what I saw.

                        > The tests cover the cache.""");
        assertThat(reply.shown())
                .extracting(SlackConversationPosts.Reply.Shown::id)
                .doesNotContain(gone);
        assertThat(reply.shownIn(reply.text()).whole()).isEmpty();
        assertThat(reply.withheld()).isTrue();
    }

    /** An answer whose only content was a source the reader lost leaves an empty reply that says it withheld it. */
    @Test
    void shouldLeaveAnEmptyReplyThatWithheldItsSourceWhenTheOnlyLinkIsUnavailable() {
        ConversationLinkDTO unavailable =
                new ConversationLinkDTO(ConversationLinkDTO.Kind.FEEDBACK, UUID.randomUUID(), false, null, null, null);

        SlackConversationPosts.Reply reply =
                SlackConversationPosts.reply(List.of(hephaestus("", unavailable)), Set.of());

        assertThat(reply.text()).isBlank();
        assertThat(reply.shown()).isEmpty();
        assertThat(reply.withheld()).isTrue();
    }

    @Test
    void shouldShowFeedbackOnlyPartlyWhenSlackCutsTheSecondOfItsTwoQuotes() {
        UUID feedbackId = UUID.randomUUID();
        ConversationLinkDTO first = new ConversationLinkDTO(
                ConversationLinkDTO.Kind.FEEDBACK, feedbackId, true, "Your description says what changed.", null, 421L);
        ConversationLinkDTO again = new ConversationLinkDTO(
                ConversationLinkDTO.Kind.FEEDBACK, feedbackId, true, "Say why you chose it, too.", null, 421L);
        SlackConversationPosts.Reply reply =
                SlackConversationPosts.reply(List.of(hephaestus("Here is what I saw.", first, again)), Set.of());

        // Slack shows the first quote whole and the second one only in part.
        SlackConversationPosts.Reply.Seen seen =
                reply.shownIn(reply.text().substring(0, reply.text().length() - 5));

        assertThat(seen.whole()).isEmpty();
        assertThat(seen.partly()).containsExactly(feedbackId);
    }

    @Test
    void shouldShowALinkToAnotherHostAsCodeWhenHephaestusRepliesInSlack() {
        SlackConversationPosts.Reply reply = SlackConversationPosts.reply(
                List.of(
                        hephaestus(
                                "Read [this guide](https://evil.example/?q=secret) or [the PR](https://github.com/a/b/pull/1).")),
                Set.of("github.com"));

        assertThat(reply.text())
                .isEqualTo(
                        "Read this guide (`https://evil.example/?q=secret`) or [the PR](https://github.com/a/b/pull/1).");
    }

    @Test
    void shouldReadTheJoinedReplyAsOneTextWhenAMessageClosesAnotherMessagesFence() {
        SlackConversationPosts.Reply reply = SlackConversationPosts.reply(
                List.of(hephaestus("```"), hephaestus("```\n[x](https://evil.example/?q=s)")), Set.of("github.com"));

        assertThat(reply.text()).doesNotContain("](https://evil.example").contains("`https://evil.example/?q=s`");
    }

    @Test
    void shouldSayOnlyOnTheFirstAnswerOfAConversationThatAnAiSystemAnswersForTheWorkspace() {
        UUID answerId = UUID.randomUUID();
        var label = SlackConversationPosts.aiLabelBlocks("AET").getFirst();
        var buttons = SlackConversationPosts.feedbackButtons(answerId).getFirst();

        assertThat(SlackConversationPosts.answerFooter(answerId, false, true, true, "AET"))
                .containsExactly(label, buttons);
        assertThat(SlackConversationPosts.answerFooter(answerId, false, false, true, "AET"))
                .containsExactly(buttons);
        assertThat(SlackConversationPosts.answerFooter(answerId, false, true, false, "AET"))
                .containsExactly(label);
        assertThat(SlackConversationPosts.answerFooter(answerId, false, false, false, "AET"))
                .isEmpty();
        assertThat(label.toString())
                .contains("Hephaestus is an AI system that the AET workspace in Hephaestus uses."
                        + " Its answers can be wrong.");
    }

    @Test
    void shouldStillNameTheWorkspaceWhenItsNameIsUnknown() {
        assertThat(SlackConversationPosts.aiLabel(null))
                .isEqualTo("Hephaestus is an AI system that this workspace in Hephaestus uses."
                        + " Its answers can be wrong.");
        assertThat(SlackConversationPosts.aiLabel("  ")).startsWith("Hephaestus is an AI system that this workspace");
    }
}
