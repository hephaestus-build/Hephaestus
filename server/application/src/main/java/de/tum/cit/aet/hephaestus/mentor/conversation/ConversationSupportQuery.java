package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivateContent;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Reads one turn in the transaction where the support share bound the person's account. */
@NamedInterface("conversation-support")
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ConversationSupportQuery {
    private final ConversationTurnRepository turns;
    private final ConversationEntryRepository entries;

    @NamedInterface("conversation-support")
    public record Diagnostics(
            UUID turnId,
            UUID runId,
            ConversationTurn.Surface surface,
            ConversationTurn.Status status,
            int attempt,
            ConversationTurn.@Nullable FailureReason failureReason,
            @Nullable String failedCall,
            @Nullable Integer failedCallStatus,
            Instant queuedAt,
            @Nullable Instant startedAt,
            @Nullable Instant finishedAt) {}

    @NamedInterface("conversation-support")
    @PrivateContent
    public record Message(UUID entryId, boolean question, String text, Instant createdAt) {}

    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public Optional<Diagnostics> diagnostics(long workspaceId, long accountId, UUID turnId) {
        return turns.findByIdAndWorkspaceId(turnId, workspaceId)
                .filter(turn -> turn.getAccountId() == accountId)
                .map(turn -> new Diagnostics(
                        turn.getId(),
                        turn.getRunId(),
                        turn.getSurface(),
                        turn.getStatus(),
                        turn.getAttempt(),
                        turn.getStatus() == ConversationTurn.Status.FAILED
                                ? ConversationTurn.FailureReason.of(turn.getFailureCause())
                                : null,
                        turn.getFailedCall(),
                        turn.getFailedCallStatus(),
                        turn.getQueuedAt(),
                        turn.getStartedAt(),
                        turn.getFinishedAt()));
    }

    /** Only a share that includes text needs the messages, in ledger order. */
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public List<Message> messages(long workspaceId, long accountId, UUID turnId) {
        return entries.findTurnMessages(workspaceId, accountId, turnId).stream()
                .map(entry -> new Message(
                        entry.id(), entry.kind() == ConversationEntry.Kind.USER, entry.text(), entry.createdAt()))
                .toList();
    }
}
