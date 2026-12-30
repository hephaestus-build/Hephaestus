package de.tum.cit.aet.hephaestus;

import de.tum.cit.aet.hephaestus.connections.connection.StoppedConnections;
import de.tum.cit.aet.hephaestus.platform.persistence.DatabaseMigration;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.adapter.StoppedReviewEvidence;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRetentionProperties;
import de.tum.cit.aet.hephaestus.reviews.runtime.StoppedReviewHistory;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.pin.StoppedEvidenceImport;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import tools.jackson.databind.json.JsonMapper;

/** The stopped transfer retains the source rows. An ordinary schema update never opens the evidence store. */
@ConditionalOnProperty(name = StoppedReviewTransfer.PROPERTY)
final class StoppedReviewTransfer implements DatabaseMigration.Transfer {
    static final String PROPERTY = "hephaestus.review-history-transfer";
    private static final Logger log = LoggerFactory.getLogger(StoppedReviewTransfer.class);

    /**
     * The rows that this transfer copied out are still the rows that the conversion counted. The last change set drops
     * their tables only after this receipt and the check of the converter, which reads it by the same rule
     * ({@code runtime/src/converter/receipts.ts}). A repeat finds the same receipt.
     */
    private static final String RECEIPT = """
            WITH source AS (
                SELECT sum(records) AS records,
                    encode(sha256(convert_to(string_agg(digest, ',' ORDER BY kind), 'UTF8')), 'hex') AS digest
                FROM public.conversion_receipt
                WHERE kind IN ('before:person_evidence_copy', 'before:review_attempt_input', 'before:review_job',
                    'before:review_step')
                HAVING count(*) = 4
            )
            INSERT INTO public.conversion_receipt AS kept (kind, records, digest)
            SELECT 'moved:review-history', records, digest FROM source
            WHERE NOT EXISTS (SELECT FROM public.conversion_differences() AS d(name)
                WHERE d.name IN ('person_evidence_copy', 'review_attempt_input', 'review_job', 'review_step'))
            ON CONFLICT (kind) DO UPDATE SET kind = excluded.kind
            WHERE (kept.records, kept.digest) = (excluded.records, excluded.digest)
            """;

    @Override
    public void run(Connection session, Environment environment) throws SQLException {
        var mode = environment.getRequiredProperty(PROPERTY);
        if (dropped(session)) {
            log.info("The review history has already left the database. Nothing to transfer.");
            return;
        }
        var retention = retention(environment);
        var bucket = environment.getRequiredProperty("HEPHAESTUS_EVIDENCE_BUCKET");
        var workspaces = new ArrayList<Long>();
        try (var statement = session.createStatement();
                var rows = statement.executeQuery("SELECT id FROM public.workspace ORDER BY id")) {
            while (rows.next()) workspaces.add(rows.getLong(1));
        }
        try (var storage = StoppedEvidenceImport.openStorage(environment)) {
            var evidence = new StoppedEvidenceImport(
                    session,
                    storage,
                    bucket,
                    new StoppedReviewEvidence(session, retention),
                    new StoppedConnections(session));
            var history = new StoppedReviewHistory(session, evidence, retention);
            var inventory = inspect(workspaces, evidence, history);
            if ("inspect".equals(mode)) {
                log.info("Review history inspection complete. Use {} to transfer this inventory.", inventory.digest());
                return;
            }
            if (!inventory.digest().equals(mode)) throw new IllegalStateException("Inspect the review history again");
            transfer(inventory, evidence, history);
            record(session);
            log.info("Review history transfer verified for {} workspaces.", workspaces.size());
        }
    }

    /** The previous server could keep the steps of a review longer than the evidence store keeps any copied text. */
    static Duration retention(Environment environment) {
        var configured = Binder.get(environment)
                .bindOrCreate("hephaestus.agent", ReviewRetentionProperties.class)
                .payloadRetention();
        return configured.compareTo(PinnedEvidence.LONGEST) < 0 ? configured : PinnedEvidence.LONGEST;
    }

    static boolean dropped(Connection session) throws SQLException {
        try (var statement = session.createStatement();
                var rows = statement.executeQuery("SELECT to_regclass('public.review_job') IS NULL")) {
            return rows.next() && rows.getBoolean(1);
        }
    }

    static void record(Connection session) throws SQLException {
        try (var statement = session.createStatement()) {
            if (statement.executeUpdate(RECEIPT) != 1)
                throw new IllegalStateException(
                        "The review history changed after the migration counted it. Restore the backup and start again");
        }
    }

    record Workspace(StoppedEvidenceImport.Report evidence, StoppedReviewHistory.Report history) {}

    record Inventory(List<Workspace> workspaces, StoppedReviewHistory.Ledger detached, String digest) {}

    static Inventory inspect(List<Long> workspaces, StoppedEvidenceImport evidence, StoppedReviewHistory history)
            throws SQLException {
        var detached = history.inspectDetached();
        if (detached.open() != 0) throw new IllegalStateException("Resolve the open calls without a workspace");
        var json = JsonMapper.builder().build();
        var digest = new CanonicalDigest().add(json.writeValueAsString(detached));
        var entries = new ArrayList<Workspace>();
        for (long workspace : workspaces) {
            var entry = new Workspace(evidence.inspect(workspace), history.inspectOriginals(workspace));
            if (entry.history().ledger().open() != 0) throw new IllegalStateException("Resolve the open model calls");
            entries.add(entry);
            digest.add(json.writeValueAsString(entry));
            var report = entry.evidence();
            log.info(
                    "Workspace {} has {} review jobs, {} runs, {} steps and {} model calls.",
                    workspace,
                    entry.history().jobs(),
                    entry.history().runs(),
                    entry.history().steps(),
                    entry.history().ledger().calls());
            log.info(
                    "Workspace {} has {} evidence copies, {} expired, {} erased and {} records that cannot transfer.",
                    workspace,
                    report.copies(),
                    report.expired(),
                    report.erased(),
                    report.backupOnly());
        }
        return new Inventory(List.copyOf(entries), detached, digest.hex());
    }

    static void transfer(Inventory inventory, StoppedEvidenceImport evidence, StoppedReviewHistory history)
            throws SQLException {
        for (var entry : inventory.workspaces()) {
            var report = entry.history();
            var copies = entry.evidence();
            var details = report.details();
            if (!report.ready()
                    || copies.retainedSteps() != details.retainedSteps()
                    || copies.retainedOutputs() != details.retainedOutputs()
                    || copies.retainedCaptures() != details.retainedCaptures()) {
                throw new IllegalStateException("The retained review history does not match the evidence and usage");
            }
        }
        for (var entry : inventory.workspaces()) {
            long workspace = entry.evidence().workspace();
            evidence.transfer(workspace, entry.evidence());
            history.transfer(workspace, entry.history());
        }
        if (!inventory.detached().equals(history.inspectDetached()))
            throw new IllegalStateException("Usage without a workspace changed during transfer");
    }
}
