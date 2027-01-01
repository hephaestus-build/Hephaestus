package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue.ListedItemChanges;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabTablesIntegrationTest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.dto.GitLabIssueEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectVisibility;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabHeadPipeline;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.dto.GitLabMergeRequestEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.GitLabListedItems;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * GitLab lets an admin create an issue at the number of a deleted one. The row of the deleted item stays, with the
 * feedback, events and references of that item. While it is live, it keeps its number. After a complete list hid it, the
 * new item gets its own row (#6210).
 */
@Tag("integration")
class GitLabIidReuseIntegrationTest extends GitLabTablesIntegrationTest {

    private static final Instant CREATED = Instant.parse("2026-03-01T10:00:00Z");

    /** When the list that hid an item started, by the clock of GitLab. */
    private static final Instant LISTED = CREATED.plusSeconds(3600);

    private static final int IID = 5;
    private static final String TITLE_A = "The deleted item";

    private final long itemA = nativeId();
    private final long itemB = nativeId();

    @Autowired
    private GitLabIssueProcessor issueProcessor;

    @Autowired
    private GitLabMergeRequestProcessor mergeRequestProcessor;

    @Autowired
    private GitLabListedItems listedItems;

    @Autowired
    private SharedEventRecorder events;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private void hideIssue(Instant listedAt) {
        transactionTemplate.executeWithoutResult(
                status -> listedItems.applyToIssues(project, new ListedItemChanges(List.of(IID), List.of()), listedAt));
    }

    private void hideMergeRequest(Instant listedAt) {
        transactionTemplate.executeWithoutResult(status ->
                listedItems.applyToMergeRequests(project, new ListedItemChanges(List.of(IID), List.of()), listedAt));
    }

    @Nested
    class Issues {

        @ParameterizedTest
        @ValueSource(longs = {86400, 0, -60})
        void shouldLeaveALiveIssueAloneWhenASyncReadsAnotherIssueAtItsNumber(long secondsNewer) {
            Row before = storeIssueA(false);

            var result = issueProcessor.processFromSync(
                    issueSync(itemB, "The new issue", CREATED.plusSeconds(secondsNewer)), syncContext());

            assertThat(result).isInstanceOf(GitLabItemWrite.HeldByAnother.class);
            assertUnchanged(ScmItemEvents.WORK_ITEM, before);
            assertThat(events.inRepository(ScmDomainEvent.IssueEvent.class, project.getId()))
                    .isEmpty();
        }

        @ParameterizedTest
        @ValueSource(longs = {86400, 0, -60})
        void shouldKeepTheOriginalIssueWhenAnotherTakesItsNumber(long secondsNewer) throws IOException {
            Row original = storeIssueA(true);
            long itemId = recordItem(original);
            var replacement = issueSync(itemB, "The new issue", CREATED.plusSeconds(secondsNewer));

            var result = issueProcessor.processFromSync(replacement, syncContext());

            assertThat(result).isInstanceOf(GitLabItemWrite.Stored.class);
            Row current = assertReplacement(ScmItemEvents.WORK_ITEM, original, "The new issue");
            assertItemSource(itemId, original);
            issueProcessor.processFromSync(replacement, syncContext());
            assertThat(issueProcessor.processUpdated(
                            issueHook("update", itemA, CREATED.plusSeconds(90000)), webhookContext("update")))
                    .isNull();
            assertThat(row(ScmItemEvents.WORK_ITEM, itemB)).isEqualTo(current);

            hideIssue(Instant.now());
            assertThat(issueProcessor.processFromSync(
                            issueSync(itemA, TITLE_A, CREATED.plusSeconds(90000)), syncContext()))
                    .as("the number is free again, so the issue that GitLab names takes it back")
                    .isInstanceOf(GitLabItemWrite.Stored.class);
            assertThat(row(ScmItemEvents.WORK_ITEM, itemA).id()).isEqualTo(original.id());
            assertThat(row(ScmItemEvents.WORK_ITEM, itemA).deletedAt()).isNull();
            assertThat(row(ScmItemEvents.WORK_ITEM, itemB).deletedAt()).isNotNull();
        }

        @Test
        void shouldRejectTwoLiveIssuesAtOneNumberInTheDatabase() {
            Row original = storeIssueA(true);
            issueProcessor.processFromSync(issueSync(itemB, "The new issue", CREATED), syncContext());
            Row current = assertReplacement(ScmItemEvents.WORK_ITEM, original, "The new issue");

            assertThatThrownBy(
                            () -> jdbc.update("UPDATE gitlab.issue SET deleted_at = NULL WHERE id = ?", original.id()))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("uq_issue_iid");
            assertThat(row(ScmItemEvents.WORK_ITEM, itemA)).isEqualTo(original);
            assertThat(row(ScmItemEvents.WORK_ITEM, itemB)).isEqualTo(current);
        }

        @Test
        void shouldRollBackTheReplacementWithItsTransaction() {
            Row original = storeIssueA(true);
            transactionTemplate.executeWithoutResult(status -> {
                var result = issueProcessor.processFromSync(issueSync(itemB, "The new issue", CREATED), syncContext());
                assertThat(result).isInstanceOf(GitLabItemWrite.Stored.class);
                assertReplacement(ScmItemEvents.WORK_ITEM, original, "The new issue");
                status.setRollbackOnly();
            });
            assertUnchanged(ScmItemEvents.WORK_ITEM, original);
        }

        @Test
        void shouldKeepAConfidentialIssueHiddenWhenAnotherTakesItsNumber() {
            storeIssueA(false);
            issueProcessor.processFromSync(confidentialSync(itemA, CREATED.plusSeconds(60)), syncContext());
            Row hidden = row(ScmItemEvents.WORK_ITEM);

            issueProcessor.processFromSync(issueSync(itemB, "Another", CREATED.plusSeconds(120)), syncContext());

            assertReplacement(ScmItemEvents.WORK_ITEM, hidden, "Another");
        }

        @ParameterizedTest
        @CsvSource({"open, 86400", "update, 86400", "close, 86400", "reopen, 86400", "update, 0", "update, -60"})
        void shouldLeaveTheStoredIssueAloneWhenAHookNamesAnotherIssueAtItsNumber(String action, long secondsNewer)
                throws IOException {
            Row before = storeIssueA(false);

            var result = processHook(action, issueHook(action, itemB, CREATED.plusSeconds(secondsNewer)));

            assertThat(result).isNull();
            assertUnchanged(ScmItemEvents.WORK_ITEM, before);
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM gitlab.issue_label WHERE issue_id = ?", Long.class, before.id()))
                    .as("the webhook's labels stay off the stored issue")
                    .isZero();
            assertThat(events.inRepository(ScmDomainEvent.IssueEvent.class, project.getId()))
                    .isEmpty();
        }

        @ParameterizedTest
        @ValueSource(strings = {"open", "update", "close", "reopen"})
        void shouldGiveTheNumberOfADeletedIssueToTheIssueThatAHookNames(String action) throws IOException {
            Row deleted = storeIssueA(true);

            var result = processHook(action, issueHook(action, itemB, CREATED.plusSeconds(86400)));

            assertThat(result).isNotNull();
            assertThat(row(ScmItemEvents.WORK_ITEM, itemA)).isEqualTo(deleted);
            assertThat(row(ScmItemEvents.WORK_ITEM, itemB).deletedAt()).isNull();
        }

        private @Nullable GitLabIssue processHook(String action, GitLabIssueEventDTO hook) {
            var context = webhookContext(action);
            return switch (action) {
                case "update" -> issueProcessor.processUpdated(hook, context);
                case "close" -> issueProcessor.processClosed(hook, context);
                case "reopen" -> issueProcessor.processReopened(hook, context);
                default -> issueProcessor.process(hook, context);
            };
        }

        @Test
        void shouldNotTombstoneTheStoredIssueWhenAConfidentialHookNamesAnotherIssue() throws IOException {
            Row before = storeIssueA(false);

            boolean purged = issueProcessor.purgeConfidential(confidentialHook(itemB), webhookContext("update"));

            assertThat(purged).isFalse();
            assertUnchanged(ScmItemEvents.WORK_ITEM, before);
        }

        @Test
        void shouldTombstoneTheStoredIssueWhenAConfidentialHookNamesIt() throws IOException {
            Row before = storeIssueA(false);

            boolean purged = issueProcessor.purgeConfidential(confidentialHook(itemA), webhookContext("update"));

            assertThat(purged).isTrue();
            assertThat(row(ScmItemEvents.WORK_ITEM).deletedAt()).isNotNull();
            assertThat(row(ScmItemEvents.WORK_ITEM).id()).isEqualTo(before.id());
        }

        @Test
        void shouldHideTheStoredIssueWhenASyncReadsItAsConfidential() {
            Row before = storeIssueA(false);

            var result =
                    issueProcessor.processFromSync(confidentialSync(itemA, CREATED.plusSeconds(60)), syncContext());

            assertThat(result).isInstanceOf(GitLabItemWrite.Skipped.class);
            assertThat(row(ScmItemEvents.WORK_ITEM).deletedAt()).isNotNull();
            assertThat(row(ScmItemEvents.WORK_ITEM).id()).isEqualTo(before.id());
        }

        @Test
        void shouldLeaveTheStoredIssueAloneWhenASyncReadsAnotherConfidentialIssueAtItsNumber() {
            Row before = storeIssueA(false);

            issueProcessor.processFromSync(confidentialSync(itemB, CREATED.plusSeconds(60)), syncContext());

            assertUnchanged(ScmItemEvents.WORK_ITEM, before);
        }

        @Test
        void shouldStoreNothingWhenASyncReadsAnUnknownConfidentialIssue() {
            issueProcessor.processFromSync(confidentialSync(itemA, CREATED), syncContext());

            assertThat(issues.existsByProject_IdAndIid(project.getId(), IID)).isFalse();
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void shouldKeepTheIssueHiddenWhenAnOlderPublicReadArrivesLate(boolean hiddenByHook) throws IOException {
            storeIssueA(false);
            if (hiddenByHook) issueProcessor.purgeConfidential(confidentialHook(itemA), webhookContext("update"));
            else issueProcessor.processFromSync(confidentialSync(itemA, CREATED.plusSeconds(60)), syncContext());

            issueProcessor.processFromSync(issueSync(itemA, TITLE_A, CREATED), syncContext());

            assertThat(row(ScmItemEvents.WORK_ITEM).deletedAt()).isNotNull();
        }

        @Test
        void shouldKeepThePublicVersionHiddenAfterAnUndatedConfidentialRead() throws IOException {
            storeIssueA(false);
            issueProcessor.processFromSync(confidentialSync(itemA, null), syncContext());

            assertThat(row(ScmItemEvents.WORK_ITEM).deletedAt()).isNotNull();
            assertThat(issueProcessor.process(issueHook("update", itemA, CREATED), webhookContext("update")))
                    .isNull();
            assertThat(row(ScmItemEvents.WORK_ITEM).deletedAt()).isNotNull();
        }

        @Test
        void shouldKeepTheLatestConfidentialVersionEvenWhenTheIssueWasAlreadyHidden() {
            storeIssueA(true);
            issueProcessor.processFromSync(confidentialSync(itemA, CREATED.plusSeconds(60)), syncContext());
            issueProcessor.processFromSync(confidentialSync(itemA, CREATED.plusSeconds(120)), syncContext());

            for (long offset : List.of(90L, 120L)) {
                var result = issueProcessor.processFromSync(
                        issueSync(itemA, TITLE_A, CREATED.plusSeconds(offset)), syncContext());
                assertThat(result).isInstanceOf(GitLabItemWrite.Skipped.class);
                assertThat(row(ScmItemEvents.WORK_ITEM).deletedAt()).isNotNull();
            }
        }

        @Test
        void shouldShowTheIssueAgainWhenALaterReadFindsItPublic() {
            storeIssueA(false);
            issueProcessor.processFromSync(confidentialSync(itemA, CREATED.plusSeconds(60)), syncContext());

            issueProcessor.processFromSync(issueSync(itemA, TITLE_A, CREATED.plusSeconds(120)), syncContext());

            assertThat(row(ScmItemEvents.WORK_ITEM).deletedAt()).isNull();
        }

        @Test
        void shouldKeepTheIssueVisibleWhenAnOlderConfidentialReadArrivesLate() {
            storeIssueA(false);
            issueProcessor.processFromSync(issueSync(itemA, TITLE_A, CREATED.plusSeconds(120)), syncContext());

            issueProcessor.processFromSync(confidentialSync(itemA, CREATED.plusSeconds(60)), syncContext());

            assertThat(row(ScmItemEvents.WORK_ITEM).deletedAt()).isNull();
        }

        @Test
        void shouldReviveTheTombstonedIssueWhenTheSameIssueIsReadAgain() {
            Row before = storeIssueA(true);

            var result =
                    issueProcessor.processFromSync(issueSync(itemA, TITLE_A, CREATED.plusSeconds(60)), syncContext());

            assertThat(result).isInstanceOf(GitLabItemWrite.Stored.class);
            Row after = row(ScmItemEvents.WORK_ITEM);
            assertThat(after).isEqualTo(new Row(before.id(), itemA, before.title(), null));
        }

        @ParameterizedTest
        @CsvSource({"open, -1, true", "update, -1, true", "close, 0, true", "reopen, -1, true", "update, 1, false"})
        void shouldShowADeletedIssueOnlyForAChangeAfterTheListThatHidIt(
                String action, long secondsAfterTheList, boolean hidden) throws IOException {
            storeIssueA(false);
            hideIssue(LISTED);
            Row deleted = row(ScmItemEvents.WORK_ITEM);

            var result = processHook(action, issueHook(action, itemA, LISTED.plusSeconds(secondsAfterTheList)));

            if (hidden) {
                assertThat(result).isNull();
                assertUnchanged(ScmItemEvents.WORK_ITEM, deleted);
                assertThat(events.inRepository(ScmDomainEvent.IssueEvent.class, project.getId()))
                        .isEmpty();
            } else {
                assertThat(result).isNotNull();
                assertThat(row(ScmItemEvents.WORK_ITEM).deletedAt()).isNull();
            }
        }

        @Test
        void shouldKeepTheOriginalIssueThroughDelayedHooksAndRepeatedAttemptsToUseItsNumber() throws IOException {
            Row original = storeIssueA(true);
            var replacement = issueHook("open", itemB, CREATED.plusSeconds(120));
            var delayed = issueHook("update", itemA, CREATED.minusSeconds(60));

            issueProcessor.processUpdated(delayed, webhookContext("update"));
            assertUnchanged(ScmItemEvents.WORK_ITEM, original);

            assertThat(issueProcessor.processFromSync(
                            issueSync(itemA, TITLE_A, CREATED.plusSeconds(60)), syncContext()))
                    .isInstanceOf(GitLabItemWrite.Stored.class);
            Row restored = row(ScmItemEvents.WORK_ITEM);
            assertThat(restored).isEqualTo(new Row(original.id(), itemA, original.title(), null));

            assertThat(issueProcessor.process(replacement, webhookContext("open")))
                    .isNull();
            issueProcessor.processUpdated(delayed, webhookContext("update"));
            assertUnchanged(ScmItemEvents.WORK_ITEM, restored);
        }

        @Test
        void shouldKeepAnotherIssueOutOfARowThatWasOnlyNamed() {
            transactionTemplate.executeWithoutResult(
                    status -> issues.insertIfAbsent(serverId, itemA, project.getId(), IID));

            var result = issueProcessor.processFromSync(
                    issueSync(itemB, "The new issue", CREATED.plusSeconds(60)), syncContext());

            assertThat(result).isInstanceOf(GitLabItemWrite.HeldByAnother.class);
            assertThat(row(ScmItemEvents.WORK_ITEM).title()).isNull();
        }

        private Row storeIssueA(boolean tombstoned) {
            assertThat(issueProcessor.processFromSync(issueSync(itemA, TITLE_A, CREATED), syncContext()))
                    .isInstanceOf(GitLabItemWrite.Stored.class);
            if (tombstoned) {
                hideIssue(Instant.now());
            }
            events.clear();
            return row(ScmItemEvents.WORK_ITEM);
        }
    }

    @Nested
    class MergeRequests {

        @ParameterizedTest
        @ValueSource(longs = {86400, 0, -60})
        void shouldLeaveALiveMergeRequestAloneWhenASyncReadsAnotherAtItsNumber(long secondsNewer) {
            Row before = storeMergeRequestA(false);

            var result = mergeRequestProcessor.processFromSync(
                    mergeRequestSync(itemB, "The new merge request", CREATED.plusSeconds(secondsNewer)), syncContext());

            assertThat(result).isInstanceOf(GitLabItemWrite.HeldByAnother.class);
            assertUnchanged(ScmItemEvents.MERGE_REQUEST, before);
            assertThat(events.inRepository(ScmDomainEvent.PullRequestEvent.class, project.getId()))
                    .isEmpty();
        }

        @ParameterizedTest
        @CsvSource({
            "open, 86400",
            "update, 86400",
            "close, 86400",
            "reopen, 86400",
            "merge, 86400",
            "approved, 86400",
            "unapproved, 86400",
            "update, 0",
            "update, -60"
        })
        void shouldLeaveTheStoredMergeRequestAloneWhenAHookNamesAnotherAtItsNumber(String action, long secondsNewer)
                throws IOException {
            Row before = storeMergeRequestA(false);
            GitLabMergeRequestEventDTO hook = mergeRequestHook(action, itemB, CREATED.plusSeconds(secondsNewer));
            ProcessingContext context = webhookContext(action);

            var result = switch (action) {
                case "close" -> mergeRequestProcessor.processClosed(hook, context);
                case "reopen" -> mergeRequestProcessor.processReopened(hook, context);
                case "merge" -> mergeRequestProcessor.processMerged(hook, context);
                case "approved" -> mergeRequestProcessor.processApproved(hook, context);
                case "unapproved" -> mergeRequestProcessor.processUnapproved(hook, context);
                default -> mergeRequestProcessor.process(hook, context);
            };

            assertThat(result).isNull();
            assertUnchanged(ScmItemEvents.MERGE_REQUEST, before);
            assertThat(jdbc.queryForObject(
                            "SELECT head_sha FROM gitlab.merge_request WHERE id = ?", String.class, before.id()))
                    .as("the webhook's head stays off the stored merge request")
                    .isEqualTo("a".repeat(40));
            assertThat(mergeRequestProcessor.storedVersion(project, IID, itemB))
                    .as("nothing read after the webhook may be written to the stored merge request")
                    .isEmpty();
            assertThat(events.inRepository(ScmDomainEvent.PullRequestEvent.class, project.getId()))
                    .isEmpty();
        }

        @ParameterizedTest
        @ValueSource(strings = {"open", "update", "merge"})
        void shouldGiveTheNumberOfADeletedMergeRequestToTheOneThatAHookNames(String action) throws IOException {
            Row deleted = storeMergeRequestA(true);
            var hook = mergeRequestHook(action, itemB, CREATED.plusSeconds(86400));

            var result = action.equals("merge")
                    ? mergeRequestProcessor.processMerged(hook, webhookContext(action))
                    : mergeRequestProcessor.process(hook, webhookContext(action));

            assertThat(result).isNotNull();
            assertThat(row(ScmItemEvents.MERGE_REQUEST, itemA)).isEqualTo(deleted);
            assertThat(row(ScmItemEvents.MERGE_REQUEST, itemB).deletedAt()).isNull();
        }

        @ParameterizedTest
        @ValueSource(longs = {86400, 0, -60})
        void shouldKeepTheOriginalMergeRequestWhenAnotherTakesItsNumber(long secondsNewer) throws IOException {
            Row original = storeMergeRequestA(true);
            long itemId = recordItem(original);
            var replacement = mergeRequestSync(itemB, "Another merge request", CREATED.plusSeconds(secondsNewer));
            assertThat(mergeRequestProcessor.processFromSync(replacement, syncContext()))
                    .isInstanceOf(GitLabItemWrite.Stored.class);
            Row current = assertReplacement(ScmItemEvents.MERGE_REQUEST, original, "Another merge request");
            assertItemSource(itemId, original);
            mergeRequestProcessor.processFromSync(replacement, syncContext());
            assertThat(mergeRequestProcessor.processClosed(
                            mergeRequestHook("close", itemA, CREATED.plusSeconds(90000)), webhookContext("close")))
                    .isNull();
            assertThat(row(ScmItemEvents.MERGE_REQUEST, itemB)).isEqualTo(current);
            assertThat(mergeRequestProcessor.storedVersion(project, IID, itemA)).isEmpty();
            assertThat(mergeRequestProcessor.storedVersion(project, IID, itemB)).isPresent();

            hideMergeRequest(Instant.now());
            assertThat(mergeRequestProcessor.processFromSync(
                            mergeRequestSync(itemA, TITLE_A, CREATED.plusSeconds(90000)), syncContext()))
                    .as("the number is free again, so the merge request that GitLab names takes it back")
                    .isInstanceOf(GitLabItemWrite.Stored.class);
            assertThat(row(ScmItemEvents.MERGE_REQUEST, itemA).id()).isEqualTo(original.id());
            assertThat(row(ScmItemEvents.MERGE_REQUEST, itemA).deletedAt()).isNull();
            assertThat(row(ScmItemEvents.MERGE_REQUEST, itemB).deletedAt()).isNotNull();
        }

        @Test
        void shouldReviveTheTombstonedMergeRequestWhenTheSameOneIsReadAgain() {
            Row before = storeMergeRequestA(true);
            var replacement = mergeRequestSync(itemB, "Another merge request", CREATED.plusSeconds(120));

            var result = mergeRequestProcessor.processFromSync(
                    mergeRequestSync(itemA, TITLE_A, CREATED.plusSeconds(60)), syncContext());

            assertThat(result).isInstanceOf(GitLabItemWrite.Stored.class);
            Row after = row(ScmItemEvents.MERGE_REQUEST);
            assertThat(after).isEqualTo(new Row(before.id(), itemA, before.title(), null));

            assertThat(mergeRequestProcessor.processFromSync(replacement, syncContext()))
                    .isInstanceOf(GitLabItemWrite.HeldByAnother.class);
            assertUnchanged(ScmItemEvents.MERGE_REQUEST, after);
        }

        @ParameterizedTest
        @CsvSource({"update, -1, true", "merge, -1, true", "approved, 0, true", "update, 1, false"})
        void shouldShowADeletedMergeRequestOnlyForAChangeAfterTheListThatHidIt(
                String action, long secondsAfterTheList, boolean hidden) throws IOException {
            storeMergeRequestA(false);
            hideMergeRequest(LISTED);
            Row deleted = row(ScmItemEvents.MERGE_REQUEST);
            var hook = mergeRequestHook(action, itemA, LISTED.plusSeconds(secondsAfterTheList));
            var context = webhookContext(action);

            var result = switch (action) {
                case "merge" -> mergeRequestProcessor.processMerged(hook, context);
                case "approved" -> mergeRequestProcessor.processApproved(hook, context);
                default -> mergeRequestProcessor.process(hook, context);
            };

            if (hidden) {
                assertThat(result).isNull();
                assertUnchanged(ScmItemEvents.MERGE_REQUEST, deleted);
                assertThat(events.inRepository(ScmDomainEvent.PullRequestEvent.class, project.getId()))
                        .isEmpty();
            } else {
                assertThat(result).isNotNull();
                assertThat(row(ScmItemEvents.MERGE_REQUEST).deletedAt()).isNull();
            }
        }

        @Test
        void shouldNotOfferTheMergeOfADeletedMergeRequest() throws IOException {
            storeMergeRequestA(false);
            mergeRequestProcessor.processMerged(
                    mergeRequestHook("merge", itemA, CREATED.plusSeconds(60)), webhookContext("merge"));
            assertThat(mergeRequestProcessor.offerMerge(project, IID, webhookContext("merge")))
                    .isTrue();

            hideMergeRequest(LISTED);

            assertThat(mergeRequestProcessor.offerMerge(project, IID, webhookContext("merge")))
                    .isFalse();
        }

        private Row storeMergeRequestA(boolean tombstoned) {
            assertThat(mergeRequestProcessor.processFromSync(mergeRequestSync(itemA, TITLE_A, CREATED), syncContext()))
                    .isInstanceOf(GitLabItemWrite.Stored.class);
            if (tombstoned) {
                hideMergeRequest(Instant.now());
            }
            events.clear();
            return row(ScmItemEvents.MERGE_REQUEST);
        }
    }

    @Test
    void shouldKeepTheSameIssueIdIndependentOnTwoGitLabInstances() {
        var otherProvider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://other.example.com")
                .orElseGet(() ->
                        providers.save(new IdentityProvider(IdentityProviderType.GITLAB, "https://other.example.com")));
        var otherProject = projects.saveAndFlush(projectOn(otherProvider));
        var otherContext = ProcessingContext.forSync(workspaceId, otherProject);

        assertThat(issueProcessor.processFromSync(issueSync(itemA, TITLE_A, CREATED), syncContext()))
                .isInstanceOf(GitLabItemWrite.Stored.class);
        Row original = row(ScmItemEvents.WORK_ITEM);
        var other = issueProcessor.processFromSync(
                issueSync(itemA, "Other issue", CREATED, otherProject, false), otherContext);
        assertThat(other).isInstanceOf(GitLabItemWrite.Stored.class);
        assertThat(Objects.requireNonNull(other.item()).getId()).isNotEqualTo(original.id());
        assertThat(row(ScmItemEvents.WORK_ITEM)).isEqualTo(original);
    }

    @Test
    void shouldStoreAnIssueAndAMergeRequestAtTheSameNumber() {
        // GitLab numbers issues and merge requests apart: issue #5 and merge request !5 are two items.
        assertThat(issueProcessor.processFromSync(issueSync(itemA, TITLE_A, CREATED), syncContext()))
                .isInstanceOf(GitLabItemWrite.Stored.class);
        assertThat(mergeRequestProcessor.processFromSync(
                        mergeRequestSync(itemB, "The merge request", CREATED), syncContext()))
                .isInstanceOf(GitLabItemWrite.Stored.class);

        assertThat(row(ScmItemEvents.WORK_ITEM).nativeId()).isEqualTo(itemA);
        assertThat(row(ScmItemEvents.MERGE_REQUEST, itemB).deletedAt()).isNull();
    }

    private static Project projectOn(IdentityProvider host) {
        var other = new Project();
        other.setNativeId(nativeId());
        other.setServerId(Objects.requireNonNull(host.getId()));
        other.setName("widgets");
        other.setPathWithNamespace("acme/widgets-" + other.getNativeId());
        other.setWebUrl(host.getServerUrl() + "/" + other.getPathWithNamespace());
        other.setVisibility(ProjectVisibility.PRIVATE);
        return other;
    }

    private void assertUnchanged(ItemKind kind, Row before) {
        assertThat(row(kind)).as("the stored item keeps its row as it was").isEqualTo(before);
        assertThat(rows(kind, itemB)).as("the new item stays unstored").isEmpty();
    }

    private long recordItem(Row original) {
        return StoredWorkFixtures.selectWork(workspaceId, root.itemId(), original.id())
                .itemId();
    }

    private void assertItemSource(long itemId, Row original) {
        assertThat(StoredWorkFixtures.mirrorId(jdbc, workspaceId, itemId)).isEqualTo(original.id());
    }

    /** @return the row of the new item */
    private Row assertReplacement(ItemKind kind, Row original, String newTitle) {
        assertThat(original.deletedAt()).isNotNull();
        assertThat(row(kind)).isEqualTo(original);
        Row current = row(kind, itemB);
        assertThat(current).isEqualTo(new Row(current.id(), itemB, newTitle, null));
        assertThat(current.id()).isNotEqualTo(original.id());
        return current;
    }

    /** The row of the first item. */
    private Row row(ItemKind kind) {
        return row(kind, itemA);
    }

    private Row row(ItemKind kind, long nativeId) {
        var rows = rows(kind, nativeId);
        assertThat(rows).as("one %s row of item %s", kind, nativeId).hasSize(1);
        return rows.getFirst();
    }

    private List<Row> rows(ItemKind kind, long nativeId) {
        String table = kind.equals(ScmItemEvents.WORK_ITEM) ? "gitlab.issue" : "gitlab.merge_request";
        return jdbc.query(
                "SELECT id, native_id, title, deleted_at FROM " + table
                        + " WHERE project_id = ? AND native_id = ? AND iid = ?",
                (row, number) -> new Row(
                        row.getLong("id"),
                        row.getLong("native_id"),
                        row.getString("title"),
                        row.getTimestamp("deleted_at")),
                project.getId(),
                nativeId,
                IID);
    }

    private record Row(
            long id,
            long nativeId,
            @Nullable String title,
            @Nullable Object deletedAt) {}

    private ProcessingContext syncContext() {
        return ProcessingContext.forSync(workspaceId, project);
    }

    private ProcessingContext webhookContext(String action) {
        return ProcessingContext.forWebhook(workspaceId, project, action);
    }

    private GitLabIssueProcessor.SyncIssueData issueSync(long nativeId, String title, Instant updatedAt) {
        return issueSync(nativeId, title, updatedAt, project, false);
    }

    private GitLabIssueProcessor.SyncIssueData confidentialSync(long nativeId, @Nullable Instant updatedAt) {
        return issueSync(nativeId, "Now confidential", updatedAt, project, true);
    }

    private GitLabIssueProcessor.SyncIssueData issueSync(
            long nativeId, String title, @Nullable Instant updatedAt, Project project, boolean confidential) {
        return new GitLabIssueProcessor.SyncIssueData(
                "gid://gitlab/Issue/" + nativeId,
                Integer.toString(IID),
                title,
                null,
                "opened",
                confidential,
                project.getWebUrl() + "/-/issues/" + IID,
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
                (nativeId == itemA ? "a" : "b").repeat(40), // diffHeadSha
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
                null, // closingIssues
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
        ObjectNode payload =
                (ObjectNode) objectMapper.readTree(new ClassPathResource("integrations/gitlab/" + fixture + ".json")
                        .getContentAsString(StandardCharsets.UTF_8));
        ObjectNode attributes = (ObjectNode) payload.get("object_attributes");
        attributes.put("id", nativeId);
        attributes.put("iid", IID);
        attributes.put("updated_at", updatedAt.toString());
        return payload;
    }
}
