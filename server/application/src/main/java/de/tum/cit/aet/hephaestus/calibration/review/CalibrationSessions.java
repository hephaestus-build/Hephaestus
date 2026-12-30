package de.tum.cit.aet.hephaestus.calibration.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.calibration.review.dto.CalibrationDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.CalibrationDTO.CalibrationSessionViewDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowDrafts;
import de.tum.cit.aet.hephaestus.reviews.review.CalibrationTrials;
import de.tum.cit.aet.hephaestus.reviews.runtime.TrialHistory;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class CalibrationSessions {
    private final OwnerScope owners;
    private final PersonDataCopyFence fence;
    private final Removals removals;
    private final WorkspaceLocks workspaces;
    private final EntityManager em;
    private final TransactionTemplate transactions;
    private final StandingWorkspaceAccess access;
    private final WorkflowDrafts drafts;
    private final CalibrationTrials trials;
    private final TrialHistory history;
    private final Clock clock;
    private final RuntimeClient client;
    private final JsonMapper json;

    static IllegalArgumentException denied() {
        return new IllegalArgumentException("denied");
    }

    <T> T held(long ws, long account, UUID id, boolean allowStopped, Function<CalibrationSession, T> action) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(account);
            var row = em.find(CalibrationSession.class, id, LockModeType.PESSIMISTIC_WRITE);
            if (row == null
                    || row.getWorkspaceId() != ws
                    || row.getAccountId() != account
                    || (!allowStopped && row.isStopped())
                    || !access.mayAdminister(ws, account)) throw denied();
            if (row.getCaseId() != null) trials.pin(ws, account, row.getCaseId());
            return action.apply(row);
        }));
    }

    void scope(long ws, long account, UUID id, String workflow, UUID saved) {
        held(ws, account, id, false, row -> {
            if (!workflow.equals(row.getWorkflowKey()) || !saved.equals(row.getCaseId())) throw denied();
            return true;
        });
    }

    CalibrationSessionViewDTO open(long ws, long account, CalibrationDTO.OpenDTO input) {
        drafts.read(ws, account, input.workflow(), null, false);
        var source = input.sourceRun() == null ? null : history.read(ws, account, input.sourceRun());
        if (source != null
                && (!source.workflow().equals(input.workflow())
                        || (input.caseId() != null && !input.caseId().equals(source.caseId())))) throw denied();
        var saved = source == null ? input.caseId() : source.caseId();
        if (saved != null) trials.pin(ws, account, saved);
        var id = UUID.nameUUIDFromBytes(
                ("calibration/" + ws + "/" + account + "/" + input.requestKey()).getBytes(StandardCharsets.UTF_8));
        transactions.executeWithoutResult(status -> {
            fence.holdForCapture();
            owners.ofJob(account);
            if (workspaces.lockActive(ws).isEmpty()
                    || !removals.holdForAccount(account, Removals.AccountWrite.RECORD)
                    || !access.mayAdminister(ws, account)) throw denied();
            if (saved != null) trials.pin(ws, account, saved);
            var row = em.find(CalibrationSession.class, id);
            if (row == null)
                em.persist(new CalibrationSession(
                        id, ws, account, input.workflow(), saved, input.sourceRun(), clock.instant()));
            else if (row.getAccountId() != account
                    || row.getWorkspaceId() != ws
                    || !row.getWorkflowKey().equals(input.workflow())
                    || !Objects.equals(saved, row.getCaseId())
                    || !Objects.equals(input.sourceRun(), row.getSourceRun()))
                throw new IllegalArgumentException("conflict");
        });
        return event(ws, account, id, "open", null, input.requestKey());
    }

    private JsonNode post(String op, CalibrationSession row, String key, JsonNode body) {
        var reply = client.post(
                op,
                row.getWorkspaceId(),
                "calibration:" + row.getId(),
                "account:" + row.getAccountId(),
                1,
                "OPERATIONAL",
                key,
                body);
        if (!reply.path("ok").asBoolean(false)) throw new IllegalArgumentException("conflict");
        return reply.required("value");
    }

    CalibrationSessionViewDTO event(long ws, long account, UUID id, String kind, @Nullable String text, UUID key) {
        var row = held(ws, account, id, true, s -> {
            if (kind.equals("stop") || kind.equals("resume")) s.stop(kind.equals("stop"));
            if (s.isStopped() && kind.equals("say")) throw denied();
            return s;
        });
        var body = json.createObjectNode();
        body.putObject("to").put("kind", "calibration").put("id", id.toString());
        body.putObject("cause")
                .put("id", key.toString())
                .put("source", "admin")
                .put("at", clock.instant().toString());
        var event = body.putObject("event").put("kind", kind);
        if (text != null) event.put("text", text);
        if (kind.equals("open")) {
            event.put("workflow", row.getWorkflowKey());
            if (row.getCaseId() != null) event.put("caseId", String.valueOf(row.getCaseId()));
            if (row.getSourceRun() != null) event.put("sourceRun", String.valueOf(row.getSourceRun()));
        }
        post("event", row, key.toString(), body);
        if (kind.equals("stop")) history.stopSession(ws, account, id);
        return view(ws, account, id);
    }

    CalibrationSessionViewDTO view(long ws, long account, UUID id) {
        var row = held(ws, account, id, true, Function.identity());
        var body = json.createObjectNode().put("after", 0);
        body.putObject("owner").put("kind", "calibration").put("id", id.toString());
        var response = post("inspect", row, id.toString(), body);
        var messages = response.required("messages")
                .valueStream()
                .map(n -> json.treeToValue(n, CalibrationDTO.MessageDTO.class))
                .toList();
        return held(
                ws,
                account,
                id,
                true,
                current -> new CalibrationSessionViewDTO(
                        id,
                        current.getWorkflowKey(),
                        current.getCaseId(),
                        current.getSourceRun(),
                        response.required("state").asString(),
                        response.required("position").asLong(),
                        messages));
    }
}
