package de.tum.cit.aet.hephaestus.mentoring.runtime;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** Gives a mock of the session rows the time that each session must still end. */
final class MarkedSessions {
    private record Mark(Instant from, Instant to) {}

    private final Map<String, Mark> marks = new HashMap<>();

    MarkedSessions(SessionRecordRepository sessions) {
        doAnswer(call -> marks.merge(
                        call.getArgument(1),
                        new Mark(call.getArgument(2), call.getArgument(3)),
                        (one, two) -> new Mark(
                                one.from().isBefore(two.from()) ? one.from() : two.from(),
                                one.to().isAfter(two.to()) ? one.to() : two.to())))
                .when(sessions)
                .markCopiesOf(anyLong(), any(), any(), any());
        when(sessions.findByWorkspaceIdAndAddress(anyLong(), any()))
                .thenAnswer(call -> Optional.of(row(call.getArgument(0), call.getArgument(1))));
        doAnswer(call -> marks.remove(
                        call.<String>getArgument(1), new Mark(call.getArgument(2), call.getArgument(3))))
                .when(sessions)
                .confirmCopies(anyLong(), any(), any(), any());
    }

    boolean isMarked(String address) {
        return marks.containsKey(address);
    }

    SessionRecord row(long workspace, String address) {
        var mark = marks.get(address);
        var row = mock(SessionRecord.class);
        when(row.getWorkspaceId()).thenReturn(workspace);
        when(row.getAddress()).thenReturn(address);
        if (address.startsWith("mentor:"))
            when(row.getAccountId()).thenReturn(Long.parseLong(address.substring(address.indexOf('/') + 1)));
        if (mark != null) {
            when(row.getCopiesGoneFrom()).thenReturn(mark.from());
            when(row.getCopiesGoneTo()).thenReturn(mark.to());
        }
        return row;
    }
}
