package de.tum.cit.aet.hephaestus.work.conformance;

import static de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures.NO_MESSAGE_USE;
import static de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures.messageUse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.webhook.SlackSubjectParser;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.capture.ThreadCaptureSource;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.item.ThreadItemSource;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.thread.SlackThreadProjector;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadProjection;
import de.tum.cit.aet.hephaestus.work.integrations.slack.manifest.SlackManifest;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import java.util.List;
import java.util.Optional;
import tools.jackson.databind.ObjectMapper;

class SlackManifestContractTest extends ReadOnlyManifestContractTest implements EventIntakeContract {

    @Override
    public IntegrationManifest manifest() {
        return new SlackManifest(mock());
    }

    @Override
    public List<ItemDescriptor> descriptors() {
        return List.of(new ThreadItemDescriptor());
    }

    @Override
    public Webhook webhook() {
        return new Webhook(new SlackSubjectParser(), "slack.T1.C1.message", "message", null);
    }

    @Override
    ConnectionConfig config() {
        return new SlackConfig("T1", "Team", null);
    }

    @Override
    String origin() {
        return "https://slack.com";
    }

    @Override
    Read readableItem(Connection connection) {
        var teams = mock(MessageTeams.class);
        when(teams.findUse(WORKSPACE, connection.getId()))
                .thenReturn(messageUse(new WorkspaceConnectionRef(
                        connection.getKind(), WORKSPACE, connection.getProviderAccountId(), connection.getId())));
        var threads = mock(SlackThreadRepository.class);
        when(threads.threadId(any())).thenReturn(SOURCE);
        var thread = mock(SlackThreadRepository.SettledCandidateRow.class);
        when(thread.getConnectionId()).thenReturn(connection.getId());
        when(thread.getSlackTeamId()).thenReturn("T1");
        when(thread.getSlackChannelId()).thenReturn("C1");
        when(thread.getSlackThreadTs()).thenReturn("1.0");
        when(threads.findConsentedCandidateRow(WORKSPACE, SOURCE)).thenReturn(Optional.of(thread));
        var messages = mock(SlackMessageRepository.class);
        when(messages.countLiveTurns(WORKSPACE, "T1", "C1", "1.0")).thenReturn(2L);
        when(messages.countVisibleTurns(WORKSPACE, "T1", "C1", "1.0")).thenReturn(2L);
        var projection = mock(SlackThreadProjector.class);
        when(projection.threadReadability(WORKSPACE, "T1", "C1", "1.0"))
                .thenReturn(ThreadProjection.ThreadReadability.READABLE);
        var reader = new ThreadItemSource(
                threads,
                messages,
                projection,
                mock(ThreadCaptureSource.class),
                mock(GitProviderRegistry.class),
                new ObjectMapper(),
                teams);
        return new Read(
                reader,
                ThreadEvents.THREAD,
                denial -> {
                    switch (denial) {
                        case ITEM_WITHDRAWN ->
                            when(threads.findConsentedCandidateRow(WORKSPACE, SOURCE))
                                    .thenReturn(Optional.empty());
                        case DISCONNECTED ->
                            when(teams.findUse(WORKSPACE, connection.getId())).thenReturn(NO_MESSAGE_USE);
                        case FOREIGN_INSTANCE -> when(thread.getSlackTeamId()).thenReturn("T2");
                        case OTHER_WORKSPACE ->
                            when(threads.findConsentedCandidateRow(WORKSPACE + 1, SOURCE))
                                    .thenReturn(Optional.empty());
                    }
                },
                () -> verify(threads, never()).save(any()));
    }
}
