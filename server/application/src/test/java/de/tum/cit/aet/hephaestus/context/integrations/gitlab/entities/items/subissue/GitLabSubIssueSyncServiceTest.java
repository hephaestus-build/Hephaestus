package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.subissue;

import static de.tum.cit.aet.hephaestus.context.entities.items.scm.GraphQlResponseStubValidator.Vendor.GITLAB;
import static de.tum.cit.aet.hephaestus.context.entities.items.scm.GraphQlResponseStubValidator.assertVendorCouldReturn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository.Related;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmWorkItemIndex;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler.HandleResult;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import reactor.core.publisher.Mono;

@Tag("unit")
class GitLabSubIssueSyncServiceTest extends BaseUnitTest {
    @Mock
    private ScmWorkItemIndex index;

    private final GitLabProjectAdmission projectAdmission = mock(GitLabProjectAdmission.class);

    private static final long SCOPE_ID = 1L;
    private static final long REPO_ID = 500L;
    private static final int CHILD_IID = 5;
    private static final int PARENT_IID = 10;

    @Mock
    private GitLabIssueRepository issueRepository;

    @Mock
    private ProjectRepository repositoryRepository;

    @Mock
    private GitLabGraphQlClientProvider graphQlClientProvider;

    @Mock
    private GitLabGraphQlResponseHandler responseHandler;

    private GitLabSubIssueSyncService service;
    private final List<@Nullable String> requestedCursors = new ArrayList<>();

    @BeforeEach
    void setUp() {
        lenient()
                .when(responseHandler.handle(any(), anyString(), any()))
                .thenReturn(new HandleResult(HandleResult.Action.CONTINUE, null));
        service = new GitLabSubIssueSyncService(
                issueRepository,
                repositoryRepository,
                graphQlClientProvider,
                responseHandler,
                projectAdmission,
                index,
                mock(ApplicationEventPublisher.class));
    }

    @Test
    void shouldKeepParentWhenGitLabReportsTheSameLink() {
        Project repository = project();
        GitLabAdmissionTestFixtures.permit(projectAdmission, SCOPE_ID, repository, 7L);

        GitLabIssue parentIssue = issue(PARENT_IID * 100L, PARENT_IID);
        GitLabIssue childIssue = issue(CHILD_IID * 100L, CHILD_IID);
        var parent = new Related(parentIssue.getId(), REPO_ID);
        when(index.parent(SCOPE_ID, REPO_ID, childIssue.getId(), null, parent, null))
                .thenReturn(new ScmWorkItemIndex.ParentChange(false, parentIssue.getId()));
        when(index.parent(SCOPE_ID, REPO_ID, parentIssue.getId(), null, null, null))
                .thenReturn(new ScmWorkItemIndex.ParentChange(false, null));

        when(issueRepository.findLive(REPO_ID)).thenReturn(List.of(childIssue, parentIssue));

        // GitLab reports issue #5's parent as issue #10 (unchanged), via the WorkItem hierarchy widget.
        mockWorkItemResponse(workItemNode(CHILD_IID, PARENT_IID, "acme/widgets"));

        SyncResult result = service.syncSubIssuesForRepository(SCOPE_ID, repository);

        assertThat(result).isEqualTo(SyncResult.completed(0));
        assertThat(requestedCursors).singleElement().isNull();
        verify(index).parent(SCOPE_ID, REPO_ID, childIssue.getId(), null, parent, null);
        // The relationship was unchanged and clearStaleParents cleared nothing, so nothing was written.
        verify(issueRepository, never()).saveAndFlush(any());
        verify(issueRepository, never()).findByProject_IdAndIidAndDeletedAtIsNull(anyLong(), any(Integer.class));
    }

    @Test
    void shouldPreserveStoredParentWithoutCleanupWhenHandlerAbortsFirstPage() {
        var repository = project();
        GitLabAdmissionTestFixtures.permit(projectAdmission, SCOPE_ID, repository, 7L);
        var parentIssue = issue(PARENT_IID * 100L, PARENT_IID);
        var childIssue = issue(CHILD_IID * 100L, CHILD_IID);
        when(issueRepository.findLive(REPO_ID)).thenReturn(List.of(childIssue, parentIssue));

        mockSequentialResponses(mock(ClientGraphQlResponse.class));
        when(responseHandler.handle(any(), anyString(), any()))
                .thenReturn(new HandleResult(HandleResult.Action.ABORT, null));

        var result = service.syncSubIssuesForRepository(SCOPE_ID, repository);

        verifyNoInteractions(index);
        assertThat(result).isEqualTo(SyncResult.abortedError(0));
        assertThat(requestedCursors).singleElement().isNull();
    }

    private static GitLabIssue issue(long id, int number) {
        GitLabIssue issue = new GitLabIssue();
        issue.setId(id);
        issue.setIid(number);
        issue.setProject(project());
        issue.setTitle("Issue " + number);
        issue.setState(GitLabIssue.State.OPENED);
        return issue;
    }

    /**
     * A GraphQL WorkItem node for {@code iid} whose HIERARCHY widget points at {@code parentIid}.
     *
     * <p>{@code WorkItem.iid} is {@code String!} in the checked-in schema, so GitLab sends {@code "42"} and never
     * {@code 42}. Stubbing it as a number would exercise only the {@code Number} branch of the production
     * extractor — the branch GitLab can never trigger.
     */
    private static Map<String, Object> workItemNode(int iid, int parentIid, String parentNamespace) {
        Map<String, Object> parent =
                Map.of("iid", String.valueOf(parentIid), "namespace", Map.of("fullPath", parentNamespace));
        Map<String, Object> hierarchyWidget = Map.of("type", "HIERARCHY", "hasParent", true, "parent", parent);
        return Map.of("iid", String.valueOf(iid), "widgets", List.of(hierarchyWidget));
    }

    @SafeVarargs
    private void mockWorkItemResponse(Map<String, Object>... nodes) {
        mockSequentialResponses(mockWorkItemPage(new GitLabPageInfo(false, null), nodes));
    }

    private void mockSequentialResponses(ClientGraphQlResponse first, ClientGraphQlResponse... rest) {
        HttpGraphQlClient client = mock(HttpGraphQlClient.class);
        when(graphQlClientProvider.forScope(anyLong(), any())).thenReturn(client);

        GraphQlClient.RequestSpec requestSpec = mock(GraphQlClient.RequestSpec.class);
        when(client.documentName(anyString())).thenReturn(requestSpec);
        when(requestSpec.variable(anyString(), any())).thenAnswer(invocation -> {
            if ("after".equals(invocation.getArgument(0))) {
                requestedCursors.add(invocation.getArgument(1));
            }
            return requestSpec;
        });

        var stubbing = when(requestSpec.execute()).thenReturn(Mono.just(first));
        for (ClientGraphQlResponse response : rest) {
            stubbing = stubbing.thenReturn(Mono.just(response));
        }
    }

    @SafeVarargs
    private ClientGraphQlResponse mockWorkItemPage(GitLabPageInfo pageInfo, Map<String, Object>... nodes) {
        List<Map<String, Object>> nodeList = new ArrayList<>(nodes.length);
        for (Map<String, Object> node : nodes) {
            nodeList.add(node);
        }
        assertVendorCouldReturn(GITLAB, "GetProjectWorkItemHierarchy", "project.workItems.nodes", nodeList);

        ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);
        // A RETRY can leave a later page unread; unused page fields must not mask behavior assertions.
        lenient().when(response.getErrors()).thenReturn(List.of());
        lenient()
                .when(responseHandler.isWholePage(response, "project.workItems"))
                .thenReturn(true);

        ClientResponseField nodesField = mock(ClientResponseField.class);
        lenient().doReturn(nodeList).when(nodesField).getValue();
        lenient().when(response.field("project.workItems.nodes")).thenReturn(nodesField);

        ClientResponseField pageInfoField = mock(ClientResponseField.class);
        lenient().doReturn(pageInfo).when(pageInfoField).toEntity(GitLabPageInfo.class);
        lenient().when(response.field("project.workItems.pageInfo")).thenReturn(pageInfoField);
        return response;
    }

    private static Project project() {
        Project project = new Project();
        project.setId(REPO_ID);
        project.setNativeId(42L);
        project.setPathWithNamespace("acme/widgets");
        project.setServerId(7L);
        return project;
    }
}
