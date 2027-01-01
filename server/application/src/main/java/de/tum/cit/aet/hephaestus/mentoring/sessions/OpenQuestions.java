package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * Whether a question that a session sent is still one that it may ask. An erasure tells each session to end what it
 * wrote, and then erases the questions that are stored. A question on its way is in neither place.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class OpenQuestions {
    private final PersonalSessionRuntime runtime;
    private final SessionRecordRepository sessions;
    private final OwnerScope owners;
    private final TransactionTemplate transactions;

    /**
     * Begins before the question is used, with no transaction, because it asks the session. An erasure writes the row
     * of the session before it tells the session and after the session confirms. So an erasure that the session heard
     * of before this is in the answer of the session, and every later one changes the row.
     *
     * @param call the key of the call that brings the question
     * @return for the transaction that stores the question. It holds the row, so that an erasure that comes then waits
     *     for the stored question and erases it
     */
    BooleanSupplier begin(long workspace, String session, String call) {
        var before = Objects.requireNonNull(transactions.execute(status -> {
            owners.ofWorkspaceJob(workspace);
            return sessions.holdVersion(workspace, session);
        }));
        if (before.isEmpty() || !waits(workspace, session, call)) return () -> false;
        return () -> sessions.holdVersion(workspace, session).equals(before);
    }

    /** A session that ended a turn does not wait for its calls. */
    private boolean waits(long workspace, String session, String call) {
        var body = PersonalSessionOperations.body(session);
        body.putObject("query").put("op", "waits").put("call", call);
        try {
            return PersonalSessionOperations.value(runtime.requireClient()
                            .post(
                                    "inspect",
                                    workspace,
                                    "session:" + session,
                                    "system",
                                    UUID.randomUUID().toString(),
                                    body))
                    .required("page")
                    .required("value")
                    .booleanValue();
        } catch (ResponseStatusException failure) {
            if (PersonalSessionOperations.erased(failure)) return false;
            throw failure;
        }
    }
}
