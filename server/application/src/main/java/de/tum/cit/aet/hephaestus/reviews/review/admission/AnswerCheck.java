package de.tum.cit.aet.hephaestus.reviews.review.admission;

import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReads;
import de.tum.cit.aet.hephaestus.reviews.review.admission.ReviewOutputService.Refused;
import de.tum.cit.aet.hephaestus.reviews.review.admission.candidate.Candidate;
import de.tum.cit.aet.hephaestus.reviews.review.admission.candidate.CandidateParser;
import de.tum.cit.aet.hephaestus.reviews.review.admission.candidate.CandidateRefusedException;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.reviews.spi.ReadReceiptStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/** Checks one answer against its assigned question and the evidence kept for it. */
final class AnswerCheck {
    private final CandidateEvidenceVerifier verifier;
    private final ClasspathSourceCatalogRegistry catalogs;
    private final ItemDescriptorRegistry items;

    AnswerCheck(
            CandidateEvidenceVerifier verifier, ClasspathSourceCatalogRegistry catalogs, ItemDescriptorRegistry items) {
        this.verifier = verifier;
        this.catalogs = catalogs;
        this.items = items;
    }

    boolean readsLinkedIssues(ReviewAssignmentSnapshot assignment) {
        var descriptor = items.descriptorFor(assignment.item().kind());
        if (descriptor.isEmpty()) return false;
        var sources = descriptor.orElseThrow().evidence().linkedIssueSources();
        var practice = assignment.practice();
        return practice.definition().reads(practice.level()).sources().stream()
                .anyMatch(read -> sources.contains(read.source()));
    }

    sealed interface Decision permits Accepted, Rejected, Mismatch {}

    record Accepted(Candidate candidate) implements Decision {}

    /** Staging keeps the first reason. A correction can address several reasons at once. */
    record Rejected(List<Refused> refusals) implements Decision {
        Rejected {
            refusals = List.copyOf(refusals);
            if (refusals.isEmpty()) throw new IllegalArgumentException("A refusal needs a reason");
        }

        Rejected(CandidateRefusal reason, String message) {
            this(List.of(new Refused(reason, message)));
        }

        Refused first() {
            return refusals.getFirst();
        }
    }

    /** A submission for another question stops the batch before admission reads evidence. */
    enum Mismatch implements Decision {
        PRACTICE_NOT_ADMITTED,
        WRONG_ATTRIBUTION
    }

    static @Nullable Mismatch mismatch(Map<String, ReviewAssignmentSnapshot> questions, SubmittedResultDTO answer) {
        var assigned = questions.get(answer.practiceSlug());
        if (assigned == null) return Mismatch.PRACTICE_NOT_ADMITTED;
        if (!Long.toString(assigned.item().itemId()).equals(answer.itemId())
                || !assigned.version().value().equals(answer.itemVersion())) return Mismatch.WRONG_ATTRIBUTION;
        return null;
    }

    /** If the answer fails before receipt registration, the previous manifest still applies. */
    record Checked(@Nullable JobFolderIndex registered, Decision decision) {}

    record Questions(Map<String, ReviewAssignmentSnapshot> assignments, Supplier<ReviewKind> kind) {}

    record KeptVersion(ReviewEvidence files, Supplier<JobFolderIndex> manifest) {}

    Checked check(Questions questions, KeptVersion version, SubmittedResultDTO entry) {
        var mismatch = mismatch(questions.assignments(), entry);
        if (mismatch != null) return new Checked(null, mismatch);
        var assignment = Objects.requireNonNull(questions.assignments().get(entry.practiceSlug()));
        var files = version.files();
        Candidate candidate;
        try {
            candidate = CandidateParser.parse(entry.candidate());
        } catch (CandidateRefusedException refused) {
            return new Checked(null, new Rejected(refused.refusal(), Objects.requireNonNull(refused.getMessage())));
        }
        if (candidate.coverage() instanceof HostCoverage host
                && !host.receipts().equals(entry.readReceipts())) {
            return new Checked(
                    null,
                    new Rejected(
                            CandidateRefusal.COVERAGE_INCONSISTENT,
                            "Host coverage differs from the submitted read receipts"));
        }

        JobFolderIndex resolved;
        try {
            resolved = files.registerReadReceipts(version.manifest().get(), entry.readReceipts(), catalogs);
        } catch (IllegalArgumentException | IllegalStateException refusal) {
            return new Checked(
                    null,
                    new Rejected(CandidateRefusal.COVERAGE_INCONSISTENT, Objects.requireNonNull(refusal.getMessage())));
        }
        return new Checked(resolved, assess(files, assignment, questions.kind().get(), candidate, resolved));
    }

    /**
     * Admission of one parsed result whose host coverage and read receipts already hold. The first refusal is the one
     * staging records.
     */
    private Decision assess(
            ReviewEvidence files,
            ReviewAssignmentSnapshot assignment,
            ReviewKind kind,
            Candidate candidate,
            JobFolderIndex manifest) {
        var captured = CapturedEvidence.of(manifest);
        var level = assignment.practice().level();
        if (level == PracticeLevel.MEMBER
                && candidate.outcome().isMet()
                && !hasCompleteAssignedRead(assignment, candidate, manifest, captured)) {
            return new Rejected(
                    CandidateRefusal.COVERAGE_INCONSISTENT,
                    "A scan MET needs complete host coverage and a complete read of its assigned" + " pinned file");
        }
        // The verified candidate can lack its example, whose note then claims nothing.
        Candidate kept;
        try {
            kept = verifier.verifyCandidate(files, assignment, kind, candidate, captured);
            // After the verifier, so every cited source is one the catalog knows.
            requireDeclaredSources(assignment.practice().definition().reads(level), kept);
        } catch (CandidateEvidenceVerifier.Unverified refusal) {
            return new Rejected(refusal.refusals());
        }
        // The checks above compare the exact quotes. From here on, people read the words: the store keeps no key that
        // they repeat.
        return new Accepted(kept.withWords(CredentialForm::withoutValues));
    }

    /**
     * Refuses a result that cites, or says it consulted, a source its practice does not declare: such a result rests
     * on evidence the practice never asked for. The session's opening and its read tools hold only declared sources,
     * but {@code bash} can read every captured file (ADR 0086 § Update 2026-11-14). Every session reads the sources
     * of {@link ReviewOutputService#READ_THROUGH_GIT} in its checkout. Capture-only Applies when sources do not grant runtime
     * reads. The server creates a proven Does not apply result separately, without a runtime candidate.
     */
    private void requireDeclaredSources(PracticeReads reads, Candidate candidate) {
        var declared = new HashSet<SourceKind>(ReviewOutputService.READ_THROUGH_GIT);
        reads.sources().forEach(read -> declared.add(read.source()));
        var cited = new ArrayList<SourceKind>();
        candidate.allCitations().forEach(citation -> cited.add(citation.sourceKind()));
        var search = candidate.search();
        if (search != null) cited.addAll(search.consulted());
        var inapplicability = candidate.inapplicability();
        if (inapplicability != null) cited.addAll(inapplicability.consulted());
        var undeclared = cited.stream()
                .filter(source -> !declared.contains(source))
                .map(SourceKind::value)
                .distinct()
                .sorted()
                .toList();
        if (undeclared.isEmpty()) return;
        throw new CandidateEvidenceVerifier.Unverified(
                CandidateRefusal.UNDECLARED_SOURCE_CITED,
                "The result cites " + String.join(", ", undeclared) + ", which the practice does not declare",
                null);
    }

    private static boolean hasCompleteAssignedRead(
            ReviewAssignmentSnapshot assignment,
            Candidate candidate,
            JobFolderIndex manifest,
            CapturedEvidence captured) {
        if (!(candidate.coverage() instanceof HostCoverage host) || !host.complete()) return false;
        String path = assignment.item().path();
        String commit = assignment.version().baseVersion();
        if (path == null || commit == null) return false;
        return host.receipts().stream()
                .anyMatch(receipt -> receipt.status() == ReadReceiptStatus.COMPLETE
                        && path.equals(receipt.path())
                        && commit.equals(receipt.version())
                        && receipt.contentDigest() != null
                        && receipt.contentDigest().matches("[0-9a-f]{64}")
                        && captured.availableSources().contains(receipt.sourceKind())
                        && manifest.citableTexts().stream()
                                .anyMatch(text -> text.source()
                                                .equals(receipt.sourceKind().value())
                                        && text.path().equals(path)
                                        && text.side() == CitationSide.NEW
                                        && commit.equals(text.commit())
                                        && text.sha256().equals(receipt.contentDigest())));
    }
}
