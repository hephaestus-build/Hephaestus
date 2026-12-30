package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.aimodels.runtime.SessionCallbacks.Binding;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageUse;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.mentor.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.mentor.slack.conversation.SlackNotice;
import de.tum.cit.aet.hephaestus.mentor.slack.conversation.SlackNoticeActions;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThreadMessageRow;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackChannelConsentGate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class MentorSlackTest {
    @Test
    void rejectsAnotherPersonAndStopsAReplyAfterTheDiscussionOrConsentChanges() {
        var teams = mock(MessageTeams.class);
        var locks = mock(ConnectionLocks.class);
        var identities = mock(SlackConversationIdentityResolver.class);
        var posts = mock(SlackNoticeActions.class);
        var messages = mock(SlackMessageRepository.class);
        var consent = mock(SlackChannelConsentGate.class);
        var mapper = new JsonMapper();
        var slack = new MentorSlack(
                teams,
                locks,
                identities,
                posts,
                messages,
                consent,
                mock(MentorOperations.class),
                mapper,
                mock(ApplicationEventPublisher.class));
        var token = new ConnectionFencingToken(5, IntegrationKind.SLACK, 1, 1);
        when(teams.findUse(11)).thenReturn(new MessageUse(new MessageTeam(11, "T", "B", token, null), false));
        when(locks.share(11, token)).thenReturn(true);
        when(identities.resolveSlackUserId(7, "T")).thenReturn(Optional.of("U"));
        when(identities.resolveActiveAccountId(11, "T", "U")).thenReturn(Optional.of(7L));
        when(consent.ingestAllowed(11, "T", "C")).thenReturn(true);
        String ts = "1700000000.000001";
        var first = new SlackThreadMessageRow(1, ts, "T", "U", 7L, "<@B> Was this tried?", null);
        var latest = new SlackThreadMessageRow(2, "1700000001.000001", "T", "U", 7L, "It failed.", null);
        var page = PageRequest.of(0, 101);
        when(messages.findThreadMessages(11, "T", "C", ts, page)).thenReturn(List.of(first));
        var action = mapper.readTree("""
             {"cause":{"source":"slack","id":"slack:T:C:1700000000.000001"},
              "destination":{"kind":"shared","connection":"T","channel":"C","thread":"1700000000.000001","id":"shared:T:C:1700000000.000001"}}
             """);
        var binding = new Binding(11, "mentor:7", 7, 1, "PERSONAL", null, null);
        var other = new Binding(11, "mentor:8", 8, 1, "PERSONAL", null, null);
        assertThatThrownBy(() -> slack.handle(other, action, false)).isInstanceOf(SecurityException.class);
        String digest = slack.handle(binding, action, false).required("digest").asString();
        var notice = new SlackNotice(
                "C",
                ts,
                ts,
                "Please check the test log.",
                false,
                null,
                new SlackNotice.MentorSource("T", "U", 7, 2, digest, ts));
        assertThat(slack.current(11, notice)).isTrue();
        var otherThread = new SlackNotice(
                "C",
                ts,
                ts,
                "Check the test log.",
                false,
                null,
                new SlackNotice.MentorSource("T", "U", 7, 2, digest, "1700000002.000001"));
        assertThat(slack.current(11, otherThread)).isFalse();
        when(messages.findThreadMessages(11, "T", "C", ts, page)).thenReturn(List.of(first, latest));
        assertThat(slack.current(11, notice)).isFalse();
        when(messages.findThreadMessages(11, "T", "C", ts, page)).thenReturn(List.of(first));
        when(consent.ingestAllowed(11, "T", "C")).thenReturn(false);
        assertThat(slack.current(11, notice)).isFalse();
    }
}
