package de.tum.cit.aet.hephaestus.actions.integrations.scm;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.actions.scm.feedback.ScmFeedbackFixtures;
import de.tum.cit.aet.hephaestus.actions.spi.ActionTargets;
import de.tum.cit.aet.hephaestus.actions.spi.InlineCommentWriter;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import java.time.Clock;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.json.JsonMapper;

/** For tests of the replies in a thread, which need no writer of comments. */
public final class WorkCommentsFixture {
    private WorkCommentsFixture() {}

    public static WorkComments withoutWriters() {
        var beans = new StaticListableBeanFactory();
        return new WorkComments(
                mock(RepositoryActions.class),
                mock(ActiveConnections.class),
                beans.getBeanProvider(InlineCommentWriter.class),
                beans.getBeanProvider(ActionTargets.class),
                ScmFeedbackFixtures.formatter(),
                JsonMapper.builder().build(),
                Clock.systemUTC());
    }
}
