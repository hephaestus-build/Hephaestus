package de.tum.cit.aet.hephaestus.mentor.feedback.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.PinnedInlineAnchors;
import de.tum.cit.aet.hephaestus.mentor.feedback.WorkflowFeedbackStore;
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
import de.tum.cit.aet.hephaestus.reviews.spi.Results;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

@Component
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
    private final FeedbackRepository feedbackRows;
    private final WorkflowFeedbackStore feedback;
    private final JsonMapper json;
    private final WorkflowFeedbackEarlier occurrences;
    private final ReviewFeedbackWriting writing;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean wantsHandoff(Attempt attempt) {
        var job = held(attempt);
        var review = review(job);
        if (!ReviewFeedbackWriting.isOpen(review)) return false;
        owners.ofWorkspaceJob(attempt.workspaceId());
        if (!readers.read(job, false).isEmpty()) return true;
        writing.record(review, FeedbackWriting.NOTHING_TO_SAY, false);
        return false;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void modelUnavailable(long workspaceId, UUID reviewId) {
        writing.modelUnavailable(
                reviews.findByIdAndWorkspaceId(reviewId, workspaceId).orElseThrow());
    }

    @Override
    @Transactional
    public List<Reader> readers(Attempt attempt, Runnable requireAuthority) {
        var job = own(attempt, requireAuthority);
        var review = review(job);
        if (!ReviewFeedbackWriting.isOpen(review)) return List.of();
        var entries = readers.read(job, true);
        var capture = job.getCapture() instanceof ObjectNode stored
                ? json.createObjectNode().setAll(stored)
                : json.createObjectNode();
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
            if (reader.earlier() != null) {
                var earlier = binding.putObject("earlier");
                reader.earlier().forEach(row -> earlier.put(row.id().toString(), row.practice()));
            }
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
                        && (row.destination() == WorkflowFeedbackReaders.destination(Place.PAGE)
                                || row.destination() == WorkflowFeedbackReaders.destination(Place.WORK)))
                .map(FeedbackHistoryEntry::feedbackId)
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    @Transactional
    public void check(Attempt attempt, UUID reader, JsonNode answer, Runnable requireAuthority) {
        var job = own(attempt, requireAuthority);
        var plan = planned(job, reader);
        if (!ReviewFeedbackWriting.isOpen(review(job)) || plan.isMissingNode()) throw unknownReader();
        var entry = readers.read(job, false).stream()
                .filter(next -> next.reader().id().equals(reader))
                .findFirst()
                .orElseThrow(WorkflowFeedback::unknownReader);
        requirePlanned(entry, plan, answer);
        var earlier = recordedEarlier(job, plan, Map.of(), false);
        if (earlier == null)
            throw new JobDeliveryException("Earlier observations for this reader are no longer available.");
        WorkflowFeedbackAnswers.drafts(job, entry, earlier, answer, placement(job, answer));
    }

    @Override
    @Transactional
    public void store(
            Attempt attempt,
            Supplier<Submission> submission,
            BiPredicate<UUID, JsonNode> answered,
            Function<UUID, @Nullable String> failedCall,
            Runnable requireAuthority) {
        var job = own(attempt, requireAuthority);
        var review = review(job);
        if (!ReviewFeedbackWriting.isOpen(review)) return;
        var submitted = submission.get();
        var capture = job.getCapture() instanceof ObjectNode kept
                ? json.createObjectNode().setAll(kept)
                : json.createObjectNode();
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
        var held = occurrences.hold(job, planned);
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
            var earlier = recordedEarlier(job, plan, held, true);
            if (earlier == null) {
                withhold(outcome, "EARLIER_RESULTS_UNAVAILABLE");
                continue;
            }
            var answer = answers.get(reader);
            if (answer == null) {
                var journalReason = failedCall.apply(reader);
                var reason = journalReason == null
                        ? (stopped == null ? ReviewFeedbackWriting.Failure.WORKFLOW_FAILED : stopped)
                        : ReviewFeedbackWriting.Failure.of(journalReason);
                if (reason.outranks(failure)) failure = reason;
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
            var historyRead =
                    recordedHistory(job, entry.person(), entry.reader().place(), plan);
            if (historyRead == null) {
                withhold(outcome, "EARLIER_FEEDBACK_UNAVAILABLE");
                continue;
            }
            var copied = copiedPeople(job, entry.person(), historyRead, plan);
            if (copied == null) {
                withhold(outcome, "SUPPORT_UNAVAILABLE");
                continue;
            }
            var onWork = work
                    ? List.<PersonCopyIdentity>of()
                    : workAdviceCopies(job, entry.person(), planned, answers, answered);
            if (onWork == null) {
                withhold(outcome, "EARLIER_FEEDBACK_UNAVAILABLE");
                continue;
            }
            var retained = new WorkflowFeedbackReaders.Entry(
                    entry.person(),
                    entry.reader(),
                    entry.rows(),
                    entry.lineNotes(),
                    historyRead,
                    plan.path("publicationContext").asString(null));
            var written = WorkflowFeedbackAnswers.drafts(job, retained, earlier, answer, placement(job, answer));
            var copiedWords =
                    Stream.concat(copied.stream(), onWork.stream()).distinct().toList();
            outcome.put(
                    "outcome", (written.isEmpty() ? FeedbackWriting.NOTHING_TO_SAY : FeedbackWriting.WRITTEN).name());
            written.stream().map(draft -> draft.withCopiedPeople(copiedWords)).forEach(drafts::add);
            workAnswered |= work;
        }
        requireAuthority.run();
        var state = drafts.isEmpty()
                ? (failure == null ? FeedbackWriting.NOTHING_TO_SAY : FeedbackWriting.FAILED)
                : FeedbackWriting.WRITTEN;
        // The delivery checks flush and clear the persistence context.
        writing.record(review, state, workAnswered, workFailed, failure);
        capture.remove("feedbackReaders");
        job.setCapture(capture);
        if (!drafts.isEmpty()) feedback.write(job.getWorkspaceId(), job.getReviewId(), drafts);
    }

    private ReviewJob own(Attempt attempt, Runnable requireAuthority) {
        owners.ofWorkspaceJob(attempt.workspaceId());
        var job = held(attempt);
        requireAuthority.run();
        return job;
    }

    private ReviewJob held(Attempt attempt) {
        receipts.holdCopyAdmission();
        return admission.ownedJob(
                new AdmissionIdentity(attempt.jobId(), attempt.workspaceId(), attempt.attempt(), attempt.runId()));
    }

    private Review review(ReviewJob job) {
        return reviews.findByIdAndWorkspaceId(job.getReviewId(), job.getWorkspaceId())
                .orElseThrow();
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

    private @Nullable List<EarlierResult> recordedEarlier(
            ReviewJob job, JsonNode plan, Map<UUID, Results.Held> held, boolean requireHeld) {
        var earlier = plan.path("earlier").properties().stream()
                .collect(Collectors.toMap(
                        field -> UUID.fromString(field.getKey()),
                        field -> field.getValue().asString()));
        if (earlier.isEmpty()) return List.of();
        if (requireHeld && earlier.keySet().stream().anyMatch(id -> !(held.get(id) instanceof Results.Held.Stands)))
            return null;
        var available = occurrences.recorded(
                job.getWorkspaceId(),
                plan.path("person").asLong(),
                job.getInput().itemId(),
                earlier);
        return available.size() == earlier.size() ? available : null;
    }

    private @Nullable List<FeedbackHistoryEntry> recordedHistory(
            ReviewJob job, long person, Place place, JsonNode plan) {
        var earlier = new ArrayList<FeedbackHistoryEntry>();
        for (var id : plan.path("history")) {
            var found = history.find(job.getWorkspaceId(), UUID.fromString(id.asString()), person)
                    .orElse(null);
            if (found == null
                    || !found.wordsAllowed()
                    || !found.copiesRecorded()
                    || !found.copyAuthorityComplete()
                    || found.destination() != WorkflowFeedbackReaders.destination(place)) return null;
            earlier.add(found);
        }
        return earlier;
    }

    private @Nullable List<PersonCopyIdentity> copiedPeople(
            ReviewJob job, long person, List<FeedbackHistoryEntry> historyRead, JsonNode plan) {
        var sources = occurrences.copiedPeople(job.getWorkspaceId(), person, plan);
        if (sources == null) return null;
        return Stream.concat(historyRead.stream().flatMap(row -> row.copiedIdentities().stream()), sources.stream())
                .distinct()
                .toList();
    }

    private @Nullable List<PersonCopyIdentity> workAdviceCopies(
            ReviewJob job,
            long person,
            JsonNode planned,
            Map<UUID, JsonNode> answers,
            BiPredicate<UUID, JsonNode> answered) {
        var workId = AfterReview.readerId(job.getReviewId(), person, Place.WORK);
        var work = answers.get(workId);
        if (work == null || !work.has("text") || !answered.test(workId, work)) return List.of();
        var plan = planned.path(workId.toString());
        var historyRead = recordedHistory(job, person, Place.WORK, plan);
        return historyRead == null ? null : copiedPeople(job, person, historyRead, plan);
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
