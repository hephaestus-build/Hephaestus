package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.slack.api.model.Message;
import com.slack.api.model.block.MarkdownBlock;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys.SlackKind;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys.SlackPayload;
import de.tum.cit.aet.hephaestus.platform.web.markdown.ModelLinks;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

    @Test
    void shouldShowALinkToAnotherHostAsCodeInAMentorAnswer() {
        var blocks = SlackConversationPosts.answer(
                "Read [this guide](https://evil.example/?q=secret) or [the PR](https://github.com/a/b/pull/1).",
                Set.of("github.com"));

        assertThat(((MarkdownBlock) blocks.getFirst()).getText())
                .isEqualTo(
                        "Read this guide (`https://evil.example/?q=secret`) or [the PR](https://github.com/a/b/pull/1).");
    }

    @Test
    void shouldSayThatAnAiSystemAnswersForTheWorkspace() {
        assertThat(SlackConversationPosts.aiLabelBlocks("AET").getFirst().toString())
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
