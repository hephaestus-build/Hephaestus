package de.tum.cit.aet.hephaestus.mentoring.conversations.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentoring.conversations.turn.ConversationAdmission;
import de.tum.cit.aet.hephaestus.mentoring.conversations.turn.ConversationRefusal;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AiRefusalReason;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class MemberAiReadinessAdapterTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private static final long ACCOUNT = 10L;

    private final ConversationAdmission admission = mock(ConversationAdmission.class);
    private final MemberAiReadinessAdapter adapter = new MemberAiReadinessAdapter(admission);

    @Test
    void shouldReportHephaestusOwnAdmissionWhenAskedForTheConversation() {
        when(admission.refusal(WORKSPACE, ACCOUNT)).thenReturn(Optional.of(ConversationRefusal.CHOICE_REQUIRED));

        assertThat(adapter.conversationRefusal(WORKSPACE, ACCOUNT)).contains(AiRefusalReason.CHOICE_REQUIRED);
    }
}
