package de.tum.cit.aet.hephaestus.delivery.scm.github.feedback;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ScmCommentTargetResolver;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ScmFeedbackFixtures;
import de.tum.cit.aet.hephaestus.delivery.spi.InlineCommentWriter;
import org.springframework.graphql.client.HttpGraphQlClient;

public final class GitHubCorrectionTestFixture {
    private GitHubCorrectionTestFixture() {}

    public static InlineCommentWriter writer(HttpGraphQlClient client) {
        var gitHub = mock(GitHubCalls.class);
        var access = mock(GitHubCalls.Access.class);
        when(gitHub.ofWorkspace(1L)).thenReturn(access);
        when(access.graphQl(any())).thenReturn(client);
        lenient().when(access.graphQl(any(), any())).thenReturn(client);
        return new GitHubLineNoteWriter(
                gitHub,
                mock(GitHubPrNodeIdResolver.class),
                mock(OutboundEgressGuard.class),
                ScmFeedbackFixtures.resolver(),
                ScmFeedbackFixtures.formatter());
    }

    /** A writer of line notes for a test outside this package, with the real lookup of the work's node. */
    public static InlineCommentWriter lineNoteWriter(GitHubCalls gitHub, ScmCommentTargetResolver targets) {
        return new GitHubLineNoteWriter(
                gitHub,
                new GitHubPrNodeIdResolver(gitHub),
                mock(OutboundEgressGuard.class),
                targets,
                ScmFeedbackFixtures.formatter());
    }

    /** A summary writer for a test outside this package. */
    public static GitHubSummaryWriter summaryWriter(
            GitHubCalls gitHub, OutboundEgressGuard egressGuard, ScmCommentTargetResolver targets) {
        return new GitHubSummaryWriter(
                gitHub, new GitHubPrNodeIdResolver(gitHub), egressGuard, targets, ScmFeedbackFixtures.formatter());
    }
}
