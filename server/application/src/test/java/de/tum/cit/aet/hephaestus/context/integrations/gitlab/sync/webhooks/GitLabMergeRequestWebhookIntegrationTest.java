package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks;

import static de.tum.cit.aet.hephaestus.context.entities.items.scm.GraphQlResponseStubValidator.Vendor.GITLAB;
import static de.tum.cit.aet.hephaestus.context.entities.items.scm.GraphQlResponseStubValidator.assertVendorCouldReturn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.OpeningAssertions;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabDeliveries;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabTablesIntegrationTest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabItemWrite;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabListReader;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabWebhookContextResolver;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.Discussion;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabDiscussionSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabDiscussionWriter;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.dto.GitLabNoteEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.dto.GitLabIssueEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.Approval;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.Reviewer;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.ReviewerRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.GitLabDeletedItem;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.GitLabDeletedItems;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabApprovalClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabClosingIssueClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabHeadPipeline;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestReadiness;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestReadinessReader;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.MergeRequestPage;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.ReadinessFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.dto.GitLabMergeRequestEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabRouteTestFixtures;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventProof;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGraphQlClient;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** GitLab's events about merge requests, from the recorded payload to GitLab's own tables and the reviews they start. */
class GitLabMergeRequestWebhookIntegrationTest extends GitLabTablesIntegrationTest {
    private static final int IID = 2;
    private static final int ISSUE_IID = 5;
    private static final Instant AT = Instant.parse("2026-01-31T18:10:00Z");
    private static final String HEAD = "a".repeat(40);
    private static final String NEXT_HEAD = "c".repeat(40);

    @Autowired
    private GitLabMergeRequestProcessor processor;

    @Autowired
    private GitLabMergeRequestReadiness readiness;

    @Autowired
    private GitLabWebhookContextResolver contexts;

    @Autowired
    private GitLabIssueProcessor issueProcessor;

    @Autowired
    private GitLabNoteEventHandler noteHandler;

    @Autowired
    private GitLabDiscussionWriter writer;

    @Autowired
    private GitLabGraphQlResponseHandler responses;

    @Autowired
    private GitLabSyncProperties properties;

    @Autowired
    private GitLabDeletedItems deletedItems;

    @Autowired
    private ReviewerRepository reviewerRows;

    @Autowired
    private List<ProviderEventProof> proofs;

    @Autowired
    private ConnectionSettings connectionSettings;

    @Autowired
    private GitLabProjectAdmission admission;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private SharedEventRecorder events;

    @Autowired
    private ObjectMapper mapper;

    private final GitLabMergeRequestReadinessReader readinessReader = mock(GitLabMergeRequestReadinessReader.class);
    private final GitLabClosingIssueClient closingIssues = mock(GitLabClosingIssueClient.class);
    private final GitLabDiscussionSyncService discussionReader = mock(GitLabDiscussionSyncService.class);

    private final long mergeRequestId = nativeId();
    private final long issueId = nativeId();

    @Nested
    class Openings {

        /** One opening is one review, in whichever order GitLab's events and the sync tell of it. */
        @ParameterizedTest
        @CsvSource({
            "COS, true", "CSO, true", "OCS, true", "OSC, true", "SCO, true", "SOC, true",
            "COS, false", "CSO, false", "OCS, false", "OSC, false", "SCO, false", "SOC, false"
        })
        void shouldRecordOneOpeningInEachOrder(String order, boolean change) {
            boolean opened = !order.startsWith("C");
            for (int step = 0; step < order.length(); step++) {
                char delivery = order.charAt(step);
                switch (delivery) {
                    case 'C' -> comment(change, "opened", AT);
                    case 'O' -> open(change, AT);
                    default -> syncOpened(change);
                }
                opened |= delivery == 'O';
                openings().assertOpenings(change, opened ? 1 : 0);
            }
            open(change, AT);
            openings().assertOpenings(change, 1);
        }

        @Test
        void shouldReviewTheOpeningAfterANoteAndThenThePush() {
            Instant created = now().minusSeconds(60);
            comment(true, "opened", created);
            openings().assertOpenings(true, 0);
            open(true, created);
            MergeRequest stored = stored();
            String head = Objects.requireNonNull(stored.getHeadSha());
            String base = "b".repeat(40);

            // GitLab answers with the version that the update brought.
            stored.setUpdatedAt(created.plusSeconds(10));
            readFrom(facts(stored, head, true, null, base));
            receive(update(created.plusSeconds(10), attributes -> {}));

            openings().assertReviewable("opened");
            assertThat(jdbc.queryForObject(
                            "SELECT item_version FROM item_event" + " WHERE workspace_id = ? AND name = 'opened'",
                            String.class,
                            workspaceId))
                    .isEqualTo(ScmVersion.pullRequest(
                                    base, head, Objects.requireNonNull(stored.getTitle()), stored.getDescription())
                            .value());

            receive(update(Instant.now(), attributes -> {
                attributes.put("oldrev", head);
                head(attributes, NEXT_HEAD);
            }));
            openings().assertReviewable("new_version");
            openings().assertOpenings(true, 1);
        }

        @ParameterizedTest
        @CsvSource({"true, closed", "true, merged", "false, closed"})
        void shouldRecordNoOpeningOfWorkThatANoteAlreadyShowedAsFinished(boolean change, String state) {
            Instant created = Instant.now().minusSeconds(60);
            comment(change, state, created);

            open(change, created);

            openings().assertOpenings(change, 0);
        }

        @Test
        void shouldWithholdAnOldOpeningAfterANote() {
            Instant created = Instant.now().minus(Duration.ofDays(1));
            comment(true, "opened", created);

            open(true, created);

            openings().assertLate();
        }

        @ParameterizedTest
        @CsvSource({"false, 1, false", "false, 7, true", "true, 1, false", "true, 7, true"})
        void shouldExpireOnlyOldWorkWhenAFirstSyncOrTheBackfillFindsIt(
                boolean backfill, int hoursOld, boolean expired) {
            var sync = syncOf(
                    listed(Instant.now().minus(Duration.ofHours(hoursOld)).toString()));

            if (backfill) sync.backfillMergeRequests(workspaceId, project, null, 10);
            else sync.syncMergeRequests(workspaceId, project, null);

            assertThat(PostgreSQLTestContainer.ownerJdbc()
                            .queryForList(
                                    "SELECT state = 'EXPIRED' FROM review_occasion"
                                            + " WHERE workspace_id = ? AND name = 'opened'",
                                    Boolean.class,
                                    workspaceId))
                    .containsExactly(expired);
        }

        private Map<String, @Nullable Object> listed(String at) {
            Map<String, @Nullable Object> node = new HashMap<>();
            node.put("id", "gid://gitlab/MergeRequest/" + mergeRequestId);
            node.put("iid", Integer.toString(IID));
            node.put("title", "Sign in with a partner account");
            node.put("state", "opened");
            node.put("createdAt", at);
            node.put("updatedAt", at);
            node.put("sourceBranch", "feature/oauth");
            node.put("targetBranch", "main");
            node.put("diffHeadSha", HEAD);
            node.put("mergeable", true);
            node.put("detailedMergeStatus", "MERGEABLE");
            node.put("approved", false);
            node.put("reviewers", Map.of("pageInfo", Map.of("hasNextPage", false), "nodes", List.of()));
            node.put("approvedBy", Map.of("pageInfo", Map.of("hasNextPage", false), "nodes", List.of()));
            return node;
        }

        /** The sync that reads one page with this merge request. */
        private GitLabMergeRequestSyncService syncOf(Map<String, @Nullable Object> node) {
            assertVendorCouldReturn(GITLAB, "GetProjectMergeRequests", "project.mergeRequests.nodes", List.of(node));
            var response = GraphQlResponses.of(
                    Map.of(
                            "project",
                            Map.of(
                                    "id",
                                    "gid://gitlab/Project/" + project.getNativeId(),
                                    "mergeRequests",
                                    Map.of(
                                            "count",
                                            1,
                                            "pageInfo",
                                            Map.of("hasNextPage", false),
                                            "nodes",
                                            List.of(node)))),
                    List.of());
            var clients = mock(GitLabGraphQlClientProvider.class);
            when(clients.forScope(any(), any())).thenReturn(ScriptedGraphQlClient.of(request -> Mono.just(response)));
            return new GitLabMergeRequestSyncService(
                    clients,
                    responses,
                    processor,
                    discussionReader,
                    closingIssues,
                    properties,
                    mock(GitLabApprovalClient.class),
                    admission,
                    mock(),
                    new GitLabListReader(clients, responses, properties));
        }

        private OpeningAssertions openings() {
            return new OpeningAssertions(jdbc, workspaceId, "gitlab.merge_request", "gitlab.work_item");
        }

        /** A note arrives first, so it stores the work that it is about. */
        private void comment(boolean change, String state, Instant created) {
            var payload = payload(change ? "note.mergerequest.create" : "note.issue.create");
            attributes(payload)
                    .put("id", nativeId())
                    .put("author_id", reviewer.getNativeId())
                    .put("project_id", project.getNativeId())
                    .put("noteable_id", change ? mergeRequestId : issueId);
            by(payload, reviewer);
            payload.put("project_id", project.getNativeId());
            var work = (ObjectNode) payload.get(change ? "merge_request" : "issue");
            if (change) head(work, HEAD);
            work.put("id", change ? mergeRequestId : issueId)
                    .put("iid", change ? IID : ISSUE_IID)
                    .put("author_id", author.getNativeId())
                    .put(change ? "target_project_id" : "project_id", project.getNativeId())
                    .put("state", state)
                    .put("created_at", created.toString())
                    .put("updated_at", created.plusSeconds(5).toString());
            var event = mapper.treeToValue(payload, GitLabNoteEventDTO.class);
            answerWith(event);
            deliver(noteHandler, event);
        }

        private void open(boolean change, Instant created) {
            if (change) {
                receive(update(
                        created, attributes -> attributes.put("action", "open").put("created_at", created.toString())));
                return;
            }
            var payload = payload("issue.open");
            attributes(payload)
                    .put("id", issueId)
                    .put("iid", ISSUE_IID)
                    .put("author_id", author.getNativeId())
                    .put("project_id", project.getNativeId())
                    .put("created_at", created.toString())
                    .put("updated_at", created.toString());
            by(payload, author);
            issueProcessor.process(
                    mapper.treeToValue(payload, GitLabIssueEventDTO.class),
                    ProcessingContext.forWebhook(workspaceId, project, "open"));
        }

        private void syncOpened(boolean change) {
            if (change) {
                sync(page(), Instant.now());
                return;
            }
            issueProcessor.processFromSync(
                    new GitLabIssueProcessor.SyncIssueData(
                            "gid://gitlab/Issue/" + issueId,
                            Integer.toString(ISSUE_IID),
                            "Issue",
                            null,
                            "opened",
                            false,
                            null,
                            AT.toString(),
                            AT.plusSeconds(10).toString(),
                            null,
                            "gid://gitlab/User/" + author.getNativeId(),
                            author.getLogin(),
                            author.getLogin(),
                            null,
                            null,
                            false,
                            0,
                            null,
                            null,
                            null,
                            "Issue",
                            null),
                    ProcessingContext.forSync(workspaceId, project));
        }
    }

    @Nested
    class Lifecycle {
        @Test
        void aMissingDraftFlagNeitherInventsNorClearsTheState() {
            receive(update(AT, attributes -> attributes.remove("draft")));
            assertThat(stored().getDraft()).isNull();
            receive(update(AT, attributes -> attributes.put("draft", true)));
            assertThat(stored().getDraft()).isTrue();
            assertThat(reported(ScmDomainEvent.PullRequestDrafted.class)).isEmpty();
            receive(update(AT.plusSeconds(2), attributes -> attributes.remove("draft")));
            assertThat(stored().getDraft()).isTrue();
            assertThat(reported(ScmDomainEvent.PullRequestReady.class)).isEmpty();
            var ready = mergeRequest("merge_request.update");
            attributes(ready).put("updated_at", AT.plusSeconds(3).toString()).put("draft", false);
            ready.putObject("changes").putObject("draft").put("previous", true).put("current", false);
            receive(mapper.treeToValue(ready, GitLabMergeRequestEventDTO.class));
            assertThat(stored().getDraft()).isFalse();
            assertThat(reported(ScmDomainEvent.PullRequestReady.class)).hasSize(1);
        }

        @Test
        void shouldStoreAnOpenedMergeRequestAndFollowItUntilItIsReopened() {
            receive(event("merge_request.open", attributes -> {}));

            assertThat(row())
                    .containsEntry("iid", IID)
                    .containsEntry("title", "Test MR for close/reopen")
                    .containsEntry("state", "opened")
                    .containsEntry("source_branch", "feature/test-close-reopen")
                    .containsEntry("target_branch", "main")
                    .containsEntry("author_id", author.getId())
                    .containsEntry("commits", null);
            assertThat(reported(ScmDomainEvent.PullRequestCreated.class)).hasSize(1);

            receive(event("merge_request.close", attributes -> {}));

            // GitLab's event of a close does not say when.
            assertThat(row()).containsEntry("state", "closed").containsEntry("closed_at", null);
            assertThat(reported(ScmDomainEvent.PullRequestClosed.class))
                    .singleElement()
                    .satisfies(closed -> assertThat(closed.wasMerged()).isFalse());

            receive(event("merge_request.reopen", attributes -> {}));
            receive(event("merge_request.close", attributes -> {}));

            assertThat(row()).as("the close was delivered again").containsEntry("state", "opened");
            assertThat(reported(ScmDomainEvent.PullRequestReopened.class)).hasSize(1);
            assertThat(reported(ScmDomainEvent.PullRequestClosed.class)).hasSize(1);
        }

        @Test
        void shouldReportAMergeOnceItsEventAndTheReadAfterItAreDone() {
            receive(update(AT, attributes -> {}));

            receive(event(
                    "merge_request.merge",
                    attributes -> attributes.put("updated_at", AT.plusSeconds(3).toString())));

            assertThat(row()).containsEntry("state", "merged").containsEntry("merged_at", null);
            assertThat(reported(ScmDomainEvent.PullRequestClosed.class))
                    .singleElement()
                    .satisfies(closed -> assertThat(closed.wasMerged()).isTrue());
            assertThat(reported(ScmDomainEvent.PullRequestMerged.class)).hasSize(1);
        }

        @Test
        void shouldReportOnlyWhatAnEditChanged() {
            receive(update(AT, attributes -> {}));
            events.clear();
            Consumer<ObjectNode> edit = attributes -> attributes.put("description", "Partners sign in.\u0000");

            var edited = mergeRequest("merge_request.update");
            var attributes = attributes(edited);
            var description = edited.putObject("changes").putObject("description");
            description.set("previous", attributes.path("description"));
            attributes.put("updated_at", AT.plusSeconds(60).toString());
            edit.accept(attributes);
            description.set("current", attributes.path("description"));
            receive(mapper.treeToValue(edited, GitLabMergeRequestEventDTO.class));
            receive(update(AT.plusSeconds(120), edit));

            assertThat(row()).containsEntry("description", "Partners sign in.");
            assertThat(reported(ScmDomainEvent.PullRequestUpdated.class))
                    .extracting(ScmDomainEvent.PullRequestUpdated::changedFields)
                    .containsExactly(Set.of("body"), Set.of());
        }

        /** A webhook has no counts. A read of the same version gives them, and a later webhook does not clear them. */
        @Test
        void shouldTakeTheCountsFromASyncAndKeepThemWhenALaterEventHasNone() {
            receive(update(AT, attributes -> {}));
            assertThat(row()).containsEntry("commits", null);
            var page = page();
            page.updatedAt = AT.toString();
            page.head = Objects.requireNonNull(stored().getHeadSha());
            page.target = "main";

            sync(page, Instant.now());
            receive(update(AT.plusSeconds(60), attributes -> {}));

            assertThat(row())
                    .containsEntry("commits", 1)
                    .containsEntry("additions", 10)
                    .containsEntry("deletions", 2)
                    .containsEntry("changed_files", 3);
        }

        @Test
        void shouldNotStoreADeletedMergeRequestAgainWhenAnEventOrASyncIsLate() {
            delete(GitLabDeletedItem.Kind.MERGE_REQUEST);

            receive(update(AT, attributes -> {}));
            var written = sync(page(), Instant.now());

            assertThat(written).isInstanceOf(GitLabItemWrite.Skipped.class);
            assertThat(rows()).isZero();
        }

        /** GitLab gives issues and merge requests their numbers and ids apart. */
        @Test
        void shouldStoreAMergeRequestWhoseNumberAndIdAnIssueHas() {
            delete(GitLabDeletedItem.Kind.ISSUE);
            var issue = issue(IID, 0);
            issue.setNativeId(mergeRequestId);
            issues.saveAndFlush(issue);

            receive(update(AT, attributes -> {}));

            assertThat(rows()).isOne();
            assertThat(issues.findById(issue.getId()).orElseThrow().getTitle()).isEqualTo("Read a file twice");
        }

        @ParameterizedTest
        @ValueSource(strings = {"merge_request.update", "merge_request.merge", "merge_request.approved"})
        void shouldReadAndWriteNothingWhenTheNumberHoldsAnotherMergeRequest(String fixture) {
            MergeRequest other = mergeRequest(IID, true);
            var before = jdbc.queryForMap("SELECT * FROM gitlab.merge_request WHERE id = ?", other.getId());

            receive(event(
                    fixture,
                    attributes -> attributes.put(
                            "updated_at", Instant.now().plusSeconds(60).toString())));

            verifyNoInteractions(closingIssues, readinessReader, discussionReader);
            assertThat(jdbc.queryForMap("SELECT * FROM gitlab.merge_request WHERE id = ?", other.getId()))
                    .isEqualTo(before);
            assertThat(rows()).isZero();
            assertThat(reported(ScmDomainEvent.PullRequestEvent.class)).isEmpty();
        }
    }

    /** Only the list of approvers that the read after an event takes says who approves. */
    @Nested
    class Approvals {

        @Test
        void shouldStoreAndWithdrawAnApprovalFromTheReadAfterTheEvent() {
            receive(event("merge_request.approved", attributes -> {}));
            assertThat(approvals.findByMergeRequest_Id(stored().getId())).isEmpty();

            MergeRequest stored = stored();
            readFrom(facts(stored, head(stored), true, List.of(lookup(reviewer)), "b".repeat(40)));
            receive(event("merge_request.approved", attributes -> {}));

            assertThat(approval().getWithdrawnAt()).isNull();
            assertThat(stored().getApproved()).isTrue();
            assertThat(stored().isReviewsReadWhole()).isTrue();
            assertThat(stored().getReviewersObservedAt()).isNotNull();
            assertThat(reported(ScmDomainEvent.ReviewSubmitted.class)).isEmpty();

            var withdrawal = event("merge_request.unapproved", attributes -> {});
            when(readinessReader.read(any(), any(), anyInt())).thenReturn(null);
            receive(withdrawal);

            assertThat(approval().getWithdrawnAt())
                    .as("GitLab could not be read")
                    .isNull();
            assertThat(stored().getApproved()).isNull();
            assertThat(stored().getDetailedMergeStatus()).isNull();
            assertThat(stored().isReviewsReadWhole()).isFalse();

            stored = stored();
            readFrom(facts(stored, head(stored), false, List.of(), null));
            receive(withdrawal);

            assertThat(approval().getWithdrawnAt()).isNotNull();
            assertThat(stored().getApproved()).isFalse();
            assertThat(stored().isReviewsReadWhole()).isTrue();
        }

        /** The user of a reset is whoever pushed. A reset says neither whose approvals went nor that all of them did. */
        @ParameterizedTest
        @ValueSource(strings = {"approvals_reset_on_push", "code_owner_approvals_reset_on_push"})
        void shouldWithdrawNoApprovalWhenGitLabResetsThem(String action) {
            approve();
            Instant at = now().plusSeconds(60);

            receive(event("merge_request.unapproved", attributes -> {
                head(attributes, "f".repeat(40));
                attributes
                        .put("updated_at", at.minus(Duration.ofDays(1)).toString())
                        .put("system", true)
                        .put("system_action", action);
            }));
            assertThat(stored().getApproved()).as("a reset at an earlier head").isTrue();

            receive(event(
                    "merge_request.unapproved",
                    attributes -> attributes
                            .put("updated_at", at.toString())
                            .put("system", true)
                            .put("system_action", action)));

            assertThat(stored().getApproved()).isNull();
            assertThat(approval().getWithdrawnAt()).isNull();
        }

        private void approve() {
            receive(event("merge_request.approved", attributes -> attributes.put("updated_at", now().toString())));
            MergeRequest stored = stored();
            readFrom(facts(stored, head(stored), true, List.of(lookup(reviewer)), null));
            receive(event(
                    "merge_request.approved",
                    attributes -> attributes.put(
                            "updated_at",
                            Objects.requireNonNull(stored.getUpdatedAt()).toString())));
            assertThat(approval().getWithdrawnAt()).isNull();
            when(readinessReader.read(any(), any(), anyInt())).thenReturn(null);
        }

        private Approval approval() {
            return approvals.findByMergeRequest_Id(stored().getId()).getFirst();
        }
    }

    @Nested
    class Reviewers {
        private ProviderUser second;

        @BeforeEach
        void addAPerson() {
            second = users.saveAndFlush(TestUserFactory.createUser(
                    nativeId(),
                    "second-" + UUID.randomUUID(),
                    providers.findById(serverId).orElseThrow()));
        }

        @Test
        void shouldStoreEachReviewerWithTheirStateAndFollowEachChange() {
            receive(reviewers(AT, Map.of(reviewer, "approved", second, "requested_changes")));
            assertThat(states())
                    .containsOnly(
                            Map.entry(reviewer.getId(), "APPROVED"), Map.entry(second.getId(), "REQUESTED_CHANGES"));

            // The review of one of them was requested again.
            var again = reviewers(AT.plusSeconds(1), Map.of(reviewer, "unreviewed", second, "requested_changes"));
            receive(again);
            receive(reviewers(AT, Map.of(reviewer, "approved")));
            assertThat(states())
                    .as("an older event came late")
                    .containsOnly(
                            Map.entry(reviewer.getId(), "UNREVIEWED"), Map.entry(second.getId(), "REQUESTED_CHANGES"));

            // GitLab before 18.6 sends no state, so the stored one stands.
            receive(reviewers(AT.plusSeconds(2), Map.of(second, "")));
            assertThat(states()).containsOnly(Map.entry(second.getId(), "REQUESTED_CHANGES"));

            receive(reviewers(AT.plusSeconds(3), Map.of(second, "review_withdrawn")));
            assertThat(states()).as("an unknown state").containsOnlyKeys(second.getId());
            assertThat(states().get(second.getId())).isNull();

            // GitLab leaves an empty list out.
            assertThat(assignees()).containsExactly(author.getId());
            receive(update(AT.plusSeconds(4), attributes -> {}));
            assertThat(states()).isEmpty();
            assertThat(assignees()).isEmpty();
        }

        @Test
        void shouldReportEachRequestForAReviewOnceAndItsRemoval() {
            receive(reviewers(AT, Map.of()));
            var asked = moved(AT.plusSeconds(1), List.of(), List.of(reviewer, second), false);
            receive(asked);
            receive(asked);
            receive(moved(AT.plusSeconds(2), List.of(reviewer, second), List.of(reviewer, second), true));
            receive(moved(AT.plusSeconds(3), List.of(reviewer, second), List.of(second), false));

            assertThat(reported(ScmDomainEvent.PullRequestReviewRequested.class))
                    .extracting(ScmDomainEvent.PullRequestReviewRequested::reviewerId)
                    .containsExactlyInAnyOrder(reviewer.getId(), second.getId(), reviewer.getId(), second.getId());
            assertThat(reported(ScmDomainEvent.PullRequestReviewRequestRemoved.class))
                    .singleElement()
                    .satisfies(event -> {
                        assertThat(event.reviewerId()).isEqualTo(reviewer.getId());
                        assertThat(event.context().actorUserId()).isNotNull();
                    });
        }

        private GitLabMergeRequestEventDTO moved(
                Instant at, List<ProviderUser> before, List<ProviderUser> now, boolean again) {
            var payload = mergeRequest("merge_request.update.reviewers.derived");
            attributes(payload).put("updated_at", at.toString());
            people(payload.putArray("reviewers"), now, again);
            var change = ((ObjectNode) payload.get("changes")).putObject("reviewers");
            people(change.putArray("previous"), before, false);
            people(change.putArray("current"), now, again);
            return mapper.treeToValue(payload, GitLabMergeRequestEventDTO.class);
        }

        private static void people(ArrayNode list, List<ProviderUser> people, boolean again) {
            for (ProviderUser person : people)
                list.addObject()
                        .put("id", person.getNativeId())
                        .put("name", person.getLogin())
                        .put("username", person.getLogin())
                        .put("state", "unreviewed")
                        .put("re_requested", again);
        }

        /** A list is a dated snapshot. One that Hephaestus asked for or got before the stored one changes nothing. */
        @ParameterizedTest
        @CsvSource({"-60, false", "0, true", "1, true"})
        void shouldOrderTheListsOfEventsAndSyncsByWhenHephaestusGotThem(long seconds, boolean applies) {
            Instant first = Instant.now().minusSeconds(600);
            sync(listed(reviewer, "APPROVED"), first);
            var event = reviewers(AT, Map.of(second, "reviewed"));

            receive(event, first.plusSeconds(seconds));
            receive(event, first.plusSeconds(seconds));

            assertThat(states()).containsOnlyKeys(applies ? second.getId() : reviewer.getId());

            sync(listed(reviewer, "UNREVIEWED"), first.plusSeconds(2));
            sync(listed(second, "UNREVIEWED"), first.minusSeconds(2));
            assertThat(states()).containsOnly(Map.entry(reviewer.getId(), "UNREVIEWED"));
        }

        /** The event compares with the list that the sync commits while the event waits, not with an earlier one. */
        @Test
        void shouldCompareWithTheListThatASyncCommitsWhileTheEventWaits() throws Exception {
            Instant at = Instant.now().minusSeconds(600);
            sync(listed(reviewer, "APPROVED"), at.minusSeconds(60));
            var syncing = HeldTransaction.holdIn(transactions, jdbc, () -> {
                // Each write of a sync shares the connection first, so the event waits there and not for the request.
                assertThat(admission.hold(
                                admission.capture(workspaceId, project).orElseThrow()))
                        .isTrue();
                sync(listed(reviewer, "UNREVIEWED"), at.plusSeconds(60));
            });

            var event = CompletableFuture.runAsync(OrganizationJobs.capture(
                    () -> receive(reviewers(AT, Map.of(second, "reviewed")), at)));
            syncing.commitAfter(event, () -> assertThat(event).isNotDone());
            event.get(20, TimeUnit.SECONDS);

            assertThat(states()).containsOnly(Map.entry(reviewer.getId(), "UNREVIEWED"));
        }

        /** After an erasure, no event and no sync links the person to the merge request again (#6188). */
        @Test
        void shouldLinkAnErasedPersonToNothingAgain() {
            receive(reviewers(AT, Map.of(reviewer, "approved", second, "reviewed")));
            erase(reviewer);
            erase(author);

            receive(reviewers(AT.plusSeconds(1), Map.of(reviewer, "approved", second, "reviewed")));
            assertThat(states()).containsOnlyKeys(second.getId());
            assertThat(assignees()).isEmpty();

            var page = listed(reviewer, "APPROVED");
            page.updatedAt = AT.plusSeconds(1).toString();
            sync(page, Instant.now());
            assertThat(states()).isEmpty();
        }

        @Test
        void shouldNameNoErasedPersonAsTheOneWhoMerged() {
            receive(update(AT, attributes -> {}));
            erase(author);

            receive(event(
                    "merge_request.merge",
                    attributes -> attributes
                            .put("merge_user_id", author.getNativeId())
                            .put("updated_at", AT.plusSeconds(3).toString())));
            assertThat(row()).containsEntry("state", "merged").containsEntry("merge_user_id", null);

            Boolean changed =
                    transactions.execute(status -> ReadinessFixture.recordMerger(readiness, stored(), lookup(author)));
            assertThat(changed).isFalse();
            assertThat(row()).containsEntry("merge_user_id", null);
        }

        private GitLabMergeRequestEventDTO reviewers(Instant at, Map<ProviderUser, String> listed) {
            var payload = mergeRequest("merge_request.update.reviewers.derived");
            attributes(payload).put("updated_at", at.toString());
            var list = payload.putArray("reviewers");
            listed.forEach((person, state) -> {
                var entry = list.addObject()
                        .put("id", person.getNativeId())
                        .put("name", person.getLogin())
                        .put("username", person.getLogin());
                if (!state.isEmpty()) entry.put("state", state);
            });
            payload.putArray("assignees")
                    .addObject()
                    .put("id", author.getNativeId())
                    .put("name", author.getLogin())
                    .put("username", author.getLogin());
            return mapper.treeToValue(payload, GitLabMergeRequestEventDTO.class);
        }

        private MergeRequestPage listed(ProviderUser person, String state) {
            var page = page();
            page.updatedAt = AT.toString();
            page.reviewers = List.of(new GitLabMergeRequestProcessor.SyncReviewerData(lookup(person), state));
            return page;
        }

        private Map<Long, @Nullable String> states() {
            Map<Long, @Nullable String> states = new HashMap<>();
            transactions.executeWithoutResult(status -> {
                for (Reviewer row : reviewerRows.findByMergeRequest_Id(stored().getId())) {
                    var state = row.getState();
                    states.put(row.getUser().getId(), state == null ? null : state.name());
                }
            });
            return states;
        }

        private List<Long> assignees() {
            return jdbc.query(
                    "SELECT user_id FROM gitlab.merge_request_assignee WHERE merge_request_id = ?",
                    (row, number) -> row.getLong(1),
                    stored().getId());
        }
    }

    /** GitLab sends an event when the last discussion is resolved, but it names no discussion. */
    @Nested
    class Discussions {
        private static final String ID = "gid://gitlab/Discussion/";
        private final String discussionId = ID + UUID.randomUUID().toString().replace("-", "") + "00000000";

        @BeforeEach
        void openADiscussion() {
            receive(update(AT, attributes -> {}));
            var discussion = Discussion.on(stored());
            discussion.setNativeId(discussionId);
            discussion.setCreatedAt(AT);
            note(stored(), discussions.saveAndFlush(discussion), reviewer, "Please handle the error here.");
            events.clear();
        }

        @Test
        void shouldRecordTheResolutionThatTheEventDoesNotName() {
            receive(update(AT.plusSeconds(60), attributes -> {}), reading(this::resolved));

            assertThat(resolution()).containsEntry("resolved", true).containsEntry("resolved_by_id", author.getId());
            assertThat(reported(ScmDomainEvent.PullRequestUpdated.class))
                    .extracting(ScmDomainEvent.PullRequestUpdated::changedFields)
                    .allSatisfy(changed -> assertThat(changed).doesNotContain("title", "body"));
        }

        @Test
        void shouldKeepTheDiscussionWhenGitLabCouldNotBeRead() {
            receive(
                    update(AT.plusSeconds(60), attributes -> {}),
                    reading(() -> GraphQlResponses.of(null, List.of(GraphQlResponses.error("Internal server error")))));

            assertUnresolved();
        }

        @Test
        void shouldKeepTheDiscussionWhenTheProjectLeftTheWorkspaceDuringTheRead() {
            receive(update(AT.plusSeconds(60), attributes -> {}), reading(() -> {
                jdbc.update(
                        "DELETE FROM gitlab.connected_project WHERE workspace_id = ? AND native_id = ?",
                        workspaceId,
                        project.getNativeId());
                return resolved();
            }));

            assertUnresolved();
        }

        /**
         * A sync holds the connection before the merge request, as in GitLabMergeRequestSyncService. While it
         * writes the author and indexes the change, a delivery and a disconnect both need the same connection.
         */
        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void shouldFinishTheSyncBeforeTheDeliveryAndDisconnect(boolean resolution, @Autowired ConnectionLocks locks) {
            var sync = discussionSync(this::resolved);
            var read = Objects.requireNonNull(
                    sync.readThreadResolutions(workspaceId, project.getPathWithNamespace(), IID, mergeRequestId));
            var page = page();
            page.updatedAt = AT.plusSeconds(60).toString();

            var grant = admission.capture(workspaceId, project).orElseThrow();
            var met = meetings.meet(
                    Tx.stopping(
                            () -> admission
                                    .write(grant, () -> sync(page, Instant.now()))
                                    .orElseThrow(),
                            "for no key update"),
                    Tx.running(() -> {
                        if (resolution)
                            transactions.executeWithoutResult(
                                    status -> sync.applyThreadResolutions(project, IID, read));
                        else deliver(noteHandler, requestForChanges());
                        return "written";
                    }),
                    Tx.running(() -> transactions.execute(status -> {
                        // This is the exclusive grant a disconnect needs. It must see the sync's committed write.
                        assertThat(locks.hold(workspaceId, grant.connection().fencingToken()))
                                .isPresent();
                        return Objects.requireNonNull(stored().getUpdatedAt());
                    })));

            assertThat(met.secondWaited()).isTrue();
            assertThat(met.third()).isEqualTo(AT.plusSeconds(60));
            if (resolution) assertThat(resolution()).containsEntry("resolved_by_id", author.getId());
        }

        private GitLabNoteEventDTO requestForChanges() {
            var payload = payload("note.mergerequest.system.requested_changes");
            attributes(payload)
                    .put("id", nativeId())
                    .put("author_id", author.getNativeId())
                    .put("project_id", project.getNativeId())
                    .put("noteable_id", mergeRequestId);
            by(payload, author);
            ((ObjectNode) payload.get("merge_request"))
                    .put("id", mergeRequestId)
                    .put("iid", IID)
                    .put("author_id", author.getNativeId())
                    .put("target_project_id", project.getNativeId());
            return mapper.treeToValue(payload, GitLabNoteEventDTO.class);
        }

        private Map<String, @Nullable Object> resolution() {
            return jdbc.queryForMap(
                    "SELECT resolved, resolved_by_id FROM gitlab.discussion WHERE merge_request_id = ?",
                    stored().getId());
        }

        private void assertUnresolved() {
            assertThat(resolution().get("resolved")).isNotEqualTo(true);
        }

        private GitLabMergeRequestEventHandler reading(Supplier<ClientGraphQlResponse> answer) {
            return handler(discussionSync(answer));
        }

        private ClientGraphQlResponse resolved() {
            Map<String, @Nullable Object> note = new HashMap<>(Map.of(
                    "id",
                    "gid://gitlab/DiffNote/" + nativeId(),
                    "body",
                    "Please handle the error here.",
                    "system",
                    false,
                    "internal",
                    false,
                    "position",
                    Map.of("filePath", "Files.java", "newPath", "Files.java", "newLine", 3),
                    "author",
                    person(reviewer),
                    "createdAt",
                    AT.toString(),
                    "updatedAt",
                    AT.toString()));
            Map<String, @Nullable Object> discussion = new HashMap<>(Map.of(
                    "id", discussionId,
                    "resolved", true,
                    "resolvedAt", AT.plusSeconds(50).toString(),
                    "resolvedBy", person(author),
                    "notes", Map.of("pageInfo", Map.of("hasNextPage", false), "nodes", List.of(note))));
            assertVendorCouldReturn(
                    GITLAB,
                    "GetMergeRequestDiscussions",
                    "project.mergeRequest.discussions.nodes",
                    List.of(discussion));
            return GraphQlResponses.of(
                    Map.of(
                            "project",
                            Map.of(
                                    "mergeRequest",
                                    Map.of(
                                            "id",
                                            "gid://gitlab/MergeRequest/" + mergeRequestId,
                                            "discussions",
                                            Map.of(
                                                    "pageInfo",
                                                    Map.of("hasNextPage", false),
                                                    "nodes",
                                                    List.of(discussion))))),
                    List.of());
        }

        private static Map<String, Object> person(ProviderUser user) {
            return Map.of("id", "gid://gitlab/User/" + user.getNativeId(), "username", user.getLogin());
        }
    }

    private GitLabMergeRequestEventHandler handler(GitLabDiscussionSyncService discussionReader) {
        return new GitLabMergeRequestEventHandler(
                processor,
                readiness,
                contexts,
                closingIssues,
                readinessReader,
                discussionReader,
                transactions,
                mock(GitLabDeliveries.class));
    }

    private GitLabDiscussionSyncService discussionSync(Supplier<ClientGraphQlResponse> answer) {
        var clients = mock(GitLabGraphQlClientProvider.class);
        when(clients.forScope(any(), any())).thenReturn(ScriptedGraphQlClient.of(request -> Mono.fromSupplier(answer)));
        return new GitLabDiscussionSyncService(clients, responses, writer, properties, admission, mergeRequests);
    }

    private void receive(GitLabMergeRequestEventDTO event) {
        receive(event, Instant.now());
    }

    private void receive(GitLabMergeRequestEventDTO event, Instant receivedAt) {
        deliver(handler(discussionReader), event, receivedAt);
    }

    private void receive(GitLabMergeRequestEventDTO event, GitLabMergeRequestEventHandler handler) {
        deliver(handler, event, Instant.now());
    }

    private void deliver(EventHandler handler, Object event) {
        deliver(handler, event, Instant.now());
    }

    private void deliver(EventHandler handler, Object event, Instant receivedAt) {
        new GitLabRouteTestFixtures.Deliveries(
                        connections,
                        connectionSettings,
                        admission,
                        mapper,
                        transactions,
                        "https://gitlab.example.org",
                        proofs)
                .handle(
                        workspaces.findById(workspaceId).orElseThrow(),
                        project,
                        event,
                        () -> TestEventAttempt.handleIn(
                                workspaceId,
                                connectionId,
                                handler,
                                event,
                                new TestEventAttempt(receivedAt, transactions, false)));
    }

    private GitLabItemWrite<MergeRequest> sync(MergeRequestPage page, Instant requestedAt) {
        return processor.processFromSync(
                page.data(), ProcessingContext.forSync(workspaceId, project).withObservedAt(requestedAt));
    }

    private MergeRequestPage page() {
        var page = new MergeRequestPage(mergeRequestId, IID, Objects.requireNonNull(author.getNativeId()));
        page.authorName = author.getLogin();
        return page;
    }

    private GitLabMergeRequestEventDTO update(Instant at, Consumer<ObjectNode> change) {
        return event("merge_request.update", attributes -> {
            attributes.put("updated_at", at.toString());
            change.accept(attributes);
        });
    }

    private GitLabMergeRequestEventDTO event(String fixture, Consumer<ObjectNode> change) {
        var payload = mergeRequest(fixture);
        change.accept(attributes(payload));
        return mapper.treeToValue(payload, GitLabMergeRequestEventDTO.class);
    }

    /** The recorded event, about the test's own merge request, which its author opened and works on. */
    private ObjectNode mergeRequest(String fixture) {
        var payload = payload(fixture);
        var attributes = attributes(payload);
        attributes
                .put("id", mergeRequestId)
                .put("iid", IID)
                .put("author_id", author.getNativeId())
                .put("target_project_id", project.getNativeId())
                .put("source_project_id", project.getNativeId());
        head(attributes, HEAD);
        payload.putObject("changes");
        payload.remove(List.of("reviewers", "assignees"));
        by(payload, author);
        return payload;
    }

    private static void head(ObjectNode attributes, String head) {
        ((ObjectNode) attributes.get("last_commit")).put("id", head);
    }

    private static void by(ObjectNode payload, ProviderUser person) {
        payload.putObject("user")
                .put("id", person.getNativeId())
                .put("username", person.getLogin())
                .put("name", person.getLogin())
                .put("avatar_url", "");
    }

    private static ObjectNode attributes(ObjectNode payload) {
        return (ObjectNode) payload.get("object_attributes");
    }

    private ObjectNode payload(String fixture) {
        try {
            var payload = (ObjectNode) mapper.readTree(
                    new ClassPathResource("integrations/gitlab/" + fixture + ".json").getContentAsByteArray());
            ((ObjectNode) payload.get("project"))
                    .put("id", project.getNativeId())
                    .put("path_with_namespace", project.getPathWithNamespace());
            if (payload.has("project_id")) payload.put("project_id", project.getNativeId());
            return payload;
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }

    private void readFrom(GitLabMergeRequestReadinessReader.Facts facts) {
        when(readinessReader.read(any(), any(), anyInt())).thenReturn(facts);
    }

    private GitLabMergeRequestReadinessReader.Facts facts(
            MergeRequest stored,
            String head,
            boolean approved,
            @Nullable List<GitLabUserLookup> approvers,
            @Nullable String base) {
        return new GitLabMergeRequestReadinessReader.Facts(
                project.getNativeId(),
                mergeRequestId,
                "opened",
                Objects.requireNonNull(stored.getUpdatedAt()),
                head,
                true,
                "MERGEABLE",
                approved,
                GitLabHeadPipeline.NOT_CAPTURED,
                List.of(),
                approvers,
                GitLabMergeRequestReadinessReader.Merge.UNKNOWN,
                null,
                base == null ? null : new GitLabMergeRequestReadinessReader.DiffRefs(head, base));
    }

    private static GitLabUserLookup lookup(ProviderUser user) {
        return GitLabUserLookup.of(
                "gid://gitlab/User/" + user.getNativeId(), user.getLogin(), user.getLogin(), null, null, false);
    }

    /** GitLab gives milliseconds. PostgreSQL would round a finer time up, and the event would look older than its row. */
    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MILLIS);
    }

    private static String head(MergeRequest stored) {
        return Objects.requireNonNull(stored.getHeadSha());
    }

    private void erase(ProviderUser person) {
        databaseTestUtils.erase(serverId, String.valueOf(person.getNativeId()), null);
    }

    private void delete(GitLabDeletedItem.Kind kind) {
        transactions.executeWithoutResult(status -> deletedItems.add(project.getId(), kind, List.of(mergeRequestId)));
    }

    private MergeRequest stored() {
        return mergeRequests.findByServerIdAndNativeId(serverId, mergeRequestId).orElseThrow();
    }

    private Map<String, @Nullable Object> row() {
        return jdbc.queryForMap(
                "SELECT * FROM gitlab.merge_request WHERE server_id = ? AND native_id = ?", serverId, mergeRequestId);
    }

    private int rows() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM gitlab.merge_request WHERE server_id = ? AND native_id = ?",
                Integer.class,
                serverId,
                mergeRequestId));
    }

    private <T extends ScmDomainEvent.ContextualEvent> List<T> reported(Class<T> type) {
        return events.inRepository(type, project.getId());
    }
}
