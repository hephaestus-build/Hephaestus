package de.tum.cit.aet.hephaestus.reviews.runs;

import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.object;
import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.require;
import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.text;
import static java.util.stream.Collectors.toSet;
import static java.util.stream.Collectors.toUnmodifiableMap;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ProviderPeople;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Maker;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Searched;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Spot;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.VerifiedResult;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionProblems;
import de.tum.cit.aet.hephaestus.reviews.checks.FindingAnnouncements;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Answer;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Claim;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Coverage;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Gap;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Left;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Output;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Place;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Requirement;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingNews.About;
import de.tum.cit.aet.hephaestus.reviews.evidence.ReviewEvidence.Proof;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.workflows.Criteria;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Admits what a run of a Workflow with criteria answered. The model never says who made something: the people of an
 * answer come from the tool, by the byline of the page that the run read.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class RunResults {
    private final RunQuestions questions;
    private final ReviewAdmission admission;
    private final RunOutcomes outcomes;
    private final ItemIndexService items;
    private final AccountIdentityQuery accounts;
    private final ProviderPeople people;
    private final Removals removals;
    private final CriterionProblems problems;
    private final FindingAnnouncements findings;
    private final Clock clock;

    /** The caller holds the locks of the run and has verified the result with the reads of the run. */
    JsonNode admit(RunAuthority.Locked locked, JsonNode body, VerifiedResult proof) {
        var run = locked.run();
        var digest = RuntimeProtocol.digest(body);
        if (run.said(digest)) return recorded();
        locked.active();
        var review = locked.review();
        var asked = questions.of(run).orElseThrow(() -> new IllegalArgumentException("denied"));
        var item = items.lock(review.getWorkspaceId(), review.getItemId());
        var answers = new Answers(locked, asked, proof);
        answers.claims(body.path("findings"));
        answers.answers(body.path("checks"));
        answers.coverage(body.path("scopes"));
        var now = clock.instant();
        if (review.getAdmittedAt() == null) review.setAdmittedAt(now);
        var by = new CriterionChecks.By(
                review.getWorkspaceId(),
                review.getId(),
                run.getRunId(),
                text(run.getVersion(), "workflow"),
                Long.parseLong(text(run.getVersion(), "id")),
                item.itemId(),
                Objects.requireNonNull(review.getItemVersion()),
                review.getOrderedAt(),
                run.toldCorrections());
        boolean askAgain = admission.admit(by, answers.all(), now);
        run.say(digest);
        // A run that failed before its first answer also sends a result, because that tells the reason.
        if (answers.open != null && answers.answered.isEmpty()) outcomes.unanswered(locked, answers.open);
        else outcomes.answered(locked, answers.open);
        if (askAgain) outcomes.askAgain(review);
        problems.announce(review.getWorkspaceId(), review.getId(), now);
        if (!review.isTrial()) findings.admitted(by, answers.unnamed(), now);
        return recorded();
    }

    static JsonNode recorded() {
        return object().put("recorded", true);
    }

    /** What the result says, in the words of the admission. */
    private final class Answers {
        private final RunAuthority.Locked locked;
        private final Review review;
        private final Criteria.Questions asked;
        private final Map<String, Criteria.Criterion> criteria;
        private final VerifiedResult proof;
        private final RunQuotes quotes;
        /** By the type of each part, as everything that is stored. */
        private final Map<Spot, String> digests;

        private final Map<PersonIdentity, Long> known = new HashMap<>();
        private final Map<PersonIdentity, Boolean> refused = new HashMap<>();
        private final Map<PersonIdentity, Boolean> removed = new HashMap<>();
        private final Map<Integer, Claim> claims = new HashMap<>();
        private final Set<Integer> dropped = new HashSet<>();
        private final List<Answer> answers = new ArrayList<>();
        /** The places of each criterion that are answered, and those about whose maker nothing may be stored. */
        private final Map<String, Map<Place, Boolean>> answered = new HashMap<>();
        /** What each answer is measured against, for more than one answer about a place. */
        private final Set<List<Object>> measured = new HashSet<>();

        private final List<Coverage> coverage = new ArrayList<>();
        /** Why a question stays open, or null when each subject has its answer. */
        private @Nullable String open;

        Answers(RunAuthority.Locked locked, Criteria.Questions asked, VerifiedResult proof) {
            this.locked = locked;
            this.review = locked.review();
            this.asked = asked;
            this.criteria =
                    asked.all().stream().collect(toUnmodifiableMap(Criteria.Criterion::key, Function.identity()));
            this.proof = proof;
            this.quotes = new RunQuotes(proof.cited(), accounts);
            this.digests = proof.digests();
        }

        RunAnswers all() {
            return new RunAnswers(coverage, answers, List.copyOf(claims.values()), digests);
        }

        private static <T> T given(@Nullable T value) {
            if (value == null) throw new IllegalArgumentException("invalid");
            return value;
        }

        private @Nullable Maker maker(JsonNode subject) {
            return subject.has("partKey")
                    ? proof.makers()
                            .get(new PinnedEvidence.Place(
                                    text(subject, "partType"), text(subject, "partKey"), text(subject, "version")))
                    : null;
        }

        private long id(PersonIdentity person) {
            return known.computeIfAbsent(person, people::idOf);
        }

        /**
         * Whether nothing may be stored about the person who made the subject: the person chose no reviews, or was
         * removed while the run worked.
         */
        private boolean withheld(@Nullable Maker maker) {
            return maker != null && withheld(maker.who());
        }

        private boolean withheld(PersonIdentity person) {
            return refused.computeIfAbsent(
                    person,
                    one -> removed(one)
                            || accounts.resolveHolderAccountId(one.serverId(), one.subject(), one.providerTeamId())
                                    .filter(locked.withheld())
                                    .isPresent());
        }

        /**
         * Whose work the answer is about. A tool that does not say who holds the role leaves the answer about nobody, so
         * it never counts for a person who did something else.
         */
        private Set<PersonIdentity> responsible(Criteria.Criterion criterion, @Nullable Maker maker) {
            var who = criterion.words().path("responsible");
            if (who.isMissingNode()) return Set.of();
            if (who.required("scope").asString().equals("ITEM"))
                return proof.people().getOrDefault(text(who, "role"), Set.of());
            return maker == null ? Set.of() : Set.of(maker.who());
        }

        /**
         * Whom to tell what a question without a responsible role found: the author, or who asked for the review when
         * the tool names no author. The answer itself stays about nobody.
         */
        List<About> unnamed() {
            var authors = proof.people().getOrDefault(ItemContent.Person.AUTHOR, Set.of());
            if (authors.isEmpty()) {
                var asker = review.getRequestedById();
                return asker == null ? List.of() : List.of(new About(asker, false));
            }
            return authors.stream()
                    .filter(author -> !withheld(author))
                    .flatMap(author ->
                            accounts.resolveAccountId(author.serverId(), author.subject(), author.teamId()).stream())
                    .map(account -> new About(account, true))
                    .toList();
        }

        /** The caller shares the context fence, so a removal that starts after this answer waits for its commit. */
        private boolean removed(PersonIdentity person) {
            return removed.computeIfAbsent(
                    person, one -> removals.isRemoved(one.serverId(), one.subject(), one.teamId()));
        }

        void claims(JsonNode list) {
            for (var one : list) {
                int n = RuntimeProtocol.positive(one, "n");
                require(!claims.containsKey(n) && !dropped.contains(n), "invalid");
                var subject = one.path("subject");
                if (withheld(maker(subject))) {
                    dropped.add(n);
                    continue;
                }
                claims.put(
                        n,
                        new Claim(
                                n,
                                one.has("known") ? UUID.fromString(text(one, "known")) : null,
                                text(one, "kind"),
                                text(one, "state"),
                                readerText(one, "statement"),
                                optional(one, "severity"),
                                one.has("explanation") ? readerText(one, "explanation") : null,
                                names(one, "basis"),
                                names(one, "learning"),
                                about(subject, evidence(one))));
            }
        }

        private static List<String> names(JsonNode one, String key) {
            return one.path(key)
                    .valueStream()
                    .map(JsonNode::asString)
                    .distinct()
                    .toList();
        }

        /**
         * The evidence with the place of the Finding, which is the subject that the run named and never another place
         * that it quotes. A Finding about the whole item has none.
         */
        private List<Proof> about(JsonNode subject, List<Proof> evidence) {
            if (!subject.has("partType")) return evidence;
            long item = review.getItemId();
            var place = new Spot(item, text(subject, "partType"), text(subject, "partKey"));
            for (int i = 0; i < evidence.size(); i++) {
                if (!place.equals(evidence.get(i).cited())) continue;
                var all = new ArrayList<>(evidence);
                all.set(i, evidence.get(i).asSubject());
                return all;
            }
            var part = new Proof(
                    "LOCATION",
                    true,
                    item,
                    proof.connection(),
                    text(subject, "version"),
                    place.part(),
                    place.member(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    digests.get(place),
                    null,
                    null,
                    null,
                    List.of());
            return Stream.concat(Stream.of(part), evidence.stream()).toList();
        }

        void answers(JsonNode list) {
            var withheld = new HashSet<Integer>();
            for (var one : list) {
                var criterion = given(criteria.get(text(one, "criterion")));
                var subject = one.path("subject");
                require(about(criterion, subject), "invalid");
                var maker = maker(subject);
                var responsible = responsible(criterion, maker);
                boolean stored = !withheld(maker) && responsible.stream().noneMatch(this::withheld);
                var requirement = requirement(criterion, one);
                var places = answered.computeIfAbsent(criterion.key(), _ -> new HashMap<>());
                boolean first = places.put(place(subject), stored) == null;
                require(first || requirement != null, "invalid");
                require(
                        measured.add(Arrays.asList(
                                criterion.id(),
                                place(subject),
                                requirement == null ? null : requirement.item(),
                                requirement == null ? null : requirement.key())),
                        "invalid");
                if (!stored) {
                    one.path("findings").forEach(n -> withheld.add(n.intValue()));
                    continue;
                }
                var status = text(one, "status");
                var option = optional(one, "answer");
                if (status.equals("ANSWERED")) proven(criterion, subject, option);
                var explained = new ArrayList<Integer>();
                for (var n : one.path("findings")) {
                    if (dropped.contains(n.intValue())) continue;
                    explained.add(given(claims.get(n.intValue())).number());
                }
                require(Set.copyOf(explained).size() == explained.size(), "invalid");
                answers.add(new Answer(
                        UUID.randomUUID(),
                        criterion.id(),
                        criterion.versionId(),
                        text(criterion.words(), "form"),
                        place(subject),
                        requirement,
                        status,
                        optional(one, "reason"),
                        option,
                        number(one, "value"),
                        number(one, "total"),
                        one.has("explanation") ? readerText(one, "explanation") : null,
                        occurredAt(maker),
                        responsible.stream().map(this::id).toList(),
                        one.path("outputs")
                                .valueStream()
                                .map(given -> output(criterion, given))
                                .toList(),
                        evidence(one),
                        explained));
            }
            // A Finding that explains only answers about such a person is about this person too.
            for (var answer : answers) withheld.removeAll(answer.claims());
            claims.keySet().removeAll(withheld);
        }

        /** The sentence that the answer is measured against. The same words of the same item are the same one. */
        private @Nullable Requirement requirement(Criteria.Criterion criterion, JsonNode one) {
            if (!one.has("requirement")) return null;
            require(criterion.words().has("requirement"), "invalid");
            var said = quotes.citation(one.path("requirement")).quote();
            return new Requirement(
                    CanonicalDigest.sha256Hex(said.strip().replaceAll("\\s+", " ")), quote(one.path("requirement")));
        }

        private static Output output(Criteria.Criterion criterion, JsonNode given) {
            var option = optional(given, "answer");
            require(option == null || criterion.position(option) >= 0, "invalid");
            var probabilities = given.get("probabilities");
            require(
                    probabilities == null
                            || probabilities.size()
                                    == criterion.words().path("options").size(),
                    "invalid");
            return new Output(
                    text(given, "by"),
                    // The record of a model call names the model. A rule without a name has the one of its step.
                    Objects.requireNonNullElseGet(optional(given, "name"), () -> text(given, "step")),
                    optional(given, "version"),
                    optional(given, "call"),
                    text(given, "status"),
                    option,
                    number(given, "value"),
                    number(given, "total"),
                    probability(given, "appliesProbability"),
                    probability(given, "confidence"),
                    probabilities == null
                            ? null
                            : probabilities
                                    .valueStream()
                                    .map(JsonNode::doubleValue)
                                    .toList());
        }

        /**
         * An answer needs each required source. An answer about a part needs the whole list of these parts and its own
         * one: a file that the run could not read closes no other file.
         */
        private void proven(Criteria.Criterion criterion, JsonNode subject, @Nullable String option) {
            for (var source : asked.reads()) {
                var name = source.has("partType") ? text(source, "partType") : text(source, "relation");
                require(
                        !source.path("required").asBoolean() || proof.read().contains(name) || alone(subject, name),
                        "invalid");
            }
            require((option == null) == text(criterion.words(), "form").equals("MEASUREMENT"), "invalid");
            require(option == null || criterion.position(option) >= 0, "invalid");
        }

        private boolean alone(JsonNode subject, String part) {
            return subject.has("partKey")
                    && text(subject, "partType").equals(part)
                    && proof.listed().containsKey(part)
                    && proof.digests().containsKey(new Spot(review.getItemId(), part, text(subject, "partKey")));
        }

        /** A standing places the answer when the work was done. The cause of the Review stands in where no tool says. */
        private Instant occurredAt(@Nullable Maker maker) {
            return maker == null ? review.getOrderedAt() : maker.at();
        }

        private static Place place(JsonNode subject) {
            return new Place(optional(subject, "partType"), optional(subject, "partKey"));
        }

        private static boolean about(Criteria.Criterion criterion, JsonNode subject) {
            return Objects.equals(optional(criterion.words(), "subject"), optional(subject, "partType"));
        }

        void coverage(JsonNode list) {
            require(list.size() == criteria.size(), "invalid");
            var seen = new HashSet<String>();
            for (var one : list) {
                var criterion = given(criteria.get(text(one, "criterion")));
                require(seen.add(criterion.key()), "invalid");
                var places = new HashSet<Place>();
                var left = new ArrayList<Left>();
                answered.getOrDefault(criterion.key(), Map.of()).forEach((place, stored) -> {
                    places.add(place);
                    if (!stored) left.add(new Left(place, Gap.WITHHELD));
                });
                boolean complete = one.path("complete").booleanValue();
                String open = !left.isEmpty() ? "WITHHELD" : complete || optionalList(criterion) ? null : "INCOMPLETE";
                for (var gap : one.path("notChecked")) {
                    var subject = gap.get("subject");
                    require(subject == null || about(criterion, subject), "invalid");
                    var place = subject == null ? Place.ITEM : place(subject);
                    require(places.add(place), "invalid");
                    var reason = text(gap, "reason");
                    left.add(new Left(place, gap(reason)));
                    if (!reason.equals("NOT_SELECTED") && (open == null || open.equals("INCOMPLETE"))) open = reason;
                }
                // A complete listing without one of its subjects would say that this one is gone.
                require(!complete || places.equals(listed(criterion)), "invalid");
                if (this.open == null) this.open = open;
                coverage.add(new Coverage(criterion.id(), criterion.versionId(), complete, List.copyOf(places), left));
            }
        }

        /**
         * Whether the Workflow does without the whole list of the subjects. GitHub and GitLab never prove that no review
         * decision is missing, so without this rule each Review that asks about them would end as partial.
         */
        private boolean optionalList(Criteria.Criterion criterion) {
            var part = optional(criterion.words(), "subject");
            return part != null
                    && asked.reads()
                            .valueStream()
                            .noneMatch(source -> part.equals(optional(source, "partType"))
                                    && source.path("required").asBoolean());
        }

        private static Gap gap(String reason) {
            return switch (reason) {
                case "NOT_SELECTED" -> Gap.NOT_SELECTED;
                case "WITHHELD" -> Gap.WITHHELD;
                case "INELIGIBLE" -> Gap.NO_ACCESS;
                case "RESOURCE_LIMIT", "ANSWER_TOO_LONG" -> Gap.TOO_LARGE;
                case "INCOMPLETE", "UNAVAILABLE", "ERASED", "EXPIRED" -> Gap.UNREADABLE;
                case "BUDGET_REACHED", "TIME_LIMIT", "WAIT_EXPIRED" -> Gap.LIMIT;
                default -> Gap.FAILED;
            };
        }

        private Set<Place> listed(Criteria.Criterion criterion) {
            var type = optional(criterion.words(), "subject");
            if (type == null) return Set.of(Place.ITEM);
            return given(proof.listed().get(type)).stream()
                    .map(one -> new Place(type, one.member()))
                    .collect(toSet());
        }

        private List<Proof> evidence(JsonNode said) {
            return Stream.concat(
                            said.path("quotes").valueStream().map(this::quote),
                            said.path("searched").valueStream().map(this::search))
                    .toList();
        }

        private Proof quote(JsonNode quote) {
            var citation = quotes.citation(quote);
            var source = text(quote, "source");
            var at = given(proof.addresses().get(source));
            var spot = at.spot();
            var side = citation.side();
            var writers = given(proof.cited().get(source)).writers();
            // The lines are those of a file. A file of a commit is no part, so there only the words find the place.
            boolean lines = !spot.part().equals("commit")
                    && citation.startLine() > 0
                    && citation.endLine() >= citation.startLine();
            boolean words = writers.stream().noneMatch(this::removed);
            var around = quotes.around(quote, citation.quote());
            return new Proof(
                    "LOCATION",
                    false,
                    at.item(),
                    at.connection(),
                    at.version(),
                    spot.part(),
                    spot.member(),
                    side == null || spot.member() == null || spot.part().equals("commit") ? null : side.name(),
                    lines ? citation.startLine() : null,
                    lines ? citation.endLine() : null,
                    words ? citation.quote() : null,
                    words ? around.before() : null,
                    words ? around.after() : null,
                    digests.get(spot),
                    null,
                    null,
                    null,
                    writers.stream()
                            .filter(writer -> !removed(writer))
                            .map(this::id)
                            .distinct()
                            .toList());
        }

        private Proof search(JsonNode receipt) {
            var query = receipt.path("query");
            var relation = text(query, "op").equals("follow") ? optional(query, "relation") : null;
            // Only a search for items has no item of its own. It looks from the reviewed one.
            var at = query.has("item")
                    ? given(proof.searched().get(text(receipt, "id")))
                    : new Searched(
                            review.getItemId(), proof.connection(), Objects.requireNonNull(review.getItemVersion()));
            return new Proof(
                    "SEARCH",
                    false,
                    at.item(),
                    at.connection(),
                    at.version(),
                    query.has("partType") ? text(query, "partType") : null,
                    query.has("partType") ? optional(query, "partKey") : null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    relation == null && !query.path("text").asString("").isEmpty() ? text(query, "text") : null,
                    relation,
                    receipt.path("scanned").intValue(),
                    List.of());
        }

        private static @Nullable String optional(JsonNode node, String key) {
            return node.has(key) ? text(node, key) : null;
        }

        private static @Nullable BigDecimal number(JsonNode node, String key) {
            return node.has(key) ? node.path(key).decimalValue() : null;
        }

        private static @Nullable Double probability(JsonNode node, String key) {
            return node.has(key) ? node.path(key).doubleValue() : null;
        }

        private static String readerText(JsonNode node, String key) {
            return CredentialForm.withoutValues(text(node, key).strip());
        }
    }
}
