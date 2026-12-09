package de.tum.cit.aet.hephaestus.integration.scm.gitlab.feedback;

import static de.tum.cit.aet.hephaestus.integration.scm.GraphQlResponseStubValidator.Vendor.GITLAB;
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

import de.tum.cit.aet.hephaestus.integration.core.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.integration.core.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.integration.core.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.integration.core.spi.FeedbackTarget;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.SummaryHandle;
import de.tum.cit.aet.hephaestus.integration.scm.feedback.ScmFeedbackFixtures;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.graphql.ResponseError;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import reactor.core.publisher.Mono;

class GitLabSummaryWriterTest extends BaseUnitTest {

    @Mock
    private GitLabGraphQlClientProvider gitLabProvider;

    @Mock
    private OutboundEgressGuard egressGuard;

    private GitLabSummaryWriter channel;

    @BeforeEach
    void setUp() {
        channel = new GitLabSummaryWriter(
                gitLabProvider,
                egressGuard,
                ScmFeedbackFixtures.resolver(),
                ScmFeedbackFixtures.formatter());
    }

    @Test
    void shouldBlockUpdateMutationWhenSilentModeIsEngaged() {
        doThrow(new OutboundEgressSuppressedException("test"))
                .when(egressGuard)
                .requireDeliveryAllowed("gitlab.update-summary");

        assertThatThrownBy(() -> channel.updateSummary(
                        gitlabTarget(),
                        new SummaryHandle("gid://gitlab/Note/789", null),
                        ScmFeedbackFixtures.summary("body", "marker")))
                .isInstanceOf(OutboundEgressSuppressedException.class);
        verify(gitLabProvider, never()).forScope(anyLong());
    }

    @Test
    void updateSummaryEscapesSlashCommandsAndMentions() {
        FeedbackTarget target = gitlabTarget();
        when(gitLabProvider.isRateLimitCritical(1L)).thenReturn(false);

        HttpGraphQlClient client = mock(HttpGraphQlClient.class);
        GraphQlClient.RequestSpec spec = mock(GraphQlClient.RequestSpec.class);
        when(gitLabProvider.forScope(1L)).thenReturn(client);
        when(client.documentName(any())).thenReturn(spec);
        when(spec.variable(any(), any())).thenReturn(spec);

        ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);
        ClientResponseField idField = mock(ClientResponseField.class);
        when(response.field("updateNote.note.id")).thenReturn(idField);
        ClientResponseField urlField = mock(ClientResponseField.class);
        lenient().when(response.field("updateNote.note.url")).thenReturn(urlField);
        lenient()
                .when(urlField.getValue())
                .thenReturn("https://gitlab.example.com/group/project/-/merge_requests/42#note_987654");
        when(idField.getValue()).thenReturn("gid://gitlab/Note/1");
        ClientResponseField errorsField = mock(ClientResponseField.class);
        lenient().when(response.field("updateNote.errors")).thenReturn(errorsField);
        lenient().when(errorsField.getValue()).thenReturn(List.of());
        when(response.getErrors()).thenReturn(List.of());
        when(spec.execute()).thenReturn(Mono.just(response));

        channel.updateSummary(
                target,
                new SummaryHandle("gid://gitlab/Note/1", null),
                ScmFeedbackFixtures.summary("/merge now\nrest for @group/sub", "marker"));

        ArgumentCaptor<Object> bodyCaptor = ArgumentCaptor.forClass(Object.class);
        verify(spec).variable(eq("body"), bodyCaptor.capture());
        // GitLab notifies a name added in an edit, so an edited summary mentions no one either.
        assertThat(bodyCaptor.getValue().toString()).contains("\\/merge now").contains("rest for `@group/sub`");
    }

    @Test
    void updateSummaryEditsNoteInPlace() {
        FeedbackTarget target = gitlabTarget();
        when(gitLabProvider.isRateLimitCritical(1L)).thenReturn(false);

        HttpGraphQlClient client = mock(HttpGraphQlClient.class);
        GraphQlClient.RequestSpec spec = mock(GraphQlClient.RequestSpec.class);
        when(gitLabProvider.forScope(1L)).thenReturn(client);
        when(client.documentName(any())).thenReturn(spec);
        when(spec.variable(any(), any())).thenReturn(spec);

        ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);
        ClientResponseField idField = mock(ClientResponseField.class);
        when(response.field("updateNote.note.id")).thenReturn(idField);
        ClientResponseField urlField = mock(ClientResponseField.class);
        lenient().when(response.field("updateNote.note.url")).thenReturn(urlField);
        lenient()
                .when(urlField.getValue())
                .thenReturn("https://gitlab.example.com/group/project/-/merge_requests/42#note_987654");
        when(idField.getValue()).thenReturn("gid://gitlab/Note/789");
        ClientResponseField errorsField = mock(ClientResponseField.class);
        lenient().when(response.field("updateNote.errors")).thenReturn(errorsField);
        lenient().when(errorsField.getValue()).thenReturn(List.of());
        when(response.getErrors()).thenReturn(List.of());
        when(spec.execute()).thenReturn(Mono.just(response));

        CopyUpdateReceipt outcome = channel.updateSummary(
                target,
                new SummaryHandle("gid://gitlab/Note/789", null),
                ScmFeedbackFixtures.summary("updated body", "marker"));

        assertThat(outcome.kind()).isEqualTo(CopyUpdateKind.EDITED);
        assertNotNull(outcome.externalRef());
        assertThat(outcome.externalRef()).isEqualTo("gid://gitlab/Note/789");
        assertThat(outcome.externalUrl())
                .isEqualTo("https://gitlab.example.com/group/project/-/merge_requests/42#note_987654");
        verify(spec).variable(eq("id"), eq("gid://gitlab/Note/789"));
        String expectedBody = ScmFeedbackFixtures.formatter()
                .footer(target.item())
                .summary(ScmFeedbackFixtures.summary("updated body", "marker"));
        verify(spec).variable(eq("body"), eq(expectedBody));
    }

    @Test
    void updateSummaryReturnsGoneOnNotFoundError() {
        FeedbackTarget target = gitlabTarget();
        when(gitLabProvider.isRateLimitCritical(1L)).thenReturn(false);
        stubMutationErrors(List.of("note not found"));

        CopyUpdateReceipt outcome = channel.updateSummary(
                target,
                new SummaryHandle("gid://gitlab/Note/gone", null),
                ScmFeedbackFixtures.summary("body", "marker"));

        assertThat(outcome.kind()).isEqualTo(CopyUpdateKind.GONE);
    }

    @Test
    void updateSummaryReturnsTransientOnGenericError() {
        FeedbackTarget target = gitlabTarget();
        when(gitLabProvider.isRateLimitCritical(1L)).thenReturn(false);
        stubMutationErrors(List.of("something went wrong"));

        CopyUpdateReceipt outcome = channel.updateSummary(
                target, new SummaryHandle("gid://gitlab/Note/1", null), ScmFeedbackFixtures.summary("body", "marker"));

        assertThat(outcome.kind()).isEqualTo(CopyUpdateKind.TRANSIENT);
    }

    @Test
    void updateSummaryReturnsTransientOnRateLimitCritical() {
        FeedbackTarget target = gitlabTarget();
        when(gitLabProvider.isRateLimitCritical(1L)).thenReturn(true);

        CopyUpdateReceipt outcome = channel.updateSummary(
                target, new SummaryHandle("gid://gitlab/Note/1", null), ScmFeedbackFixtures.summary("body", "marker"));

        assertThat(outcome.kind()).isEqualTo(CopyUpdateKind.TRANSIENT);
    }

    @Test
    void updateSummaryThrowsOnBlankExternalId() {
        FeedbackTarget target = gitlabTarget();
        assertThatThrownBy(() -> channel.updateSummary(
                        target, new SummaryHandle("  ", null), ScmFeedbackFixtures.summary("body", "marker")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Summary reference is blank");
    }

    private void stubMutationErrors(List<String> errors) {
        HttpGraphQlClient client = mock(HttpGraphQlClient.class);
        GraphQlClient.RequestSpec spec = mock(GraphQlClient.RequestSpec.class);
        when(gitLabProvider.forScope(1L)).thenReturn(client);
        when(client.documentName(any())).thenReturn(spec);
        when(spec.variable(any(), any())).thenReturn(spec);
        ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);
        when(response.getErrors()).thenReturn(List.of());
        ClientResponseField errorsField = mock(ClientResponseField.class);
        when(response.field("updateNote.errors")).thenReturn(errorsField);
        when(errorsField.getValue()).thenReturn(errors);
        when(spec.execute()).thenReturn(Mono.just(response));
    }

    // GitLab reports deleted notes as top-level GraphQL errors, without an updateNote payload.
    @Test
    void updateSummaryReturnsGoneOnTopLevelNotFoundError() {
        FeedbackTarget target = gitlabTarget();
        when(gitLabProvider.isRateLimitCritical(1L)).thenReturn(false);

        HttpGraphQlClient client = mock(HttpGraphQlClient.class);
        GraphQlClient.RequestSpec spec = mock(GraphQlClient.RequestSpec.class);
        when(gitLabProvider.forScope(1L)).thenReturn(client);
        when(client.documentName(any())).thenReturn(spec);
        when(spec.variable(any(), any())).thenReturn(spec);

        ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);
        ResponseError notFound = mock(ResponseError.class);
        when(notFound.getMessage())
                .thenReturn("The resource that you are attempting to access does not exist or you don't"
                        + " have permission to perform this action");
        when(response.getErrors()).thenReturn(List.of(notFound));
        when(spec.execute()).thenReturn(Mono.just(response));

        CopyUpdateReceipt outcome = channel.updateSummary(
                target,
                new SummaryHandle("gid://gitlab/Note/4825166", null),
                ScmFeedbackFixtures.summary("body", "marker"));

        assertThat(outcome.kind()).isEqualTo(CopyUpdateKind.GONE);
    }

    private static final FeedbackTarget MR_TARGET =
            ScmFeedbackFixtures.target(new IntegrationRef(IntegrationKind.GITLAB, 1L, null), "group/project!42", null);

    @Test
    void blankNativeSummaryIdCannotAcknowledgeDelivery() {
        assertThatThrownBy(() -> new SummaryHandle(" ", null)).isInstanceOf(IllegalArgumentException.class);
    }

    private static FeedbackTarget gitlabTarget() {
        return MR_TARGET;
    }
}
