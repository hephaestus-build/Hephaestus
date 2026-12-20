package de.tum.cit.aet.hephaestus.mentor.agent.conversation.host;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelStarts;
import de.tum.cit.aet.hephaestus.mentor.agent.context.WorkspaceContextBuilder;
import de.tum.cit.aet.hephaestus.mentor.agent.conversation.sandbox.TurnAttempt;
import de.tum.cit.aet.hephaestus.mentor.agent.conversation.sandbox.TurnContextLoads;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextPathBuilder;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnContextStore;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.ConversationClaims;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import tools.jackson.databind.json.JsonMapper;

/** Only a turn with full access reads the developer's time zone. A restricted turn reads its times in the default zone. */
class ConversationTurnContextsZoneTest extends BaseUnitTest {

    private static final TurnAttempt TURN =
            new TurnAttempt(UUID.randomUUID(), 7L, 11L, UUID.randomUUID(), 1, UUID.randomUUID());
    private static final ZoneId DEVELOPER_ZONE = ZoneId.of("Pacific/Auckland");
    private static final Instant WRITTEN = Instant.parse("2026-12-18T10:15:00Z");

    @Mock
    private TurnSituation situations;

    @Mock
    private ConversationTurnContextStore turns;

    @Mock
    private ConversationEntryService entries;

    @Mock
    private ConversationService conversations;

    private ConversationTurnContexts contexts;

    @BeforeEach
    void setUp() {
        contexts = new ConversationTurnContexts(
                mock(ConversationContextPathBuilder.class),
                situations,
                turns,
                entries,
                conversations,
                mock(WorkspaceContextBuilder.class),
                mock(AssessmentPort.class),
                mock(ConversationClaims.class),
                new JsonMapper(),
                Clock.systemUTC(),
                mock(TurnContextLoads.class),
                mock(RunModelStarts.class));
        var conversation = mock(Conversation.class);
        when(conversation.rootId()).thenReturn(TURN.conversationId());
        when(conversations.require(TURN.workspaceId(), TURN.conversationId())).thenReturn(conversation);
        var query = new ConversationEntryService.SearchQuery(
                "review", ConversationEntryService.SearchScope.THIS, null, null, 5);
        when(entries.searchForTurn(TURN.workspaceId(), TURN.turnId(), query))
                .thenReturn(List.of(new ConversationEntryService.SearchHit(
                        UUID.randomUUID(),
                        TURN.conversationId(),
                        WRITTEN,
                        ConversationEntry.Surface.APP,
                        ConversationEntry.Kind.USER,
                        "a review")));
    }

    private String searchedTime() {
        var query = new ConversationEntryService.SearchQuery(
                "review", ConversationEntryService.SearchScope.THIS, null, null, 5);
        return contexts.search(TURN, query).getFirst().createdAt();
    }

    @Test
    void shouldNotAskARestrictedTurnsTimeZone() {
        when(turns.readsEverySurface(TURN.workspaceId(), TURN.turnId())).thenReturn(false);

        assertThat(searchedTime()).isEqualTo(ContextTimes.local(WRITTEN, AccountDirectory.DEFAULT_TIME_ZONE));
        verify(situations, never()).zone(any());
    }

    @Test
    void shouldReadAFullTurnsTimesInTheDevelopersZone() {
        when(turns.readsEverySurface(TURN.workspaceId(), TURN.turnId())).thenReturn(true);
        when(situations.zone(TURN)).thenReturn(DEVELOPER_ZONE);

        assertThat(searchedTime()).isEqualTo(ContextTimes.local(WRITTEN, DEVELOPER_ZONE));
    }
}
