package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue;

import static de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt.handle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabWebhookContextResolver;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookLabel;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookUser;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.dto.GitLabIssueEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

@Tag("unit")
class GitLabIssueEventHandlerTest extends BaseUnitTest {

    private static final String PROJECT_PATH = "hephaestustest/demo-repository";

    @Mock
    private GitLabIssueProcessor issueProcessor;

    @Mock
    private GitLabWebhookContextResolver contextResolver;

    private GitLabIssueEventHandler handler;

    @BeforeEach
    void setUp() {
        handler = new GitLabIssueEventHandler(issueProcessor, contextResolver);

        lenient()
                .when(contextResolver.contextFor(eq(PROJECT_PATH), any(), any()))
                .thenReturn(Optional.of(ProcessingContext.forWebhook(1L, setupRepository(), "open")));
    }

    @Test
    void shouldReturnIssueWhenAskedForEventName() {
        assertThat(handler.eventName()).isEqualTo("issue");
    }

    @Nested
    class ActionRouting {

        @Test
        void shouldRouteToProcessWhenOpenAction() {
            GitLabIssueEventDTO event = createEvent("open", "opened", false);
            setupRepository();

            handle(handler, event);

            verify(issueProcessor).process(eq(event), any(ProcessingContext.class));
            verify(issueProcessor, never()).processClosed(any(), any());
            verify(issueProcessor, never()).processReopened(any(), any());
        }

        @Test
        void shouldRouteToProcessUpdatedWhenUpdateAction() {
            // GitLab has no native "labeled" action — a label add arrives as action=update with a
            // changes.labels diff. UPDATE therefore routes to processUpdated, not the plain process() path.
            GitLabIssueEventDTO event = createEvent("update", "closed", false);
            setupRepository();

            handle(handler, event);

            verify(issueProcessor).processUpdated(eq(event), any(ProcessingContext.class));
            verify(issueProcessor, never()).process(any(), any());
        }

        @Test
        void shouldRouteToProcessClosedWhenCloseAction() {
            GitLabIssueEventDTO event = createEvent("close", "closed", false);
            setupRepository();

            handle(handler, event);

            verify(issueProcessor).processClosed(eq(event), any(ProcessingContext.class));
            verify(issueProcessor, never()).process(any(), any());
        }

        @Test
        void shouldRouteToProcessReopenedWhenReopenAction() {
            GitLabIssueEventDTO event = createEvent("reopen", "opened", false);
            setupRepository();

            handle(handler, event);

            verify(issueProcessor).processReopened(eq(event), any(ProcessingContext.class));
            verify(issueProcessor, never()).process(any(), any());
        }

        @Test
        void shouldSkipProcessingWhenUnknownAction() {
            GitLabIssueEventDTO event = createEvent("unknown_action", "opened", false);
            setupRepository();

            handle(handler, event);

            verify(issueProcessor, never()).process(any(), any());
            verify(issueProcessor, never()).processClosed(any(), any());
            verify(issueProcessor, never()).processReopened(any(), any());
        }

        @Test
        void shouldSkipProcessingWhenNullAction() {
            // A genuinely malformed payload omits object_attributes.action entirely (null), not a
            // bogus
            // string. actionType() guards null → UNKNOWN → the default/skip branch, so no processor
            // runs.
            var attrs = new GitLabIssueEventDTO.ObjectAttributes(
                    422296L,
                    5,
                    "Title",
                    "desc",
                    "opened",
                    null,
                    false,
                    90001L,
                    null,
                    null,
                    "2026-01-31 19:03:35 +0100",
                    "2026-01-31 19:03:35 +0100",
                    null,
                    null,
                    null,
                    "https://gitlab.lrz.de/hephaestustest/demo-repository/-/issues/5");
            GitLabIssueEventDTO event = new GitLabIssueEventDTO(
                    "issue",
                    "issue",
                    createUser(),
                    createProject(),
                    attrs,
                    List.of(new GitLabWebhookLabel(85907L, "enhancement", "#a2eeef")),
                    null,
                    null);

            handle(handler, event);

            verify(issueProcessor, never()).process(any(), any());
            verify(issueProcessor, never()).processUpdated(any(), any());
            verify(issueProcessor, never()).processClosed(any(), any());
            verify(issueProcessor, never()).processReopened(any(), any());
        }
    }

    @Nested
    class ConfidentialIssues {

        @Test
        void shouldPurgeSnapshotInsteadOfProcessingWhenConfidentialIssue() {
            GitLabIssueEventDTO event = createEvent("update", "opened", true);

            handle(handler, event);

            verify(issueProcessor).purgeConfidential(eq(event), any(ProcessingContext.class));
            verify(issueProcessor, never()).process(any(), any());
            verify(issueProcessor, never()).processUpdated(any(), any());
        }

        @Test
        void shouldPurgeSnapshotWhenConfidentialIssueEventType() {
            var attrs = new GitLabIssueEventDTO.ObjectAttributes(
                    422297L,
                    6,
                    "Security issue",
                    "desc",
                    "opened",
                    "open",
                    true,
                    90001L,
                    null,
                    null,
                    "2026-01-31 19:03:35 +0100",
                    "2026-01-31 19:03:35 +0100",
                    null,
                    null,
                    null,
                    "https://gitlab.lrz.de/hephaestustest/demo-repository/-/issues/6");
            GitLabIssueEventDTO event = new GitLabIssueEventDTO(
                    "issue", "confidential_issue", createUser(), createProject(), attrs, null, null, null);

            handle(handler, event);

            verify(issueProcessor).purgeConfidential(eq(event), any(ProcessingContext.class));
            verify(issueProcessor, never()).process(any(), any());
        }

        @Test
        void shouldNotPurgeWhenConfidentialIssueOnUntrackedRepo() {
            // No context (repo not monitored) → nothing was ever stored → no purge attempt.
            when(contextResolver.contextFor(eq(PROJECT_PATH), any(), any())).thenReturn(Optional.empty());
            GitLabIssueEventDTO event = createEvent("update", "opened", true);

            handle(handler, event);

            verify(issueProcessor, never()).purgeConfidential(any(), any());
            verify(issueProcessor, never()).process(any(), any());
        }
    }

    @Nested
    class PayloadValidation {

        @Test
        void shouldSkipProcessingWhenMissingObjectAttributes() {
            GitLabIssueEventDTO event =
                    new GitLabIssueEventDTO("issue", "issue", createUser(), createProject(), null, null, null, null);

            handle(handler, event);

            verify(issueProcessor, never()).process(any(), any());
        }

        @Test
        void shouldSkipProcessingWhenMissingProject() {
            var attrs = new GitLabIssueEventDTO.ObjectAttributes(
                    422296L,
                    5,
                    "Title",
                    "desc",
                    "opened",
                    "open",
                    false,
                    90001L,
                    null,
                    null,
                    "2026-01-31 19:03:35 +0100",
                    "2026-01-31 19:03:35 +0100",
                    null,
                    null,
                    null,
                    "https://example.com");
            GitLabIssueEventDTO event =
                    new GitLabIssueEventDTO("issue", "issue", createUser(), null, attrs, null, null, null);

            handle(handler, event);

            verify(issueProcessor, never()).process(any(), any());
        }
    }

    @Nested
    class ContextResolution {

        @Test
        void shouldSkipProcessingWhenContextResolverReturnsNull() {
            when(contextResolver.contextFor(eq(PROJECT_PATH), any(), any())).thenReturn(Optional.empty());
            GitLabIssueEventDTO event = createEvent("open", "opened", false);

            handle(handler, event);

            verify(issueProcessor, never()).process(any(), any());
        }
    }

    // Helpers

    private Project setupRepository() {
        Project repo = new Project();
        repo.setId(-246765L);
        repo.setPathWithNamespace(PROJECT_PATH);
        return repo;
    }

    private GitLabIssueEventDTO createEvent(String action, String state, boolean confidential) {
        var attrs = new GitLabIssueEventDTO.ObjectAttributes(
                422296L,
                5,
                "Feature: Add user authentication",
                "Implement OAuth2 authentication flow",
                state,
                action,
                confidential,
                90001L,
                null,
                null,
                "2026-01-31 19:03:35 +0100",
                "2026-01-31 19:03:35 +0100",
                null,
                null,
                null,
                "https://gitlab.lrz.de/hephaestustest/demo-repository/-/issues/5");
        return new GitLabIssueEventDTO(
                "issue",
                confidential ? "confidential_issue" : "issue",
                createUser(),
                createProject(),
                attrs,
                List.of(new GitLabWebhookLabel(85907L, "enhancement", "#a2eeef")),
                null,
                null);
    }

    private GitLabWebhookUser createUser() {
        return new GitLabWebhookUser(
                90001L,
                "ab12cde",
                "Muster, Max (Erika)",
                "https://gitlab.lrz.de/uploads/-/system/user/avatar/90001/avatar.png",
                null);
    }

    private GitLabWebhookProject createProject() {
        return new GitLabWebhookProject(
                246765L, "demo-repository", "https://gitlab.lrz.de/hephaestustest/demo-repository", PROJECT_PATH);
    }
}
