package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.mentoring.runtime.PersonalSessionOperations;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemPlans.Delivery;
import de.tum.cit.aet.hephaestus.mentoring.together.Place;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.check.CheckFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.check.CheckVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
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

    public record Card(UUID id, CheckFacts check, ItemRefDTO item, String text, Instant at) {}
    private record Message(String text, Instant at) {}
    private record Proof(Delivery delivery, UUID finding, @Nullable UUID check, @Nullable String version, Message message) {}

    /** One Finding keeps its identity if Hephaestus repeats the point in a personal answer. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public List<Card> read(long workspace, long account) {
        if (developer.currentDeveloperIdElseThrow() != account) return List.of();
        var delivered = plans.delivered(workspace, account);
        if (delivered.isEmpty()) return List.of();
        var work = delivered.stream().map(Delivery::item).distinct().toList();
        var open = items.items(workspace, work);
        var visible = delivered.stream().filter(d -> available(open.get(d.item()))).toList();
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
                if (!point.receipt().equals(comment.receipt())) continue;
                for (var ref : comment.findings())
                    proofs.add(new Proof(point, UUID.fromString(ref.finding()), UUID.fromString(ref.check()),
                            ref.version(), new Message(comment.text(), comment.at())));
            }
        }
        if (proofs.isEmpty()) return List.of();
        var support = checks.support(workspace, proofs.stream().map(Proof::finding).distinct().toList());
        if (support.isEmpty()) return List.of();
        var facts = checks.facts(workspace, support.values().stream().map(CheckFactsQuery.Support::check).distinct().toList());
        var permitted = visibility.permitsShown(workspace, facts, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        var rows = facts.stream().filter(c -> permitted.contains(c.id()) && Objects.equals(c.about().accountId(), account))
                .collect(Collectors.toMap(CheckFacts::id, Function.identity()));
        // A withdrawal or disconnect can arrive while either the runtime or a provider answers.
        var current = new HashSet<>(plans.delivered(workspace, account));
        var references = items.items(workspace, work);
        var cards = new HashMap<UUID, Card>();
        for (var proof : proofs) {
            var point = proof.delivery();
            var link = support.get(proof.finding());
            var item = references.get(point.item());
            if (link == null || !link.problem().equals(point.key().problem()) || !current.contains(point)
                    || item == null || !available(item)) continue;
            var check = rows.get(link.check());
            if (check == null || check.itemId() != point.item()
                    || (proof.check() != null && (!check.id().equals(proof.check())
                    || !Objects.equals(check.revision(), proof.version())))) continue;
            var message = proof.message();
            cards.merge(proof.finding(), new Card(proof.finding(), check, item, message.text(), message.at()),
                    (first, next) -> next.at().isAfter(first.at()) ? next : first);
        }
        return cards.values().stream().sorted(Comparator.comparing(Card::at).reversed().thenComparing(Card::id)).toList();
    }

    private static boolean available(@Nullable ItemRefDTO item) {
        return item != null && item.reference() instanceof ProviderReference.Visible visible
                && "AVAILABLE".equals(visible.availability());
    }

    private Map<String, Message> answers(long workspace, long account, List<Delivery> deliveries) {
        if (sessions.isEmpty()) return Map.of();
        var ids = deliveries.stream().filter(d -> d.key().place() == Place.PRIVATE && d.finding() != null
                && !d.receipt().startsWith("turn:")).map(Delivery::receipt).distinct().toList();
        var messages = new HashMap<String, Message>();
        for (int start = 0; start < ids.size(); start += 50) {
            var batch = ids.subList(start, Math.min(start + 50, ids.size()));
            var query = json.createObjectNode().put("op", "timeline").put("section", "entries");
            query.set("ids", json.valueToTree(batch));
            var timeline = sessions.orElseThrow().inspect(workspace, account, query);
            for (var row : timeline.required("entries")) {
                var id = row.required("id").asString();
                if (batch.contains(id) && "ANSWER".equals(row.path("kind").asString(""))
                        && "APP".equals(row.path("surface").asString("")) && !row.path("deleted").asBoolean(true)
                        && !row.path("text").asString("").isBlank())
                    messages.put(id, new Message(row.required("text").asString(), Instant.parse(row.required("createdAt").asString())));
            }
        }
        return messages;
    }
}
