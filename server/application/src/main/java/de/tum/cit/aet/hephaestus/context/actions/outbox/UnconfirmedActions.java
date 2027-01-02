package de.tum.cit.aet.hephaestus.context.actions.outbox;

import de.tum.cit.aet.hephaestus.context.actions.outbox.UnconfirmedActionController.UnconfirmedActionDTO;
import de.tum.cit.aet.hephaestus.context.actions.outbox.UnconfirmedActionController.UnconfirmedActionResult;
import de.tum.cit.aet.hephaestus.context.actions.spi.IntegrationActions.Source;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** Actions in a connected tool whose outcome nobody knows. An admin can look again, and nothing here sends. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class UnconfirmedActions {
    private static final Logger log = LoggerFactory.getLogger(UnconfirmedActions.class);

    private final AgentActionRepository actions;
    private final ActionStore store;
    private final IntegrationOutbox outbox;
    private final ObjectMapper mapper;

    CursorPageDTO<UnconfirmedActionDTO> list(long workspaceId, long connectionId, @Nullable UUID after, int size) {
        var start = after == null ? new UUID(0, 0) : after;
        var rows = actions.unproven(workspaceId, connectionId, start, size + 1);
        List<UnconfirmedActionDTO> page = rows.stream()
                .limit(size)
                .map(row -> {
                    var source = mapper.readValue(row.getSource(), Source.class);
                    return new UnconfirmedActionDTO(
                            row.getId(),
                            outbox.operation(source).orElse(null),
                            source.undo(),
                            Long.parseLong(source.requireItem()),
                            row.getEndedAt());
                })
                .toList();
        return new CursorPageDTO<>(
                page, rows.size() > size ? page.getLast().id().toString() : null);
    }

    UnconfirmedActionResult check(long workspaceId, long connectionId, UUID id) {
        var row = actions.unproven(workspaceId, connectionId, id)
                .orElseThrow(() -> new EntityNotFoundException("Unconfirmed action", id.toString()));
        CheckResult.Decision proof;
        try {
            proof = outbox.look(workspaceId, row.getPayload());
        } catch (RuntimeException failed) {
            // The class only: a provider's message can quote what it read.
            log.atWarn()
                    .addKeyValue("event.name", "action.look.failed")
                    .addKeyValue("action.id", id)
                    .addKeyValue("error.type", failed.getClass().getName())
                    .log("The provider did not say whether an action happened");
            return UnconfirmedActionResult.UNKNOWN;
        }
        store.prove(new ActionRef(id, workspaceId, outbox.kind(), row.getIdempotencyKey()), proof, new ActionOwners() {
            @Override
            public void hold(ActionRef action) {
                outbox.holdOwner(action);
            }

            @Override
            public void ended(ActionEnded ended) {
                outbox.ended(ended);
            }
        });
        return switch (proof) {
            case CheckResult.Found _ -> UnconfirmedActionResult.DONE;
            case CheckResult.Absent _ -> UnconfirmedActionResult.NOT_DONE;
            case CheckResult.Located _, CheckResult.Unprovable _, CheckResult.Unknown _ ->
                UnconfirmedActionResult.UNKNOWN;
        };
    }
}
