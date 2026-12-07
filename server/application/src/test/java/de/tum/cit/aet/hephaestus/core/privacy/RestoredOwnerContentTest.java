package de.tum.cit.aet.hephaestus.core.privacy;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.privacy.spi.ConversationEntriesDeleted;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredConversationDeletions;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredMentorDeletions;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredMessageDeletions;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredRecordDeletions;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredTeamProjects;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredTeamWork;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

@Tag("unit")
class RestoredOwnerContentTest {

    @Test
    void shouldReplayMentorIdsOneBoundedFactAtATime() {
        int limit = ConversationEntriesDeleted.MAX_IDS;
        var ids = IntStream.range(0, 2 * limit + 1).mapToObj(index -> new UUID(0, index)).toList();
        var first = ConversationEntriesDeleted.mentor(
                null, List.of(), List.of(), ids.subList(0, limit), List.of());
        var second = ConversationEntriesDeleted.mentor(
                null, List.of(), List.of(), ids.subList(limit, 2 * limit), List.of());
        var third = ConversationEntriesDeleted.mentor(
                null, List.of(), List.of(), List.of(), List.of(ids.getLast()));
        var jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<Long>>any(), eq(0L), anyInt()))
                .thenReturn(List.of(1L));
        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<Long>>any(), eq(1L), anyInt()))
                .thenReturn(List.of());
        var mentor = mock(RestoredMentorDeletions.class);
        var restored = new RestoredOwnerContent(
                jdbc,
                mock(RestoredMessageDeletions.class),
                mock(RestoredRecordDeletions.class),
                mock(RestoredTeamWork.class),
                mock(RestoredTeamProjects.class),
                mock(RestoredConversationDeletions.class),
                mentor);

        restored.deleteConversationsAgain(List.of(first, second, third));

        verify(mentor).deleteAgain(1L, first);
        verify(mentor).deleteAgain(1L, second);
        verify(mentor).deleteAgain(1L, third);
        verifyNoMoreInteractions(mentor);
    }
}
