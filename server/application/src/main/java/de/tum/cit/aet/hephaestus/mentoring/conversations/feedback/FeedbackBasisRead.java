package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackQueryRepository.Message;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackBasisDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.FeedbackViews;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.QuotesInText;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What staff read of the checks behind a piece of feedback. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FeedbackBasisRead {
    private final CheckFactsQuery checks;
    private final CheckVisibilityPolicy visibility;
    private final FeedbackViews views;
    private final QuotesInText quotes;
    private final SessionComments comments;
    private final ItemDescriptorRegistry descriptors;

    record Snapshot(
            Message message,
            CheckFacts check,
            boolean permitted,
            @Nullable String body) {}

    /** A comment can cover several Findings. One unavailable or changed source hides all its text. */
    public Map<UUID, Snapshot> readAll(long ws, List<Message> rows, QuoteAccess access) {
        var ids = rows.stream().map(Message::checkId).collect(Collectors.toSet());
        var live = new HashMap<Long, List<SessionComments.Comment>>();
        var byFinding = new HashMap<UUID, SessionComments.Comment>();
        for (var row : rows) {
            if (row.withdrawn() || !access.mayOpen(row.itemId())) continue;
            for (var comment : live.computeIfAbsent(row.itemId(), item -> comments.delivered(ws, item))) {
                if (!row.receipt().equals(comment.receipt())) continue;
                var refs = comment.original().findings();
                if (refs.stream()
                        .noneMatch(ref -> ref.finding().equals(row.id().toString())
                                && ref.check().equals(row.checkId().toString()))) continue;
                byFinding.put(row.id(), comment);
                refs.forEach(ref -> ids.add(UUID.fromString(ref.check())));
            }
        }
        var support = checks.facts(ws, ids);
        var permitted = visibility.permitsHistory(ws, support, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        var staff = checks.readableByStaff(ws, ids);
        var byCheck = support.stream().collect(Collectors.toMap(CheckFacts::id, Function.identity()));
        var sources = new HashMap<UUID, List<UUID>>();
        var findings = byFinding.values().stream()
                .flatMap(c -> c.original().findings().stream())
                .map(ref -> UUID.fromString(ref.finding()))
                .distinct()
                .toList();
        var links = checks.support(ws, findings);
        var result = new LinkedHashMap<UUID, Snapshot>();
        for (var row : rows) {
            var comment = byFinding.get(row.id());
            if (comment == null) continue;
            var refs = comment.original().findings();
            if (refs.stream().allMatch(ref -> {
                var id = UUID.fromString(ref.check());
                var check = byCheck.get(id);
                var link = links.get(UUID.fromString(ref.finding()));
                return check != null
                        && check.itemId() == row.itemId()
                        && DeliveredFeedback.sameVersion(descriptors, row.itemKind(), check, ref.version())
                        && link != null
                        && link.check().equals(id)
                        && staff.contains(id)
                        && permitted.contains(id);
            })) {
                sources.put(
                        row.id(),
                        refs.stream().map(ref -> UUID.fromString(ref.check())).toList());
            }
        }
        var words = quotes.of(ws, sources, access);
        for (var row : rows) {
            var check = Objects.requireNonNull(byCheck.get(row.checkId()));
            var allowed = words.get(row.id());
            String body = allowed == null
                    ? null
                    : allowed.shown(
                            Objects.requireNonNull(byFinding.get(row.id())).text());
            result.put(row.id(), new Snapshot(row, check, permitted.contains(row.checkId()), body));
        }
        return result;
    }

    public FeedbackBasisDTO bound(long ws, Snapshot snapshot) {
        var row = snapshot.message();
        var permitted = snapshot.permitted() ? Set.of(row.checkId()) : Set.<UUID>of();
        var bound = views.bound(ws, List.of(snapshot.check()), permitted, List.of(row.checkId()))
                .getFirst();
        return new FeedbackBasisDTO(row.checkId(), row.problemId(), 0, bound);
    }
}
