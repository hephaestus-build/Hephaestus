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
                    "ai.usage.LlmUsageRepricingSweeper.onPriceCompleted",
                    new Repair(
                            RepairKind.POLL,
                            "The scheduled pass retries verified unpriced usage against the same saved price.",
                            "ai.usage.LlmUsageRepricingSweeper.reprice",
                            true)),
            Map.entry(
                    "context.entities.items.scm.workspace.ExcludedRepositoryWithdrawalService.onExcludedFromWorkspaces",
                    new Repair(
                            RepairKind.POLL,
                            "The saved destination is republished by the scheduled repair; each workspace rechecks the current exclusion under its own lock.",
                            "operations.productfeedback.DestinationService.keepPrivateRepositoryOutOfWorkspaces",
                            true)),
            Map.entry(
                    "accounts.signin.webauthn.PasskeySecurityEvents.success",
                    new Repair(
                            RepairKind.ATOMIC,
                            "AuthEventWriter.writeInCurrentTransaction writes the success audit before commit; audit failure rolls back the passkey change.",
                            "accounts.auth.audit.AuthEventWriter.writeInCurrentTransaction",
                            false)),
            Map.entry(
                    "mentoring.integrations.slack.sync.SlackChannelSyncRequest.onChannelConsentActivated",
                    new Repair(
                            RepairKind.POLL,
                            "SyncRuns.tick asks the Slack runner which active channels still wait for their first read.",
                            "context.sync.SyncRuns.tick",
                            true)),
            Map.entry(
                    "context.connections.connection.ConnectionUpkeep.onActivated",
                    new Repair(
                            RepairKind.POLL,
                            "ConnectionUpkeep.checkMissing looks at each token that nobody looked at, and registers the webhooks of each active connection that has none.",
                            "context.connections.connection.ConnectionUpkeep.checkMissing",
                            true)),
            Map.entry(
                    "context.sync.SyncRuns.onSourceAdded",
                    new Repair(
                            RepairKind.POLL,
                            "SyncRuns checks for sources that still wait on each tick.",
                            "context.sync.SyncRuns.tick",
                            true)),
            Map.entry(
                    "context.integrations.outline.sync.jobs.OutlineOpenedDocuments.onOpened",
                    new Repair(
                            RepairKind.POLL,
                            "SyncRuns.tick asks the Outline runner which documents still wait for their comments or saved versions."
                                    + " The signal only puts the opened document before the others.",
                            "context.sync.SyncRuns.tick",
                            true)),
            Map.entry(
                    "context.integrations.github.entities.items.commit.CommitEnrichmentEventListener.onCommitCreated",
                    new Repair(
                            RepairKind.POLL,
                            "SyncRuns starts the GitHubScopeSync of each workspace, whose GitHubDataSyncService enrichment selects commits"
                                    + " with pending or failed metadata reads.",
                            "context.sync.SyncRuns.tick",
                            true)),
            Map.entry(
                    "reviews.runs.RunEvaluationWork.changed",
                    new Repair(
                            RepairKind.POLL,
                            "The signal only ends the wait of an evaluation early. The wait reads the open runs again every 100 ms.",
                            "platform.testmode.EvaluationObserver.await",
                            false)),
            Map.entry(
                    "reviews.runs.RunUpdates.changed",
                    new Repair(
                            RepairKind.POLL,
                            "The signal only wakes an open page early. Its stream reads the stored run every 15 seconds.",
                            "reviews.runs.RunUpdates.subscribe",
                            false)));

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
