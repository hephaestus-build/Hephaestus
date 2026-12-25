package de.tum.cit.aet.hephaestus.work.scm.gitlab.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.issue.GitLabIssueProcessor;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.issue.dto.GitLabIssueEventDTO;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabHeadPipeline;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabMergeRequestProcessor;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.dto.GitLabMergeRequestEventDTO;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * GitLab lets an admin create an issue at the number of a deleted one. The mirror still holds the deleted item's row,
 * tombstoned by the deletion sweep or still live until it runs, with the feedback, events and references of the deleted
 * item. Only a sync can give the number of a tombstoned item to a new row (#6210).
 */
@Tag("integration")
class GitLabIidReuseIntegrationTest extends BaseIntegrationTest {

    /** An instance of its own, so the recorded names and ids belong to this test alone. */
    private final String gitLabUrl = "https://" + Unique.name("gitlab") + ".example.test";

    private static final Instant CREATED = Instant.parse("2026-03-01T10:00:00Z");

    /** When the list that hid an item started, by the clock of GitLab. */
    private static final Instant LISTED = CREATED.plusSeconds(3600);

    private static final int IID = 5;
    private static final long ITEM_A = 1001L;
    private static final long ITEM_B = 2002L;
    private static final String TITLE_A = "The deleted item";

    @Autowired
    private GitLabIssueProcessor issues;

    @Autowired
    private GitLabMergeRequestProcessor mergeRequests;

    @Autowired
    private IssueRepository issueRepository;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private SharedEventRecorder events;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbc;

    private IdentityProvider provider;
    private Repository repository;
    private Workspace workspace;

    @BeforeEach
    void setUp() {
        provider = IdentityProviderFixtures.provider(providers, IdentityProviderType.GITLAB, gitLabUrl);
        repository = projectOn(provider);
        workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(Unique.name("gitlab-iid-reuse")));
    }

    private Repository projectOn(IdentityProvider host) {
        Repository project = new Repository();
        project.setNativeId(990001L);
        project.setName("widgets");
        project.setNameWithOwner("acme/widgets");
        project.setHtmlUrl(host.getServerUrl() + "/acme/widgets");
        project.setVisibility(Repository.Visibility.PRIVATE);
        project.setPushedAt(CREATED);
        project.setCreatedAt(CREATED);
        project.setUpdatedAt(CREATED);
        project.setProviderId(Objects.requireNonNull(host.getId()));
        return repositories.save(project);
    }

    @Nested
    class Issues {

        @Test
        void shouldLeaveALiveIssueAloneWhenASyncReadsAnotherIssueAtItsNumber() {
            Row before = storeIssueA(false);

            for (long secondsNewer : new long[] {86400, 0, -60}) {
                var result = issues.processFromSync(
                        issueSync(ITEM_B, "The new issue", CREATED.plusSeconds(secondsNewer)), syncContext());

                assertThat(result).as("%d s newer", secondsNewer).isInstanceOf(GitLabItemWrite.HeldByAnother.class);
                assertUnchanged("ISSUE", before);
            }
            assertThat(events.inRepository(ScmDomainEvent.IssueEvent.class, repository.getId()))
                    .isEmpty();
        }

        @ParameterizedTest
        @ValueSource(longs = {86400, 0, -60})
        void shouldKeepTheOriginalIssueWhenAnotherTakesItsNumber(long secondsNewer) throws IOException {
            Row original = storeIssueA(true);
            long itemId = recordItem("scm.issue", original);
            var replacement = issueSync(ITEM_B, "The new issue", CREATED.plusSeconds(secondsNewer));

            var result = issues.processFromSync(replacement, syncContext());

            assertThat(result).isInstanceOf(GitLabItemWrite.Stored.class);
            Row current = assertReplacement("ISSUE", original, "The new issue");
            assertItemSource(itemId, original);
            issues.processFromSync(replacement, syncContext());
            assertThat(issues.processUpdated(
                            issueHook("update", ITEM_A, CREATED.plusSeconds(90000)), webhookContext("update")))
                    .isNull();
            assertThat(row("ISSUE")).isEqualTo(current);

            issueRepository.tombstoneIssuesByRepositoryIdAndNumbers(repository.getId(), List.of(IID), Instant.now());
            assertThat(issues.processFromSync(issueSync(ITEM_A, TITLE_A, CREATED.plusSeconds(90000)), syncContext()))
                    .isInstanceOf(GitLabItemWrite.HeldByAnother.class);
            assertThat(row("ISSUE").id()).isEqualTo(current.id());
            assertThat(row("ISSUE").deletedAt()).isNotNull();
            assertRetired("ISSUE", original);
        }

        @Test
        void shouldRejectRetiringALiveIssueInTheDatabase() {
            Row live = storeIssueA(false);

            assertThatThrownBy(() -> jdbc.update("UPDATE issue SET retired = true WHERE id = ?", live.id()))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("ck_issue_retired_deleted");
            assertUnchanged("ISSUE", live);
        }

        @Test
        void shouldRejectTwoCurrentRowsEvenWhenTheOriginalIsStillMarkedDeleted() {
            Row original = storeIssueA(true);
            issues.processFromSync(issueSync(ITEM_B, "The new issue", CREATED), syncContext());
            Row current = assertReplacement("ISSUE", original, "The new issue");

            assertThatThrownBy(() -> jdbc.update("UPDATE issue SET retired = false WHERE id = ?", original.id()))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("uq_issue_current_number");
            assertRetired("ISSUE", original);
            assertThat(row("ISSUE")).isEqualTo(current);
        }

        @Test
        void shouldRollBackRetirementWithTheReplacement() {
            Row original = storeIssueA(true);
            transactionTemplate.executeWithoutResult(status -> {
                var result = issues.processFromSync(issueSync(ITEM_B, "The new issue", CREATED), syncContext());
                assertThat(result).isInstanceOf(GitLabItemWrite.Stored.class);
                assertReplacement("ISSUE", original, "The new issue");
                status.setRollbackOnly();
            });
            assertUnchanged("ISSUE", original);
        }

        @Test
        void shouldNotTreatConfidentialityAsProofOfDeletion() {
            storeIssueA(false);
            issues.processFromSync(confidentialSync(ITEM_A, CREATED.plusSeconds(60)), syncContext());
            Row hidden = row("ISSUE");
            assertThat(issues.processFromSync(issueSync(ITEM_B, "Another", CREATED.plusSeconds(120)), syncContext()))
                    .isInstanceOf(GitLabItemWrite.HeldByAnother.class);
            assertUnchanged("ISSUE", hidden);
        }

        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void shouldLeaveTheStoredIssueAloneWhenAHookNamesAnotherIssueAtItsNumber(boolean tombstoned)
                throws IOException {
            Row before = storeIssueA(tombstoned);
            var hooks = tombstoned
                    ? List.of("open 86400", "update 86400", "close 86400", "reopen 86400")
                    : List.of("open 86400", "update 86400", "close 86400", "reopen 86400", "update 0", "update -60");
            assertThat(hooks).allSatisfy(row -> {
                String[] parts = row.split(" ", 2);
                String action = parts[0];
                long secondsNewer = Long.parseLong(parts[1]);
                GitLabIssueEventDTO hook = issueHook(action, ITEM_B, CREATED.plusSeconds(secondsNewer));
                ProcessingContext context = webhookContext(action);

                var result = switch (action) {
                    case "update" -> issues.processUpdated(hook, context);
                    case "close" -> issues.processClosed(hook, context);
                    case "reopen" -> issues.processReopened(hook, context);
                    default -> issues.process(hook, context);
                };

                assertThat(result).isNull();
                assertUnchanged("ISSUE", before);
                assertThat(jdbc.queryForObject(
                                "SELECT count(*) FROM issue_label WHERE issue_id = ?", Long.class, before.id()))
                        .as("the webhook's labels stay off the stored issue")
                        .isZero();
                assertThat(events.inRepository(ScmDomainEvent.IssueEvent.class, repository.getId()))
                        .isEmpty();
            });
        }

        @Test
        void shouldNotTombstoneTheStoredIssueWhenAConfidentialHookNamesAnotherIssue() throws IOException {
            Row before = storeIssueA(false);

            boolean purged = issues.purgeConfidential(confidentialHook(ITEM_B), webhookContext("update"));

            assertThat(purged).isFalse();
            assertUnchanged("ISSUE", before);
        }

        @Test
        void shouldTombstoneTheStoredIssueWhenAConfidentialHookNamesIt() throws IOException {
            Row before = storeIssueA(false);

            boolean purged = issues.purgeConfidential(confidentialHook(ITEM_A), webhookContext("update"));

            assertThat(purged).isTrue();
            assertThat(row("ISSUE").deletedAt()).isNotNull();
            assertThat(row("ISSUE").id()).isEqualTo(before.id());
        }

        @Test
        void shouldHideTheStoredIssueWhenASyncReadsItAsConfidential() {
            Row before = storeIssueA(false);

            var result = issues.processFromSync(confidentialSync(ITEM_A, CREATED.plusSeconds(60)), syncContext());

            assertThat(result).isInstanceOf(GitLabItemWrite.Skipped.class);
            assertThat(row("ISSUE").deletedAt()).isNotNull();
            assertThat(row("ISSUE").id()).isEqualTo(before.id());
        }

        @Test
        void shouldLeaveTheStoredIssueAloneWhenASyncReadsAnotherConfidentialIssueAtItsNumber() {
            Row before = storeIssueA(false);

            issues.processFromSync(confidentialSync(ITEM_B, CREATED.plusSeconds(60)), syncContext());

            assertUnchanged("ISSUE", before);
        }

        @Test
        void shouldStoreNothingWhenASyncReadsAnUnknownConfidentialIssue() {
            issues.processFromSync(confidentialSync(ITEM_A, CREATED), syncContext());

            assertThat(issueRepository.findByRepositoryIdAndNumber(repository.getId(), IID))
                    .isEmpty();
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void shouldKeepTheIssueHiddenWhenAnOlderPublicReadArrivesLate(boolean hiddenByHook) throws IOException {
            storeIssueA(false);
            if (hiddenByHook) issues.purgeConfidential(confidentialHook(ITEM_A), webhookContext("update"));
            else issues.processFromSync(confidentialSync(ITEM_A, CREATED.plusSeconds(60)), syncContext());

            issues.processFromSync(issueSync(ITEM_A, TITLE_A, CREATED), syncContext());

            assertThat(row("ISSUE").deletedAt()).isNotNull();
        }

        @Test
        void shouldKeepThePublicVersionHiddenAfterAnUndatedConfidentialRead() throws IOException {
            storeIssueA(false);
            issues.processFromSync(confidentialSync(ITEM_A, null), syncContext());

            assertThat(row("ISSUE").deletedAt()).isNotNull();
            assertThat(issues.process(issueHook("update", ITEM_A, CREATED), webhookContext("update")))
                    .isNull();
            assertThat(row("ISSUE").deletedAt()).isNotNull();
        }

        @Test
        void shouldKeepTheLatestConfidentialVersionEvenWhenTheIssueWasAlreadyHidden() {
            storeIssueA(true);
            issues.processFromSync(confidentialSync(ITEM_A, CREATED.plusSeconds(60)), syncContext());
            issues.processFromSync(confidentialSync(ITEM_A, CREATED.plusSeconds(120)), syncContext());

            for (long offset : List.of(90L, 120L)) {
                var result =
                        issues.processFromSync(issueSync(ITEM_A, TITLE_A, CREATED.plusSeconds(offset)), syncContext());
                assertThat(result).isInstanceOf(GitLabItemWrite.Skipped.class);
                assertThat(row("ISSUE").deletedAt()).isNotNull();
            }
        }

        @Test
        void shouldShowTheIssueAgainWhenALaterReadFindsItPublic() {
            storeIssueA(false);
            issues.processFromSync(confidentialSync(ITEM_A, CREATED.plusSeconds(60)), syncContext());

            issues.processFromSync(issueSync(ITEM_A, TITLE_A, CREATED.plusSeconds(120)), syncContext());

            assertThat(row("ISSUE").deletedAt()).isNull();
        }

        @Test
        void shouldKeepTheIssueVisibleWhenAnOlderConfidentialReadArrivesLate() {
            storeIssueA(false);
            issues.processFromSync(issueSync(ITEM_A, TITLE_A, CREATED.plusSeconds(120)), syncContext());

            issues.processFromSync(confidentialSync(ITEM_A, CREATED.plusSeconds(60)), syncContext());

            assertThat(row("ISSUE").deletedAt()).isNull();
        }

        @Test
        void shouldReviveTheTombstonedIssueWhenTheSameIssueIsReadAgain() {
            Row before = storeIssueA(true);

            var result = issues.processFromSync(issueSync(ITEM_A, TITLE_A, CREATED.plusSeconds(60)), syncContext());

            assertThat(result).isInstanceOf(GitLabItemWrite.Stored.class);
            Row after = row("ISSUE");
            assertThat(after).isEqualTo(new Row(before.id(), ITEM_A, before.title(), null));
        }

        @ParameterizedTest
        @CsvSource({"open, -1, true", "update, -1, true", "close, 0, true", "reopen, -1, true", "update, 1, false"})
        void shouldShowADeletedIssueOnlyForAChangeAfterTheListThatHidIt(
                String action, long secondsAfterTheList, boolean hidden) throws IOException {
            storeIssueA(false);
            issueRepository.tombstoneIssuesByRepositoryIdAndNumbers(repository.getId(), List.of(IID), LISTED);
            Row deleted = row("ISSUE");
            var hook = issueHook(action, ITEM_A, LISTED.plusSeconds(secondsAfterTheList));
            var context = webhookContext(action);

            var result = switch (action) {
                case "update" -> issues.processUpdated(hook, context);
                case "close" -> issues.processClosed(hook, context);
                case "reopen" -> issues.processReopened(hook, context);
                default -> issues.process(hook, context);
            };

            if (hidden) {
                assertThat(result).isNull();
                assertUnchanged("ISSUE", deleted);
                assertThat(events.inRepository(ScmDomainEvent.IssueEvent.class, repository.getId()))
                        .isEmpty();
            } else {
                assertThat(result).isNotNull();
                assertThat(row("ISSUE").deletedAt()).isNull();
            }
        }

        @Test
        void shouldKeepTheOriginalIssueThroughDelayedHooksAndRepeatedAttemptsToUseItsNumber() throws IOException {
            Row original = storeIssueA(true);
            var replacement = issueHook("open", ITEM_B, CREATED.plusSeconds(120));
            var delayed = issueHook("update", ITEM_A, CREATED.minusSeconds(60));

            issues.processUpdated(delayed, webhookContext("update"));
            assertUnchanged("ISSUE", original);
            assertThat(issues.process(replacement, webhookContext("open"))).isNull();
            issues.processUpdated(delayed, webhookContext("update"));
            assertUnchanged("ISSUE", original);

            assertThat(issues.processFromSync(issueSync(ITEM_A, TITLE_A, CREATED.plusSeconds(60)), syncContext()))
                    .isInstanceOf(GitLabItemWrite.Stored.class);
            Row restored = row("ISSUE");
            assertThat(restored).isEqualTo(new Row(original.id(), ITEM_A, original.title(), null));

            assertThat(issues.process(replacement, webhookContext("open"))).isNull();
            issues.processUpdated(delayed, webhookContext("update"));
            assertUnchanged("ISSUE", restored);
        }

        @Test
        void shouldKeepAnotherIssueOutOfARowThatHasNoVersion() {
            transactionTemplate.executeWithoutResult(status -> upsertIssueRow(ITEM_A, TITLE_A, null, true));

            Integer written = transactionTemplate.execute(
                    status -> upsertIssueRow(ITEM_B, "The new issue", CREATED.plusSeconds(60), true));

            assertThat(written).isZero();
            assertThat(row("ISSUE").nativeId()).isEqualTo(ITEM_A);
            assertThat(row("ISSUE").title()).isEqualTo(TITLE_A);
        }

        @Test
        void shouldLetAGitHubWriteTakeTheRowAsBefore() {
            transactionTemplate.executeWithoutResult(status -> upsertIssueRow(ITEM_A, TITLE_A, CREATED, false));

            Integer written = transactionTemplate.execute(
                    status -> upsertIssueRow(ITEM_B, "The new issue", CREATED.plusSeconds(60), false));

            assertThat(written).isOne();
            assertThat(row("ISSUE").title()).isEqualTo("The new issue");
        }

        private Row storeIssueA(boolean tombstoned) {
            assertThat(issues.processFromSync(issueSync(ITEM_A, TITLE_A, CREATED), syncContext()))
                    .isInstanceOf(GitLabItemWrite.Stored.class);
            if (tombstoned) {
                issueRepository.tombstoneIssuesByRepositoryIdAndNumbers(
                        repository.getId(), List.of(IID), Instant.now());
            }
            events.clear();
            return row("ISSUE");
        }

        private int upsertIssueRow(long nativeId, String title, @Nullable Instant updatedAt, boolean sameItemOnly) {
            return issueRepository.upsertCore(
                    nativeId,
                    Objects.requireNonNull(provider.getId()),
                    IID,
                    title,
                    null,
                    "OPEN",
                    null,
                    null,
                    null,
                    null,
                    0,
                    Instant.now(),
                    CREATED,
                    updatedAt,
                    null,
                    repository.getId(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    sameItemOnly);
        }
    }

    @Nested
    class MergeRequests {

        @Test
        void shouldLeaveALiveMergeRequestAloneWhenASyncReadsAnotherAtItsNumber() {
            Row before = storeMergeRequestA(false);

            for (long secondsNewer : new long[] {86400, 0, -60}) {
                var result = mergeRequests.processFromSync(
                        mergeRequestSync(ITEM_B, "The new merge request", CREATED.plusSeconds(secondsNewer)),
                        syncContext());

                assertThat(result).as("%d s newer", secondsNewer).isInstanceOf(GitLabItemWrite.HeldByAnother.class);
                assertUnchanged("PULL_REQUEST", before);
            }
            assertThat(events.inRepository(ScmDomainEvent.PullRequestEvent.class, repository.getId()))
                    .isEmpty();
        }

        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void shouldLeaveTheStoredMergeRequestAloneWhenAHookNamesAnotherAtItsNumber(boolean tombstoned)
                throws IOException {
            Row before = storeMergeRequestA(tombstoned);
            var hooks = tombstoned
                    ? List.of("open 86400", "update 86400", "merge 86400")
                    : List.of(
                            "open 86400",
                            "update 86400",
                            "close 86400",
                            "reopen 86400",
                            "merge 86400",
                            "approved 86400",
                            "unapproved 86400",
                            "update 0",
                            "update -60");
            assertThat(hooks).allSatisfy(row -> {
                String[] parts = row.split(" ", 2);
                String action = parts[0];
                long secondsNewer = Long.parseLong(parts[1]);
                GitLabMergeRequestEventDTO hook = mergeRequestHook(action, ITEM_B, CREATED.plusSeconds(secondsNewer));
                ProcessingContext context = webhookContext(action);

                var result = switch (action) {
                    case "close" -> mergeRequests.processClosed(hook, context);
                    case "reopen" -> mergeRequests.processReopened(hook, context);
                    case "merge" -> mergeRequests.processMerged(hook, context);
                    case "approved" -> mergeRequests.processApproved(hook, context);
                    case "unapproved" -> mergeRequests.processUnapproved(hook, context);
                    default -> mergeRequests.process(hook, context);
                };

                assertThat(result).isNull();
                assertUnchanged("PULL_REQUEST", before);
                assertThat(jdbc.queryForObject(
                                "SELECT head_ref_oid FROM issue WHERE id = ?", String.class, before.id()))
                        .as("the webhook's head stays off the stored merge request")
                        .isEqualTo("a".repeat(40));
                assertThat(mergeRequests.storedVersion(repository, IID, ITEM_B))
                        .as("nothing read after the webhook may be written to the stored merge request")
                        .isEmpty();
                assertThat(events.inRepository(ScmDomainEvent.PullRequestEvent.class, repository.getId()))
                        .isEmpty();
            });
        }

        @ParameterizedTest
        @ValueSource(longs = {86400, 0, -60})
        void shouldKeepTheOriginalMergeRequestWhenAnotherTakesItsNumber(long secondsNewer) throws IOException {
            Row original = storeMergeRequestA(true);
            long itemId = recordItem("scm.pull_request", original);
            var replacement = mergeRequestSync(ITEM_B, "Another merge request", CREATED.plusSeconds(secondsNewer));
            assertThat(mergeRequests.processFromSync(replacement, syncContext()))
                    .isInstanceOf(GitLabItemWrite.Stored.class);
            Row current = assertReplacement("PULL_REQUEST", original, "Another merge request");
            assertItemSource(itemId, original);
            mergeRequests.processFromSync(replacement, syncContext());
            assertThat(mergeRequests.processClosed(
                            mergeRequestHook("close", ITEM_A, CREATED.plusSeconds(90000)), webhookContext("close")))
                    .isNull();
            assertThat(row("PULL_REQUEST")).isEqualTo(current);
            assertThat(mergeRequests.storedVersion(repository, IID, ITEM_A)).isEmpty();
            assertThat(mergeRequests.storedVersion(repository, IID, ITEM_B)).isPresent();

            issueRepository.tombstonePullRequestsByRepositoryIdAndNumbers(
                    repository.getId(), List.of(IID), Instant.now());
            assertThat(mergeRequests.processFromSync(
                            mergeRequestSync(ITEM_A, TITLE_A, CREATED.plusSeconds(90000)), syncContext()))
                    .isInstanceOf(GitLabItemWrite.HeldByAnother.class);
            assertThat(row("PULL_REQUEST").id()).isEqualTo(current.id());
            assertThat(row("PULL_REQUEST").deletedAt()).isNotNull();
            assertRetired("PULL_REQUEST", original);
        }

        @Test
        void shouldReviveTheTombstonedMergeRequestWhenTheSameOneIsReadAgain() {
            Row before = storeMergeRequestA(true);
            var replacement = mergeRequestSync(ITEM_B, "Another merge request", CREATED.plusSeconds(120));

            var result = mergeRequests.processFromSync(
                    mergeRequestSync(ITEM_A, TITLE_A, CREATED.plusSeconds(60)), syncContext());

            assertThat(result).isInstanceOf(GitLabItemWrite.Stored.class);
            Row after = row("PULL_REQUEST");
            assertThat(after).isEqualTo(new Row(before.id(), ITEM_A, before.title(), null));

            assertThat(mergeRequests.processFromSync(replacement, syncContext()))
                    .isInstanceOf(GitLabItemWrite.HeldByAnother.class);
            assertUnchanged("PULL_REQUEST", after);
        }

        @ParameterizedTest
        @CsvSource({"update, -1, true", "merge, -1, true", "approved, 0, true", "update, 1, false"})
        void shouldShowADeletedMergeRequestOnlyForAChangeAfterTheListThatHidIt(
                String action, long secondsAfterTheList, boolean hidden) throws IOException {
            storeMergeRequestA(false);
            issueRepository.tombstonePullRequestsByRepositoryIdAndNumbers(repository.getId(), List.of(IID), LISTED);
            Row deleted = row("PULL_REQUEST");
            var hook = mergeRequestHook(action, ITEM_A, LISTED.plusSeconds(secondsAfterTheList));
            var context = webhookContext(action);

            var result = switch (action) {
                case "merge" -> mergeRequests.processMerged(hook, context);
                case "approved" -> mergeRequests.processApproved(hook, context);
                default -> mergeRequests.process(hook, context);
            };

            if (hidden) {
                assertThat(result).isNull();
                assertUnchanged("PULL_REQUEST", deleted);
                assertThat(events.inRepository(ScmDomainEvent.PullRequestEvent.class, repository.getId()))
                        .isEmpty();
            } else {
                assertThat(result).isNotNull();
                assertThat(row("PULL_REQUEST").deletedAt()).isNull();
            }
        }

        @Test
        void shouldNotOfferTheMergeOfADeletedMergeRequest() throws IOException {
            storeMergeRequestA(false);
            mergeRequests.processMerged(
                    mergeRequestHook("merge", ITEM_A, CREATED.plusSeconds(60)), webhookContext("merge"));
            assertThat(mergeRequests.offerMerge(repository, IID, webhookContext("merge")))
                    .isTrue();

            issueRepository.tombstonePullRequestsByRepositoryIdAndNumbers(repository.getId(), List.of(IID), LISTED);

            assertThat(mergeRequests.offerMerge(repository, IID, webhookContext("merge")))
                    .isFalse();
        }

        private Row storeMergeRequestA(boolean tombstoned) {
            assertThat(mergeRequests.processFromSync(mergeRequestSync(ITEM_A, TITLE_A, CREATED), syncContext()))
                    .isInstanceOf(GitLabItemWrite.Stored.class);
            if (tombstoned) {
                issueRepository.tombstonePullRequestsByRepositoryIdAndNumbers(
                        repository.getId(), List.of(IID), Instant.now());
            }
            events.clear();
            return row("PULL_REQUEST");
        }
    }

    @Test
    void shouldKeepTheSameIssueIdIndependentOnTwoGitLabInstances() {
        var otherProvider = IdentityProviderFixtures.provider(
                providers, IdentityProviderType.GITLAB, "https://" + Unique.name("other-gitlab") + ".example.test");
        var otherRepository = projectOn(otherProvider);
        var otherContext = ProcessingContext.forSync(workspace.getId(), otherRepository, IdentityProviderType.GITLAB);

        assertThat(issues.processFromSync(issueSync(ITEM_A, TITLE_A, CREATED), syncContext()))
                .isInstanceOf(GitLabItemWrite.Stored.class);
        Row original = row("ISSUE");
        var other =
                issues.processFromSync(issueSync(ITEM_A, "Other issue", CREATED, otherRepository, false), otherContext);
        assertThat(other).isInstanceOf(GitLabItemWrite.Stored.class);
        assertThat(Objects.requireNonNull(other.item()).getId()).isNotEqualTo(original.id());
        assertThat(row("ISSUE")).isEqualTo(original);
    }

    @Test
    void shouldStoreAnIssueAndAMergeRequestAtTheSameNumber() {
        // GitLab numbers issues and merge requests apart: issue #5 and merge request !5 are two items.
        assertThat(issues.processFromSync(issueSync(ITEM_A, TITLE_A, CREATED), syncContext()))
                .isInstanceOf(GitLabItemWrite.Stored.class);
        assertThat(mergeRequests.processFromSync(mergeRequestSync(ITEM_B, "The merge request", CREATED), syncContext()))
                .isInstanceOf(GitLabItemWrite.Stored.class);

        assertThat(row("ISSUE").nativeId()).isEqualTo(ITEM_A);
        assertThat(row("PULL_REQUEST").nativeId()).isEqualTo(ITEM_B);
    }

    private void assertUnchanged(String type, Row before) {
        Row after = row(type);
        assertThat(after).as("the stored item keeps its row as it was").isEqualTo(before);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM issue WHERE repository_id = ? AND native_id = ?",
                        Long.class,
                        repository.getId(),
                        ITEM_B))
                .as("the new item stays unstored")
                .isZero();
    }

    private long recordItem(String kind, Row original) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_id,created_at) VALUES (?,?,?,now()) RETURNING id",
                Long.class,
                workspace.getId(),
                kind,
                original.id()));
    }

    private void assertItemSource(long itemId, Row original) {
        assertThat(jdbc.queryForObject(
                        "SELECT source_id FROM item WHERE workspace_id = ? AND id = ?",
                        Long.class,
                        workspace.getId(),
                        itemId))
                .isEqualTo(original.id());
    }

    private Row assertReplacement(String type, Row original, String newTitle) {
        assertRetired(type, original);
        Row current = row(type);
        assertThat(current.id()).isNotEqualTo(original.id());
        assertThat(current).isEqualTo(new Row(current.id(), ITEM_B, newTitle, null));
        return current;
    }

    private void assertRetired(String type, Row original) {
        assertThat(original.deletedAt()).isNotNull();
        assertThat(readRow(type, true)).isEqualTo(original);
    }

    private Row row(String type) {
        return readRow(type, false);
    }

    private Row readRow(String type, boolean retired) {
        List<Map<String, @Nullable Object>> rows = jdbc.queryForList(
                "SELECT id, native_id, title, deleted_at FROM issue"
                        + " WHERE repository_id = ? AND issue_type = ? AND number = ? AND retired = ?",
                repository.getId(),
                type,
                IID,
                retired);
        assertThat(rows).as("one %s row at number %s", type, IID).hasSize(1);
        Map<String, @Nullable Object> row = rows.get(0);
        return new Row(
                ((Number) Objects.requireNonNull(row.get("id"))).longValue(),
                ((Number) Objects.requireNonNull(row.get("native_id"))).longValue(),
                (String) row.get("title"),
                row.get("deleted_at"));
    }

    private record Row(
            long id,
            long nativeId,
            @Nullable String title,
            @Nullable Object deletedAt) {}

    private ProcessingContext syncContext() {
        return ProcessingContext.forSync(workspace.getId(), repository, IdentityProviderType.GITLAB);
    }

    private ProcessingContext webhookContext(String action) {
        return ProcessingContext.forWebhook(workspace.getId(), repository, action, IdentityProviderType.GITLAB);
    }

    private GitLabIssueProcessor.SyncIssueData issueSync(long nativeId, String title, Instant updatedAt) {
        return issueSync(nativeId, title, updatedAt, repository, false);
    }

    private GitLabIssueProcessor.SyncIssueData confidentialSync(long nativeId, @Nullable Instant updatedAt) {
        return issueSync(nativeId, "Now confidential", updatedAt, repository, true);
    }

    private GitLabIssueProcessor.SyncIssueData issueSync(
            long nativeId, String title, @Nullable Instant updatedAt, Repository project, boolean confidential) {
        return new GitLabIssueProcessor.SyncIssueData(
                "gid://gitlab/Issue/" + nativeId,
                Integer.toString(IID),
                title,
                null,
                "opened",
                confidential,
                project.getHtmlUrl() + "/-/issues/" + IID,
                CREATED.toString(),
                updatedAt == null ? null : updatedAt.toString(),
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
    }

    private GitLabMergeRequestProcessor.SyncMergeRequestData mergeRequestSync(
            long nativeId, String title, Instant updatedAt) {
        return new GitLabMergeRequestProcessor.SyncMergeRequestData(
                "gid://gitlab/MergeRequest/" + nativeId,
                Integer.toString(IID),
                title,
                null,
                "opened",
                false,
                null, // mergeable
                null, // detailedMergeStatus
                null, // approved
                "https://gitlab.example.com/acme/widgets/-/merge_requests/" + IID,
                CREATED.toString(),
                updatedAt.toString(),
                null, // closedAt
                null, // mergedAt
                null, // commitCount
                null, // additions
                null, // deletions
                null, // fileCount
                "feature",
                "main",
                (nativeId == ITEM_A ? "a" : "b").repeat(40), // diffHeadSha
                null, // baseSha
                null, // mergeCommitSha
                null, // discussionLocked
                0, // commentsCount
                null, // authorGlobalId
                null,
                null,
                null,
                null,
                null,
                null,
                null, // mergeUserGlobalId
                null,
                null,
                null,
                null,
                null,
                null,
                null, // syncLabels
                null, // syncAssignees
                null, // syncReviewers
                null, // syncApprovers
                null, // syncParticipants
                null, // milestone
                GitLabHeadPipeline.NOT_CAPTURED,
                null, // closingIssueNumbers
                null); // approvalRows
    }

    /** The recorded webhook of {@code action}, rewritten to name item {@code nativeId} at {@link #IID}. */
    private GitLabIssueEventDTO issueHook(String action, long nativeId, Instant updatedAt) throws IOException {
        return objectMapper.treeToValue(hook("issue." + action, nativeId, updatedAt), GitLabIssueEventDTO.class);
    }

    private GitLabIssueEventDTO confidentialHook(long nativeId) throws IOException {
        return objectMapper.treeToValue(
                hook("issue.confidential.update", nativeId, CREATED.plusSeconds(60)), GitLabIssueEventDTO.class);
    }

    private GitLabMergeRequestEventDTO mergeRequestHook(String action, long nativeId, Instant updatedAt)
            throws IOException {
        ObjectNode payload = hook("merge_request." + action, nativeId, updatedAt);
        ObjectNode attributes = (ObjectNode) payload.get("object_attributes");
        if (attributes.get("last_commit") instanceof ObjectNode lastCommit) {
            lastCommit.put("id", "b".repeat(40));
        }
        return objectMapper.treeToValue(payload, GitLabMergeRequestEventDTO.class);
    }

    private ObjectNode hook(String fixture, long nativeId, Instant updatedAt) throws IOException {
        ObjectNode payload = (ObjectNode) objectMapper.readTree(
                new ClassPathResource("gitlab/" + fixture + ".json").getContentAsString(StandardCharsets.UTF_8));
        ObjectNode attributes = (ObjectNode) payload.get("object_attributes");
        attributes.put("id", nativeId);
        attributes.put("iid", IID);
        attributes.put("updated_at", updatedAt.toString());
        return payload;
    }
}
