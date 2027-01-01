package de.tum.cit.aet.hephaestus.context.sync.inbox;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Lists the provider events that failed for good, and closes those that nobody will replay. */
@Service
@ConditionalOnServerRole
public class FailedEventService {
    private static final int MAX_PAGE = 100;

    private final ProviderEventStore store;

    public FailedEventService(ProviderEventStore store) {
        this.store = store;
    }

    @Transactional(readOnly = true)
    public CursorPageDTO<FailedEventDTO> listWorkspace(
            Long workspaceId, boolean closed, @Nullable String cursor, int size) {
        int capped = Math.clamp(size, 1, MAX_PAGE);
        return page(store.failedEvents(workspaceId, closed, idAfter(cursor), capped + 1), capped);
    }

    @Transactional
    public FailedEventDTO closeWorkspace(Long workspaceId, long id, FailedEventCloseReason reason, long actorId) {
        return found(store.close(workspaceId, id, reason, actorId));
    }

    @Transactional
    public FailedEventDTO reopenWorkspace(Long workspaceId, long id) {
        return found(store.reopen(workspaceId, id));
    }

    private static FailedEventDTO found(Optional<ProviderEventStore.FailedEvent> event) {
        return event.map(FailedEventDTO::from).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private static CursorPageDTO<FailedEventDTO> page(List<ProviderEventStore.FailedEvent> rows, int size) {
        boolean more = rows.size() > size;
        var page = rows.subList(0, Math.min(size, rows.size()));
        return new CursorPageDTO<>(
                page.stream().map(FailedEventDTO::from).toList(),
                more ? String.valueOf(page.getLast().id()) : null);
    }

    private static long idAfter(@Nullable String cursor) {
        if (cursor == null) {
            return 0;
        }
        try {
            return Long.parseLong(cursor);
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The cursor is not valid.", e);
        }
    }
}
