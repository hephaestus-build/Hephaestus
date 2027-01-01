package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import org.mockito.invocation.InvocationOnMock;

/** Gives a mock of the session rows the time that each session must still end. */
final class MarkedSessions {
    private record Mark(Instant from, Instant to, List<Long> items) {
        Mark with(Mark other) {
            var both = new TreeSet<>(items);
            both.addAll(other.items);
            return new Mark(
                    from.isBefore(other.from) ? from : other.from,
                    to.isAfter(other.to) ? to : other.to,
                    items.isEmpty() || other.items.isEmpty() ? List.of() : List.copyOf(both));
        }
    }

    private final Map<String, Mark> marks = new HashMap<>();

    MarkedSessions(SessionRecordRepository sessions) {
        doAnswer(call -> marks.merge(call.getArgument(1), mark(call), Mark::with))
                .when(sessions)
                .markCopiesOf(anyLong(), any(), any(), any(), any());
        when(sessions.findByWorkspaceIdAndAddress(anyLong(), any()))
                .thenAnswer(call -> Optional.of(row(call.getArgument(0), call.getArgument(1))));
        doAnswer(call -> marks.remove(call.<String>getArgument(1), mark(call)))
                .when(sessions)
                .confirmCopies(anyLong(), any(), any(), any(), any());
    }

    private static Mark mark(InvocationOnMock call) {
        return new Mark(call.getArgument(2), call.getArgument(3), List.of(call.<Long[]>getArgument(4)));
    }

    boolean isMarked(String address) {
        return marks.containsKey(address);
    }

    SessionRecord row(long workspace, String address) {
        var mark = marks.get(address);
        var row = mock(SessionRecord.class);
        when(row.getWorkspaceId()).thenReturn(workspace);
        when(row.getAddress()).thenReturn(address);
        // A mock gives 0 for a Long, and a shared session has no account.
        when(row.getAccountId())
                .thenReturn(
                        address.startsWith("personal:")
                                ? Long.valueOf(address.substring(address.indexOf('/') + 1))
                                : null);
        if (mark != null) {
            when(row.getCopiesGoneFrom()).thenReturn(mark.from());
            when(row.getCopiesGoneTo()).thenReturn(mark.to());
            if (!mark.items().isEmpty())
                when(row.getCopiesGoneItems())
                        .thenReturn(
                                mark.items().stream().mapToLong(Long::longValue).toArray());
        }
        return row;
    }
}
