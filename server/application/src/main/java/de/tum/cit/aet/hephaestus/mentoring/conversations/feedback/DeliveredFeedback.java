package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.DeliveredWorkFeedbackCopyDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.CommentRemovals;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Delivery;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Place;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalSessionOperations;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto.OwnFeedbackCopyRefDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckVisibilityPolicy;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/** The person reads the standing message. A plan alone, or a comment the provider no longer shows, supplies no text. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class DeliveredFeedback {
    private final CurrentDeveloperLookup developer;
    private final ItemPlans plans;
    private final Optional<PersonalSessionOperations> sessions;
    private final SessionComments comments;
    private final ProductReferenceQuery items;
    private final CheckFactsQuery checks;
    private final CheckVisibilityPolicy visibility;
    private final ObjectMapper json;
    private final CommentRemovals removals;
    private final ItemDescriptorRegistry descriptors;

    public record Card(
            UUID id,
            CheckFacts check,
            ItemRefDTO item,
            String text,
            Instant at,
            Delivery delivery,
            SessionComments.@Nullable Comment comment) {
        public boolean onWork() {
            return comment != null;
        }

        OwnFeedbackCopyRefDTO copy() {
            if (!onWork()) throw new IllegalStateException("A private answer has no copy on the work");
            var id = copyId(check.workspaceId(), delivery.item(), delivery.receipt());
            return new OwnFeedbackCopyRefDTO(id, FeedbackCopyKind.SUMMARY, null, at);
        }

        public boolean removable() {
            return comment != null && comment.removable();
        }
    }

    static UUID copyId(long ws, long item, String receipt) {
        return UUID.nameUUIDFromBytes((ws + "/" + item + "/" + receipt).getBytes(StandardCharsets.UTF_8));
    }

    private record Message(String text, Instant at, SessionComments.@Nullable Comment comment) {}

    private record Proof(
            Delivery delivery,
            UUID finding,
            @Nullable UUID check,
            @Nullable ProviderVersion version,
            Message message) {}

    /** One Finding keeps its identity if Hephaestus repeats the point in a personal answer. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public List<Card> read(long workspace, long account) {
        if (developer.currentDeveloperIdElseThrow() != account) return List.of();
        return readCards(workspace, account, plans.delivered(workspace, account));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, Instant> openPage(long workspace, long account, List<Card> shown) {
        return plans.openPage(
                workspace, account, shown.stream().map(Card::delivery).collect(Collectors.toSet()));
    }

    /** The extension gets the provider's comment handle and the version that was checked, without the words. */
    public record OnWork(UUID finding, long version, DeliveredWorkFeedbackCopyDTO copy) {}

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public List<OnWork> onWork(long workspace, long account, long item) {
        if (developer.currentDeveloperIdElseThrow() != account) return List.of();
        var points = plans.delivered(workspace, account).stream()
                .filter(row -> row.item() == item && row.key().place() == Place.WORK)
                .toList();
        return readCards(workspace, account, points).stream()
                .limit(50)
                .map(card -> {
                    var copy = card.copy();
                    var location =
                            Objects.requireNonNull(card.comment()).original().location();
                    return new OnWork(
                            card.id(),
                            Objects.requireNonNull(card.check().practiceVersionId()),
                            new DeliveredWorkFeedbackCopyDTO(
                                    copy.id(),
                                    copy.kind(),
                                    location.object(),
                                    null,
                                    null,
                                    null,
                                    null,
                                    null,
                                    card.at()));
                })
                .toList();
    }

    private List<Card> readCards(long workspace, long account, List<Delivery> delivered) {
        if (delivered.isEmpty()) return List.of();
        var work = delivered.stream().map(Delivery::item).distinct().toList();
        var open = items.items(workspace, work);
        // An answer can discuss several Findings. Never show a fragment of its proof with the full text.
        var blocked = new HashSet<String>();
        for (var point : delivered) {
            if (!available(open.get(point.item())) || point.finding() == null) blocked.add(point.receipt());
        }
        var visible =
                delivered.stream().filter(d -> !blocked.contains(d.receipt())).toList();
        var messages = answers(workspace, account, visible);
        var shared = new HashMap<Long, List<SessionComments.Comment>>();
        var proofs = new ArrayList<Proof>();
        for (var point : visible) {
            if (point.key().place() == Place.PRIVATE) {
                var message = messages.get(point.receipt());
                if (message != null && point.finding() != null)
                    proofs.add(new Proof(point, point.finding(), null, null, message));
                continue;
            }
            for (var comment : shared.computeIfAbsent(point.item(), item -> comments.delivered(workspace, item))) {
                if (!point.receipt().equals(comment.receipt())
                        || !comment.intent().covers().contains(point.key())) continue;
                for (var ref : comment.original().findings())
                    proofs.add(new Proof(
                            point,
                            UUID.fromString(ref.finding()),
                            UUID.fromString(ref.check()),
                            ref.version(),
                            new Message(comment.text(), point.deliveredAt(), comment)));
            }
        }
        if (proofs.isEmpty()) return List.of();
        var support = checks.support(
                workspace, proofs.stream().map(Proof::finding).distinct().toList());
        if (support.isEmpty()) return List.of();
        var facts = checks.facts(
                workspace,
                support.values().stream()
                        .map(CheckFactsQuery.Support::check)
                        .distinct()
                        .toList());
        var permitted = visibility.permitsShown(workspace, facts, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        var rows = facts.stream()
                .filter(c -> permitted.contains(c.id()))
                .collect(Collectors.toMap(CheckFacts::id, Function.identity()));
        // A withdrawal or disconnect can arrive while either the runtime or a provider answers.
        var current = new HashSet<>(plans.delivered(workspace, account));
        var references = items.items(workspace, work);
        var candidates = new ArrayList<Card>();
        for (var proof : proofs) {
            var point = proof.delivery();
            var link = support.get(proof.finding());
            var item = references.get(point.item());
            var check = link == null ? null : rows.get(link.check());
            if (link == null
                    || !current.contains(point)
                    || item == null
                    || !available(item)
                    || check == null
                    || check.itemId() != point.item()
                    || (proof.check() != null
                            && (!check.id().equals(proof.check())
                                    || !sameVersion(descriptors, item.kind(), check, proof.version())))) {
                blocked.add(point.receipt());
                continue;
            }
            if (!proof.finding().equals(point.finding())
                    || !link.problem().equals(point.key().problem())
                    || !Objects.equals(check.about().accountId(), account)) {
                if (point.key().place() == Place.PRIVATE) blocked.add(point.receipt());
                continue;
            }
            var message = proof.message();
            candidates.add(
                    new Card(proof.finding(), check, item, message.text(), message.at(), point, message.comment()));
        }
        var cards = new HashMap<UUID, Card>();
        for (var card : candidates) {
            if (!blocked.contains(card.delivery().receipt()))
                cards.merge(card.id(), card, (first, next) -> first.onWork() || !next.onWork() ? first : next);
        }
        return cards.values().stream()
                .sorted(Comparator.comparing(Card::at).reversed().thenComparing(Card::id))
                .toList();
    }

    static boolean sameVersion(
            ItemDescriptorRegistry descriptors, String kind, CheckFacts check, @Nullable ProviderVersion version) {
        return version != null
                && check.revision() != null
                && descriptors
                        .require(new ItemKind(kind))
                        .providerVersion(new ItemVersion(check.revision(), null))
                        .equals(version);
    }

    /** Serialize answers and comment removal with any correction of this delivery. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void hold(long workspace, long account, Card card) {
        plans.hold(workspace, card.delivery().item());
        if (!plans.delivered(workspace, account).contains(card.delivery()))
            throw new EntityNotFoundException("Feedback", card.id().toString());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void withdraw(long workspace, Card card) {
        var comment = card.comment();
        if (comment == null || !comment.removable())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Hephaestus cannot remove this comment.");
        var decision = "author-removal:" + UUID.randomUUID();
        if (!removals.save(
                workspace, card.delivery().item(), decision, comment.intent().covers()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The comment changed. Open the page again.");
        comments.withdraw(comment, decision);
    }

    private static boolean available(@Nullable ItemRefDTO item) {
        return item != null
                && item.reference() instanceof ProviderReference.Visible visible
                && "AVAILABLE".equals(visible.availability());
    }

    private Map<String, Message> answers(long workspace, long account, List<Delivery> deliveries) {
        if (sessions.isEmpty()) return Map.of();
        var ids = deliveries.stream()
                .filter(d -> d.key().place() == Place.PRIVATE
                        && d.finding() != null
                        && !d.receipt().startsWith("turn:"))
                .map(Delivery::receipt)
                .distinct()
                .toList();
        var messages = new HashMap<String, Message>();
        for (int start = 0; start < ids.size(); start += 50) {
            var batch = ids.subList(start, Math.min(start + 50, ids.size()));
            var query = json.createObjectNode().put("op", "timeline").put("section", "entries");
            query.set("ids", json.valueToTree(batch));
            var timeline = sessions.orElseThrow().inspect(workspace, account, query);
            for (var row : timeline.required("entries")) {
                var id = row.required("id").asString();
                if (batch.contains(id)
                        && "ANSWER".equals(row.path("kind").asString(""))
                        && "APP".equals(row.path("surface").asString(""))
                        && !row.path("deleted").asBoolean(true)
                        && !row.path("text").asString("").isBlank())
                    messages.put(
                            id,
                            new Message(
                                    row.required("text").asString(),
                                    Instant.parse(row.required("createdAt").asString()),
                                    null));
            }
        }
        return messages;
    }
}
