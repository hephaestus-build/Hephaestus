package de.tum.cit.aet.hephaestus.mentoring.feedback.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.actions.action.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackRestoreCheck;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackSendQueue;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class FeedbackSendAdapterTest {

    /** Only new text is withheld. A removal waits for the resume, and a send without a copy to write reads back. */
    @ParameterizedTest
    @CsvSource({
        "POST, true, WITHHELD",
        "EDIT, true, WITHHELD",
        "POST, false, ADAPTER_DECIDES",
        "EDIT, false, ADAPTER_DECIDES",
        "READBACK, false, ADAPTER_DECIDES",
        "RETRACT, false, WAITS",
    })
    void shouldWithholdOnlyASendThatWritesACopyWhileItsWorkspaceIsInactive(
            FeedbackSendAction action, boolean writesCopy, InactiveWorkspace expected) {
        var adapter = new FeedbackSendAdapter(
                mock(FeedbackSendService.class),
                mock(FeedbackSendTransactions.class),
                mock(FeedbackRepository.class),
                mock(ActiveConnections.class),
                mock(FeedbackRestoreCheck.class));
        var payload = new JsonMapper().createObjectNode();
        if (writesCopy) payload.put(FeedbackSendQueue.COPY_LANE, "lane");

        assertThat(adapter.whileInactive("feedback:0198c0de-0000-7000-8000-000000000001:1:" + action.name(), payload))
                .isEqualTo(expected);
    }
}
