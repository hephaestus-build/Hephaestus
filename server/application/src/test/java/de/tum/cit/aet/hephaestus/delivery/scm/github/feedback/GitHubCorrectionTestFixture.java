package de.tum.cit.aet.hephaestus.delivery.scm.github.feedback;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ScmFeedbackFixtures;
import de.tum.cit.aet.hephaestus.delivery.spi.LineNoteWriter;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import org.springframework.graphql.client.HttpGraphQlClient;

public final class GitHubCorrectionTestFixture {
    private GitHubCorrectionTestFixture() {}

    public static LineNoteWriter writer(HttpGraphQlClient client) {
        var provider = mock(GitHubGraphQlClientProvider.class);
        when(provider.forScope(1L)).thenReturn(client);
        return new GitHubLineNoteWriter(
                provider,
                mock(GitHubPrNodeIdResolver.class),
                mock(OutboundEgressGuard.class),
                ScmFeedbackFixtures.resolver(),
                ScmFeedbackFixtures.formatter());
    }
}
