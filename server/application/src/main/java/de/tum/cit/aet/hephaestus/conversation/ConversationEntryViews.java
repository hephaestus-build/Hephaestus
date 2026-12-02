package de.tum.cit.aet.hephaestus.conversation;

import de.tum.cit.aet.hephaestus.conversation.spi.AnswerSources;
import de.tum.cit.aet.hephaestus.core.action.AgentActions;
import de.tum.cit.aet.hephaestus.core.action.LaneAction;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackHistoryEntry;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.practices.weeklydigest.WeeklyDigestDTO;
import de.tum.cit.aet.hephaestus.practices.weeklydigest.WeeklyDigestFacts;
import de.tum.cit.aet.hephaestus.practices.weeklydigest.WeeklyDigestPayload;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceSupportResources;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Conversation entries as the app shows them. It reads any member's rows: the caller decides whose entries it maps.
 *
 * <p>A message in the main conversation carries a summary of its thread. A Hephaestus message shows what its successful
 * link tool calls showed: results, problems and prepared feedback, with where to read about them. A question carries
 * the outcome of its turn, so a stopped or failed turn survives a reload. A Slack question carries how its reply stands.
 * A weekly digest is rendered by {@link WeeklyDigestFacts}. An answer that shows a fixed reply carries it on its last
 * message, with the support resources as they read now.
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
    private final WorkspaceSupportResources supportResources;

    /** The messages among {@code rows} of one conversation that the app shows, as it shows them. */
    List<ConversationEntryDTO> shown(Conversation conversation, List<ConversationEntry> rows) {
        return dtos(conversation, rows).stream()
                .filter(ConversationEntryViews::shows)
                .toList();
    }

    /** A Hephaestus message shows only when it has text, shows feedback or shows a fixed reply. */
    static boolean shows(ConversationEntryDTO entry) {
        return entry.kind() != ConversationEntryDTO.Kind.ANSWER
                || !entry.text().isEmpty()
                || !entry.links().isEmpty()
                || entry.fixedReply() != null;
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
        Map<UUID, ConversationFixedReplyDTO> fixedReplies = fixedReplies(conversation, rows);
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
                    uses.get(row.getId()),
                    fixedReplies.get(row.getId())));
        }
        return mapped;
    }

    /**
     * What each Hephaestus message showed, in call order: the results, problems and prepared feedback of its successful link
     * calls. Each names its practice and the work it is about when the developer may still read them: a problem through
     * its result, and feedback by its own item and the practice of its results when it has one practice.
     */
    private Map<UUID, List<ConversationLinkDTO>> links(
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
            case RESULT -> {
                var result = read.computeIfAbsent(link.id(), id -> readable(conversation, id));
                yield new ConversationLinkDTO(
                        ConversationLinkDTO.Kind.RESULT,
                        link.id(),
                        link.text(),
                        result.map(AssessmentPort.Observation::practiceSlug).orElse(null),
                        result.map(AssessmentPort.Observation::itemId).orElse(null));
            }
            case PROBLEM -> {
                var result = assessments.observationOfProblem(workspaceId, accountId, link.id());
                yield new ConversationLinkDTO(
                        ConversationLinkDTO.Kind.PROBLEM,
                        link.id(),
                        link.text(),
                        result.map(AssessmentPort.Observation::practiceSlug).orElse(null),
                        result.map(AssessmentPort.Observation::itemId).orElse(null));
            }
            case FEEDBACK -> {
                var shown = feedback.find(workspaceId, link.id(), accountId);
                yield new ConversationLinkDTO(
                        ConversationLinkDTO.Kind.FEEDBACK,
                        link.id(),
                        link.text(),
                        shown.map(FeedbackHistoryEntry::practiceSlugs)
                                .filter(slugs -> slugs.size() == 1)
                                .map(List::getFirst)
                                .orElse(null),
                        shown.map(FeedbackHistoryEntry::itemId).orElse(null));
            }
        };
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
            @Nullable ConversationAnswerUseDTO used,
            @Nullable ConversationFixedReplyDTO fixedReply) {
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
                used,
                fixedReply);
    }

    /**
     * The fixed reply of each answer among {@code rows} that shows one, by the id of the message that holds the turn's
     * last {@code refer_to_people} call that succeeded ({@link ConversationPiEntries#fixedReply}). The end of that turn
     * stored no model words and no feedback ({@link ConversationPiEntries#withFixedReply}), so each of its messages reads
     * empty and has no {@code used}. The support text is read now, so an operator's change applies to earlier replies
     * too.
     */
    private Map<UUID, ConversationFixedReplyDTO> fixedReplies(Conversation conversation, List<ConversationEntry> rows) {
        Set<UUID> referring = new HashSet<>();
        for (ConversationEntry row : rows) {
            if (row.getTurnId() != null
                    && row.getKind() == ConversationEntry.Kind.ANSWER
                    && !row.isRedacted()
                    && !ConversationPiEntries.referrals(row.getPayload()).isEmpty()) {
                referring.add(row.getTurnId());
            }
        }
        if (referring.isEmpty()) return Map.of();
        long workspaceId = conversation.getWorkspaceId();
        Map<UUID, Set<String>> succeeded = new HashMap<>();
        for (var call : entries.findSucceededReferrals(workspaceId, referring)) {
            succeeded.computeIfAbsent(call.getTurnId(), turn -> new HashSet<>()).add(call.getCallId());
        }
        // The message with the turn's last successful call, whatever the order of rows.
        Map<UUID, FixedReplyAnchor> anchors = new HashMap<>();
        for (ConversationEntry row : rows) {
            UUID turnId = row.getTurnId();
            JsonNode payload = row.getPayload();
            if (turnId == null || payload == null || !referring.contains(turnId) || row.isRedacted()) continue;
            var kind = ConversationPiEntries.fixedReply(List.of(payload), succeeded.getOrDefault(turnId, Set.of()));
            if (kind != null) {
                anchors.merge(
                        turnId,
                        new FixedReplyAnchor(row, kind),
                        (earlier, later) -> earlier.row().getSeq() < later.row().getSeq() ? later : earlier);
            }
        }
        if (anchors.isEmpty()) return Map.of();
        boolean distress =
                anchors.values().stream().anyMatch(anchor -> anchor.kind() == ConversationFixedReplyDTO.Kind.DISTRESS);
        String support = distress ? supportResources.effectiveText(workspaceId) : null;
        Map<UUID, ConversationFixedReplyDTO> fixed = new HashMap<>();
        for (FixedReplyAnchor anchor : anchors.values()) {
            fixed.put(
                    anchor.row().getId(),
                    new ConversationFixedReplyDTO(
                            anchor.kind(), anchor.kind() == ConversationFixedReplyDTO.Kind.DISTRESS ? support : null));
        }
        return fixed;
    }

    /** The message of a turn that carries its fixed reply, and the reply's kind. */
    private record FixedReplyAnchor(ConversationEntry row, ConversationFixedReplyDTO.Kind kind) {}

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
                                outcome.getCallId(), outcome.getTool(), outcome.getError()));
            }
        }
        Set<UUID> fromPage = turns.findAllById(anchors.keySet()).stream()
                .filter(turn -> turn.getWorkspaceId() == workspaceId)
                .filter(turn -> hasText(turn.getPageContext()))
                .map(ConversationTurn::getId)
                .collect(Collectors.toSet());
        // The answer's basis id is the id of the attempt that wrote it, so the attempt's basis edges are its sources.
        bases.keySet().retainAll(anchors.keySet());
        Map<UUID, List<AnswerSources.Source>> read =
                sources.of(conversation.getAccountId(), Set.copyOf(bases.values()));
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
                            basis == null ? List.of() : read.getOrDefault(basis, List.of())));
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

    /** The link tool calls in a Hephaestus message, in order. */
    private static List<ConversationPiEntries.Link> links(ConversationEntry entry) {
        return entry.getKind() == ConversationEntry.Kind.ANSWER
                ? ConversationPiEntries.links(entry.getPayload())
                : List.of();
    }
}
