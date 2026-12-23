package de.tum.cit.aet.hephaestus.mentor.handler;

import de.tum.cit.aet.hephaestus.agentruns.context.HistoryCopy;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.FeedbackTextRefusedException;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationDecision;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationEligibility;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace.CopySupport;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace.QuietDecision;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace.Support;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageCards;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageCompositions;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageDecision;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageSupport;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions.CheckRefusal;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.handler.AdmissionConflictException;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.SealedAdmissions;
import de.tum.cit.aet.hephaestus.reviews.handler.SealedAdmissions.Sealed;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The mentor's session for a person's practice page (ADR 0160, amendment of 2026-12-14, item 6). It reads the person's
 * own results of the sealed review, the page's support and the person's earlier feedback on the page, each read indexed
 * on the sealed job's receipt, so the mentor's dispatch fence covers it. The work place's session reads none of it.
 *
 * <p>An answer decides each practice that the person did not meet once: a card, or a withholding. A card follows the
 * rules of {@link PracticePageCards}, and the page's support must admit its practice. The drafts that a checked answer
 * builds are the ones that preparation admits at the mentor's commit.
 *
 * <p>A practice that only one piece of work shows gets no card. The server then leaves a note about it for the person's
 * next conversation with Hephaestus ({@link #note}). No model writes the note.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Slf4j
class PracticePageCompositionsAdapter implements PracticePageCompositions {
    static final String TOOL = "write_practice_page";

    /** The most characters of a card's body, and of its next step. The prompt asks for half of each. */
    static final int BODY = 1200;

    static final int NEXT_STEP = 600;

    /** The sentence before the result's own words in a note. Hephaestus reads the note and answers in its own words. */
    static final String NOTE = "A practice review of the developer's own work recorded one observation to talk about.";

    /** A card, or a note that Hephaestus raised, keeps the next note about its practice away for as long. */
    static final Duration NOTE_PAUSE = Duration.ofDays(14);

    /** The most pieces of the person's private feedback that are read to find the cards and the raised notes. */
    private static final int PIECES_READ = 50;

    private static final String SYSTEM = """
            You are the person's mentor. You write the private feedback on their practice page after a review of their \
            own work. Only this person reads it.

            For each practice in `results`, decide once:
            - NEW: one card about a pattern in their work. Write one only when `practicePageSupport` admits the \
            practice and shows it on at least %d distinct pieces of work. The card names the pattern, says why it \
            matters, and gives one concrete next step. Do not quote the current work: describe the pattern.
            - WITHHOLD: no card, when the support does not admit the practice, when the pattern is not clear, or when \
            `privateHistory` shows that you already said the same.

            Base each decision only on that practice's results and problems, by their ids. Write in plain, kind, direct \
            language, in the second person. Aim for at most %d characters in a body and %d in a next step. Do not repeat \
            the title or the next step in the body.""".formatted(PracticePageCards.MIN_DISTINCT_ITEMS, BODY / 2, NEXT_STEP / 2);

    private static final String DESCRIPTION =
            "Decide the practice page: one decision for each practice in the results, a card or a withholding.";

    private final SealedAdmissions admissions;
    private final SealedReviewReads sealed;
    private final RunModelRoutes routes;
    private final AttemptCopyReceipts receipts;
    private final FeedbackCompositionService composition;
    private final AdmittedResultProjectionService projection;
    private final FeedbackHistoryQuery history;
    private final TransactionTemplate transactions;
    private final ObjectMapper mapper;

    @Override
    public Optional<PracticePageCompositions.Session> prompt(SealedReviewRef review, long accountId) {
        var job = job(review);
        var identity = job == null ? null : identity(job);
        if (job == null || identity == null) return Optional.empty();
        if (!permits(review, accountId)) return Optional.empty();
        Opened opened;
        try {
            opened = receipts.indexLateRead(
                    identity,
                    () -> Objects.requireNonNull(transactions.execute(status -> {
                        // An erasure freezes and deletes under this fence, so every read below sees the same rows.
                        receipts.holdCopyAdmission();
                        // Database time, as an answer's own time is: the one cutoff of this session and its check.
                        Instant cutoff = admissions.databaseClock();
                        var rows = sealed.forOwner(review.workspaceId(), review.reviewId(), accountId);
                        var slugs = admissions.practiceSlugs(job);
                        if (notMet(rows, slugs).isEmpty()) return new Opened(null, null, cutoff, List.of());
                        var answered = projection.answeredProblems(job.workspaceId(), job.reviewId(), rows, cutoff);
                        var read = composition.readForPracticePage(
                                job.workspaceId(), job.reviewId(), rows, answeredResults(rows, answered), cutoff);
                        var own = own(rows, slugs, answered, read);
                        return new Opened(
                                own,
                                read,
                                cutoff,
                                own.practices().isEmpty() ? drafts(job, rows, own, List.of(), read) : List.of());
                    })),
                    found -> new AttemptCopyReceipts.LateCopies(found.copies()));
        } catch (FeedbackTextRefusedException
                | AdmissionConflictException
                | EvidenceReceipts.CopyUnavailableException
                | JobPreparationException unavailable) {
            // The page then records its own silence. No text or person data is logged: the class and the review only.
            log.debug(
                    "The practice page's read was refused: reviewId={}, refusal={}",
                    review.reviewId(),
                    unavailable.getClass().getSimpleName());
            return Optional.empty();
        }
        var own = opened.own();
        var read = opened.read();
        if (own == null || read == null) return Optional.empty();
        if (own.practices().isEmpty()) return Optional.of(new PracticePageCompositions.Session.Quiet(opened.quiet()));
        var input = mapper.createObjectNode();
        var results = input.putArray("results");
        own.practices().forEach((slug, owned) -> owned.forEach(row -> results.add(result(row, slug, own.answered()))));
        input.set(
                "practicePageSupport",
                PracticePageBlocks.shown(mapper.valueToTree(FeedbackCompositionService.page(read)), 2));
        input.set(
                "privateHistory",
                PracticePageBlocks.history(mapper.valueToTree(FeedbackCompositionService.privateHistory(read))));
        return Optional.of(new PracticePageCompositions.Session.Open(new Prompt(
                SYSTEM,
                input.toString(),
                TOOL,
                DESCRIPTION,
                parameters(own.practices().keySet()),
                opened.cutoff())));
    }

    /** A review only about the person, or one whose model is now within the person's own AI choice. */
    private boolean permits(SealedReviewRef review, long accountId) {
        long workspaceId = review.workspaceId();
        if (sealed.onlyAbout(workspaceId, review.reviewId(), accountId)) return true;
        return routes.routeForPeople(workspaceId, RunModelUse.PRACTICE_REVIEW, List.of(accountId))
                .filter(route -> routes.allows(workspaceId, accountId, route.target()))
                .isPresent();
    }

    @Override
    public WorkPlaceCompositions.Check call(
            SealedReviewRef review, long accountId, Prompt prompt, String tool, String arguments) {
        if (!prompt.toolName().equals(tool))
            return refused(CheckRefusal.TOOL_NOT_BOUND, "The prompt offers no tool " + tool);
        var job = job(review);
        if (job == null)
            return refused(CheckRefusal.PLACE_GONE, "The review's sealed job no longer holds its admission");
        var identity = identity(job);
        if (identity == null) return refused(CheckRefusal.COPY_UNAVAILABLE, "The review's capture has no receipt");
        JsonNode answer;
        try {
            answer = mapper.readTree(arguments);
        } catch (JacksonException malformed) {
            return refused(CheckRefusal.NOT_JSON, "The answer is not JSON");
        }
        try {
            return receipts.indexLateRead(
                            identity,
                            () -> Objects.requireNonNull(transactions.execute(status -> {
                                receipts.holdCopyAdmission();
                                return check(job, review, accountId, prompt, tool, arguments, answer);
                            })),
                            built -> new AttemptCopyReceipts.LateCopies(built.copies()))
                    .check();
        } catch (FeedbackTextRefusedException e) {
            return refused(CheckRefusal.TEXT_REFUSED, e.correction());
        } catch (AdmissionConflictException e) {
            return refused(CheckRefusal.ADMISSION_CONFLICT, message(e));
        } catch (EvidenceReceipts.CopyUnavailableException e) {
            return refused(CheckRefusal.COPY_UNAVAILABLE, message(e));
        } catch (JobPreparationException gone) {
            // A frozen assignment that is gone leaves the page nothing to offer, as a gone sealed job does.
            return refused(CheckRefusal.PLACE_GONE, "The review's frozen assignments are gone");
        }
    }

    /** Reads the same results, support and cutoff as the session did, so the check offers what the session offered. */
    private Built check(
            Sealed job,
            SealedReviewRef review,
            long accountId,
            Prompt prompt,
            String tool,
            String arguments,
            JsonNode answer) {
        var rows = sealed.forOwner(review.workspaceId(), review.reviewId(), accountId);
        var answered = projection.answeredProblems(job.workspaceId(), job.reviewId(), rows, prompt.answerCutoff());
        var read = composition.readForPreparation(
                job.workspaceId(), job.reviewId(), rows, answeredResults(rows, answered), prompt.answerCutoff());
        var own = own(rows, admissions.practiceSlugs(job), answered, read);
        if (own.practices().isEmpty())
            return new Built(refused(CheckRefusal.PLACE_GONE, "The results of the prompt are gone"), read.copies());
        return new Built(
                switch (verdict(answer, own.practices(), read.context().practicePageSupport())) {
                    case Decided(List<ComposedFeedback> pieces) ->
                        new WorkPlaceCompositions.Check.Checked(
                                draftId(prompt, tool, arguments),
                                Stream.concat(
                                                drafts(job, rows, own, pieces, read).stream(),
                                                note(job, accountId, rows, own, read, prompt.answerCutoff()).stream())
                                        .toList());
                    case Rejected(List<String> errors) ->
                        new WorkPlaceCompositions.Check.Refused(CheckRefusal.DRAFT_INVALID, errors);
                },
                read.copies());
    }

    /** The drafts of the decided pieces, and one withheld draft for each practice that the page is closed for. */
    private List<FeedbackDraft> drafts(
            Sealed job,
            List<AdmittedResultSnapshot> rows,
            Own own,
            List<ComposedFeedback> decided,
            FeedbackCompositionService.Read read) {
        var pieces = new ArrayList<>(decided);
        own.closed().values().forEach(ids -> pieces.add(closed(ids)));
        return build(job, rows, pieces, read);
    }

    /**
     * The note of this review for the person's next conversation: at most one, about the first practice that the page
     * cannot speak about because only one piece of work shows it. The conversation's own rules must admit the result, and
     * the practice must have had no card and no raised note lately. A note that still waits is replaced at the commit.
     *
     * <p>A result with a problem that the person answered gives no note, because its words can repeat that problem. Nor
     * does a result whose words the text policy refuses: the card must not fail for words that the model did not write.
     */
    private Optional<FeedbackDraft> note(
            Sealed job,
            long accountId,
            List<AdmittedResultSnapshot> rows,
            Own own,
            FeedbackCompositionService.Read read,
            Instant cutoff) {
        var support = read.context().practicePageSupport();
        var eligibility = read.context().conversationEligibility();
        if (support == null || eligibility == null) return Optional.empty();
        var single = support.practices().stream()
                .filter(practice -> practice.decision() == PracticePageDecision.UNCORROBORATED)
                .map(PracticePageSupport.PracticeSupport::practiceSlug)
                .collect(Collectors.toSet());
        var admitted = eligibility.results().stream()
                .filter(result -> result.decision() == ConversationDecision.ADMIT)
                .map(ConversationEligibility.ResultDecision::resultId)
                .collect(Collectors.toSet());
        single.retainAll(own.practices().keySet());
        if (single.isEmpty() || admitted.isEmpty()) return Optional.empty();
        // A card counts too: after one, a single new piece of work is all that its practice's support holds.
        history.privateForDeveloper(job.workspaceId(), accountId, cutoff.minus(NOTE_PAUSE), PIECES_READ).stream()
                .filter(entry -> entry.state() != FeedbackState.READY)
                .forEach(entry -> single.removeAll(entry.practiceSlugs()));
        return own.practices().entrySet().stream()
                .filter(practice -> single.contains(practice.getKey()))
                .flatMap(practice -> practice.getValue().stream())
                .filter(row -> admitted.contains(row.id())
                        && row.problems().stream()
                                .noneMatch(problem -> own.answered().contains(problem.id())))
                .flatMap(row -> {
                    try {
                        return build(job, rows, List.of(note(row)), read).stream();
                    } catch (FeedbackTextRefusedException refused) {
                        return Stream.empty();
                    }
                })
                .findFirst();
    }

    private static ComposedFeedback note(AdmittedResultSnapshot row) {
        var basis = new Support(row.id(), null);
        return new ComposedFeedback(
                FeedbackDestination.CONVERSATION,
                List.of(row.id()),
                NOTE + "\n\n" + row.candidate().summary(),
                List.of(),
                null,
                new FeedbackCompositionTrace(
                        List.of(new CopySupport(FeedbackCopyKind.CHAT_TURN, 0, List.of(basis))),
                        List.of(),
                        null,
                        row.id()),
                null);
    }

    private List<FeedbackDraft> build(
            Sealed job,
            List<AdmittedResultSnapshot> rows,
            List<ComposedFeedback> pieces,
            FeedbackCompositionService.Read read) {
        var resultIds = new LinkedHashSet<UUID>();
        pieces.forEach(piece -> resultIds.addAll(piece.resultIds()));
        return FeedbackDraftBuilder.build(
                new FeedbackDraftBuilder.Source(
                        job.jobId(),
                        job.workspaceId(),
                        job.reviewId(),
                        job.input().itemId(),
                        job.composerModel()),
                new FeedbackPackage(List.copyOf(resultIds), pieces, false, null),
                rows,
                Set.of(),
                read.support(),
                projection.anchors(job.workspaceId(), job.jobId(), rows));
    }

    @Override
    public boolean vouches(SealedReviewRef review) {
        return admissions
                .admittedAttempt(review.jobId(), review.workspaceId(), review.reviewId(), review.admissionDigest())
                .flatMap(attempt -> receipts.captureAttempt(review.jobId(), review.workspaceId(), attempt))
                .filter(attempt -> receipts.vouchesForLiveAttempt(review.jobId(), review.workspaceId(), attempt))
                .isPresent();
    }

    @Override
    public boolean maySend(SealedReviewRef review, long accountId) {
        return vouches(review) && permits(review, accountId);
    }

    /** The answer as the page's decisions, or every rule that it breaks. */
    private static Verdict verdict(
            JsonNode answer,
            Map<String, List<AdmittedResultSnapshot>> practices,
            @Nullable PracticePageSupport support) {
        var errors = new ArrayList<String>();
        var decided = new LinkedHashMap<String, ComposedFeedback>();
        if (!answer.path("cards").isArray()) return new Rejected(List.of("The answer needs a cards array"));
        for (JsonNode card : answer.path("cards")) {
            String slug = card.path("practiceSlug").asString("");
            var owned = practices.get(slug);
            if (owned == null) {
                errors.add(slug + " is no practice of this person's results");
                continue;
            }
            if (decided.containsKey(slug)) {
                errors.add(slug + " has more than one decision");
                continue;
            }
            var basis = basis(card.path("basedOn"), practices);
            if (basis == null || basis.isEmpty()) {
                errors.add(slug + ": basedOn must name this person's results or problems by id");
                continue;
            }
            if (!PracticePageCards.addressesOnePractice(slug, basis.values())) {
                errors.add(slug + ": a card addresses one practice, so basedOn names only its results or problems");
                continue;
            }
            var primary = owned.getFirst().id();
            String action = card.path("action").asString("");
            if (action.equals("WITHHOLD")) {
                decided.put(slug, withheld(basis.keySet(), primary));
                continue;
            }
            if (!action.equals("NEW")) {
                errors.add(slug + ": action is NEW or WITHHOLD");
                continue;
            }
            String refusal = cardRefusal(card, slug, owned, basis.keySet(), support);
            if (refusal != null) {
                errors.add(slug + ": " + refusal);
                continue;
            }
            decided.put(
                    slug,
                    card(
                            basis.keySet(),
                            primary,
                            new ComposedFeedback.Page(
                                    card.path("title").asString("").strip(),
                                    card.path("body").asString("").strip(),
                                    card.path("nextStep").asString("").strip())));
        }
        practices.keySet().stream()
                .filter(slug -> !decided.containsKey(slug))
                .forEach(slug -> errors.add(slug + " has no decision"));
        if (!errors.isEmpty()) return new Rejected(errors);
        return new Decided(List.copyOf(decided.values()));
    }

    /** Why a NEW card cannot stand, or null. */
    private static @Nullable String cardRefusal(
            JsonNode card,
            String slug,
            List<AdmittedResultSnapshot> owned,
            Set<Support> basis,
            @Nullable PracticePageSupport support) {
        var practice = support == null || support.state() != PracticePageSupport.State.COMPLETE
                ? null
                : support.practices().stream()
                        .filter(candidate -> candidate.practiceSlug().equals(slug))
                        .findFirst()
                        .orElse(null);
        if (practice == null || practice.decision() != PracticePageDecision.ADMIT)
            return "the practice page support does not admit this practice; WITHHOLD it";
        var pieces = new HashSet<String>();
        practice.occurrences().forEach(occurrence -> pieces.add(occurrence.itemKind() + ":" + occurrence.itemId()));
        if (!PracticePageCards.supportsPattern(pieces.size()))
            return "a card needs a pattern across at least " + PracticePageCards.MIN_DISTINCT_ITEMS
                    + " pieces of work, and the support shows " + pieces.size() + "; WITHHOLD it";
        String title = card.path("title").asString("").strip();
        String body = card.path("body").asString("").strip();
        String nextStep = card.path("nextStep").asString("").strip();
        if (title.isEmpty() || body.isEmpty() || nextStep.isEmpty())
            return "a card needs a title, a body and a nextStep";
        try {
            var _ = new ComposedFeedback.Page(title, body, nextStep);
        } catch (IllegalArgumentException tooLong) {
            return "the title, body or next step is too long";
        }
        if (body.length() > BODY || nextStep.length() > NEXT_STEP)
            return "the body has at most " + BODY + " characters and the next step " + NEXT_STEP
                    + "; keep the evidence and remove repetition";
        // Preparation stores the three as one text, and a longer one would fail the commit of the work's feedback too.
        if (!PracticePageCards.fits(title, body, nextStep))
            return "the title, body and next step are too long together";
        // Each on its own: the page shows "Try next:" between the body and the next step.
        var quotes = quotes(owned, basis);
        if (Stream.of(title, body, nextStep).anyMatch(part -> PracticePageCards.copiesCurrentQuote(part, quotes)))
            return "a card describes a pattern across items; do not copy a quote of the current work into it";
        return null;
    }

    /** The quotes of the current work that the card's basis cites. */
    private static List<String> quotes(List<AdmittedResultSnapshot> owned, Set<Support> basis) {
        var cited = new HashSet<UUID>();
        basis.forEach(support -> cited.add(support.resultId()));
        var quotes = new ArrayList<String>();
        for (var row : owned) {
            if (!cited.contains(row.id())) continue;
            row.candidate().evidence().citations().stream()
                    .map(EvidenceCitation::quote)
                    .forEach(quotes::add);
            row.problems()
                    .forEach(problem -> problem.candidate().citations().stream()
                            .map(EvidenceCitation::quote)
                            .forEach(quotes::add));
        }
        return quotes;
    }

    /** Each named id as its support, keyed to its practice; null when an id is none of this person's rows. */
    private static @Nullable Map<Support, String> basis(
            JsonNode ids, Map<String, List<AdmittedResultSnapshot>> practices) {
        if (!ids.isArray()) return null;
        var basis = new LinkedHashMap<Support, String>();
        for (JsonNode id : ids) {
            String text = id.asString("");
            Support found = null;
            String practice = null;
            for (var entry : practices.entrySet())
                for (var row : entry.getValue()) {
                    if (row.id().toString().equals(text)) {
                        found = new Support(row.id(), null);
                        practice = entry.getKey();
                    }
                    for (var problem : row.problems())
                        if (problem.id().toString().equals(text)) {
                            found = new Support(row.id(), problem.id());
                            practice = entry.getKey();
                        }
                }
            if (found == null) return null;
            basis.put(found, Objects.requireNonNull(practice));
        }
        return basis;
    }

    private static ComposedFeedback card(Set<Support> basis, UUID primary, ComposedFeedback.Page page) {
        return new ComposedFeedback(
                FeedbackDestination.PRACTICE_PAGE,
                resultIds(basis),
                null,
                List.of(),
                null,
                new FeedbackCompositionTrace(
                        List.of(new CopySupport(FeedbackCopyKind.SUMMARY, 0, List.copyOf(basis))),
                        List.of(),
                        null,
                        primary),
                page);
    }

    private static ComposedFeedback withheld(Set<Support> basis, UUID primary) {
        return new ComposedFeedback(
                FeedbackDestination.PRACTICE_PAGE,
                resultIds(basis),
                null,
                List.of(),
                FeedbackStopReason.COMPOSER_WITHHELD,
                new FeedbackCompositionTrace(
                        List.of(),
                        List.of(new QuietDecision(List.copyOf(basis), "BELOW_BAR", List.of())),
                        null,
                        primary),
                null);
    }

    /** The page has nothing new to say about the practice of these results, as the support read decided. */
    private static ComposedFeedback closed(List<UUID> resultIds) {
        return new ComposedFeedback(
                FeedbackDestination.PRACTICE_PAGE,
                resultIds,
                null,
                List.of(),
                FeedbackStopReason.NOTHING_NEW,
                new FeedbackCompositionTrace(
                        List.of(),
                        List.of(new QuietDecision(
                                resultIds.stream()
                                        .map(id -> new Support(id, null))
                                        .toList(),
                                QuietDecision.NOT_COMPOSED,
                                List.of())),
                        null,
                        resultIds.getFirst()),
                null);
    }

    private static List<UUID> resultIds(Set<Support> basis) {
        var ids = new LinkedHashSet<UUID>();
        basis.forEach(support -> ids.add(support.resultId()));
        return List.copyOf(ids);
    }

    /** The results whose every problem the person answered. */
    private static Set<UUID> answeredResults(List<AdmittedResultSnapshot> rows, Set<UUID> answered) {
        return rows.stream()
                .filter(row -> !row.problems().isEmpty()
                        && row.problems().stream().allMatch(problem -> answered.contains(problem.id())))
                .map(AdmittedResultSnapshot::id)
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * What the page may still say something about: the unmet practices without the results that the person answered, and
     * the practices that the support read closed because they hold nothing new.
     */
    private static Own own(
            List<AdmittedResultSnapshot> rows,
            Map<Long, String> slugs,
            Set<UUID> answered,
            FeedbackCompositionService.Read read) {
        var nothingNew =
                Set.copyOf(read.context().nothingNew().getOrDefault(FeedbackDestination.PRACTICE_PAGE, List.of()));
        var spoken = answeredResults(rows, answered);
        var open = new LinkedHashMap<String, List<AdmittedResultSnapshot>>();
        var closed = new LinkedHashMap<String, List<UUID>>();
        notMet(rows, slugs).forEach((slug, owned) -> {
            var left = owned.stream().filter(row -> !spoken.contains(row.id())).toList();
            if (left.isEmpty() || owned.stream().anyMatch(row -> nothingNew.contains(row.id())))
                closed.put(slug, owned.stream().map(AdmittedResultSnapshot::id).toList());
            else open.put(slug, left);
        });
        return new Own(open, closed, answered);
    }

    /** The person's results that did not meet their practice, by practice slug, in the order the review recorded them. */
    private static Map<String, List<AdmittedResultSnapshot>> notMet(
            List<AdmittedResultSnapshot> rows, Map<Long, String> slugs) {
        var practices = new LinkedHashMap<String, List<AdmittedResultSnapshot>>();
        for (var row : rows) {
            if (row.candidate().outcome() != ResultOutcome.NOT_MET) continue;
            var slug = slugs.get(row.candidate().practiceId());
            if (slug == null) continue;
            practices.computeIfAbsent(slug, ignored -> new ArrayList<>()).add(row);
        }
        return practices;
    }

    /** A result's own words can repeat an answered problem, so a result with one keeps only its open problems. */
    private ObjectNode result(AdmittedResultSnapshot row, String slug, Set<UUID> answered) {
        var node =
                mapper.createObjectNode().put("resultId", row.id().toString()).put("practiceSlug", slug);
        var open = row.problems().stream()
                .filter(problem -> !answered.contains(problem.id()))
                .toList();
        if (open.size() == row.problems().size())
            node.put("summary", row.candidate().summary())
                    .put("explanation", row.candidate().explanation());
        ArrayNode problems = node.putArray("problems");
        open.forEach(problem -> problems.addObject()
                .put("problemId", problem.id().toString())
                .put("summary", problem.candidate().summary())
                .put("explanation", problem.candidate().explanation()));
        return node;
    }

    private String parameters(Set<String> practices) {
        var schema = mapper.createObjectNode().put("type", "object").put("additionalProperties", false);
        schema.putArray("required").add("cards");
        var cards = schema.putObject("properties").putObject("cards").put("type", "array");
        var card = cards.putObject("items").put("type", "object").put("additionalProperties", false);
        card.putArray("required").add("practiceSlug").add("action").add("basedOn");
        var properties = card.putObject("properties");
        var slug = properties.putObject("practiceSlug").put("type", "string");
        var slugValues = slug.putArray("enum");
        practices.forEach(slugValues::add);
        properties
                .putObject("action")
                .put("type", "string")
                .putArray("enum")
                .add("NEW")
                .add("WITHHOLD");
        properties
                .putObject("basedOn")
                .put("type", "array")
                .put("description", "Ids of this practice's results or problems in the input")
                .putObject("items")
                .put("type", "string");
        properties.putObject("title").put("type", "string").put("maxLength", 255);
        properties.putObject("body").put("type", "string").put("maxLength", BODY);
        properties.putObject("nextStep").put("type", "string").put("maxLength", NEXT_STEP);
        return schema.toString();
    }

    /** The job that sealed the review, while it still holds the admission that the event names. */
    private @Nullable Sealed job(SealedReviewRef review) {
        return transactions.execute(status -> admissions
                .find(review.jobId(), review.workspaceId(), review.reviewId(), review.admissionDigest())
                .orElse(null));
    }

    /**
     * The sealed job's capture, on which the page indexes its reads as the work place does. A seal that captured nothing
     * itself, such as one of a lost attempt's staged results, read under an earlier attempt's capture.
     */
    private ResultAdmissionService.@Nullable AdmissionIdentity identity(Sealed job) {
        return receipts.captureAttempt(job.jobId(), job.workspaceId(), job.citationAttempt())
                .map(attempt -> new ResultAdmissionService.AdmissionIdentity(
                        job.jobId(), job.workspaceId(), attempt, job.runId()))
                .orElse(null);
    }

    /** The same tool and arguments on the same prompt name the same draft. */
    private static String draftId(Prompt prompt, String tool, String arguments) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            for (String part : List.of(prompt.input(), tool, arguments)) {
                digest.update(part.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("SHA-256 is unavailable", missing);
        }
    }

    private static String message(RuntimeException refused) {
        return Objects.requireNonNullElse(
                refused.getMessage(), refused.getClass().getSimpleName());
    }

    private static WorkPlaceCompositions.Check refused(CheckRefusal step, String reason) {
        return new WorkPlaceCompositions.Check.Refused(step, List.of(reason));
    }

    /**
     * @param practices the unmet practices that the page may speak about, with their open results
     * @param closed the unmet practices with nothing new to say, with their results
     * @param answered the problems that the person answered before the session's cutoff
     */
    private record Own(
            Map<String, List<AdmittedResultSnapshot>> practices, Map<String, List<UUID>> closed, Set<UUID> answered) {}

    /** What the session read; no {@code own} and no read when the person has no unmet practice. */
    private record Opened(
            @Nullable Own own,
            FeedbackCompositionService.@Nullable Read read,
            Instant cutoff,
            List<FeedbackDraft> quiet) {
        List<HistoryCopy> copies() {
            return read == null ? List.of() : read.copies();
        }
    }

    private sealed interface Verdict {}

    private record Decided(List<ComposedFeedback> pieces) implements Verdict {}

    private record Rejected(List<String> errors) implements Verdict {}

    private record Built(WorkPlaceCompositions.Check check, List<HistoryCopy> copies) {}
}
