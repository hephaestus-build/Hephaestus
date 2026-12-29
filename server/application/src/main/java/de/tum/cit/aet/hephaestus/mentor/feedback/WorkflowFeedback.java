package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryEntry;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewFeedbackWriting;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.admission.JobDeliveryException;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.AfterReview;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackWriting;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryEntry;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class WorkflowFeedback implements AfterReview {
    private final OwnerScope owners;
    private final ResultAdmissionService admission;
    private final ReviewRepository reviews;
    private final AttemptCopyReceipts receipts;
    private final EvidenceFileReads files;
    private final WorkflowFeedbackReaders readers;
    private final FeedbackHistoryQuery history;
    private final ResultHistoryQuery results;
    private final FeedbackRepository feedbackRows;
    private final WorkflowFeedbackStore feedback;
    private final JsonMapper json;
    private final ReviewFeedbackWriting writing;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean wantsHandoff(ReviewJob job) {
        var review = review(job);
        if (!open(review)) return false;
        if (review.getOrigin() != ReviewOrigin.BACKFILL
                && !readers.read(job, false).isEmpty()) return true;
        writing.record(review, FeedbackWriting.NOTHING_TO_SAY, false);
        return false;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void modelUnavailable(ReviewJob job) {
        writing.modelUnavailable(review(job));
    }

    @Override
    @Transactional
    public List<Reader> readers(AdmissionIdentity attempt, Runnable requireAuthority) {
        var job = own(attempt, requireAuthority);
        var review = review(job);
        if (!open(review)) return List.of();
        var entries = readers.read(job, true);
        var capture = job.getCapture() instanceof ObjectNode stored ? stored.deepCopy() : json.createObjectNode();
        var planned = capture.putObject("feedbackReaders");
        for (var entry : entries) {
            var reader = entry.reader();
            var binding = planned.putObject(reader.id().toString());
            binding.put("person", entry.person());
            binding.put("place", reader.place().name());
            binding.set(
                    "results",
                    json.valueToTree(
                            reader.results().stream().map(StoredResult::id).toList()));
            var evidence = binding.putObject("evidence");
            reader.results()
                    .forEach(result -> evidence.set(
                            result.id().toString(),
                            json.valueToTree(result.problems().stream()
                                    .flatMap(problem -> problem.evidence().stream())
                                    .map(Evidence::index)
                                    .toList())));
            binding.set(
                    "history",
                    json.valueToTree(entry.history().stream()
                            .map(FeedbackHistoryEntry::feedbackId)
                            .toList()));
            binding.put("publicationContext", entry.publicationContext());
        }
        job.setCapture(capture);
        return entries.stream().map(WorkflowFeedbackReaders.Entry::reader).toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdEarlierFeedback(long workspaceId, Collection<UUID> feedbackIds) {
        return feedbackIds.isEmpty()
                || feedbackRows.shareByIds(workspaceId, feedbackIds).size() == feedbackIds.size();
    }

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> readableEarlierFeedback(long workspaceId, long accountId, Collection<UUID> feedbackIds) {
        return feedbackIds.stream()
                .map(id -> history.find(workspaceId, id, accountId))
                .flatMap(Optional::stream)
                .filter(row -> row.wordsAllowed()
                        && row.deliveredAt() != null
                        && row.body() != null
                        && row.copiesRecorded()
                        && row.copyAuthorityComplete()
                        && row.destination() == WorkflowFeedbackReaders.destination(Place.PAGE))
                .map(FeedbackHistoryEntry::feedbackId)
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    @Transactional
    public void check(AdmissionIdentity attempt, UUID reader, JsonNode answer, Runnable requireAuthority) {
        var job = own(attempt, requireAuthority);
        var plan = planned(job, reader);
        if (!open(review(job)) || plan.isMissingNode()) throw unknownReader();
        var entry = readers.read(job, false).stream()
                .filter(next -> next.reader().id().equals(reader))
                .findFirst()
                .orElseThrow(WorkflowFeedback::unknownReader);
        requirePlanned(entry, plan, answer);
        WorkflowFeedbackAnswers.drafts(job, entry, answer, placement(job, answer));
    }

    @Override
    @Transactional
    public void store(
            AdmissionIdentity attempt,
            Supplier<Submission> submission,
            BiPredicate<UUID, JsonNode> answered,
            Function<UUID, @Nullable String> failedCall,
            Runnable requireAuthority) {
        var job = own(attempt, requireAuthority);
        var review = review(job);
        if (!open(review)) return;
        var submitted = submission.get();
        var capture = job.getCapture() instanceof ObjectNode kept ? kept.deepCopy() : json.createObjectNode();
        var planned = capture.path("feedbackReaders");
        var outcomes = capture.putObject("feedbackOutcomes");
        var stopped = submitted instanceof Failure failed ? ReviewFeedbackWriting.Failure.of(failed.reason()) : null;
        if (stopped != null) capture.putObject("feedbackFailure").put("reason", stopped.name());
        var failure = stopped;
        var pieces = submitted instanceof Pieces supplied ? supplied.pieces() : List.<Piece>of();
        var entries = pieces.isEmpty() ? List.<WorkflowFeedbackReaders.Entry>of() : readers.read(job, false);
        var entriesById = entries.stream()
                .collect(Collectors.toMap(entry -> entry.reader().id(), entry -> entry));
        var answers = new LinkedHashMap<UUID, JsonNode>();
        for (var piece : pieces) {
            if (!planned.has(piece.reader().toString())) throw unknownReader();
            if (answers.putIfAbsent(piece.reader(), piece.answer()) != null)
                throw new JobDeliveryException("Give at most one answer for each reader.");
        }
        var drafts = new ArrayList<FeedbackDraft>();
        boolean workAnswered = false;
        boolean workFailed = false;
        for (var field : planned.properties()) {
            UUID reader = UUID.fromString(field.getKey());
            var plan = field.getValue();
            boolean work = plan.path("place").asString().equals(Place.WORK.name());
            var outcome = outcomes.putObject(field.getKey())
                    .put("person", plan.path("person").asLong())
                    .put("place", plan.path("place").asString());
            var answer = answers.get(reader);
            if (answer == null) {
                var journalReason = failedCall.apply(reader);
                var reason = journalReason == null
                        ? (stopped == null ? ReviewFeedbackWriting.Failure.WORKFLOW_FAILED : stopped)
                        : ReviewFeedbackWriting.Failure.of(journalReason);
                if (failure == null || reason.ordinal() > failure.ordinal()) failure = reason;
                outcome.put("outcome", FeedbackWriting.FAILED.name()).put("reason", reason.name());
                workFailed |= work;
                continue;
            }
            var entry = entriesById.get(reader);
            if (entry == null) {
                withhold(outcome, "READER_NO_LONGER_ELIGIBLE");
                continue;
            }
            requirePlanned(entry, plan, answer);
            if (inputsChanged(entry, plan)) {
                withhold(outcome, "RESULTS_CHANGED");
                continue;
            }
            if (!answered.test(reader, answer))
                throw new JobDeliveryException("Use the answer of the journal call for this reader.");
            var retained = recordedHistory(job, entry, plan);
            if (retained == null) {
                withhold(outcome, "EARLIER_FEEDBACK_UNAVAILABLE");
                continue;
            }
            var copied = copiedPeople(job, retained, plan);
            if (copied == null) {
                withhold(outcome, "SUPPORT_UNAVAILABLE");
                continue;
            }
            var written = WorkflowFeedbackAnswers.drafts(job, retained, answer, placement(job, answer));
            outcome.put(
                    "outcome", (written.isEmpty() ? FeedbackWriting.NOTHING_TO_SAY : FeedbackWriting.WRITTEN).name());
            written.stream().map(draft -> draft.withCopiedPeople(copied)).forEach(drafts::add);
            workAnswered |= work;
        }
        requireAuthority.run();
        if (!drafts.isEmpty()) feedback.write(job.getWorkspaceId(), job.getReviewId(), drafts);
        var state = drafts.isEmpty()
                ? (failure == null ? FeedbackWriting.NOTHING_TO_SAY : FeedbackWriting.FAILED)
                : FeedbackWriting.WRITTEN;
        writing.record(review, state, workAnswered, workFailed, failure);
        capture.remove("feedbackReaders");
        job.setCapture(capture);
    }

    private ReviewJob own(AdmissionIdentity attempt, Runnable requireAuthority) {
        owners.ofWorkspaceJob(attempt.workspaceId());
        receipts.holdCopyAdmission();
        var job = admission.ownedJob(attempt);
        requireAuthority.run();
        return job;
    }

    private Review review(ReviewJob job) {
        return reviews.findByIdAndWorkspaceId(job.getReviewId(), job.getWorkspaceId())
                .orElseThrow();
    }

    private static boolean open(Review review) {
        return review.getKind() == ReviewKind.ITEM
                && !new ItemKind(review.getItemKind()).isCapturedWork()
                && review.getFeedbackWriting() == null;
    }

    private static JsonNode planned(ReviewJob job, UUID reader) {
        var capture = job.getCapture();
        return capture == null
                ? JsonNodeFactory.instance.missingNode()
                : capture.path("feedbackReaders").path(reader.toString());
    }

    private static void withhold(ObjectNode outcome, String reason) {
        outcome.put("outcome", "WITHHELD").put("reason", reason);
    }

    private static void requirePlanned(WorkflowFeedbackReaders.Entry entry, JsonNode plan, JsonNode answer) {
        var known = plan.path("results").valueStream().map(JsonNode::asString).collect(Collectors.toSet());
        var sets = entry.reader().place() == Place.WORK
                ? List.of(answer)
                : answer.path("cards").values();
        if (sets.stream()
                .flatMap(piece -> piece.path("results").valueStream())
                .anyMatch(id -> !id.isString() || !known.contains(id.asString())))
            throw new JobDeliveryException("Choose results from this reader.");
        if (entry.reader().place() == Place.WORK)
            for (var note : answer.path("notes")) {
                var index = note.path("evidence");
                var indices = plan.path("evidence").path(note.path("result").asString(""));
                if (!index.isIntegralNumber()
                        || !index.canConvertToInt()
                        || indices.valueStream().noneMatch(value -> value.asInt() == index.asInt()))
                    throw new JobDeliveryException("Choose notes.evidence from this reader's problem evidence.");
            }
    }

    private static boolean inputsChanged(WorkflowFeedbackReaders.Entry entry, JsonNode plan) {
        var current = entry.reader().results().stream()
                .collect(Collectors.toMap(
                        result -> result.id().toString(),
                        result -> result.problems().stream()
                                .flatMap(problem -> problem.evidence().stream())
                                .map(Evidence::index)
                                .collect(Collectors.toSet())));
        return plan.path("results").valueStream().map(JsonNode::asString).anyMatch(id -> {
            var indices = current.get(id);
            return indices == null
                    || plan.path("evidence").path(id).valueStream().anyMatch(index -> !indices.contains(index.asInt()));
        });
    }

    private WorkflowFeedbackReaders.@Nullable Entry recordedHistory(
            ReviewJob job, WorkflowFeedbackReaders.Entry entry, JsonNode plan) {
        var earlier = new ArrayList<FeedbackHistoryEntry>();
        for (var id : plan.path("history")) {
            var found = history.find(job.getWorkspaceId(), UUID.fromString(id.asString()), entry.person())
                    .orElse(null);
            if (found == null
                    || !found.wordsAllowed()
                    || !found.copiesRecorded()
                    || !found.copyAuthorityComplete()
                    || found.destination()
                            != WorkflowFeedbackReaders.destination(
                                    entry.reader().place())) return null;
            earlier.add(found);
        }
        return new WorkflowFeedbackReaders.Entry(
                entry.person(),
                entry.reader(),
                entry.rows(),
                entry.lineNotes(),
                earlier,
                plan.path("publicationContext").asString(null));
    }

    private @Nullable List<PersonCopyIdentity> copiedPeople(
            ReviewJob job, WorkflowFeedbackReaders.Entry entry, JsonNode plan) {
        var ids = plan.path("results")
                .valueStream()
                .map(id -> UUID.fromString(id.asString()))
                .toList();
        var authorized =
                results.findAll(job.getWorkspaceId(), ids, entry.person(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        if (!authorized.keySet().containsAll(ids)) return null;
        return Stream.concat(
                        entry.copiedPeople().stream(),
                        authorized.values().stream()
                                .map(ResultHistoryEntry::copiedIdentities)
                                .flatMap(List::stream))
                .distinct()
                .toList();
    }

    private @Nullable PinnedInlineAnchors placement(ReviewJob job, JsonNode answer) {
        if (answer.path("notes").isEmpty()) return null;
        return files.pinnedChange(job)
                .map(read -> new PinnedInlineAnchors(json.readTree(read)))
                .orElse(null);
    }

    private static JobDeliveryException unknownReader() {
        return new JobDeliveryException("Choose a reader of this review.");
    }
}
