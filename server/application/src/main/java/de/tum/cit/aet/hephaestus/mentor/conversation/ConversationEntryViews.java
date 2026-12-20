package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.core.action.AgentActions;
import de.tum.cit.aet.hephaestus.core.action.LaneAction;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.AnswerSources;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackHistoryEntry;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.mentor.practices.weeklydigest.WeeklyDigestDTO;
import de.tum.cit.aet.hephaestus.mentor.practices.weeklydigest.WeeklyDigestFacts;
import de.tum.cit.aet.hephaestus.mentor.practices.weeklydigest.WeeklyDigestPayload;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.AssessmentPort;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Conversation entries as the app shows them. It reads any member's rows: the caller decides whose entries it maps.
 *
 * <p>A message in the main conversation carries a summary of its thread. A Hephaestus message shows what its successful
 * link tool calls showed: results, problems and prepared feedback, with where to read about them. A question carries
 * the outcome of its turn, so a stopped or failed turn survives a reload. A Slack question carries how its reply stands.
 * A weekly digest is rendered by {@link WeeklyDigestFacts}.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ConversationEntryViews {

    private final ConversationEntryRepository entries;
    private final ConversationTurnRepository turns;
    private final WeeklyDigestFacts weeklyDigests;
    private final AssessmentPort assessments;
    private final FeedbackHistoryQuery feedback;
    private final ObjectMapper objectMapper;
    private final AgentActions actions;
    private final AnswerSources sources;
    private final ConversationAnchors attachments;

    /** The messages among {@code rows} of one conversation that the app shows, as it shows them. */
    List<ConversationEntryDTO> shown(Conversation conversation, List<ConversationEntry> rows) {
        return dtos(conversation, rows).stream()
                .filter(ConversationEntryViews::shows)
                .toList();
    }

    /** A Hephaestus message shows only when it has text or shows feedback. */
    static boolean shows(ConversationEntryDTO entry) {
        return entry.kind() != ConversationEntryDTO.Kind.ANSWER
                || !entry.text().isEmpty()
                || !entry.links().isEmpty();
    }

    /**
     * Maps entries of one conversation, with the threads on top-level ones, the feedback Hephaestus showed, the outcome of
     * each question's turn and each weekly digest as it reads now.
     */
    List<ConversationEntryDTO> dtos(Conversation conversation, List<ConversationEntry> rows) {
        long workspaceId = conversation.getWorkspaceId();
        Map<UUID, ConversationThreadSummaryDTO> threads = Map.of();
        if (!conversation.isThread() && !rows.isEmpty()) {
            threads =
                    entries
                            .findThreadSummaries(
                                    workspaceId,
                                    rows.stream().map(ConversationEntry::getId).toList())
                            .stream()
                            .map(ConversationThreadSummaryDTO::from)
                            .collect(
                                    Collectors.toMap(ConversationThreadSummaryDTO::parentEntryId, Function.identity()));
        }
        Set<UUID> linkingTurns = new HashSet<>();
        Set<UUID> questionTurns = new HashSet<>();
        for (ConversationEntry row : rows) {
            UUID turnId = row.getTurnId();
            if (turnId != null
                    && row.getKind() == ConversationEntry.Kind.ANSWER
                    && !links(row).isEmpty()) {
                linkingTurns.add(turnId);
            }
            if (turnId != null && row.getKind() == ConversationEntry.Kind.USER) {
                questionTurns.add(turnId);
            }
        }
        Set<ConversationPiEntries.ShownCall> shownCalls =
                linkingTurns.isEmpty() ? Set.of() : entries.shownLinkCalls(workspaceId, linkingTurns);
        Map<UUID, List<ConversationLinkDTO>> links = links(conversation, rows, shownCalls);
        Map<UUID, ConversationTurn> questionTurnById = questionTurns.isEmpty()
                ? Map.of()
                : turns.findAllById(questionTurns).stream()
                        .filter(turn -> turn.getWorkspaceId() == workspaceId)
                        .collect(Collectors.toMap(ConversationTurn::getId, Function.identity()));
        Map<UUID, WeeklyDigestDTO> digests = digests(conversation, rows);
        Map<UUID, ConversationAnswerUseDTO> uses = uses(conversation, rows);
        Map<String, LaneAction> replies = actions.byKeys(
                workspaceId,
                rows.stream()
                        .filter(row -> row.getKind() == ConversationEntry.Kind.USER
                                && row.getSurface() == ConversationEntry.Surface.SLACK)
                        .map(row -> ConversationSlackReplies.replyKey(row.getId()))
                        .toList());
        List<ConversationEntryDTO> mapped = new ArrayList<>(rows.size());
        for (ConversationEntry row : rows) {
            UUID turnId = row.getTurnId();
            mapped.add(dto(
                    conversation,
                    row,
                    threads.get(row.getId()),
                    links.getOrDefault(row.getId(), List.of()),
                    row.getKind() == ConversationEntry.Kind.USER && turnId != null
                            ? questionTurnById.get(turnId)
                            : null,
                    digests.get(row.getId()),
                    slackDelivery(row, replies),
                    uses.get(row.getId())));
        }
        return mapped;
    }

    /**
     * What each Hephaestus message showed, in call order: the results, problems and prepared feedback of its successful link
     * calls. Each names its practice and the work it is about when the developer may still read them: a problem through
     * its result, and feedback by its own item and the practice of its results when it has one practice.
     */
    Map<UUID, List<ConversationLinkDTO>> links(
            Conversation conversation, List<ConversationEntry> rows, Set<ConversationPiEntries.ShownCall> shownCalls) {
        Map<UUID, List<ConversationLinkDTO>> shown = new HashMap<>();
        Map<UUID, Optional<AssessmentPort.Observation>> read = new HashMap<>();
        for (ConversationEntry row : rows) {
            UUID turnId = row.getTurnId();
            if (row.getKind() != ConversationEntry.Kind.ANSWER || row.isRedacted() || turnId == null) {
                continue;
            }
            List<ConversationLinkDTO> links = links(row).stream()
                    .filter(link -> shownCalls.contains(link.in(turnId)))
                    .map(link -> link(conversation, link, read))
                    .toList();
            if (!links.isEmpty()) {
                shown.put(row.getId(), links);
            }
        }
        return shown;
    }

    private ConversationLinkDTO link(
            Conversation conversation,
            ConversationPiEntries.Link link,
            Map<UUID, Optional<AssessmentPort.Observation>> read) {
        long workspaceId = conversation.getWorkspaceId();
        long accountId = conversation.getAccountId();
        return switch (link.kind()) {
            case RESULT ->
                observed(
                        ConversationLinkDTO.Kind.RESULT,
                        link,
                        read.computeIfAbsent(link.id(), id -> readable(conversation, id)));
            case PROBLEM ->
                observed(
                        ConversationLinkDTO.Kind.PROBLEM,
                        link,
                        assessments.observationOfProblem(workspaceId, accountId, link.id()));
            case FEEDBACK ->
                // The piece's words stay withheld while the reader cannot read its support, as its history reads it.
                feedback.find(workspaceId, link.id(), accountId)
                        .filter(FeedbackHistoryEntry::wordsAllowed)
                        .map(shown -> ConversationLinkDTO.available(
                                ConversationLinkDTO.Kind.FEEDBACK,
                                link.id(),
                                link.text(),
                                shown.practiceSlugs().size() == 1
                                        ? shown.practiceSlugs().getFirst()
                                        : null,
                                shown.itemId()))
                        .orElseGet(() -> ConversationLinkDTO.unavailable(ConversationLinkDTO.Kind.FEEDBACK, link.id()));
        };
    }

    private static ConversationLinkDTO observed(
            ConversationLinkDTO.Kind kind,
            ConversationPiEntries.Link link,
            Optional<AssessmentPort.Observation> observation) {
        return observation
                .map(result -> ConversationLinkDTO.available(
                        kind, link.id(), link.text(), result.practiceSlug(), result.itemId()))
                .orElseGet(() -> ConversationLinkDTO.unavailable(kind, link.id()));
    }

    private Optional<AssessmentPort.Observation> readable(Conversation conversation, UUID resultId) {
        return assessments.observation(conversation.getWorkspaceId(), conversation.getAccountId(), resultId);
    }

    /** The weekly digests among {@code rows} as they read now, rendered together, by entry id. */
    private Map<UUID, WeeklyDigestDTO> digests(Conversation conversation, List<ConversationEntry> rows) {
        List<UUID> ids = new ArrayList<>();
        List<WeeklyDigestPayload> payloads = new ArrayList<>();
        for (ConversationEntry row : rows) {
            if (row.getKind() != ConversationEntry.Kind.DIGEST || row.isRedacted()) {
                continue;
            }
            WeeklyDigestPayload.fromJson(row.getPayload(), objectMapper).ifPresent(payload -> {
                ids.add(row.getId());
                payloads.add(payload);
            });
        }
        List<WeeklyDigestFacts.Rendered> rendered =
                weeklyDigests.render(conversation.getWorkspaceId(), conversation.getAccountId(), payloads);
        Map<UUID, WeeklyDigestDTO> digests = new HashMap<>();
        for (int i = 0; i < ids.size(); i++) {
            digests.put(ids.get(i), rendered.get(i).digest());
        }
        return digests;
    }

    private static ConversationEntryDTO dto(
            Conversation conversation,
            ConversationEntry entry,
            @Nullable ConversationThreadSummaryDTO thread,
            List<ConversationLinkDTO> links,
            @Nullable ConversationTurn questionTurn,
            @Nullable WeeklyDigestDTO digest,
            ConversationEntry.@Nullable SlackDelivery slackDelivery,
            @Nullable ConversationAnswerUseDTO used) {
        return new ConversationEntryDTO(
                entry.getId(),
                entry.getConversationId(),
                conversation.getParentEntryId(),
                entry.getSeq(),
                switch (entry.getKind()) {
                    case USER -> ConversationEntryDTO.Kind.USER;
                    case DIGEST -> ConversationEntryDTO.Kind.DIGEST;
                    case ANSWER -> ConversationEntryDTO.Kind.ANSWER;
                    case TOOL_RESULT, SYSTEM, SUMMARY ->
                        throw new IllegalArgumentException("Only messages are shown, not " + entry.getKind());
                },
                entry.getSurface(),
                entry.getText(),
                entry.getRequestId(),
                entry.getTurnId(),
                questionTurn == null ? null : questionTurn.getStatus(),
                questionTurn == null ? null : questionTurn.getError(),
                entry.getCreatedAt(),
                entry.getEditedAt(),
                slackDelivery,
                entry.isRedacted(),
                entry.getVote(),
                links,
                thread,
                digest,
                used);
    }

    /**
     * What Hephaestus used for each answer among {@code rows}, by the id of the answer's last shown message over its whole
     * turn, so a page that holds only an earlier message of the answer gets none (ADR 0157 decision 8). A turn whose
     * messages hold no stored entry recorded nothing.
     */
    private Map<UUID, ConversationAnswerUseDTO> uses(Conversation conversation, List<ConversationEntry> rows) {
        long workspaceId = conversation.getWorkspaceId();
        Set<UUID> rowIds = new HashSet<>();
        Set<UUID> turnIds = new HashSet<>();
        for (ConversationEntry row : rows) {
            if (row.getTurnId() == null || row.getKind() != ConversationEntry.Kind.ANSWER || row.isRedacted()) continue;
            rowIds.add(row.getId());
            turnIds.add(row.getTurnId());
        }
        if (turnIds.isEmpty()) return Map.of();
        // The same rule as the timeline: a message shows when it has words or a link whose call succeeded. The answer's
        // last shown message gets the receipt, and the answer cites when any of its shown messages links.
        Set<ConversationPiEntries.ShownCall> shownCalls = entries.shownLinkCalls(workspaceId, turnIds);
        Map<UUID, UUID> anchors = new HashMap<>();
        Map<UUID, UUID> bases = new HashMap<>();
        Map<UUID, Boolean> recorded = new HashMap<>();
        Set<UUID> citing = new HashSet<>();
        for (ConversationEntry row : entries.findByWorkspaceIdAndConversationIdAndTurnIdInAndKindOrderBySeqAsc(
                workspaceId, conversation.getId(), turnIds, ConversationEntry.Kind.ANSWER)) {
            UUID turnId = row.getTurnId();
            if (turnId == null || row.isRedacted()) continue;
            recorded.merge(turnId, row.getPayload() != null, Boolean::logicalOr);
            boolean linked = links(row).stream().anyMatch(link -> shownCalls.contains(link.in(turnId)));
            if (linked) citing.add(turnId);
            if (!row.getText().isEmpty() || linked) {
                anchors.put(turnId, row.getId());
                UUID basis = row.getBasisId();
                if (basis == null) {
                    bases.remove(turnId);
                } else {
                    bases.put(turnId, basis);
                }
            }
        }
        anchors.values().retainAll(rowIds);
        if (anchors.isEmpty()) return Map.of();
        // The page holds only shown messages, so an assistant entry that holds only calls is read on its own.
        Map<UUID, List<ConversationAnswerUses.ToolUse>> calls = new HashMap<>();
        for (var call : entries.findOpeningCalls(workspaceId, conversation.getId(), anchors.keySet())) {
            calls.computeIfAbsent(call.getTurnId(), turn -> new ArrayList<>())
                    .add(new ConversationAnswerUses.ToolUse(call.getCallId(), call.getTool(), call.getPath()));
        }
        Map<UUID, List<ConversationAnswerUses.Outcome>> outcomes = new HashMap<>();
        if (!calls.isEmpty()) {
            for (var outcome : entries.findToolOutcomes(workspaceId, conversation.getId(), calls.keySet())) {
                outcomes.computeIfAbsent(outcome.getTurnId(), turn -> new ArrayList<>())
                        .add(new ConversationAnswerUses.Outcome(
                                outcome.getCallId(), outcome.getTool(), outcome.getError(), outcome.getErased()));
            }
        }
        var answered = turns.findAllById(anchors.keySet()).stream()
                .filter(turn -> turn.getWorkspaceId() == workspaceId)
                .toList();
        Set<UUID> fromPage = answered.stream()
                .filter(turn -> hasText(turn.getPageContext()))
                .map(ConversationTurn::getId)
                .collect(Collectors.toSet());
        // The answer's basis id is the id of the attempt that wrote it, so the attempt's basis edges are its sources.
        bases.keySet().retainAll(anchors.keySet());
        Map<UUID, List<AnswerSources.Source>> read =
                sources.of(conversation.getAccountId(), Set.copyOf(bases.values()));
        // Each page checks the attachments again, as the conversation's owner may read them now.
        Map<UUID, List<ConversationAnchors.Anchor>> stored = new HashMap<>();
        for (ConversationTurn turn : answered) {
            var anchorsOfTurn = ConversationAnchors.of(turn);
            if (!anchorsOfTurn.isEmpty()) stored.put(turn.getId(), anchorsOfTurn);
        }
        var attached = attachments.checkPage(workspaceId, conversation.getAccountId(), stored);
        Map<UUID, ConversationAnswerUseDTO> uses = new HashMap<>();
        anchors.forEach((turnId, anchor) -> {
            UUID basis = bases.get(turnId);
            uses.put(
                    anchor,
                    ConversationAnswerUses.of(
                                    recorded.getOrDefault(turnId, false),
                                    calls.getOrDefault(turnId, List.of()),
                                    outcomes.getOrDefault(turnId, List.of()),
                                    citing.contains(turnId),
                                    fromPage.contains(turnId),
                                    basis == null ? List.of() : read.getOrDefault(basis, List.of()))
                            .withAnchors(attached.getOrDefault(turnId, List.of()).stream()
                                    .map(ConversationAnchorUseDTO::of)
                                    .toList()));
        });
        return uses;
    }

    private static boolean hasText(@Nullable String text) {
        return text != null && !text.isBlank();
    }

    /** How a Slack question's reply stands: its outbox action, including its terminal outcome. */
    private static ConversationEntry.@Nullable SlackDelivery slackDelivery(
            ConversationEntry row, Map<String, LaneAction> replies) {
        if (row.getKind() != ConversationEntry.Kind.USER || row.getSurface() != ConversationEntry.Surface.SLACK)
            return null;
        return ConversationSlackReplies.delivery(replies.get(ConversationSlackReplies.replyKey(row.getId())));
    }

    /** The link tool calls with words in a Hephaestus message, in order. The app shows no link without words. */
    private static List<ConversationPiEntries.Link> links(ConversationEntry entry) {
        return entry.getKind() == ConversationEntry.Kind.ANSWER
                ? ConversationPiEntries.links(entry.getPayload()).stream()
                        .filter(ConversationPiEntries.Link::hasWords)
                        .toList()
                : List.of();
    }
}
