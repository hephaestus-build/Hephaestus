package de.tum.cit.aet.hephaestus.mentor.review.team;

import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket;
import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket.Item;
import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket.Role;
import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket.Section;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.mentor.spi.SourceRef;
import de.tum.cit.aet.hephaestus.mentor.spi.SourceScope;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamDecisionReads;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceReads.TeamGuidanceSince;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.PreviousTeamReview;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.SealedTeamResult;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * What the team call of a sealed team review reads, and every row it rests on (RV3 § 3 C, § 5.2). The items go to
 * {@link ContextPacket#assemble}. The sources become the attempt's basis edges and the post's sources, in one order:
 * the post rests on everything that the call read, cited or not, so a redaction of any of it reaches the post.
 *
 * <p>Every current member reads the team's whole history, so no read stops at a member's join.
 *
 * @param results each result that the call read once, the current review's first
 * @param decisions every current decision of the item: chain heads with the team's note, which name no one (RV3-N1)
 * @param usable the decisions whose version is still available, which the call read and which a revisit may revisit
 * @param unread the decisions whose version is still available but which the budget dropped: the call cannot revisit
 *     them, so the post leaves their revisit out
 * @param guidance the revision of each practice's current guidance that the call read, by practice: a change of the
 *     guidance writes only over it
 */
public record TeamSealPacket(
        List<Item> items,
        List<Source> sources,
        List<ReadResult> results,
        List<TeamDecisionReads.Head> decisions,
        List<TeamDecisionReads.Head> usable,
        List<TeamDecisionReads.Head> unread,
        Map<Long, UUID> guidance) {

    /**
     * Rows of immutable records name a constant revision. Such a row changes only by a delete or a redaction, which
     * the store's triggers see.
     */
    static final String REVISION = "1";

    public TeamSealPacket {
        items = List.copyOf(items);
        sources = List.copyOf(sources);
        results = List.copyOf(results);
        decisions = List.copyOf(decisions);
        usable = List.copyOf(usable);
        unread = List.copyOf(unread);
        guidance = Map.copyOf(guidance);
    }

    /** @param earlier whether the result is the previous review's */
    public record ReadResult(SealedTeamResult row, boolean earlier) {
        public UUID id() {
            return row.result().id();
        }
    }

    /** The results that the post may cite, by id. */
    public Set<UUID> citable() {
        return results.stream().map(ReadResult::id).collect(Collectors.toUnmodifiableSet());
    }

    /**
     * @param results the current review's rows, as {@code SealedReviewReads.forTeam} reads them
     * @param previous the latest earlier team review of the item
     * @param endedVersions the versions of {@code decisions} that {@code SubmittedVersions.states} reads as not
     *     available
     * @param guidance the team's current guidance, whatever its age: every current member reads it (V35)
     * @param memberNames the names that the reply must not hold, so the packet quotes no place that holds one
     * @param practiceNames the name of each practice version that a row was reviewed with, by the version's id
     */
    public record Input(
            long workspaceId,
            UUID teamId,
            UUID reviewId,
            Instant sealedAt,
            List<SealedTeamResult> results,
            @Nullable PreviousTeamReview previous,
            List<TeamDecisionReads.Head> decisions,
            Set<UUID> endedVersions,
            List<TeamGuidanceSince> guidance,
            TeamSealReply.MemberNames memberNames,
            Map<Long, String> practiceNames) {
        public Input {
            results = List.copyOf(results);
            decisions = List.copyOf(decisions);
            endedVersions = Set.copyOf(endedVersions);
            guidance = List.copyOf(guidance);
            practiceNames = Map.copyOf(practiceNames);
        }
    }

    /**
     * One row that the call read, with the time it was recorded, written or sealed.
     *
     * @param readWith the items whose text read the row; the row is read only while one of them reaches the call
     */
    public record Source(int ordinal, BasisKind kind, UUID id, Instant at, Set<UUID> readWith) {
        public Source {
            readWith = Set.copyOf(readWith);
        }

        public String revision() {
            return REVISION;
        }
    }

    /**
     * The packet as far as the call read it: an item that the budget dropped is not read, and neither is a row that
     * only such items read. The basis and the post rest on this.
     */
    public TeamSealPacket read(ContextPacket.Ready ready) {
        Set<UUID> kept =
                ready.refs().stream().map(ref -> UUID.fromString(ref.id())).collect(Collectors.toSet());
        return new TeamSealPacket(
                items.stream()
                        .filter(item -> kept.contains(UUID.fromString(item.ref().id())))
                        .toList(),
                sources.stream()
                        .filter(source -> !Collections.disjoint(source.readWith(), kept))
                        .toList(),
                results.stream().filter(result -> kept.contains(result.id())).toList(),
                decisions,
                usable.stream().filter(decision -> kept.contains(decision.id())).toList(),
                usable.stream()
                        .filter(decision -> !kept.contains(decision.id()))
                        .toList(),
                guidance.entrySet().stream()
                        .filter(read -> kept.contains(read.getValue()))
                        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue)));
    }

    /** The most observations that the cause names as left out; it counts the rest. */
    static final int MAX_NOT_SHOWN = 10;

    /** The most characters (code points) of a left-out observation's summary that the cause quotes. */
    static final int NOT_SHOWN_SUMMARY = 120;

    /**
     * The most characters (code points) of a left-out observation's practice name. The names at full length could make
     * the pinned cause larger than its section, and then the team gets no message.
     */
    static final int NOT_SHOWN_NAME = 60;

    /** The most places that the packet quotes for one problem, or for an observation without a problem. */
    static final int MAX_PLACES = 3;

    /** The most characters (code points) of one quoted place. */
    static final int PLACE_QUOTE = 160;

    /**
     * The most problems that the cause offers for a choice. With the most left-out observations, the cause then stays
     * well within its own section, so naming them never makes a review that fits too large.
     */
    static final int MAX_CHOICE_PROBLEMS = 10;

    /** What the budget made of the packet. */
    public sealed interface Fit permits Fitted, TooLarge {}

    /**
     * The packet as far as the call reads it, and the assembled payload.
     *
     * @param candidates the problems of the observations that the call reads that leave the team a choice; the cause
     *     names them, so the model can choose only among them
     */
    public record Fitted(TeamSealPacket packet, ContextPacket.Ready ready, List<TeamChoices.Candidate> candidates)
            implements Fit {
        public Fitted {
            candidates = List.copyOf(candidates);
        }
    }

    /** Not one of the review's own observations fits: there is nothing the post could rest on. */
    public record TooLarge() implements Fit {}

    /**
     * Assembles the packet within its budget. The review's own observations go in order while they fit; an earlier
     * review's after them. The cause then names what the post needs to know of that fit: the observations of the review
     * that did not fit, so the post can say what it leaves out and rests on them as it rests on what it read, and the
     * problems that the team may be offered a choice on, among the observations that the call reads.
     *
     * @param earlier the choice points that the team's discussions of the item already offered (V50)
     */
    public static Fit fit(ObjectMapper mapper, Input input, Collection<TeamChoices.Earlier> earlier) {
        var first = of(mapper, input);
        if (!(assemble(mapper, first) instanceof ContextPacket.Ready ready)) return new TooLarge();
        var kept = kept(ready);
        var notShown = input.results().stream()
                .filter(row -> !kept.contains(row.result().id()))
                .toList();
        if (notShown.size() == input.results().size()) return new TooLarge();
        var read = first.read(ready);
        var candidates = choosable(read, earlier);
        if (notShown.isEmpty() && candidates.isEmpty()) return new Fitted(read, ready, candidates);
        // The cause is its own section, so naming these changes nothing else that the budget keeps.
        var named = of(mapper, input, notShown, candidates);
        if (!(assemble(mapper, named) instanceof ContextPacket.Ready again)) return new TooLarge();
        var called = named.read(again);
        return new Fitted(called, again, choosable(called, earlier));
    }

    /** The first problems that leave the team a choice, in the order of the observations that hold them. */
    private static List<TeamChoices.Candidate> choosable(TeamSealPacket read, Collection<TeamChoices.Earlier> earlier) {
        return TeamChoices.of(read, earlier).stream().limit(MAX_CHOICE_PROBLEMS).toList();
    }

    /** The text cut to {@code max} code points, so a cut never splits a surrogate pair. */
    static String shortened(String text, int max) {
        return text.codePointCount(0, text.length()) <= max ? text : text.substring(0, text.offsetByCodePoints(0, max));
    }

    /**
     * The text cut to {@code max} code points, or empty when the reply check would refuse it in the message: the model
     * is asked to use it, and one such word refuses the whole message. The cut can also leave such a word at the end of
     * a longer one, so the check reads the text before and after it.
     */
    private static Optional<String> quotable(String text, int max, TeamSealReply.MemberNames memberNames) {
        return Optional.of(text)
                .filter(whole -> TeamSealReply.wording(whole, memberNames) == null)
                .map(whole -> shortened(whole, max))
                .filter(cut -> TeamSealReply.wording(cut, memberNames) == null);
    }

    /** Puts the practice's name beside its number, which a change of the guidance names. */
    private static void practice(ObjectNode text, SealedTeamResult row, Input input, int max) {
        var candidate = row.result().candidate();
        text.put("practice", candidate.practiceId());
        Optional.ofNullable(input.practiceNames().get(candidate.practiceVersionId()))
                .flatMap(name -> quotable(name, max, input.memberNames()))
                .ifPresent(name -> text.put("practiceName", name));
    }

    /** The cited places in the team's own words. */
    private static List<String> places(List<EvidenceCitation> citations, TeamSealReply.MemberNames memberNames) {
        return citations.stream()
                .map(EvidenceCitation::shownQuote)
                .filter(quote -> !quote.isBlank())
                .flatMap(quote -> quotable(quote, PLACE_QUOTE, memberNames).stream())
                .distinct()
                .limit(MAX_PLACES)
                .toList();
    }

    private static ContextPacket.Result assemble(ObjectMapper mapper, TeamSealPacket packet) {
        return ContextPacket.assemble(mapper, packet.items(), ContextPacket.MAX_TOKENS, ContextPacket::estimatedTokens);
    }

    private static Set<UUID> kept(ContextPacket.Ready ready) {
        return ready.refs().stream().map(ref -> UUID.fromString(ref.id())).collect(Collectors.toSet());
    }

    public static TeamSealPacket of(ObjectMapper mapper, Input input) {
        return of(mapper, input, List.of(), List.of());
    }

    /**
     * @param notShown the review's own observations that did not fit, which the cause names
     * @param candidates the problems that the cause offers as the only ones a choice may name
     */
    private static TeamSealPacket of(
            ObjectMapper mapper, Input input, List<SealedTeamResult> notShown, List<TeamChoices.Candidate> candidates) {
        var builder = new Builder(mapper, input);
        var previous = input.previous();

        var cause = mapper.createObjectNode()
                .put("review", input.reviewId().toString())
                .put(
                        "previousReview",
                        previous == null ? null : previous.reviewId().toString());
        if (!notShown.isEmpty()) {
            var named = cause.putArray("notShown");
            for (var row : notShown.subList(0, Math.min(notShown.size(), MAX_NOT_SHOWN))) {
                var each = named.addObject();
                practice(each, row, input, NOT_SHOWN_NAME);
                each.put("outcome", row.result().candidate().outcome().name())
                        .put("summary", shortened(row.result().candidate().summary(), NOT_SHOWN_SUMMARY));
            }
            cause.put("moreNotShown", Math.max(0, notShown.size() - MAX_NOT_SHOWN));
        }
        if (!candidates.isEmpty()) {
            var choosable = cause.putArray("choiceProblems");
            candidates.forEach(candidate -> choosable.add(candidate.problemId().toString()));
        }
        builder.add(Section.CAUSE, true, BasisKind.REVIEW, input.reviewId(), input.sealedAt(), cause);
        builder.results(input.results(), false);
        // The cause quotes what it names, so the post rests on those observations, read with the cause.
        for (var row : notShown) {
            var result = row.result();
            builder.source(BasisKind.RESULT, result.id(), row.recordedAt(), input.reviewId());
            builder.source(BasisKind.VERSION, row.versionId(), row.recordedAt(), input.reviewId());
            for (var problem : result.problems()) {
                builder.source(BasisKind.PROBLEM, problem.id(), row.recordedAt(), input.reviewId());
            }
        }
        if (previous != null) {
            // Ending the earlier version then redacts the post, as it ends the guidance that rests on it (0a). The
            // earlier review is read with its results: when the budget drops them, it goes with them and with their
            // version, since the store requires the version of every review that a post rests on.
            for (var row : previous.results()) {
                builder.source(
                        BasisKind.REVIEW,
                        previous.reviewId(),
                        previous.sealedAt(),
                        row.result().id());
            }
            builder.results(previous.results(), true);
        }
        // A decision stands after the version it was recorded on ends (TEAM-PROOF A4), but its observations went with
        // the version: it is not read, quoted or revisited. It still names its problem, so no second prompt follows.
        var usable = input.decisions().stream()
                .filter(decision -> !input.endedVersions().contains(decision.versionId()))
                .toList();
        for (var decision : usable) {
            var text = mapper.createObjectNode()
                    .put("decision", decision.id().toString())
                    .put("practice", decision.practiceId())
                    .put("problem", decision.problemIdentity())
                    .put("state", decision.state().name())
                    .put("note", decision.note());
            builder.add(Section.COMMITMENTS, false, BasisKind.DECISION, decision.id(), decision.decidedAt(), text);
        }
        // The post rests on each revision it read, so a revision that goes or loses its text redacts the post.
        var guidance = new LinkedHashMap<Long, UUID>();
        for (var revision : input.guidance()) {
            guidance.put(revision.practiceId(), revision.revisionId());
            var text = mapper.createObjectNode()
                    .put("guidance", revision.revisionId().toString())
                    .put("practice", revision.practiceId())
                    .put("text", revision.text());
            builder.add(
                    Section.COMMITMENTS, false, BasisKind.ADVICE, revision.revisionId(), revision.writtenAt(), text);
        }
        return new TeamSealPacket(
                builder.items, builder.sources(), builder.results, input.decisions(), usable, List.of(), guidance);
    }

    private static final class Builder {
        private final ObjectMapper mapper;
        private final SourceScope scope;
        private final Input input;
        private final List<Item> items = new ArrayList<>();
        private final Map<String, Pending> pending = new LinkedHashMap<>();
        private final List<ReadResult> results = new ArrayList<>();

        Builder(ObjectMapper mapper, Input input) {
            this.mapper = mapper;
            this.scope = new SourceScope.Team(input.workspaceId(), input.teamId());
            this.input = input;
        }

        /** The rows of one review, at the time the review recorded each result. */
        void results(List<SealedTeamResult> rows, boolean earlier) {
            for (var row : rows) {
                var result = row.result();
                Instant at = row.recordedAt();
                source(BasisKind.VERSION, row.versionId(), at, result.id());
                var text =
                        mapper.createObjectNode().put("observation", result.id().toString());
                practice(text, row, input, Integer.MAX_VALUE);
                text.put("earlierVersion", earlier)
                        .put("outcome", result.candidate().outcome().name())
                        .put("summary", result.candidate().summary())
                        .put("explanation", result.candidate().explanation());
                var problems = text.putArray("problems");
                for (AdmittedProblemSnapshot problem : result.problems()) {
                    var each = problems.addObject()
                            .put("problem", problem.id().toString())
                            .put("summary", problem.candidate().summary())
                            .put("explanation", problem.candidate().explanation())
                            .put("nextStep", problem.candidate().nextStep());
                    quote(each, problem.candidate().citations());
                }
                // Without a problem, the message can still name what the work does well, with its place.
                if (result.problems().isEmpty()) {
                    quote(text, result.candidate().evidence().citations());
                }
                // Nothing is pinned here: the budget keeps the review's own observations, in order, while they fit.
                if (add(Section.EVIDENCE, false, BasisKind.RESULT, result.id(), at, text)) {
                    results.add(new ReadResult(row, earlier));
                }
                for (var problem : result.problems()) {
                    source(BasisKind.PROBLEM, problem.id(), at, result.id());
                }
            }
        }

        private void quote(ObjectNode text, List<EvidenceCitation> citations) {
            var places = text.putArray("places");
            places(citations, input.memberNames()).forEach(places::add);
        }

        /** Whether the row is new to the packet. */
        boolean add(Section section, boolean pinned, BasisKind kind, UUID id, Instant at, ObjectNode text) {
            if (!source(kind, id, at, id)) return false;
            var ref = new SourceRef(kind.name().toLowerCase(Locale.ROOT), id.toString(), REVISION, scope);
            items.add(new Item(section, Role.SOURCE, ref, pinned, mapper.writeValueAsString(text)));
            return true;
        }

        /**
         * A row read twice, such as a result that a later review reuses or the version of several results, is one
         * source: the first read keeps it, so the current review's reading wins over an earlier review's.
         */
        boolean source(BasisKind kind, UUID id, Instant at, UUID readWith) {
            var known = pending.get(kind + ":" + id);
            if (known != null) {
                known.readWith().add(readWith);
                return false;
            }
            var with = new HashSet<UUID>();
            with.add(readWith);
            pending.put(kind + ":" + id, new Pending(pending.size(), kind, id, at, with));
            return true;
        }

        List<Source> sources() {
            return pending.values().stream()
                    .map(each -> new Source(each.ordinal(), each.kind(), each.id(), each.at(), each.readWith()))
                    .toList();
        }

        private record Pending(int ordinal, BasisKind kind, UUID id, Instant at, Set<UUID> readWith) {}
    }

    /** The ids of the sources of one kind, in source order. */
    public List<UUID> idsOf(BasisKind kind) {
        return sources.stream()
                .filter(source -> source.kind() == kind)
                .map(Source::id)
                .toList();
    }
}
