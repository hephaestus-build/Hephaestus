package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaMethod;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestReporter;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * The plain after-commit listeners reviewed for ADR 0099, including the repaired listeners.
 * Other module listeners already declare their registry repair through {@link ApplicationModuleListener}.
 * A new plain listener, including one using the default phase or a composed annotation, needs its own repair entry.
 */
class AfterCommitRepairArchTest extends HephaestusArchitectureTest {
    private enum RepairKind {
        POLL,
        RECONCILE,
        DURABLE,
        ATOMIC,
    }

    private record Repair(RepairKind kind, String mechanism, String sourceMethod, boolean scheduled) {}

    private record Unrepaired(String owner, String reason) {}

    private static final Map<String, Unrepaired> UNREPAIRED = Map.of();

    private static final Map<String, Repair> REPAIRS = Map.ofEntries(
            Map.entry(
                    "aimodels.usage.LlmUsageRepricingSweeper.onPriceCompleted",
                    new Repair(
                            RepairKind.POLL,
                            "The scheduled pass retries verified unpriced usage against the same saved price.",
                            "aimodels.usage.LlmUsageRepricingSweeper.reprice",
                            true)),
            Map.entry(
                    "workspaces.WorkspaceActivationService.onResumed",
                    new Repair(
                            RepairKind.RECONCILE,
                            "A start that is lost or skipped costs freshness. The scheduled sync reads the work again, and the next server start compares the repositories.",
                            "workspaces.WorkspaceActivationService.activateWorkspaces",
                            false)),
            Map.entry(
                    "work.scm.workspace.ExcludedRepositoryWithdrawalService.onExcludedFromWorkspaces",
                    new Repair(
                            RepairKind.POLL,
                            "The saved destination is republished by the scheduled repair; each workspace rechecks the current exclusion under its own lock.",
                            "operations.productfeedback.DestinationService.keepPrivateRepositoryOutOfWorkspaces",
                            true)),
            Map.entry(
                    "accounts.auth.webauthn.PasskeySecurityEvents.success",
                    new Repair(
                            RepairKind.ATOMIC,
                            "AuthEventWriter.writeInCurrentTransaction writes the success audit before commit; audit failure rolls back the passkey change.",
                            "accounts.auth.audit.AuthEventWriter.writeInCurrentTransaction",
                            false)),
            Map.entry(
                    "mentor.job.CompositionInputsRelease.ended",
                    new Repair(
                            RepairKind.DURABLE,
                            "The publication registry and NotificationRedeliveryJob redeliver the release; ReviewCompositionContinuation.forget stops, resumes or removes only what is still there.",
                            "delivery.notification.NotificationRedeliveryJob.resubmitFailed",
                            true)),
            Map.entry(
                    "mentor.job.FeedbackRepairWake.observed",
                    new Repair(
                            RepairKind.DURABLE,
                            "The publication registry and NotificationRedeliveryJob redeliver the wake; ReviewCompositionResume.resumeComposition locks and changes only a COMPLETED job.",
                            "delivery.notification.NotificationRedeliveryJob.resubmitFailed",
                            true)),
            Map.entry(
                    "mentor.conversation.ConversationTurnWaits.publishWaits",
                    new Repair(
                            RepairKind.RECONCILE,
                            "ConversationTimeline reads recompute waits from committed turn rows; the next SlotsChanged event republishes claimable turns across workspaces.",
                            "mentor.conversation.ConversationTimeline.conversation",
                            false)),
            Map.entry(
                    "reviews.handler.ReviewProducerSignals.on",
                    new Repair(
                            RepairKind.RECONCILE,
                            "A lost count or record hides no work: the choice is on the committed review and job rows. The mentor review waiting gauge reads the mentor event and attempt tables each 30 seconds, so a stalled review shows there.",
                            "mentor.runtime.MentorReviewWaiting.sample",
                            true)),
            Map.entry(
                    "reviews.review.ItemEventReviewListener.onOffered",
                    new Repair(
                            RepairKind.POLL,
                            "The item event ledger keeps the next retry time. The pending event sweep offers due occasions again.",
                            "work.itemevent.PendingItemEventReaper.sweep",
                            true)),
            Map.entry(
                    "work.sync.push.SyncPushService.onSyncStateChanged",
                    new Repair(
                            RepairKind.POLL,
                            "useConnectionSync refetches status, resources and jobs through syncPollInterval when push is unavailable or a job is active.",
                            "work.sync.api.SyncController.getConnectionSyncStatus",
                            false)),
            Map.entry(
                    "work.sync.push.SyncPushService.onStoppedRepositoriesChanged",
                    new Repair(
                            RepairKind.POLL,
                            "useConnectionSync refetches status, resources and jobs through syncPollInterval when push is unavailable or a job is active.",
                            "work.sync.api.SyncController.getConnectionSyncStatus",
                            false)),
            Map.entry(
                    "work.sync.push.SyncPushService.onConnectionActivated",
                    new Repair(
                            RepairKind.POLL,
                            "useConnectionSync refetches the committed connection status and ledgers; push only invalidates those reads.",
                            "work.sync.api.SyncController.getConnectionSyncStatus",
                            false)),
            Map.entry(
                    "work.sync.push.SyncPushService.onConnectionDeactivated",
                    new Repair(
                            RepairKind.POLL,
                            "useConnectionSync refetches the committed connection status and ledgers; push only invalidates those reads.",
                            "work.sync.api.SyncController.getConnectionSyncStatus",
                            false)),
            Map.entry(
                    "work.sync.push.SyncPushService.onCredentialsReplaced",
                    new Repair(
                            RepairKind.POLL,
                            "useSyncEvents refetches the connections, their status and the Slack permissions each minute on a visible page; push only makes those reads earlier.",
                            "work.sync.api.SyncController.getConnectionSyncStatus",
                            false)),
            Map.entry(
                    "work.sync.activity.ConnectionActivityRecorder.onActivated",
                    new Repair(
                            RepairKind.RECONCILE,
                            "A process restart discards connectionIdCache; the next recordEventProcessed resolves the current ACTIVE connection.",
                            "work.sync.activity.ConnectionActivityRecorder.recordEventProcessed",
                            false)),
            Map.entry(
                    "work.sync.activity.ConnectionActivityRecorder.onDeactivated",
                    new Repair(
                            RepairKind.RECONCILE,
                            "A process restart discards connectionIdCache; the next recordEventProcessed resolves the current ACTIVE connection.",
                            "work.sync.activity.ConnectionActivityRecorder.recordEventProcessed",
                            false)),
            Map.entry(
                    "mentor.slack.sync.SlackDataSyncScheduler.onChannelConsentActivated",
                    new Repair(
                            RepairKind.POLL,
                            "SlackDataSyncScheduler.syncDataCron scans all ACTIVE monitored channels and synchronizes their history again.",
                            "mentor.slack.sync.SlackDataSyncScheduler.syncDataCron",
                            true)),
            Map.entry(
                    "connections.connection.ConnectionUpkeep.onActivated",
                    new Repair(
                            RepairKind.POLL,
                            "ConnectionUpkeep.checkMissing looks at each token that nobody looked at, and registers the webhooks of each active connection that has none.",
                            "connections.connection.ConnectionUpkeep.checkMissing",
                            true)),
            Map.entry(
                    "work.outline.lifecycle.OutlineConnectionStateListener.onActivated",
                    new Repair(
                            RepairKind.POLL,
                            "OutlineDocumentSyncScheduler.syncAll repeats document sync.",
                            "work.outline.sync.OutlineDocumentSyncScheduler.syncAll",
                            true)),
            Map.entry(
                    "work.outline.collection.OutlineCollectionAdminService.onCollectionResumed",
                    new Repair(
                            RepairKind.POLL,
                            "OutlineDocumentSyncScheduler.catchUp polls enabled PENDING collections and syncAll also revisits them.",
                            "work.outline.sync.OutlineDocumentSyncScheduler.catchUp",
                            true)),
            Map.entry(
                    "work.scm.github.commit.CommitEnrichmentEventListener.onCommitCreated",
                    new Repair(
                            RepairKind.POLL,
                            "GitHubDataSyncScheduler runs each scope's GitHubScopeSync, whose GitHubDataSyncService enrichment selects commits"
                                    + " still missing contributor rows.",
                            "work.scm.github.sync.GitHubDataSyncScheduler.syncDataCron",
                            true)),
            Map.entry(
                    "work.scm.github.workspace.GitHubConnectionStateListener.onSuspensionChanged",
                    new Repair(
                            RepairKind.POLL,
                            "GitHubDataSyncScheduler.syncDataCron reads the connection again, because its provider no longer suspends it.",
                            "work.scm.github.sync.GitHubDataSyncScheduler.syncDataCron",
                            true)),
            Map.entry(
                    "work.scm.github.workspace.GitHubConnectionStateListener.onActivated",
                    new Repair(
                            RepairKind.POLL,
                            "GitHubDataSyncScheduler.syncDataCron revisits active PAT connections and their monitored repositories.",
                            "work.scm.github.sync.GitHubDataSyncScheduler.syncDataCron",
                            true)),
            Map.entry(
                    "work.scm.gitlab.workspace.GitLabConnectionStateListener.onActivated",
                    new Repair(
                            RepairKind.POLL,
                            "GitLabDataSyncScheduler.syncDataCron runs each scope's GitLabScopeSync, which discovers the projects, links the organization and synchronizes.",
                            "work.scm.gitlab.sync.GitLabDataSyncScheduler.syncDataCron",
                            true)));

    @Test
    void shouldNameARepairForEveryPlainAfterCommitListener() {
        var methods =
                classes.stream().flatMap(owner -> owner.getMethods().stream()).toList();
        var inventoried = methods.stream()
                .filter(method -> REPAIRS.containsKey(id(method))
                        || UNREPAIRED.containsKey(id(method))
                        || isPlainAfterCommitListener(method))
                .toList();

        // Exact membership also rejects stale entries and overloaded listeners sharing an inventory key.
        assertThat(inventoried.stream().map(AfterCommitRepairArchTest::id).toList())
                .containsExactlyInAnyOrderElementsOf(
                        Stream.concat(REPAIRS.keySet().stream(), UNREPAIRED.keySet().stream())
                                .toList());

        for (JavaMethod method : inventoried) {
            Unrepaired gap = UNREPAIRED.get(id(method));
            if (gap != null) {
                assertThat(gap.owner()).as(id(method)).isNotBlank();
                assertThat(gap.reason()).as(id(method)).isNotBlank();
                assertThat(isPlainAfterCommitListener(method))
                        .as("Remove the repaired listener from UNREPAIRED: %s", id(method))
                        .isTrue();
                continue;
            }
            Repair repair = Objects.requireNonNull(REPAIRS.get(id(method)));
            var listener = Objects.requireNonNull(listener(method));
            assertThat(repair.mechanism()).as(id(method)).isNotBlank();
            var sources = methods.stream()
                    .filter(source -> id(source).equals(repair.sourceMethod()))
                    .toList();
            assertThat(sources)
                    .as("Repair source for %s: %s", id(method), repair.mechanism())
                    .isNotEmpty();
            if (repair.scheduled()) {
                assertThat(sources)
                        .as("Scheduled repair source: %s", repair.sourceMethod())
                        .anySatisfy(source -> assertThat(
                                        AnnotatedElementUtils.hasAnnotation(source.reflect(), Scheduled.class))
                                .isTrue());
            }
            switch (repair.kind()) {
                case ATOMIC -> {
                    assertThat(listener.phase()).as(repair.mechanism()).isEqualTo(TransactionPhase.BEFORE_COMMIT);
                    var transaction = Objects.requireNonNull(
                            AnnotatedElementUtils.findMergedAnnotation(method.reflect(), Transactional.class));
                    assertThat(transaction.propagation()).isEqualTo(Propagation.MANDATORY);
                }
                case DURABLE ->
                    assertThat(AnnotatedElementUtils.hasAnnotation(method.reflect(), ApplicationModuleListener.class))
                            .as(repair.mechanism())
                            .isTrue();
                case POLL, RECONCILE ->
                    assertThat(listener.phase()).as(repair.mechanism()).isEqualTo(TransactionPhase.AFTER_COMMIT);
            }
        }
    }

    @Test
    @Tag("release-ratchet")
    void shouldHaveNoUnrepairedAfterCommitListenersForOnePointZero(TestReporter reporter) {
        ReleaseRatchet.assertEmptyForRelease(
                "After-commit repair ratchet",
                UNREPAIRED.entrySet(),
                summary -> reporter.publishEntry("after-commit-repair-ratchet", summary));
    }

    private static boolean isPlainAfterCommitListener(JavaMethod method) {
        var listener = listener(method);
        return listener != null
                && listener.phase() == TransactionPhase.AFTER_COMMIT
                && !AnnotatedElementUtils.hasAnnotation(method.reflect(), ApplicationModuleListener.class);
    }

    private static @Nullable TransactionalEventListener listener(JavaMethod method) {
        return AnnotatedElementUtils.findMergedAnnotation(method.reflect(), TransactionalEventListener.class);
    }

    private static String id(JavaMethod method) {
        return method.getOwner().getName().substring(BASE_PACKAGE.length() + 1) + "." + method.getName();
    }
}
