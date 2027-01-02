package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.webhook.OutlineSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.context.sync.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * The parser maps document and collection subjects to {@code EventTypeKey(OUTLINE, "document")}. The round-trip case
 * proves a subject the deriver emits is (a) matched by the consumer's subscription filter prefix and
 * (b) parses back to the handler's key — publisher and consumer agree.
 */
class OutlineSubjectParserTest extends BaseUnitTest {

    private final OutlineSubjectParser parser = new OutlineSubjectParser();

    @Test
    void parse_collapsesEveryDocumentEventToTheHandlerKey() {
        assertThat(parser.parse("outline.sub-1.documents~update"))
                .isEqualTo(new EventTypeKey(IntegrationKind.OUTLINE, "document"));
        assertThat(parser.parse("outline.sub-1.documents~delete"))
                .isEqualTo(new EventTypeKey(IntegrationKind.OUTLINE, "document"));
    }

    @Test
    void parse_rejectsMalformedSubjects() {
        assertThatThrownBy(() -> parser.parse("outline.sub-1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> parser.parse("gitlab.a.b.c")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> parser.parse("  ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> parser.parse("outline.sub-1.")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void parse_rejectsAnUnsanitizedEvent() {
        // The deriver has always replaced '.' in the event with '~', so a fourth component has no publisher.
        assertThatThrownBy(() -> parser.parse("outline.sub-1.documents.update"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exactly 3 components");
    }

    @Test
    void deriverAndParserAgree_roundTrip() {
        String subscriptionId = "sub-abc";
        OutlineSubjectKeyDeriver deriver =
                new OutlineSubjectKeyDeriver(JsonMapper.builder().build());
        var payload = JsonMapper.builder()
                .build()
                .readTree("{\"webhookSubscriptionId\":\"" + subscriptionId + "\",\"event\":\"documents.update\"}");

        String subject = deriver.deriveSubject(payload);

        assertThat(subject).startsWith("outline." + subscriptionId + ".");
        assertThat(parser.parse(subject)).isEqualTo(new EventTypeKey(IntegrationKind.OUTLINE, "document"));
    }
}
