package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalReadiness;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAppQuestionRepository.NewQuestion;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorPlaceRepository.Coordinates;
import de.tum.cit.aet.hephaestus.mentor.spi.AppQuestions;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.platform.persistence.StorableText;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stores the questions that a person asks outside a workspace, and deletes them. {@link MentorIntake#openAppQuestion}
 * opens each question's request; this class stores its words.
 *
 * <p>Lock order: the person-data write fence, then the readiness check, which locks the account before any mentor row,
 * then the authority capture, then the account's owner row, which serializes the person's asks, stops and deletes, then
 * each source, its request and its attempts. So a refused or a busy ask writes nothing. A retry is looked for twice:
 * before readiness, because a stored question is stored whatever the model can do now, and again under the owner row,
 * which a concurrent first ask holds.
 */
@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class MentorAppQuestions implements AppQuestions {
    private final MentorAppQuestionRepository questions;
    private final MentorSourceRepository rows;
    private final MentorPlaceRepository places;
    private final MentorAttempts attempts;
    private final MentorIntake intake;
    private final PersonDataWriteFence fence;
    private final OwnerScope owners;
    private final MentorAuthorization authorization;
    private final PersonalModelAdmission model;
    private final WorkspaceSummaryQuery workspaces;
    private final PrivacyJournal journal;
    private final Clock clock;

    @Override
    @Transactional
    public Ask ask(long account, UUID clientEventId, String text) {
        if (text.isBlank() || text.codePointCount(0, text.length()) > MAX_TEXT || !StorableText.isStorable(text))
            throw new IllegalArgumentException("A question has 1 to " + MAX_TEXT + " storable code points");
        if (!fence.holdForAccountWrite(account)) return new Ask.Unavailable();
        owners.ofJob(account);
        String event = clientEventId.toString();
        var earlier = questions.asked(account, event).orElse(null);
        if (earlier != null) return replay(earlier, text);
        PersonalReadiness readiness = model.status(account);
        if (readiness != PersonalReadiness.READY) return new Ask.NotReady(readiness);
        UUID known = places.findPersonal(account).orElseGet(UUID::randomUUID);
        ScopeStamp stamp;
        switch (authorization.captureApp(account, MentorIntake.appAudience(known), null)) {
            case MentorAuthorization.Capture.Stamped(ScopeStamp stamped) -> stamp = stamped;
            case MentorAuthorization.Capture.Refused _ -> {
                return new Ask.Unavailable();
            }
            case MentorAuthorization.Capture.Busy _ -> {
                return new Ask.Busy();
            }
        }
        var _ = rows.insertOwner(account);
        var _ = rows.lockOwner(account);
        earlier = questions.asked(account, event).orElse(null);
        if (earlier != null) return replay(earlier, text);

        Instant now = clock.instant();
        if (questions.waiting(account, now) >= MAX_WAITING) return new Ask.TooManyWaiting();
        var _ = places.insertPlace(known, account, new Coordinates(MentorPlace.Kind.APP, null, null, null, null), now);
        // A concurrent first ask may have created the place while the owner row was free.
        UUID place = places.findPersonal(account).orElseThrow();
        UUID request = intake.openAppQuestion(account, place, event, stamp, now);
        UUID question = UUID.randomUUID();
        var _ = questions.insertQuestion(
                new NewQuestion(question, account, place, event, request, places.nextSeq(account, place), text, now));
        return new Ask.Asked(request, question, false);
    }

    @Override
    @Transactional
    public boolean stop(long account, UUID questionId) {
        if (!holdOwner(account)) return false;
        var asked = questions.questions(account, questionId);
        for (var question : asked) {
            if (attempts.endLive(account, question.requestId())) {
                var _ = rows.stop(question.requestId(), account, MentorRequest.DeliveryFence.STOPPED.name());
            }
        }
        return !asked.isEmpty();
    }

    @Override
    @Transactional
    public boolean delete(long account, UUID questionId) {
        return holdOwner(account) && withdraw(account, questions.questions(account, questionId));
    }

    @Override
    @Transactional
    public boolean deleteConversation(long account) {
        return holdOwner(account) && withdraw(account, questions.questions(account, null));
    }

    @Override
    @Transactional(readOnly = true)
    public List<Message> messages(long account) {
        owners.ofJob(account);
        var rows = questions.exported(account);
        Map<Long, WorkspaceSummaryQuery.WorkspaceSummary> named = workspaces.findAllByIds(rows.stream()
                .map(MentorAppQuestionRepository.Exported::workspaceId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet()));
        return rows.stream()
                .map(row -> new Message(
                        row.workspaceId() == null || !named.containsKey(row.workspaceId())
                                ? null
                                : named.get(row.workspaceId()).slug(),
                        row.placeId(),
                        row.transport(),
                        MentorMessage.Kind.valueOf(row.kind()) == MentorMessage.Kind.ANSWER,
                        row.text(),
                        row.createdAt()))
                .toList();
    }

    /**
     * Deletes again, after a restore, the questions that the person deleted. False when the restore has none of them. It
     * asks no write fence: the restored account can be blocked or restricted, and the words must go all the same.
     */
    @Transactional
    public boolean deleteAgain(long account, Collection<UUID> requestIds) {
        owners.ofJob(account);
        // Every question has an owner row, so an account without one has nothing to delete.
        if (rows.lockOwner(account).isEmpty()) return false;
        List<MentorAppQuestionRepository.Withdrawn> restored = questions.restored(account, requestIds);
        erase(account, restored);
        return !restored.isEmpty();
    }

    /** The journal names the requests, so a restored backup deletes them again. */
    private boolean withdraw(long account, List<MentorAppQuestionRepository.Withdrawn> withdrawn) {
        if (withdrawn.isEmpty()) return false;
        erase(account, withdrawn);
        journal.record(
                PrivacyJournalKind.PERSONAL_QUESTIONS_DELETED,
                Map.of(
                        "accountId",
                        account,
                        "requestIds",
                        withdrawn.stream()
                                .map(MentorAppQuestionRepository.Withdrawn::requestId)
                                .toList()));
        return true;
    }

    /** Each source stays as a tombstone without words, so a retry with its client event id does not ask again. */
    private void erase(long account, List<MentorAppQuestionRepository.Withdrawn> withdrawn) {
        if (withdrawn.isEmpty()) return;
        for (var question : withdrawn) {
            var _ = rows.markDeleted(question.sourceId(), account);
            var _ = attempts.endLive(account, question.requestId());
            var _ = rows.stop(question.requestId(), account, MentorRequest.DeliveryFence.SOURCE_DELETED.name());
        }
        var _ = questions.deleteMessages(
                account,
                withdrawn.stream()
                        .map(MentorAppQuestionRepository.Withdrawn::requestId)
                        .toList());
    }

    private boolean holdOwner(long account) {
        if (!fence.holdForAccountWrite(account)) return false;
        owners.ofJob(account);
        return rows.lockOwner(account).isPresent();
    }

    private static Ask replay(MentorAppQuestionRepository.Asked earlier, String text) {
        @Nullable UUID question = earlier.questionId();
        return question == null || !text.equals(earlier.text())
                ? new Ask.IdReused()
                : new Ask.Asked(earlier.requestId(), question, true);
    }
}
