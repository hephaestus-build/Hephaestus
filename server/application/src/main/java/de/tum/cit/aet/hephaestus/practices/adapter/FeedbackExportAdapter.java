package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.core.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountDirectory.AccountView;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountFeedbackExport;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PendingAnswerRedactions;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonFeedbackSuppression;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackExportRepository;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceSummaryQuery;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Feedback delivered to the account, in the states its developer may learn of, with what was posted of it. Withdrawn
 * feedback leaves the app as text, so it leaves the export as text too: its dates stay.
 *
 * <p>Feedback that another person's active erasure froze keeps its dates and the account's responses, and leaves out its
 * text and pieces (#5622). The erasure found that the text derives from the erased person's data and deletes it, and the
 * practice page no longer shows it. The account's own responses stay its data until the erasure deletes them.
 *
 * <p>A posted conversation piece reads its words from its answer. When a remaining step of an active erasure will redact
 * that answer, the piece keeps its place and date and leaves out its words, as the conversation export leaves out the
 * answer (#5668).
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class FeedbackExportAdapter implements AccountFeedbackExport {
    private final FeedbackExportRepository feedback;
    private final PersonFeedbackSuppression suppression;
    private final PendingAnswerRedactions pendingAnswers;
    private final WorkspaceSummaryQuery workspaces;
    private final AccountDirectory accounts;

    @Override
    public List<Received> received(long accountId) {
        var received = feedback.findReceived(
                accountId,
                FeedbackState.VISIBLE_TO_DEVELOPER.stream().map(Enum::name).toList());
        var named = workspaces.findAllByIds(received.stream()
                .map(FeedbackExportRepository.Received::getWorkspaceId)
                .distinct()
                .toList());
        var frozen = suppression.suppressedFeedback(received.stream()
                .map(FeedbackExportRepository.Received::getFeedbackId)
                .toList());
        var shown = received.stream()
                .filter(row -> row.getWithdrawnAt() == null && !frozen.contains(row.getFeedbackId()))
                .map(FeedbackExportRepository.Received::getFeedbackId)
                .toList();
        var posted = shown.isEmpty()
                ? List.<FeedbackExportRepository.Piece>of()
                : feedback.findPostedPieces(accountId, shown);
        var pendingPieces = pendingAnswers.pendingAmong(
                accountId,
                posted.stream()
                        .map(FeedbackExportRepository.Piece::getEntryId)
                        .filter(Objects::nonNull)
                        .toList());
        var pieces = posted.stream()
                .collect(Collectors.groupingBy(
                        FeedbackExportRepository.Piece::getFeedbackId,
                        Collectors.mapping(
                                p -> {
                                    UUID entry = p.getEntryId();
                                    boolean pending = entry != null && pendingPieces.contains(entry);
                                    return new Piece(
                                            p.getKind(),
                                            p.getPath(),
                                            p.getStartLine(),
                                            p.getEndLine(),
                                            pending ? null : p.getBody(),
                                            p.getPostedAt());
                                },
                                Collectors.toList())));
        return received.stream()
                .filter(row -> named.containsKey(row.getWorkspaceId()))
                .map(row -> {
                    boolean pending = frozen.contains(row.getFeedbackId());
                    boolean hidden = pending || row.getWithdrawnAt() != null;
                    return new Received(
                            Objects.requireNonNull(named.get(row.getWorkspaceId()))
                                    .slug(),
                            row.getFeedbackId(),
                            row.getDestination(),
                            hidden ? null : row.getBody(),
                            pieces.getOrDefault(row.getFeedbackId(), List.of()),
                            row.getCreatedAt(),
                            row.getDeliveredAt(),
                            row.getWithdrawnAt(),
                            pending);
                })
                .toList();
    }

    @Override
    public List<Response> responses(long accountId) {
        var responses = feedback.findResponses(accountId);
        var named = workspaces.findAllByIds(responses.stream()
                .map(FeedbackExportRepository.Response::getWorkspaceId)
                .distinct()
                .toList());
        return responses.stream()
                .filter(row -> named.containsKey(row.getWorkspaceId()))
                .map(r -> new Response(
                        Objects.requireNonNull(named.get(r.getWorkspaceId())).slug(),
                        r.getFeedbackId(),
                        r.getResolution(),
                        r.getUsefulness(),
                        r.getComment(),
                        r.getCreatedAt()))
                .toList();
    }

    @Override
    public List<Flag> flags(long accountId) {
        var rows = feedback.findFlags(accountId);
        var named = workspaces.findAllByIds(rows.stream()
                .map(FeedbackExportRepository.FlagReader::workspaceId)
                .distinct()
                .toList());
        var people = accounts.findAll(rows.stream()
                .map(FeedbackExportRepository.FlagReader::readerId)
                .filter(Objects::nonNull)
                .distinct()
                .toList());
        return rows.stream()
                .filter(row -> named.containsKey(row.workspaceId()))
                .collect(Collectors.groupingBy(
                        FeedbackExportRepository.FlagReader::flagId, LinkedHashMap::new, Collectors.toList()))
                .values()
                .stream()
                .map(group -> flag(
                        Objects.requireNonNull(named.get(group.getFirst().workspaceId()))
                                .slug(),
                        group,
                        people))
                .toList();
    }

    private static Flag flag(
            String workspace, List<FeedbackExportRepository.FlagReader> rows, Map<Long, AccountView> people) {
        var first = rows.getFirst();
        var readers = new ArrayList<>(rows.stream()
                .map(FeedbackExportRepository.FlagReader::readerId)
                .filter(Objects::nonNull)
                .map(people::get)
                .filter(Objects::nonNull)
                .filter(reader -> !reader.erased())
                .map(AccountView::displayName)
                .toList());
        readers.addAll(Collections.nCopies(first.readerCount() - readers.size(), "a former admin"));
        return new Flag(
                workspace,
                first.feedbackId(),
                first.note(),
                List.copyOf(readers),
                first.flaggedAt(),
                first.withdrawnAt());
    }
}
