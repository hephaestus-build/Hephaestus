package de.tum.cit.aet.hephaestus.mentor.slack.retention;

import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackStoredConnections;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMessageRepository;
import java.util.Set;
import org.springframework.context.ApplicationContext;

/** The Slack retention for tests, limited to the workspaces that a test works in. */
public final class OwnSlackRetentionSweeper {

    private OwnSlackRetentionSweeper() {}

    /**
     * One run over these workspaces. The sweeper of the application takes each workspace with a message, and would also
     * delete the old messages that a test beside this one still reads.
     */
    public static void sweep(Set<Long> workspaces, ApplicationContext beans) {
        var messages = beans.getBean(SlackMessageRepository.class);
        var own = mock(SlackMessageRepository.class, delegatesTo(messages));
        doAnswer(call -> messages.findDistinctWorkspaceIds().stream()
                        .filter(workspaces::contains)
                        .toList())
                .when(own)
                .findDistinctWorkspaceIds();
        new SlackRetentionSweeper(
                        own,
                        beans.getBean(ConnectionQueries.class),
                        beans.getBean(ConnectionQueries.Removed.class),
                        beans.getBean(SlackStoredConnections.class),
                        beans.getBean(SlackRetentionPurger.class))
                .sweepNow();
    }
}
