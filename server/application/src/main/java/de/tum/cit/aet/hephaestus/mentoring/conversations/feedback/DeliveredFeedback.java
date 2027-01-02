package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.actions.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CommentLinks;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.mentoring.conversations.DeliveredAnswers;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.DeliveredFeedbackPracticeDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.DeliveredWorkFeedbackCopyDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Delivery;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Place;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingOrigins;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingOrigins.Origin;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingWords;
import de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto.OwnFeedbackCopyRefDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.server.ResponseStatusException;

/** The person reads the standing message. A plan alone, or a comment the provider no longer shows, supplies no text. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class DeliveredFeedback implements CommentsOnWork {
    private final CurrentDeveloperLookup developer;
    private final ItemPlans plans;
    private final DeliveredAnswers answers;
    private final SessionComments shared;
    private final ProductReferenceQuery items;
    private final FindingWords words;
    private final FindingOrigins origins;
    private final OwnerScope owners;
    private final TransactionOperations transactions;
    private final AuthorRemovals removals;
    private final CommentLinks links;
    private final LearningEntries learning;

    /** @param id the version of the Finding that Hephaestus explained */
    public record Card(
            long workspace,
            UUID id,
            Origin origin,
            String statement,
            ItemRefDTO item,
            String text,
            Instant at,
            Delivery delivery,
            SessionComments.@Nullable Comment comment,
            @Nullable String url) {
        public boolean onWork() {
            return comment != null;
        }

        OwnFeedbackCopyRefDTO copy() {
            if (!onWork()) throw new IllegalStateException("A private answer has no copy on the work");
            var id = copyId(workspace, delivery.item(), delivery.receipt());
            return new OwnFeedbackCopyRefDTO(id, FeedbackCopyKind.SUMMARY, url, at);
        }

        /** The provider's handle of the comment, which a page of the provider shows it by. */
        public DeliveredWorkFeedbackCopyDTO onPage() {
            var copy = copy();
            var place = Objects.requireNonNull(comment).original().location();
            return new DeliveredWorkFeedbackCopyDTO(
                    copy.id(), copy.kind(), place.object(), copy.externalUrl(), null, null, null, null, at);
        }

        public boolean removable() {
            return comment != null && comment.removable();
        }
    }

    static UUID copyId(long ws, long item, String receipt) {
        return UUID.nameUUIDFromBytes((ws + "/" + item + "/" + receipt).getBytes(StandardCharsets.UTF_8));
    }

    private record Message(String text, Instant at, SessionComments.@Nullable Comment comment) {
        /** The versions that a comment explains. An answer explains only its own point. */
        List<UUID> explained() {
            return comment == null
                    ? List.of()
                    : comment.original().findings().stream()
                            .map(ref -> UUID.fromString(ref.finding()))
                            .toList();
        }

        /** Whether everything that the text explains may still be read, and the text is about the same version. */
        boolean stands(Said said) {
            return comment == null
                    || comment.original().findings().stream().allMatch(ref -> {
                        var version = UUID.fromString(ref.finding());
                        return said.has(version)
                                && new ItemVersion(
                                                Objects.requireNonNull(
                                                                said.origins().get(version))
                                                        .itemVersion(),
                                                null)
                                        .provider()
                                        .equals(ref.version());
                    });
        }
    }

    private record Said(Map<UUID, FindingWords.Words> words, Map<UUID, Origin> origins) {
        boolean has(UUID version) {
            return words.containsKey(version) && origins.containsKey(version);
        }
    }

    /** One Finding keeps its identity if Hephaestus repeats the point in a personal answer. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public List<Card> read(long workspace, long account) {
        if (developer.currentDeveloperIdElseThrow() != account) return List.of();
        return readCards(workspace, account, plans.delivered(workspace, account));
    }

    /** As {@link #read(long, long)}, but only for the feedback of one item. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public List<Card> read(long workspace, long account, long item) {
        return ofItem(workspace, account, item);
    }

    private List<Card> ofItem(long workspace, long account, long item) {
        if (developer.currentDeveloperIdElseThrow() != account) return List.of();
        var delivered = plans.delivered(workspace, account);
        // An answer can explain Findings on several items, and one blocked point hides all of it.
        var receipts = delivered.stream()
                .filter(point -> point.item() == item)
                .map(Delivery::receipt)
                .collect(Collectors.toSet());
        var chosen = delivered.stream()
                .filter(point -> receipts.contains(point.receipt()))
                .toList();
        return readCards(workspace, account, chosen).stream()
                .filter(card -> card.delivery().item() == item)
                .toList();
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public List<Comment> onWork(long workspace, long account, long item) {
        var cards =
                ofItem(workspace, account, item).stream().filter(Card::onWork).toList();
        if (cards.isEmpty()) return List.of();
        var based = cards.stream()
                .flatMap(card -> card.origin().practices().stream())
                .collect(Collectors.toSet());
        var practices = Objects.requireNonNull(transactions.execute(_ -> {
            owners.keepWorkspaceJob(workspace);
            return learning.withIds(workspace, based);
        }));
        return cards.stream()
                .map(card -> new Comment(
                        card.id(),
                        card.at(),
                        practices.stream()
                                .filter(entry -> card.origin().practices().contains(entry.id()))
                                .map(entry -> new DeliveredFeedbackPracticeDTO(entry.key(), entry.name()))
                                .toList(),
                        card.onPage()))
                .toList();
    }

    private List<Card> readCards(long workspace, long account, List<Delivery> delivered) {
        if (delivered.isEmpty()) return List.of();
        var work = delivered.stream().map(Delivery::item).distinct().toList();
        var open = items.items(workspace, work);
        // An answer can discuss several Findings. Never show a fragment of what it explains with the full text.
        var blocked = new HashSet<String>();
        for (var point : delivered) {
            if (!available(open.get(point.item())) || point.findingVersion() == null) blocked.add(point.receipt());
        }
        var visible =
                delivered.stream().filter(d -> !blocked.contains(d.receipt())).toList();
        var answers = answers(workspace, account, visible);
        var comments = new HashMap<Long, List<SessionComments.Comment>>();
        var messages = new LinkedHashMap<Delivery, Message>();
        var versions = new HashSet<UUID>();
        for (var point : visible) {
            if (point.key().place() == Place.PRIVATE) {
                var answer = answers.get(point.receipt());
                if (answer != null) messages.put(point, new Message(answer.text(), answer.at(), null));
            } else {
                comments.computeIfAbsent(point.item(), item -> shared.delivered(workspace, item)).stream()
                        .filter(comment -> point.receipt().equals(comment.receipt())
                                && comment.intent().covers().contains(point.key()))
                        .findFirst()
                        .ifPresent(comment ->
                                messages.put(point, new Message(comment.text(), point.deliveredAt(), comment)));
            }
        }
        messages.forEach((point, message) -> {
            versions.add(Objects.requireNonNull(point.findingVersion()));
            versions.addAll(message.explained());
        });
        if (versions.isEmpty()) return List.of();
        var said = Objects.requireNonNull(transactions.execute(_ -> {
            owners.keepWorkspaceJob(workspace);
            return new Said(words.of(workspace, versions), origins.of(workspace, account, versions));
        }));
        // A withdrawal or disconnect can arrive while either the runtime or a provider answers.
        var current = new HashSet<>(plans.delivered(workspace, account));
        var references = items.items(workspace, work);
        messages.forEach((point, message) -> {
            var item = references.get(point.item());
            if (!current.contains(point)
                    || item == null
                    || !available(item)
                    || !said.has(Objects.requireNonNull(point.findingVersion()))
                    || !message.stands(said)) blocked.add(point.receipt());
        });
        var cards = new HashMap<UUID, Card>();
        messages.forEach((point, message) -> {
            if (blocked.contains(point.receipt())) return;
            var version = Objects.requireNonNull(point.findingVersion());
            var item = Objects.requireNonNull(references.get(point.item()));
            var comment = message.comment();
            var card = new Card(
                    workspace,
                    version,
                    Objects.requireNonNull(said.origins().get(version)),
                    Objects.requireNonNull(said.words().get(version)).statement(),
                    item,
                    message.text(),
                    message.at(),
                    point,
                    comment,
                    comment == null ? null : links.link(item.reference(), comment.receipt()));
            cards.merge(version, card, (first, next) -> first.onWork() || !next.onWork() ? first : next);
        });
        return cards.values().stream()
                .sorted(Comparator.comparing(Card::at).reversed().thenComparing(Card::id))
                .toList();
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
        if (comment == null)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Hephaestus cannot remove this comment.");
        removals.ask(workspace, card.delivery().item(), comment.intent().key());
    }

    private static boolean available(@Nullable ItemRefDTO item) {
        return item != null
                && item.reference() instanceof ProviderReference.Visible visible
                && "AVAILABLE".equals(visible.availability());
    }

    private Map<String, DeliveredAnswers.Answer> answers(long workspace, long account, List<Delivery> deliveries) {
        var ids = deliveries.stream()
                .filter(d -> d.key().place() == Place.PRIVATE
                        && d.findingVersion() != null
                        && !d.receipt().startsWith("turn:"))
                .map(Delivery::receipt)
                .distinct()
                .toList();
        return answers.read(workspace, account, ids);
    }
}
