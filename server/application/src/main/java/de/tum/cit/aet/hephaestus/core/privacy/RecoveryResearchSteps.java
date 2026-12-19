package de.tum.cit.aet.hephaestus.core.privacy;

import de.tum.cit.aet.hephaestus.core.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.core.privacy.PersonDataRecovery.Replay;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredResearch;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * The steps of the research disclosure facts. A release whose disclosure the restore lacks cannot be reapplied: the
 * restore holds no subject mapping for it, so each owed removal for it stays owed by the research steward. Recovery
 * reserves the days of that release, counts it, names its dataset and goes on: a stop would block every restore of an instance with a released dataset.
 */
@Component
@Profile("erasure-recovery")
@ConditionalOnServerRole
class RecoveryResearchSteps {
    private static final Logger log = LoggerFactory.getLogger(RecoveryResearchSteps.class);

    private final RestoredResearch research;
    private final Counter withoutDisclosure;

    RecoveryResearchSteps(RestoredResearch research, MeterRegistry meters) {
        this.research = research;
        this.withoutDisclosure = Counter.builder(CoreMetrics.PRIVACY_RECOVERY_RELEASES_WITHOUT_DISCLOSURE)
                .description("Research releases that a recovery replayed without the restored disclosure")
                .register(meters);
    }

    /** @return the datasets that a replayed release names and the restore lacks, in the order replayed */
    List<UUID> reapply(List<Replay> replays, Instant restorePoint) {
        List<UUID> unknown = new ArrayList<>();
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.RESEARCH_DATASET_RELEASED)) {
            UUID datasetId = RecoveryOrder.uuid(fact, "datasetId");
            // The release timestamp precedes the database cutoff. Allow one extra day for UTC midnight.
            boolean dated = fact.refs().containsKey("windowFrom");
            LocalDate first = dated ? day(fact, "windowFrom") : null;
            LocalDate until =
                    dated ? day(fact, "windowTo") : day(fact, "releasedAt").plusDays(2);
            if (research.restoreRelease(datasetId, RecoveryOrder.id(fact, "workspaceId"), first, until)) continue;
            unknown.add(datasetId);
            withoutDisclosure.increment();
            // A dataset ID names no person.
            log.atWarn()
                    .addKeyValue("event.name", "person_data.recovery.release.without_disclosure")
                    .addKeyValue("research.dataset.id", datasetId)
                    .log("Recovery replayed a research release that the restore holds no disclosure for");
        }
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.RESEARCH_REMOVAL_OWED))
            research.removalOwedAgain(
                    RecoveryOrder.uuid(fact, "datasetId"),
                    RecoveryOrder.text(fact, "rowKey"),
                    RecoveryOrder.text(fact, "reason"),
                    at(fact, restorePoint));
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.RESEARCH_REMOVAL_RECORDED))
            research.removalRecordedAgain(
                    RecoveryOrder.uuid(fact, "datasetId"),
                    stringList(fact, "rowKeys"),
                    RecoveryOrder.instant(fact, "removedAt"));
        // Last: it deletes the rows that the two steps above change.
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.RESEARCH_MAPPING_ERASED))
            research.mappingErasedAgain(
                    RecoveryOrder.uuid(fact, "datasetId"),
                    RecoveryOrder.text(fact, "closure"),
                    RecoveryOrder.instant(fact, "closedAt"));
        return List.copyOf(unknown);
    }

    private static LocalDate day(Replay fact, String name) {
        return RecoveryOrder.instant(fact, name).atOffset(ZoneOffset.UTC).toLocalDate();
    }

    private static Instant at(Replay fact, Instant restorePoint) {
        Instant recordedAt = fact.recordedAt();
        return recordedAt == null ? restorePoint : recordedAt;
    }

    private static List<String> stringList(Replay fact, String name) {
        return ((List<?>) Objects.requireNonNull(fact.refs().get(name)))
                .stream().map(String.class::cast).toList();
    }
}
