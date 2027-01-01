package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.commands.action.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackRestoreCheck;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class FeedbackSendAdapterTest {

    /** A removal waits for the resume. Every other send only reads. */
    @ParameterizedTest
    @CsvSource({
        "POST, ADAPTER_DECIDES",
        "EDIT, ADAPTER_DECIDES",
        "READBACK, ADAPTER_DECIDES",
        "RETRACT, WAITS",
    })
    void shouldHoldOnlyARemovalWhileItsWorkspaceIsInactive(FeedbackSendAction action, InactiveWorkspace expected) {
        var adapter = new FeedbackSendAdapter(
                mock(FeedbackSendService.class),
                mock(FeedbackSendTransactions.class),
                mock(FeedbackRepository.class),
                mock(ActiveConnections.class),
                mock(FeedbackRestoreCheck.class));
        var payload = new JsonMapper().createObjectNode();

        assertThat(adapter.whileInactive("feedback:0198c0de-0000-7000-8000-000000000001:1:" + action.name(), payload))
                .isEqualTo(expected);
    }
}
