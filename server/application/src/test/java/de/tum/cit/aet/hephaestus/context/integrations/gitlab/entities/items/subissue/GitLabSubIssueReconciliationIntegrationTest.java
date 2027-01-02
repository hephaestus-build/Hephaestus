package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.subissue;

import static de.tum.cit.aet.hephaestus.context.entities.items.scm.GraphQlResponseStubValidator.Vendor.GITLAB;
import static de.tum.cit.aet.hephaestus.context.entities.items.scm.GraphQlResponseStubValidator.assertVendorCouldReturn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.FragmentMergingDocumentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectVisibility;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.sync.scm.ScmWorkItemIndex;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.io.ClassPathResource;
import org.springframework.graphql.client.ClientGraphQlRequest;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClientInterceptor;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

/** Exercises the real hierarchy walk and committed parent links through native GraphQL JSON decoding. */
@Tag("integration")
class GitLabSubIssueReconciliationIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ScmWorkItemIndex index;

    @Autowired
    private GitLabProjectAdmission projectAdmission;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectedProjectRepository monitors;

    private long scopeId;

    private static final String PROJECT = "team/hierarchy";

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ProjectRepository repositories;

    @Autowired
    private GitLabIssueRepository issues;

    @Autowired
    private GitLabGraphQlResponseHandler responseHandler;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ApplicationEventPublisher publisher;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    /** Brings the codecs of the application. */
    @Autowired
    private WebClient.Builder applicationWebClients;

    @Autowired
    private JsonMapper applicationJsonMapper;

    private final Deque<String> answers = new ArrayDeque<>();
    private final List<String> requestedCursors = new ArrayList<>();
    /** Each page's work item nodes as GitLab sent them, before the service converts them. */
    private final List<String> rawNodes = new ArrayList<>();

    private GitLabGraphQlClientProvider clients;

    private Project repository;
    private GitLabIssue parent;
    private GitLabIssue existingChild;
    private GitLabIssue newChild;
    private GitLabIssue unrelatedParent;
    private GitLabIssue unrelatedChild;
    private GitLabSubIssueSyncService service;

    @BeforeEach
    void setUp() {
        var provider = providers.save(new IdentityProvider(
                IdentityProviderType.GITLAB, "https://" + UUID.randomUUID() + ".gitlab.example.test"));
        var workspace = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.gitLabPatWorkspace("team").withSlug("hierarchy-" + UUID.randomUUID()),
                provider.getServerUrl());
        scopeId = workspace.getId();
        repository = repository(provider, 1, PROJECT);
        monitors.saveAndFlush(ConnectedProjectFixtures.connected(scopeId, repository));
        parent = issue(repository, 1, 1, null);
        existingChild = issue(repository, 2, 2, parent);
        newChild = issue(repository, 3, 3, null);
        var unrelatedRepository = repository(provider, 2, "team/unrelated");
        unrelatedParent = issue(unrelatedRepository, 4, 1, null);
        unrelatedChild = issue(unrelatedRepository, 5, 2, unrelatedParent);
        var currentEntityManager = Objects.requireNonNull(entityManager);
        transactions.executeWithoutResult(status -> {
            currentEntityManager.flush();
            currentEntityManager.clear();
        });
        assertThat(parentId(existingChild)).contains(parent.getId());
        assertThat(parentId(newChild)).isEmpty();
        assertUnrelatedLink();

        clients = mock(GitLabGraphQlClientProvider.class);
        when(clients.forScope(eq(scopeId), any())).thenReturn(gitLabClient());
        service = new GitLabSubIssueSyncService(
                issues,
                repositories,
                clients,
                responseHandler,
                projectAdmission,
                index,
                mock(ApplicationEventPublisher.class));
    }

    /** GitLab sends no webhook for a link and gives no date for it, so the sync that finds it is the only occasion. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldOfferTheOldParentForReviewWhenASyncFindsANewOrARemovedLink(boolean removed) {
        parent.setUpdatedAt(Instant.now().minus(Duration.ofDays(30)));
        issues.save(parent);
        service = new GitLabSubIssueSyncService(
                issues, repositories, clients, responseHandler, projectAdmission, index, publisher);
        answers.add(
                page(3, false, null, node(1, null, true), node(2, removed ? null : 1), node(3, removed ? null : 1)));

        sync();

        assertThat(parentId(removed ? existingChild : newChild).isEmpty()).isEqualTo(removed);
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForList(
                                """
                        SELECT e.state FROM review_occasion e JOIN item_event f USING(workspace_id,item_id,id) JOIN item i ON i.workspace_id=e.workspace_id AND i.id=e.item_id
                        JOIN gitlab.issue w ON w.server_id=i.server_id AND CAST(w.native_id AS text)=i.native_id
                        WHERE e.workspace_id=? AND i.kind=? AND w.id=? AND e.name=?
                          AND (e.item_version IS NOT NULL OR f.pending_fence IS NOT NULL)
                        """,
                                String.class,
                                scopeId,
                                "gitlab.work_item",
                                parent.getId(),
                                EventType.NEW_VERSION.wire()))
                .singleElement()
                .isNotEqualTo("EXPIRED");
    }

    @Test
    void shouldKeepReportedProjectParentWhenItsIidCollidesWithALocalIssue() {
        var parentProjectPath = "team/parent-" + UUID.randomUUID();
        var parentRepository =
                repository(providers.findById(repository.getServerId()).orElseThrow(), 3, parentProjectPath);
        monitors.saveAndFlush(ConnectedProjectFixtures.connected(scopeId, parentRepository));
        var reportedParent = issue(parentRepository, 6, 1, null);
        StoredWorkFixtures.parent(scopeId, existingChild.getId(), reportedParent.getId());
        assertThat(parentId(existingChild)).contains(reportedParent.getId());
        answers.add(page(3, false, null, node(1, null, true), node(2, 1, parentProjectPath), node(3, 1)));

        var result = sync();

        assertSoftly(softly -> {
            softly.assertThat(parentId(existingChild)).contains(reportedParent.getId());
            softly.assertThat(parentId(newChild)).contains(parent.getId());
            softly.assertThat(result).isEqualTo(SyncResult.completed(1));
            softly.assertThat(parentId(unrelatedChild)).contains(unrelatedParent.getId());
        });
    }

    @Test
    void shouldPreserveParentAndContinueSiblingsWhenOnlyAnotherProviderHasTheReportedProject() {
        var parentProjectPath = "team/provider-parent-" + UUID.randomUUID();
        var otherProvider = providers.save(new IdentityProvider(
                IdentityProviderType.GITLAB, "https://" + UUID.randomUUID() + ".gitlab.example.test"));
        var foreignRepository = repository(otherProvider, 1, parentProjectPath);
        var foreignParent = issue(foreignRepository, 1, 7, null);
        answers.add(page(3, false, null, node(1, null, true), node(2, 7, parentProjectPath), node(3, 1)));

        var result = sync();

        assertSoftly(softly -> {
            softly.assertThat(parentId(existingChild)).contains(parent.getId());
            softly.assertThat(parentId(newChild)).contains(parent.getId());
            softly.assertThat(parentId(foreignParent)).isEmpty();
            softly.assertThat(result).isEqualTo(SyncResult.abortedError(1));
            softly.assertThat(parentId(unrelatedChild)).contains(unrelatedParent.getId());
        });
    }

    @Test
    void shouldResolveParentUnderCurrentProviderWhenAnotherProviderHasTheSameProjectPathAndIid() {
        var parentProjectPath = "team/shared-parent-" + UUID.randomUUID();
        var parentRepository =
                repository(providers.findById(repository.getServerId()).orElseThrow(), 3, parentProjectPath);
        monitors.saveAndFlush(ConnectedProjectFixtures.connected(scopeId, parentRepository));
        var reportedParent = issue(parentRepository, 6, 7, null);
        var otherProvider = providers.save(new IdentityProvider(
                IdentityProviderType.GITLAB, "https://" + UUID.randomUUID() + ".gitlab.example.test"));
        var foreignRepository = repository(otherProvider, 1, parentProjectPath);
        var foreignParent = issue(foreignRepository, 1, 7, null);
        answers.add(page(3, false, null, node(1, null, true), node(2, 7, parentProjectPath), node(3, 1)));

        var result = sync();

        assertSoftly(softly -> {
            softly.assertThat(parentId(existingChild)).contains(reportedParent.getId());
            softly.assertThat(parentId(newChild)).contains(parent.getId());
            softly.assertThat(parentId(foreignParent)).isEmpty();
            softly.assertThat(result).isEqualTo(SyncResult.completed(2));
            softly.assertThat(parentId(unrelatedChild)).contains(unrelatedParent.getId());
        });
    }

    @Test
    void shouldPreserveUnmirroredParentThenRecoverAndRemoveItWhenExplicitlyAbsent() {
        var parentProjectPath = "team/unmirrored-" + UUID.randomUUID();
        answers.add(page(3, false, null, node(1, null, true), node(2, 1, parentProjectPath), node(3, 1)));

        var incomplete = sync();

        assertThat(parentId(existingChild)).contains(parent.getId());
        assertThat(parentId(newChild)).contains(parent.getId());
        assertThat(incomplete).isEqualTo(SyncResult.abortedError(1));
        assertUnrelatedLink();

        var parentRepository =
                repository(providers.findById(repository.getServerId()).orElseThrow(), 3, parentProjectPath);
        monitors.saveAndFlush(ConnectedProjectFixtures.connected(scopeId, parentRepository));
        var reportedParent = issue(parentRepository, 6, 1, null);
        answers.add(page(3, false, null, node(1, null, true), node(2, 1, parentProjectPath), node(3, 1)));

        var recovered = sync();

        assertThat(parentId(existingChild)).contains(reportedParent.getId());
        assertThat(parentId(newChild)).contains(parent.getId());
        assertThat(recovered).isEqualTo(SyncResult.completed(1));
        assertUnrelatedLink();

        answers.add(page(3, false, null, node(1, null, true), node(2, null), node(3, 1)));

        var removed = sync();

        assertThat(parentId(existingChild)).isEmpty();
        assertThat(parentId(newChild)).contains(parent.getId());
        assertThat(removed).isEqualTo(SyncResult.completed(0));
        assertUnrelatedLink();
    }

    @Test
    void shouldPreserveStoredParentAndAbortWhenProjectIsNull() {
        answers.add("""
                {"data":{"project":null}}
                """);

        var result = sync();
        var storedParent = parentId(existingChild);

        assertSoftly(softly -> {
            softly.assertThat(storedParent)
                    .as("committed parent after an unavailable project")
                    .contains(parent.getId());
            softly.assertThat(result).isEqualTo(SyncResult.abortedError(0));
            softly.assertThat(parentId(unrelatedChild)).contains(unrelatedParent.getId());
        });
    }

    @Test
    void shouldRemoveStoredParentAndCompleteWhenFinalListingIsEmpty() {
        answers.add(page(0, false, null));

        var result = sync();

        assertThat(parentId(existingChild)).isEmpty();
        assertThat(result).isEqualTo(SyncResult.completed(0));
        assertUnrelatedLink();
    }

    @Test
    void shouldRemoveStoredParentWhenCompleteInventoryReportsChildWithoutParent() {
        answers.add(page(4, false, null, node(1, null), """
                {"iid":"2","widgets":[{"type":"DESCRIPTION"},
                 {"type":"HIERARCHY","hasParent":false,"parent":null,"hasChildren":false}]}
                """, node(3, null), """
                {"iid":"99","widgets":null}
                """));

        var result = sync();

        assertThat(parentId(existingChild)).isEmpty();
        assertThat(parentId(newChild)).isEmpty();
        assertThat(result).isEqualTo(SyncResult.completed(0));
        assertUnrelatedLink();
    }

    @ParameterizedTest(name = "{index}: widgets={0}")
    @ValueSource(strings = {"null", "[]", "[{\"type\":\"DESCRIPTION\"}]"})
    void shouldPreserveUnknownParentAndReconcileLaterSiblingsWhenMirroredWorkItemHasNoReadableHierarchy(
            String widgets) {
        var removedChild = issue(repository, 6, 4, parent);
        assertThat(parentId(removedChild)).contains(parent.getId());
        answers.add(page(4, false, null, """
                {"iid":"2","widgets":%s}
                """.formatted(widgets), node(3, 1), node(4, null), node(1, null, true)));

        var result = sync();

        assertSoftly(softly -> {
            softly.assertThat(parentId(existingChild)).contains(parent.getId());
            softly.assertThat(parentId(newChild)).contains(parent.getId());
            softly.assertThat(parentId(removedChild)).isEmpty();
            softly.assertThat(result).isEqualTo(SyncResult.abortedError(1));
            softly.assertThat(parentId(unrelatedChild)).contains(unrelatedParent.getId());
        });
    }

    @Test
    void shouldReconcileLaterSiblingsAndRecoverWhenUnavailableDeclaredParentBecomesReadable() {
        var removedChild = issue(repository, 6, 4, parent);
        assertThat(parentId(removedChild)).contains(parent.getId());
        answers.add(page(4, false, null, """
                {"iid":"2","widgets":[{"type":"HIERARCHY","hasParent":true,
                 "parent":null,"hasChildren":false}]}
                """, node(3, 1), node(4, null), node(1, null, true)));

        var result = sync();

        assertSoftly(softly -> {
            softly.assertThat(parentId(existingChild)).contains(parent.getId());
            softly.assertThat(parentId(newChild)).contains(parent.getId());
            softly.assertThat(parentId(removedChild)).isEmpty();
            softly.assertThat(result).isEqualTo(SyncResult.abortedError(1));
            softly.assertThat(parentId(unrelatedChild)).contains(unrelatedParent.getId());
        });

        answers.add(page(4, false, null, node(2, null), node(3, 1), node(4, null), node(1, null, true)));

        var recovered = sync();

        assertThat(parentId(existingChild)).isEmpty();
        assertThat(parentId(newChild)).contains(parent.getId());
        assertThat(parentId(removedChild)).isEmpty();
        assertThat(recovered).isEqualTo(SyncResult.completed(0));
        assertUnrelatedLink();
    }

    @Test
    void shouldReconcileLaterPageWhenFirstPageContainsUnknownHierarchy() {
        var removedChild = issue(repository, 6, 4, parent);
        assertThat(parentId(removedChild)).contains(parent.getId());
        answers.add(page(4, true, "after-unknown", """
                {"iid":"2","widgets":null}
                """));
        answers.add(page(4, false, null, node(3, 1), node(4, null), node(1, null, true)));

        var result = sync();

        assertSoftly(softly -> {
            softly.assertThat(parentId(existingChild)).contains(parent.getId());
            softly.assertThat(parentId(newChild)).contains(parent.getId());
            softly.assertThat(parentId(removedChild)).isEmpty();
            softly.assertThat(result).isEqualTo(SyncResult.abortedError(1));
            softly.assertThat(requestedCursors).containsExactly("<start>", "after-unknown");
            softly.assertThat(parentId(unrelatedChild)).contains(unrelatedParent.getId());
        });
    }

    @Test
    void shouldPreserveStoredParentsWhenPageFailsAfterUnknownHierarchyAndReadableSiblings() {
        var removedChild = issue(repository, 6, 4, parent);
        assertThat(parentId(removedChild)).contains(parent.getId());
        answers.add(page(4, true, "after-unknown", """
                {"iid":"2","widgets":null}
                """, node(3, 1), node(4, null), node(1, null, true)));
        answers.add("""
                {"data":null,"errors":[{"message":"Internal server error"}]}
                """);

        var result = sync();

        assertSoftly(softly -> {
            softly.assertThat(parentId(existingChild)).contains(parent.getId());
            softly.assertThat(parentId(newChild)).contains(parent.getId());
            softly.assertThat(parentId(removedChild)).contains(parent.getId());
            softly.assertThat(result).isEqualTo(SyncResult.abortedError(1));
            softly.assertThat(requestedCursors).containsExactly("<start>", "after-unknown");
            softly.assertThat(parentId(unrelatedChild)).contains(unrelatedParent.getId());
        });
    }

    @Test
    void shouldRetainLaterPageParentAndPersistNewLinkWhenAllPagesComplete() {
        answers.add(page(3, true, "next", node(3, 1)));
        answers.add(page(3, false, null, node(1, null, true), node(2, 1)));

        var result = sync();

        assertThat(parentId(existingChild)).contains(parent.getId());
        assertThat(parentId(newChild)).contains(parent.getId());
        assertThat(result).isEqualTo(SyncResult.completed(1));
        assertThat(requestedCursors).containsExactly("<start>", "next");
        assertUnrelatedLink();
    }

    @Test
    void shouldPreserveUnobservedParentAndProcessedCountWhenNextPageFailsThenRecover() {
        answers.add(page(3, true, "next", node(3, 1)));
        answers.add("""
                {"data":null,"errors":[{"message":"Internal server error"}]}
                """);

        var incomplete = sync();
        var unobservedParent = parentId(existingChild);
        var processedParent = parentId(newChild);
        var unrelatedAfterFailure = parentId(unrelatedChild);

        answers.add(page(3, false, null, node(1, null, true), node(2, null), node(3, 1)));
        var recovered = sync();

        assertSoftly(softly -> {
            softly.assertThat(unobservedParent).contains(parent.getId());
            softly.assertThat(processedParent).contains(parent.getId());
            softly.assertThat(unrelatedAfterFailure).contains(unrelatedParent.getId());
            softly.assertThat(incomplete).isEqualTo(SyncResult.abortedError(1));
            softly.assertThat(parentId(existingChild)).isEmpty();
            softly.assertThat(parentId(newChild)).contains(parent.getId());
            softly.assertThat(recovered).isEqualTo(SyncResult.completed(0));
            softly.assertThat(parentId(unrelatedChild)).contains(unrelatedParent.getId());
        });
        assertThat(requestedCursors).containsExactly("<start>", "next", "<start>");
    }

    @Test
    void shouldFollowEmptyNonterminalPageWhenValidContinuationCompletesInventory() {
        answers.add(page(3, true, "next"));
        answers.add(page(3, false, null, node(1, null, true), node(2, 1), node(3, 1)));

        var result = sync();

        assertThat(parentId(existingChild)).contains(parent.getId());
        assertThat(parentId(newChild)).contains(parent.getId());
        assertThat(result).isEqualTo(SyncResult.completed(1));
        assertThat(requestedCursors).containsExactly("<start>", "next");
        assertUnrelatedLink();
    }

    @Test
    void shouldPreserveStoredParentAndAbortWhenValidDataHasHierarchyFieldError() {
        // WorkItemWidgetHierarchy.parent is nullable, so its error leaves the rest of the data valid.
        answers.add("""
                {"data":{"project":{"workItems":{"count":3,
                 "pageInfo":{"hasNextPage":false,"endCursor":null},
                 "nodes":[
                  {"iid":"1","widgets":[{"type":"HIERARCHY","hasParent":false,
                   "parent":null,"hasChildren":true}]},
                  {"iid":"2","widgets":[{"type":"HIERARCHY","hasParent":true,
                   "parent":null,"hasChildren":false}]},
                  {"iid":"3","widgets":[{"type":"HIERARCHY","hasParent":false,
                   "parent":null,"hasChildren":false}]}]}}},
                 "errors":[{"message":"Internal server error",
                  "path":["project","workItems","nodes",1,"widgets",0,"parent"]}]}
                """);

        var result = sync();

        assertSoftly(softly -> {
            softly.assertThat(parentId(existingChild)).contains(parent.getId());
            softly.assertThat(parentId(newChild)).isEmpty();
            softly.assertThat(result).isEqualTo(SyncResult.abortedError(0));
            softly.assertThat(parentId(unrelatedChild)).contains(unrelatedParent.getId());
        });
    }

    @Test
    void shouldRemoveStoredParentAndCompleteWhenProductionGraphQlCodecsReadExplicitlyAbsentParents() {
        var client = productionCodecClient();
        when(clients.forScope(eq(scopeId), any())).thenReturn(client);
        answers.add(page(3, false, null, node(1, null, true), node(2, null), node(3, null)));

        var result = sync();

        assertSoftly(softly -> {
            softly.assertThat(rawNodes)
                    .as("GitLab sent each parent as an explicit null")
                    .singleElement()
                    .asString()
                    .contains("parent=null");
            softly.assertThat(parentId(existingChild)).isEmpty();
            softly.assertThat(parentId(newChild)).isEmpty();
            softly.assertThat(result).isEqualTo(SyncResult.completed(0));
            softly.assertThat(parentId(unrelatedChild)).contains(unrelatedParent.getId());
        });
    }

    @ParameterizedTest(name = "{index}: {0}")
    @ValueSource(
            strings = {
                "{\"type\":\"HIERARCHY\",\"hasParent\":false,\"hasChildren\":false}",
                "{\"type\":\"HIERARCHY\",\"hasParent\":true,\"parent\":null,\"hasChildren\":false}",
                "{\"type\":\"HIERARCHY\",\"parent\":null,\"hasChildren\":false}",
                "{\"type\":\"HIERARCHY\",\"hasParent\":false,"
                        + "\"parent\":{\"iid\":\"1\",\"namespace\":{\"fullPath\":\"team/hierarchy\"}},"
                        + "\"hasChildren\":false}"
            })
    void shouldPreserveStoredParentAndAbortWhenProductionGraphQlCodecsReadAnUnconfirmedAbsence(String hierarchy) {
        var client = productionCodecClient();
        when(clients.forScope(eq(scopeId), any())).thenReturn(client);
        answers.add(page(3, false, null, node(1, null, true), """
                {"iid":"2","widgets":[%s]}
                """.formatted(hierarchy), node(3, null)));

        var result = sync();

        assertSoftly(softly -> {
            softly.assertThat(parentId(existingChild)).contains(parent.getId());
            softly.assertThat(parentId(newChild)).isEmpty();
            softly.assertThat(result).isEqualTo(SyncResult.abortedError(0));
            softly.assertThat(parentId(unrelatedChild)).contains(unrelatedParent.getId());
        });
    }

    @Test
    void shouldKeepTheApplicationJsonMapperOmittingNullValuesInsideMaps() {
        // API responses keep leaving absent values out. GitLab's explicit nulls are read from the decoded response.
        Map<String, @Nullable Object> absent = new HashMap<>();
        absent.put("parent", null);

        assertThat(applicationJsonMapper.writeValueAsString(absent)).isEqualTo("{}");
    }

    @Test
    void shouldReadAProjectInTheSameNumberOfStatementsWhenItHoldsMoreIssuesWithoutAParent(
            @Autowired SqlStatementCounter statements) {
        answers.add(page(3, false, null, node(1, null, true), node(2, 1), node(3, null)));
        var few = statements.measure(this::sync);
        var nodes = new ArrayList<>(List.of(node(1, null, true), node(2, 1), node(3, null)));
        for (int iid = 4; iid <= 13; iid++) {
            issue(repository, 100 + iid, iid, null);
            nodes.add(node(iid, null));
        }
        answers.add(page(nodes.size(), false, null, nodes.toArray(String[]::new)));

        var many = statements.measure(this::sync);

        assertThat(few.statements()).isPositive();
        assertThat(many.value()).isEqualTo(SyncResult.completed(0));
        assertThat(many.statements()).as(() -> String.join("\n", many.sql())).isEqualTo(few.statements());
    }

    private SyncResult sync() {
        // The schedulers sync with no transaction open, so the GraphQL calls hold no database connection.
        var storedRepository = Objects.requireNonNull(transactions.execute(
                status -> repositories.findById(repository.getId()).orElseThrow()));
        var result = OrganizationJobs.workspace(scopeId)
                .call(() -> service.syncSubIssuesForRepository(scopeId, storedRepository));
        assertThat(answers).as("every supplied page must be consumed").isEmpty();
        return Objects.requireNonNull(result);
    }

    private Optional<Long> parentId(GitLabIssue issue) {
        return StoredWorkFixtures.parentId(scopeId, issue.getId());
    }

    private void assertUnrelatedLink() {
        assertThat(parentId(unrelatedChild)).contains(unrelatedParent.getId());
    }

    private Project repository(IdentityProvider provider, long nativeId, String path) {
        var created = new Project();
        created.setServerId(Objects.requireNonNull(provider.getId()));
        created.setNativeId(nativeId);
        created.setName(path.substring(path.lastIndexOf('/') + 1));
        created.setPathWithNamespace(path);
        created.setWebUrl(provider.getServerUrl() + "/" + path);
        created.setVisibility(ProjectVisibility.PRIVATE);
        return repositories.save(created);
    }

    private GitLabIssue issue(Project repo, long nativeId, int iid, @Nullable GitLabIssue parentIssue) {
        var created = new GitLabIssue();
        created.setServerId(repo.getServerId());
        created.setNativeId(nativeId);
        created.setProject(repo);
        created.setIid(iid);
        created.setTitle("Issue " + iid);
        created.setState(GitLabIssue.State.OPENED);
        created.setUpdatedAt(Instant.now());
        var saved = issues.saveAndFlush(created);
        if (parentIssue != null) StoredWorkFixtures.parent(scopeId, saved.getId(), parentIssue.getId());
        return saved;
    }

    private static String node(int iid, @Nullable Integer parentIid) {
        return node(iid, parentIid, false);
    }

    private static String node(int iid, int parentIid, String parentNamespacePath) {
        return node(iid, parentIid, false, parentNamespacePath);
    }

    private static String node(int iid, @Nullable Integer parentIid, boolean hasChildren) {
        return node(iid, parentIid, hasChildren, PROJECT);
    }

    private static String node(int iid, @Nullable Integer parentIid, boolean hasChildren, String parentNamespacePath) {
        String parentJson = parentIid == null
                ? "null"
                : """
                {"iid":"%d","namespace":{"fullPath":"%s"}}
                """.formatted(parentIid, parentNamespacePath).strip();
        return """
                {"iid":"%d","widgets":[{"type":"HIERARCHY","hasParent":%s,
                 "parent":%s,"hasChildren":%s}]}
                """.formatted(iid, parentIid != null, parentJson, hasChildren);
    }

    private static String page(int count, boolean hasNextPage, @Nullable String cursor, String... nodes) {
        return """
                {"data":{"project":{"workItems":{"count":%d,"nodes":[%s],
                 "pageInfo":{"hasNextPage":%s,"endCursor":%s}}}}}
                """.formatted(
                        count, String.join(",", nodes), hasNextPage, cursor == null ? "null" : "\"" + cursor + "\"");
    }

    private HttpGraphQlClient gitLabClient() {
        var webClient = WebClient.builder().exchangeFunction(request -> Mono.just(answer()));
        return HttpGraphQlClient.builder(webClient)
                .url("https://gitlab.example.test/api/graphql")
                .documentSource(new FragmentMergingDocumentSource(
                        List.of(
                                new ClassPathResource("graphql/gitlab/operations/"),
                                new ClassPathResource("graphql/gitlab/fragments/")),
                        List.of(".graphql", ".gql"),
                        List.of(new ClassPathResource("graphql/gitlab/fragments/GitLabUserFields.graphql"))))
                .interceptor(recordRequest())
                .build();
    }

    /**
     * The application's GitLab client, answered by the supplied pages. They replace the connector, so nothing leaves the
     * test, and the client keeps the codecs that the application builds.
     */
    private HttpGraphQlClient productionCodecClient() {
        var gitlab = GitLabCallsFixture.over(
                GitLabCallsFixture.connected(scopeId, "https://gitlab.example.test", "synthetic-token"),
                () -> applicationWebClients.clone().exchangeFunction(request -> Mono.fromSupplier(this::answer)));
        return new GitLabGraphQlClientProvider(gitlab)
                .forScope(scopeId, Duration.ofSeconds(5))
                .mutate()
                .interceptor(recordRequest())
                .build();
    }

    private ClientResponse answer() {
        return ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(answers.removeFirst())
                .build();
    }

    private GraphQlClientInterceptor recordRequest() {
        return new GraphQlClientInterceptor() {
            @Override
            public Mono<ClientGraphQlResponse> intercept(ClientGraphQlRequest request, Chain chain) {
                requestedCursors.add(Objects.toString(request.getVariables().get("after"), "<start>"));
                return chain.next(request).doOnNext(response -> {
                    if (response.isValid()) {
                        assertVendorCouldReturn(
                                GITLAB,
                                "GetProjectWorkItemHierarchy",
                                "project",
                                response.field("project").getValue());
                        rawNodes.add(Objects.toString(
                                response.field("project.workItems.nodes").getValue()));
                    }
                });
            }
        };
    }
}
