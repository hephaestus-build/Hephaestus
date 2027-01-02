package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackQueryRepository.Message;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackFindingCheckDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackFindingDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackFindingPracticeDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.StaffFindings;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.StaffFindings.Said;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.QuotesInText;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What staff read of a piece of feedback and of the Finding behind it. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FeedbackBasisRead {
    private final StaffFindings findings;
    private final QuotesInText quotes;
    private final SessionComments comments;
    private final ItemDescriptorRegistry descriptors;

    record Snapshot(Message message, Said finding, @Nullable String body) {}

    /** A comment can cover several Findings. One unavailable or changed source hides all its text. */
    public Map<UUID, Snapshot> readAll(long ws, List<Message> rows, QuoteAccess access) {
        var ids = rows.stream().map(Message::id).collect(Collectors.toSet());
        var live = new HashMap<Long, List<SessionComments.Comment>>();
        var byFinding = new HashMap<UUID, SessionComments.Comment>();
        for (var row : rows) {
            if (row.withdrawn() || !access.mayOpen(row.itemId())) continue;
            for (var comment : live.computeIfAbsent(row.itemId(), item -> comments.delivered(ws, item))) {
                if (!row.receipt().equals(comment.receipt())) continue;
                var refs = comment.original().findings();
                if (refs.stream().noneMatch(ref -> ref.finding().equals(row.id().toString()))) continue;
                byFinding.put(row.id(), comment);
            }
        }
        for (var comment : byFinding.values())
            comment.original().findings().forEach(ref -> ids.add(UUID.fromString(ref.finding())));
        var said = findings.of(ws, ids);
        var sources = new HashMap<UUID, List<UUID>>();
        for (var row : rows) {
            var comment = byFinding.get(row.id());
            if (comment == null) continue;
            var refs = comment.original().findings();
            if (refs.stream().allMatch(ref -> {
                var finding = said.get(UUID.fromString(ref.finding()));
                return finding != null
                        && finding.itemId() == row.itemId()
                        && sameVersion(row.itemKind(), finding, ref.version());
            })) {
                sources.put(
                        row.id(),
                        refs.stream().map(ref -> UUID.fromString(ref.finding())).toList());
            }
        }
        var words = quotes.of(ws, sources, access);
        var result = new LinkedHashMap<UUID, Snapshot>();
        for (var row : rows) {
            var finding = said.get(row.id());
            // An erasure that began after the rows were read takes the whole message away.
            if (finding == null) continue;
            var allowed = words.get(row.id());
            String body = allowed == null
                    ? null
                    : allowed.shown(
                            Objects.requireNonNull(byFinding.get(row.id())).text());
            result.put(row.id(), new Snapshot(row, finding, body));
        }
        return result;
    }

    private boolean sameVersion(String kind, Said finding, @Nullable ProviderVersion version) {
        return version != null
                && descriptors
                        .require(new ItemKind(kind))
                        .providerVersion(new ItemVersion(finding.itemVersion(), null))
                        .equals(version);
    }

    /** The statement can quote the item, so a reader who cannot open it gets only the questions and the answers. */
    public FeedbackFindingDTO finding(long ws, Snapshot snapshot, QuoteAccess access) {
        var version = snapshot.message().id();
        var finding = snapshot.finding();
        var statement = access.mayOpen(finding.itemId())
                ? Objects.requireNonNull(quotes.of(ws, Map.of(version, List.of(version)), access)
                                .get(version))
                        .shown(finding.statement())
                : null;
        return new FeedbackFindingDTO(
                finding.findingId(),
                statement,
                finding.practices().stream()
                        .map(practice -> new FeedbackFindingPracticeDTO(practice.key(), practice.name()))
                        .toList(),
                finding.checks().stream()
                        .map(check -> new FeedbackFindingCheckDTO(check.id(), check.question(), check.answer()))
                        .toList());
    }
}
