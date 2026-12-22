package de.tum.cit.aet.hephaestus.delivery.scm.github.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ScmFeedbackFixtures;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDeliveryException;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackTarget;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryHandle;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.springframework.graphql.ResponseError;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import reactor.core.publisher.Mono;

class GitHubSummaryWriterTest extends BaseUnitTest {

    @Mock
    private GitHubGraphQlClientProvider gitHubProvider;

    @Mock
    private OutboundEgressGuard egressGuard;

    private GitHubSummaryWriter channel;

    @BeforeEach
    void setUp() {
        channel = new GitHubSummaryWriter(
                gitHubProvider, egressGuard, ScmFeedbackFixtures.resolver(), ScmFeedbackFixtures.formatter());
    }

    @Test
    void shouldBlockUpdateMutationWhenSilentModeIsEngaged() {
        doThrow(new OutboundEgressSuppressedException("test"))
                .when(egressGuard)
                .requireDeliveryAllowed("github.update-summary");

        assertThatThrownBy(() -> channel.updateSummary(
                        ScmFeedbackFixtures.target(
                                new IntegrationRef(IntegrationKind.GITHUB, 1L, null, 1L), "owner/repo#42", null),
                        new SummaryHandle("IC_comment456", null),
                        ScmFeedbackFixtures.summary("body", "marker")))
                .isInstanceOf(OutboundEgressSuppressedException.class);
        verify(gitHubProvider, never()).forWrites(anyLong(), any());
    }

    @Test
    void updateSummary_editsInPlace_returnsEdited() {
        FeedbackTarget target = ScmFeedbackFixtures.target(
                new IntegrationRef(IntegrationKind.GITHUB, 1L, null, 1L), "owner/repo#42", null);
        when(gitHubProvider.isRateLimitCritical(1L)).thenReturn(false);

        HttpGraphQlClient client = mock(HttpGraphQlClient.class);
        GraphQlClient.RequestSpec spec = mock(GraphQlClient.RequestSpec.class);
        when(gitHubProvider.forWrites(eq(1L), any())).thenReturn(client);
        when(client.documentName(any())).thenReturn(spec);
        when(spec.variable(any(), any())).thenReturn(spec);
        ClientGraphQlResponse response = mockGraphQlResponse("updateIssueComment.issueComment.id", "IC_edited");
        when(spec.execute()).thenReturn(Mono.just(response));

        var outcome = channel.updateSummary(
                target,
                new SummaryHandle("IC_prior", null),
                ScmFeedbackFixtures.summary("new body for @alice", "marker"));

        assertThat(outcome.kind()).isEqualTo(CopyUpdateKind.EDITED);
        assertNotNull(outcome.externalRef());
        assertThat(outcome.externalRef()).isEqualTo("IC_edited");
        assertThat(outcome.externalUrl()).isEqualTo("https://github.com/owner/repo/pull/42#issuecomment-987654");
        verify(spec).variable("id", "IC_prior");
        // An edit that adds a name notifies that person, so the edited body mentions no one either.
        String expectedBody = ScmFeedbackFixtures.formatter()
                .footer(target.item())
                .summary(ScmFeedbackFixtures.summary("new body for @alice", "marker"));
        verify(spec).variable("body", expectedBody);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void updateSummary_reviewSummary_editsTheReviewBodyInPlace(boolean command) {
        FeedbackTarget target = ScmFeedbackFixtures.target(
                new IntegrationRef(IntegrationKind.GITHUB, 1L, null, 1L), "owner/repo#42", null);
        when(gitHubProvider.isRateLimitCritical(1L)).thenReturn(false);

        HttpGraphQlClient client = mock(HttpGraphQlClient.class);
        GraphQlClient.RequestSpec spec = mock(GraphQlClient.RequestSpec.class);
        when(gitHubProvider.forWrites(eq(1L), any())).thenReturn(client);
        when(client.documentName("UpdateFeedbackReview")).thenReturn(spec);
        when(spec.variable(any(), any())).thenReturn(spec);
        ClientGraphQlResponse response =
                mockGraphQlResponse("updatePullRequestReview.pullRequestReview.id", "PRR_prior");
        when(spec.execute()).thenReturn(Mono.just(response));

        var reply = command ? new FeedbackTarget(target.item(), target.integration(), target.version(), 87L) : target;
        var summary = ScmFeedbackFixtures.summary("corrected", "marker");
        var outcome = channel.updateSummary(reply, new SummaryHandle("PRR_prior", null), summary);

        String link = command
                ? "In reply to [the review request](https://github.com/owner/repo/pull/42#issuecomment-87)\n\n"
                : "";
        String expectedBody =
                link + ScmFeedbackFixtures.formatter().footer(target.item()).summary(summary);
        verify(spec).variable("body", expectedBody);

        assertThat(outcome.kind()).isEqualTo(CopyUpdateKind.EDITED);
        assertThat(outcome.externalRef()).isEqualTo("PRR_prior");
        verify(client, never()).documentName("UpdateIssueComment");
    }

    @Test
    void updateSummary_blankExternalId_throws() {
        FeedbackTarget target = ScmFeedbackFixtures.target(
                new IntegrationRef(IntegrationKind.GITHUB, 1L, null, 1L), "owner/repo#42", null);
        assertThatThrownBy(() -> channel.updateSummary(
                        target, new SummaryHandle("  ", null), ScmFeedbackFixtures.summary("body", "marker")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Summary reference is blank");
    }

    @Test
    void updateSummary_rateLimitCritical_isTransient_notRepost() {
        FeedbackTarget target = ScmFeedbackFixtures.target(
                new IntegrationRef(IntegrationKind.GITHUB, 1L, null, 1L), "owner/repo#42", null);
        when(gitHubProvider.isRateLimitCritical(1L)).thenReturn(true);

        var outcome = channel.updateSummary(
                target, new SummaryHandle("IC_prior", null), ScmFeedbackFixtures.summary("body", "marker"));

        assertThat(outcome.kind()).isEqualTo(CopyUpdateKind.TRANSIENT);
    }

    @Test
    void updateSummary_deletedComment_isGone_soCallerReposts() {
        FeedbackTarget target = ScmFeedbackFixtures.target(
                new IntegrationRef(IntegrationKind.GITHUB, 1L, null, 1L), "owner/repo#42", null);
        when(gitHubProvider.isRateLimitCritical(1L)).thenReturn(false);

        HttpGraphQlClient client = mock(HttpGraphQlClient.class);
        GraphQlClient.RequestSpec spec = mock(GraphQlClient.RequestSpec.class);
        when(gitHubProvider.forWrites(eq(1L), any())).thenReturn(client);
        when(client.documentName(any())).thenReturn(spec);
        when(spec.variable(any(), any())).thenReturn(spec);

        ClientGraphQlResponse errorResponse = mock(ClientGraphQlResponse.class);
        ResponseError err = mock(ResponseError.class);
        when(err.getMessage()).thenReturn("Could not resolve to a node with the global id of 'IC_prior'");
        when(errorResponse.getErrors()).thenReturn(List.of(err));
        when(spec.execute()).thenReturn(Mono.just(errorResponse));

        var outcome = channel.updateSummary(
                target, new SummaryHandle("IC_prior", null), ScmFeedbackFixtures.summary("body", "marker"));

        assertThat(outcome.kind()).isEqualTo(CopyUpdateKind.GONE);
    }

    @Test
    void parseIssueSubjectExternalId_rejectsSubjectWithoutNumber() {
        assertThatThrownBy(() -> GitHubSummaryWriter.parseIssueSubjectExternalId("owner/issues/x"))
                .isInstanceOf(FeedbackDeliveryException.class)
                .hasMessageContaining("Invalid GitHub issue subjectExternalId");
    }

    @SuppressWarnings("unchecked")
    private ClientGraphQlResponse mockGraphQlResponse(String fieldPath, @Nullable String value) {
        ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);
        ClientResponseField field = mock(ClientResponseField.class);
        when(response.field(fieldPath)).thenReturn(field);
        when(field.getValue()).thenReturn(value);
        ClientResponseField urlField = mock(ClientResponseField.class);
        lenient().when(response.field(fieldPath.replace(".id", ".url"))).thenReturn(urlField);
        lenient().when(urlField.getValue()).thenReturn("https://github.com/owner/repo/pull/42#issuecomment-987654");
        lenient().when(response.getErrors()).thenReturn(List.of());
        return response;
    }

    @Test
    void blankNativeSummaryIdCannotAcknowledgeDelivery() {
        assertThatThrownBy(() -> new SummaryHandle(" ", null)).isInstanceOf(IllegalArgumentException.class);
    }
}
