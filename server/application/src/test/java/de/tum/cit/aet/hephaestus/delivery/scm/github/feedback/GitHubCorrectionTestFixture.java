package de.tum.cit.aet.hephaestus.delivery.scm.github.feedback;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ScmFeedbackFixtures;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ScmFeedbackTargetResolver;
import de.tum.cit.aet.hephaestus.delivery.spi.LineNoteWriter;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import org.springframework.graphql.client.HttpGraphQlClient;

public final class GitHubCorrectionTestFixture {
    private GitHubCorrectionTestFixture() {}

    public static LineNoteWriter writer(HttpGraphQlClient client) {
        var provider = mock(GitHubGraphQlClientProvider.class);
        when(provider.forScope(eq(1L), any())).thenReturn(client);
        lenient().when(provider.forWrites(eq(1L), any(), any())).thenReturn(client);
        return new GitHubLineNoteWriter(
                provider,
                mock(GitHubPrNodeIdResolver.class),
                mock(OutboundEgressGuard.class),
                ScmFeedbackFixtures.resolver(),
                ScmFeedbackFixtures.formatter());
    }

    /** A summary writer for a test outside this package. */
    public static GitHubSummaryWriter summaryWriter(
            GitHubGraphQlClientProvider provider, OutboundEgressGuard egressGuard, ScmFeedbackTargetResolver targets) {
        return new GitHubSummaryWriter(
                provider, new GitHubPrNodeIdResolver(provider), egressGuard, targets, ScmFeedbackFixtures.formatter());
    }
}
