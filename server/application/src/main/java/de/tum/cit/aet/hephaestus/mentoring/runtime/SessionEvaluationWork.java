package de.tum.cit.aet.hephaestus.mentoring.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.evaluation.ConditionalOnEvaluation;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationWork;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;

/**
 * An open turn, an unread wake and a call that a session still owes are only in its own store, so each session answers
 * for itself.
 */
@Component
@ConditionalOnEvaluation
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class SessionEvaluationWork implements EvaluationWork.Outside {
    /** Nothing is open, or the session is closed. */
    private static final Set<String> QUIET = Set.of("waiting", "canceled");

    private final PersonalSessionRuntime runtime;
    private final SessionRecordRepository sessions;
    private final OwnerScope owners;
    private final TransactionTemplate transactions;

    @Override
    public List<EvaluationWork.Item> items(List<Long> workspaceIds) {
        var addresses = new LinkedHashMap<String, Long>();
        transactions.executeWithoutResult(status -> {
            for (long workspace : workspaceIds)
                owners.inWorkspaceJob(
                        workspace,
                        () -> sessions.findAddresses(workspace).forEach(address -> addresses.put(address, workspace)));
        });
        var items = new ArrayList<EvaluationWork.Item>();
        addresses.forEach((address, workspace) -> {
            String state = state(workspace, address);
            if (!QUIET.contains(state)) items.add(new EvaluationWork.Item("session", address, state, null));
        });
        return items;
    }

    /** The state that the session gives. Without an answer nobody knows it, and that is never quiet. */
    private String state(long workspace, String address) {
        if (!runtime.isPresent()) return "UNKNOWN";
        try {
            var reply = runtime.requireClient()
                    .post(
                            "control",
                            workspace,
                            "session:" + address,
                            "system",
                            "status",
                            PersonalSessionOperations.body(address)
                                    .put("op", "status")
                                    .put("generation", 1));
            // An erased session has no store that can hold work.
            if ("gone".equals(reply.path("reason").asString(""))) return "canceled";
            return reply.path("value").path("state").asString("UNKNOWN");
        } catch (RestClientException unavailable) {
            return "UNKNOWN";
        }
    }
}
