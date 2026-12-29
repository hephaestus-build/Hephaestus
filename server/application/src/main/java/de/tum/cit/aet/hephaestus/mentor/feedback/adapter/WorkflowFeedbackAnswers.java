package de.tum.cit.aet.hephaestus.mentor.feedback.adapter;

import de.tum.cit.aet.hephaestus.delivery.spi.CommentAnchor;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyInput;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.feedback.CommentSides;
import de.tum.cit.aet.hephaestus.mentor.feedback.PinnedInlineAnchors;
import de.tum.cit.aet.hephaestus.mentor.feedback.PracticePageFeedbackBody;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.FeedbackTextPolicy;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackBasisInput;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageCards;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.review.admission.JobDeliveryException;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.AfterReview;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

final class WorkflowFeedbackAnswers {
    private WorkflowFeedbackAnswers() {}

    static List<FeedbackDraft> drafts(
            ReviewJob job,
            WorkflowFeedbackReaders.Entry entry,
            List<AfterReview.EarlierResult> earlier,
            JsonNode answer,
            @Nullable PinnedInlineAnchors placement) {
        if (answer.has("nothing")) {
            fields(answer, "answer", Set.of("nothing"));
            if (!answer.path("nothing").isBoolean() || !answer.path("nothing").asBoolean())
                throw refused("Set nothing to true when there is no feedback.");
            return List.of();
        }
        var shown = entry.reader().results().stream()
                .collect(Collectors.toMap(AfterReview.StoredResult::id, Function.identity()));
        return entry.reader().place() == AfterReview.Place.WORK
                ? List.of(onWork(job, entry, shown, answer, placement))
                : onPage(job, entry, shown, earlier, answer);
    }

    private static FeedbackDraft onWork(
            ReviewJob job,
            WorkflowFeedbackReaders.Entry entry,
            Map<UUID, AfterReview.StoredResult> shown,
            JsonNode answer,
            @Nullable PinnedInlineAnchors placement) {
        fields(answer, "answer", Set.of("text", "results", "notes"));
        var summary = text(answer.path("text"), "text", 8000);
        var results = results(answer.path("results"), "results", shown);
        var notes = array(answer.path("notes"), "notes", 30);
        var id = FeedbackIds.onWork(job.getWorkspaceId(), job.getReviewId(), entry.person());
        var texts = new LinkedHashMap<String, String>();
        texts.put("text", summary);
        var copies = new ArrayList<FeedbackCopyInput>();
        var edges = new ArrayList<FeedbackCompositionTrace.CopySupport>();
        var support = results.stream()
                .map(result -> new FeedbackCompositionTrace.Support(result, null))
                .toList();
        copies.add(copy(id, FeedbackCopyKind.SUMMARY, 0, null, null));
        edges.add(new FeedbackCompositionTrace.CopySupport(FeedbackCopyKind.SUMMARY, 0, support));
        var sources = entry.rows().stream().collect(Collectors.toMap(AdmittedResultSnapshot::id, Function.identity()));
        var placed = new HashSet<CommentAnchor>();
        for (int i = 0; i < notes.size(); i++) {
            var note = notes.path(i);
            String field = "notes[" + i + "]";
            fields(note, field, Set.of("result", "evidence", "text"));
            var result = uuid(note.path("result"), field + ".result");
            if (!results.contains(result)) throw refused("Choose " + field + ".result from results.");
            var evidence = note.path("evidence");
            var selected = Objects.requireNonNull(shown.get(result));
            if (!evidence.isIntegralNumber()
                    || !evidence.canConvertToInt()
                    || selected.problems().stream()
                            .flatMap(problem -> problem.evidence().stream())
                            .noneMatch(citation -> citation.index() == evidence.asInt()))
                throw refused("Choose " + field + ".evidence from that result's problem evidence.");
            if (!entry.lineNotes().contains(result))
                throw refused("Choose " + field + ".result from a practice that uses line notes.");
            var line = anchor(Objects.requireNonNull(sources.get(result)), evidence.asInt(), placement, field);
            if (!placed.add(line.anchor())) throw refused("Choose a different line for " + field + ".evidence.");
            var words = text(note.path("text"), field + ".text", 2000);
            texts.put(field + ".text", words);
            int position = copies.size();
            copies.add(copy(id, FeedbackCopyKind.LINE_NOTE, position, words, line.anchor()));
            edges.add(new FeedbackCompositionTrace.CopySupport(
                    FeedbackCopyKind.LINE_NOTE,
                    position,
                    List.of(new FeedbackCompositionTrace.Support(result, line.problem()))));
        }
        safe(shown, results, texts);
        return draft(job, entry, id, summary, copies, edges, support, results.getFirst(), null);
    }

    private static List<FeedbackDraft> onPage(
            ReviewJob job,
            WorkflowFeedbackReaders.Entry entry,
            Map<UUID, AfterReview.StoredResult> shown,
            List<AfterReview.EarlierResult> earlier,
            JsonNode answer) {
        fields(answer, "answer", Set.of("cards"));
        var cards = array(answer.path("cards"), "cards", shown.size());
        if (cards.isEmpty()) throw refused("Give at least one card or set nothing to true.");
        var drafts = new ArrayList<FeedbackDraft>();
        var practices = new HashSet<String>();
        for (int i = 0; i < cards.size(); i++) {
            String field = "cards[" + i + "]";
            var card = cards.path(i);
            fields(card, field, Set.of("practice", "title", "text", "nextStep", "results"));
            var practice = text(card.path("practice"), field + ".practice", 255);
            if (!practices.add(practice)) throw refused("Give one card for each practice in cards.");
            var results = results(card.path("results"), field + ".results", shown);
            if (results.stream()
                    .anyMatch(id -> !Objects.requireNonNull(shown.get(id))
                            .practice()
                            .key()
                            .equals(practice)))
                throw refused("Choose " + field + ".results from that card's practice.");
            var title = text(card.path("title"), field + ".title", 255);
            var body = text(card.path("text"), field + ".text", 8000);
            var next = card.has("nextStep") ? text(card.path("nextStep"), field + ".nextStep", 2000) : "";
            if (PracticePageFeedbackBody.render(title, body, next).length() > PracticePageFeedbackBody.MAX_LENGTH)
                throw refused("Use a shorter " + field + ".text.");
            var prior = earlier.stream()
                    .filter(row -> row.practice().equals(practice))
                    .toList();
            var currentQuotes = entry.rows().stream()
                    .filter(row -> results.contains(row.id()))
                    .flatMap(row -> Stream.concat(
                            row.candidate().evidence().citations().stream(),
                            row.problems().stream().flatMap(problem -> problem.candidate().citations().stream())))
                    .map(EvidenceCitation::shownQuote);
            var priorQuotes = prior.stream()
                    .flatMap(row -> row.problems().stream())
                    .flatMap(problem -> problem.evidence().stream())
                    .map(AfterReview.Evidence::quote);
            var quotes = Stream.concat(currentQuotes, priorQuotes).toList();
            if (PracticePageCards.copiesCurrentQuote(PracticePageFeedbackBody.render(title, body, next), quotes))
                throw refused("Describe the pattern in " + field + " without copying a quote from the work.");
            var texts = new LinkedHashMap<String, String>();
            texts.put(field + ".title", title);
            texts.put(field + ".text", body);
            texts.put(field + ".nextStep", next);
            safe(shown, results, texts);
            var support = Stream.concat(results.stream(), prior.stream().map(AfterReview.EarlierResult::id))
                    .map(id -> new FeedbackCompositionTrace.Support(id, null))
                    .toList();
            var primary = results.getFirst();
            var id = FeedbackIds.practicePage(job.getWorkspaceId(), job.getReviewId(), entry.person(), primary);
            drafts.add(draft(
                    job,
                    entry,
                    id,
                    null,
                    List.of(),
                    List.of(new FeedbackCompositionTrace.CopySupport(FeedbackCopyKind.SUMMARY, 0, support)),
                    support,
                    primary,
                    new FeedbackDraft.Page(title, body, next)));
        }
        return List.copyOf(drafts);
    }

    private static FeedbackDraft draft(
            ReviewJob job,
            WorkflowFeedbackReaders.Entry entry,
            UUID id,
            @Nullable String body,
            List<FeedbackCopyInput> copies,
            List<FeedbackCompositionTrace.CopySupport> edges,
            List<FeedbackCompositionTrace.Support> support,
            UUID primary,
            FeedbackDraft.@Nullable Page page) {
        var retained = new LinkedHashSet<>(support);
        edges.forEach(edge -> retained.addAll(edge.basedOn()));
        var basis = new ArrayList<FeedbackBasisInput>();
        retained.forEach(ref -> basis.add(new FeedbackBasisInput(ref.resultId(), ref.problemId(), basis.size())));
        var work = entry.reader().place() == AfterReview.Place.WORK;
        var model = ReviewJob.feedbackModelConfig(job.getConfigSnapshot());
        return new FeedbackDraft(
                id,
                job.getWorkspaceId(),
                job.getReviewId(),
                work ? job.getInput().itemId() : null,
                entry.person(),
                WorkflowFeedbackReaders.destination(entry.reader().place()),
                FeedbackState.READY,
                null,
                body,
                basis,
                copies,
                Map.of(),
                new FeedbackCompositionTrace(edges, List.of(), null, primary)
                        .withPublicationContext(entry.publicationContext()),
                page,
                model == null
                        ? null
                        : model.path("model").path("upstreamModelId").asString(null),
                null);
    }

    private static void safe(Map<UUID, AfterReview.StoredResult> shown, List<UUID> results, Map<String, String> texts) {
        var quotes = results.stream()
                .flatMap(result -> Objects.requireNonNull(shown.get(result)).problems().stream())
                .flatMap(problem -> problem.evidence().stream())
                .map(AfterReview.Evidence::quote)
                .toList();
        var refusal = FeedbackTextPolicy.suppliedBy(quotes).refusal(texts);
        if (refusal != null) {
            var change = switch (refusal.rule()) {
                case CREDENTIAL -> "without the credential";
                case HIDDEN_CHARACTER -> "without the hidden character";
                case MENTION -> "without the mention";
                case HTML -> "without raw HTML";
                case IMAGE -> "without the image";
                case LINK -> "without the link that the evidence does not supply";
            };
            throw refused("Rewrite " + refusal.field() + " " + change + ".");
        }
    }

    private record Line(UUID problem, CommentAnchor anchor) {}

    private static Line anchor(
            AdmittedResultSnapshot result, int index, @Nullable PinnedInlineAnchors placement, String field) {
        int remaining = index;
        for (var problem : result.problems()) {
            var citations = problem.candidate().citations();
            if (remaining >= citations.size()) {
                remaining -= citations.size();
                continue;
            }
            var citation = citations.get(remaining);
            if (placement != null && placement.permits(citation))
                return new Line(
                        problem.id(),
                        new CommentAnchor(
                                citation.path(),
                                citation.startLine(),
                                citation.endLine(),
                                CommentSides.forComment(placement.placementSide(citation))));
            break;
        }
        throw refused("Choose " + field + ".evidence on a changed line.");
    }

    private static FeedbackCopyInput copy(
            UUID feedbackId,
            FeedbackCopyKind kind,
            int position,
            @Nullable String body,
            @Nullable CommentAnchor anchor) {
        var id = FeedbackIds.copy(feedbackId, kind, position);
        return new FeedbackCopyInput(
                id,
                kind,
                position,
                body,
                anchor == null ? null : anchor.path(),
                anchor == null ? null : anchor.startLine(),
                anchor == null ? null : anchor.endLine(),
                anchor == null ? null : CommentSides.forCitation(anchor.side()),
                id.toString());
    }

    private static List<UUID> results(JsonNode value, String field, Map<UUID, AfterReview.StoredResult> shown) {
        var selected = new LinkedHashSet<UUID>();
        for (var item : array(value, field, shown.size())) {
            var id = uuid(item, field);
            if (!shown.containsKey(id) || !selected.add(id))
                throw refused("Choose distinct ids for " + field + " from this reader.");
        }
        if (selected.isEmpty()) throw refused("Choose at least one result for " + field + ".");
        return List.copyOf(selected);
    }

    private static UUID uuid(JsonNode value, String field) {
        String correction = "Give a result id in " + field + ".";
        UUID id;
        try {
            id = UUID.fromString(value.asString(""));
        } catch (IllegalArgumentException invalid) {
            throw new JobDeliveryException(correction, invalid);
        }
        if (!id.toString().equals(value.asString())) throw refused(correction);
        return id;
    }

    private static JsonNode array(JsonNode value, String field, int max) {
        if (!value.isArray() || value.size() > max)
            throw refused("Give " + field + " as a list of up to " + max + " entries.");
        return value;
    }

    private static String text(JsonNode value, String field, int max) {
        if (!value.isString() || value.asString().isBlank() || value.asString().length() > max)
            throw refused("Give " + field + " as text of up to " + max + " characters.");
        return value.asString().strip();
    }

    private static void fields(JsonNode value, String field, Set<String> allowed) {
        if (!value.isObject() || !allowed.containsAll(value.propertyNames()))
            throw refused("Use only the supported fields in " + field + ".");
    }

    private static JobDeliveryException refused(String message) {
        return new JobDeliveryException(message);
    }
}
