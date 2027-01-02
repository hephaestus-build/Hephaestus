package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.dto.GitLabIssueEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectVisibility;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.dto.GitLabMergeRequestEventDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class GitLabReplayStateIntegrationTest extends BaseIntegrationTest {
    private static final Instant REPLAY_VERSION = Instant.parse("2026-01-31T18:03:35Z");

    @Autowired
    private GitLabIssueProcessor issues;

    @Autowired
    private GitLabMergeRequestProcessor mergeRequests;

    @Autowired
    private MergeRequestRepository stored;

    @Autowired
    private GitLabIssueRepository issueRepository;

    @Autowired
    private ProjectRepository projects;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private SharedEventRecorder eventListener;

    private Project repository;
    private Workspace workspace;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        eventListener.clear();
        IdentityProvider provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.lrz.de")
                .orElseGet(() ->
                        providers.save(new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.lrz.de")));
        repository = new Project();
        repository.setNativeId(246765L);
        repository.setName("demo-repository");
        repository.setPathWithNamespace("hephaestustest/demo-repository");
        repository.setWebUrl("https://gitlab.lrz.de/hephaestustest/demo-repository");
        repository.setVisibility(ProjectVisibility.PUBLIC);
        repository.setServerId(Objects.requireNonNull(provider.getId()));
        repository = projects.save(repository);
        workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("gitlab-replay"));
    }

    @ParameterizedTest
    @CsvSource({"update,0", "update,60", "close,0", "close,60", "reopen,0", "reopen,60"})
    void shouldKeepNewerIssueWhenWebhookIsReplayed(String action, long secondsNewer) throws Exception {
        GitLabIssueEventDTO replay;
        try (var input = new ClassPathResource("integrations/gitlab/issue.update.json").getInputStream()) {
            ObjectNode root = (ObjectNode) mapper.readTree(input);
            root.withObject("object_attributes").put("updated_at", REPLAY_VERSION.toString());
            replay = mapper.treeToValue(root, GitLabIssueEventDTO.class);
        }
        var attrs = Objects.requireNonNull(replay.objectAttributes());
        GitLabIssue stored =
                issue(Objects.requireNonNull(attrs.id()), Objects.requireNonNull(attrs.iid()), secondsNewer);

        if (action.equals("close")) {
            stored.setState(GitLabIssue.State.CLOSED);
            stored = issueRepository.saveAndFlush(stored);
        }
        var context = ProcessingContext.forWebhook(workspace.getId(), repository, action);
        switch (action) {
            case "update" -> issues.processUpdated(replay, context);
            case "close" -> issues.processClosed(replay, context);
            case "reopen" -> issues.processReopened(replay, context);
            default -> throw new IllegalArgumentException(action);
        }

        assertStored(stored, secondsNewer);
        assertThat(eventListener.inRepository(ScmDomainEvent.IssueUpdated.class, repository.getId()))
                .isEmpty();
        assertThat(eventListener.inRepository(ScmDomainEvent.IssueClosed.class, repository.getId()))
                .isEmpty();
        assertThat(eventListener.inRepository(ScmDomainEvent.IssueReopened.class, repository.getId()))
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 60})
    void shouldKeepNewerIssueWhenSyncPageIsReplayed(long secondsNewer) {
        GitLabIssue stored = issue(422296L, 5, secondsNewer);
        var replay = new GitLabIssueProcessor.SyncIssueData(
                "gid://gitlab/Issue/422296",
                "5",
                "Old title",
                "Old body",
                "opened",
                false,
                "https://gitlab.lrz.de/hephaestustest/demo-repository/-/issues/5",
                null,
                REPLAY_VERSION.toString(),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                0,
                null,
                null,
                null,
                null,
                null);

        issues.processFromSync(
                replay,
                ProcessingContext.forSync(workspace.getId(), repository)
                        .withObservedAt(REPLAY_VERSION.minusSeconds(1)));

        assertStored(stored, secondsNewer);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 60})
    void shouldKeepNewerMergeRequestWhenWebhookIsReplayed(long secondsNewer) throws Exception {
        GitLabMergeRequestEventDTO replay;
        try (var input = new ClassPathResource("integrations/gitlab/merge_request.update.json").getInputStream()) {
            ObjectNode root = (ObjectNode) mapper.readTree(input);
            root.withObject("object_attributes").put("updated_at", REPLAY_VERSION.toString());
            replay = mapper.treeToValue(root, GitLabMergeRequestEventDTO.class);
        }
        var attrs = Objects.requireNonNull(replay.objectAttributes());
        MergeRequest change = new MergeRequest();
        change.setNativeId(Objects.requireNonNull(attrs.id()));
        change.setIid(Objects.requireNonNull(attrs.iid()));
        change.setTitle("Newer title");
        change.setDescription("Newer body");
        change.setState(MergeRequest.State.OPENED);
        change.setWebUrl(repository.getWebUrl() + "/-/merge_requests/" + attrs.iid());
        change.setProject(repository);
        change.setServerId(repository.getServerId());
        change.setUpdatedAt(REPLAY_VERSION.plusSeconds(secondsNewer));
        change = stored.saveAndFlush(change);

        mergeRequests.process(replay, ProcessingContext.forWebhook(workspace.getId(), repository, "update"));

        MergeRequest actual = stored.findById(change.getId()).orElseThrow();
        assertThat(actual.getTitle()).isEqualTo("Newer title");
        assertThat(actual.getDescription()).isEqualTo("Newer body");
        assertThat(actual.getUpdatedAt()).isEqualTo(REPLAY_VERSION.plusSeconds(secondsNewer));
    }

    @ParameterizedTest
    @CsvSource({"-1,false", "0,false", "1,true"})
    void shouldRefreshATiedIssueOnlyWhenTheAuthoritativeReadBeganAfterTheStoredWrite(
            long nanosAfterWrite, boolean accepted) {
        GitLabIssue stored = issue(422296L, 5, 0);
        Instant writtenAt = Objects.requireNonNull(stored.getLastSyncAt());
        var currentProviderState = new GitLabIssueProcessor.SyncIssueData(
                "gid://gitlab/Issue/422296",
                "5",
                "Current title",
                "Current body",
                "opened",
                false,
                stored.getWebUrl(),
                null,
                REPLAY_VERSION.toString(),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                0,
                null,
                null,
                null,
                null,
                null);

        issues.processFromSync(
                currentProviderState,
                ProcessingContext.forSync(workspace.getId(), repository)
                        .withObservedAt(writtenAt.plusNanos(nanosAfterWrite)));

        GitLabIssue actual = issueRepository.findById(stored.getId()).orElseThrow();
        assertThat(actual.getTitle()).isEqualTo(accepted ? "Current title" : "Newer title");
    }

    private GitLabIssue issue(long nativeId, int number, long secondsNewer) {
        GitLabIssue stored = new GitLabIssue();
        stored.setNativeId(nativeId);
        stored.setIid(number);
        stored.setTitle("Newer title");
        stored.setDescription("Newer body");
        stored.setState(GitLabIssue.State.OPENED);
        stored.setWebUrl(repository.getWebUrl() + "/-/issues/" + number);
        stored.setProject(repository);
        stored.setServerId(repository.getServerId());
        stored.setUpdatedAt(REPLAY_VERSION.plusSeconds(secondsNewer));
        stored.setLastSyncAt(REPLAY_VERSION.plusSeconds(120));
        return issueRepository.saveAndFlush(stored);
    }

    private void assertStored(GitLabIssue stored, long secondsNewer) {
        GitLabIssue actual = issueRepository.findById(stored.getId()).orElseThrow();
        assertThat(actual.getTitle()).isEqualTo("Newer title");
        assertThat(actual.getDescription()).isEqualTo("Newer body");
        assertThat(actual.getUpdatedAt()).isEqualTo(REPLAY_VERSION.plusSeconds(secondsNewer));
    }
}
