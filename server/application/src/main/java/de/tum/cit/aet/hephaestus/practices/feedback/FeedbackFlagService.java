package de.tum.cit.aet.hephaestus.practices.feedback;

import de.tum.cit.aet.hephaestus.core.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountDirectory.AccountView;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.FeedbackFlagReaderDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.FeedbackFlagRequestDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.OwnFeedbackFlagDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.OwnFeedbackFlagStateDTO;
import de.tum.cit.aet.hephaestus.practices.metrics.PracticeTrustMeters;
import de.tum.cit.aet.hephaestus.practices.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceAdministratorLocks;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional
class FeedbackFlagService {
    private final FeedbackRecipientAccess recipientAccess;
    private final FeedbackVisibilityService visibility;
    private final CurrentDeveloperLookup developer;
    private final PersonDataWriteFence privacy;
    private final PrivacyJournal journal;
    private final FeedbackFlagRepository flags;
    private final AccountMembershipQuery memberships;
    private final WorkspaceAdministratorLocks administratorLocks;
    private final AccountDirectory accounts;
    private final Clock clock;
    private final PracticeTrustMeters trust;

    @Transactional(readOnly = true)
    public List<FeedbackFlagReaderDTO> readers(long workspaceId, UUID feedbackId) {
        long developerId = developer.currentDeveloperIdElseThrow();
        var feedback = recipientAccess.requireShown(workspaceId, feedbackId, developerId, false);
        requireFlaggable(feedback);
        var readers = memberships.administratorAccountIds(workspaceId);
        var people = accounts.findAll(readers);
        return readers.stream()
                .map(people::get)
                .filter(Objects::nonNull)
                .filter(AccountView::active)
                .map(reader -> new FeedbackFlagReaderDTO(
                        Long.toString(reader.id()), reader.displayName(), reader.id() == developerId))
                .toList();
    }

    @Transactional(readOnly = true)
    public OwnFeedbackFlagStateDTO current(long workspaceId, UUID feedbackId) {
        long developerId = developer.currentDeveloperIdElseThrow();
        recipientAccess.requireShown(workspaceId, feedbackId, developerId, false);
        return new OwnFeedbackFlagStateDTO(active(workspaceId, feedbackId)
                .map(flag -> flag.view(developerId))
                .orElse(null));
    }

    public OwnFeedbackFlagDTO send(long workspaceId, UUID feedbackId, FeedbackFlagRequestDTO request) {
        long developerId = developer.currentDeveloperIdElseThrow();
        requireWritable(developerId);
        var feedback = recipientAccess.requireShown(workspaceId, feedbackId, developerId, true);
        requireFlaggable(feedback);
        var readers = administratorLocks
                .holdAdministratorAccountIds(workspaceId)
                .orElseThrow(FeedbackFlagService::readersChanged);
        var ids = readers.stream().map(String::valueOf).collect(Collectors.toSet());
        if (!ids.equals(Set.copyOf(request.readerIds()))) {
            throw readersChanged();
        }
        if (readers.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "No workspace admins can read this flag.");
        }
        var active = active(workspaceId, feedbackId);
        String cleaned = DeveloperTextSanitizer.sanitize(request.note());
        var note = cleaned.isBlank() ? null : cleaned;
        if (active.isPresent()) {
            var flag = active.get();
            if (flag.readerCount() == readers.size()
                    && Objects.equals(flag.note(), note)
                    && flag.readerIds().equals(Set.copyOf(readers))) {
                return flag.view(developerId);
            }
            throw new ResponseStatusException(HttpStatus.CONFLICT, "You already sent a flag for this feedback.");
        }
        UUID flagId = UUID.randomUUID();
        Instant at = clock.instant();
        flags.insertFlag(workspaceId, flagId, feedbackId, at, note, readers.size());
        flags.insertReaders(
                workspaceId, flagId, readers.stream().map(String::valueOf).collect(Collectors.joining(",", "{", "}")));
        TransactionCallbacks.afterCommit(trust::flagged);
        var saved = new ActiveFlag(at, note, readers.size(), readerNames(readers));
        return saved.view(developerId);
    }

    public void withdraw(long workspaceId, UUID feedbackId) {
        long developerId = developer.currentDeveloperIdElseThrow();
        requireWritable(developerId);
        recipientAccess.requireShown(workspaceId, feedbackId, developerId, true);
        var at = clock.instant();
        var kind = PrivacyJournalKind.FEEDBACK_FLAG_WITHDRAWN;
        var withdrawn = flags.withdraw(workspaceId, feedbackId, at);
        if (withdrawn.isPresent()) {
            journal.record(kind, Map.of("workspaceId", workspaceId, "flagId", withdrawn.get(), "decidedAt", at));
        } else {
            flags.lastWithdrawal(workspaceId, feedbackId)
                    .ifPresent(
                            flag -> journal.confirmPending(kind, Map.of("workspaceId", workspaceId, "flagId", flag)));
        }
    }

    private Optional<ActiveFlag> active(long workspaceId, UUID feedbackId) {
        var rows = flags.findActiveReaders(workspaceId, feedbackId);
        if (rows.isEmpty()) return Optional.empty();
        var first = rows.getFirst();
        var readerIds = rows.stream()
                .map(FeedbackFlagRepository.ActiveFlagReader::accountId)
                .filter(Objects::nonNull)
                .toList();
        return Optional.of(
                new ActiveFlag(first.flaggedAt(), first.note(), first.readerCount(), readerNames(readerIds)));
    }

    private List<AccountView> readerNames(List<Long> readerIds) {
        if (readerIds.isEmpty()) return List.of();
        var people = accounts.findAll(readerIds);
        return readerIds.stream()
                .map(people::get)
                .filter(Objects::nonNull)
                .filter(reader -> !reader.erased())
                .toList();
    }

    private record ActiveFlag(Instant flaggedAt, @Nullable String note, int readerCount, List<AccountView> readers) {
        OwnFeedbackFlagDTO view(long developerId) {
            List<String> names = new ArrayList<>();
            readers.forEach(reader -> names.add(reader.id() == developerId ? "you" : reader.displayName()));
            names.addAll(Collections.nCopies(readerCount - readers.size(), "a former admin"));
            return new OwnFeedbackFlagDTO(note, flaggedAt, List.copyOf(names));
        }

        Set<Long> readerIds() {
            return readers.stream().map(AccountView::id).collect(Collectors.toUnmodifiableSet());
        }
    }

    private void requireFlaggable(Feedback feedback) {
        if (feedback.getState() == FeedbackState.REPLACED) {
            String message = feedback.getDestination() == FeedbackDestination.ON_WORK
                    ? "This feedback was edited."
                    : "Newer feedback replaced this feedback.";
            throw new ResponseStatusException(HttpStatus.CONFLICT, message);
        }
        if (visibility.withdrawn(feedback.getWorkspaceId(), feedback.getId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This feedback was withdrawn.");
        }
    }

    private void requireWritable(long developerId) {
        if (!privacy.holdForAccountWrite(developerId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Your account cannot change feedback flags.");
        }
    }

    private static ResponseStatusException readersChanged() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "The readers changed. Check them again.");
    }
}
