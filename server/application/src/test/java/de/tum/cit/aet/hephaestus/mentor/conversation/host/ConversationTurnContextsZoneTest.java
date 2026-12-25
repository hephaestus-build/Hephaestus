package de.tum.cit.aet.hephaestus.mentor.conversation.host;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelStarts;
import de.tum.cit.aet.hephaestus.mentor.context.WorkspaceContextBuilder;
import de.tum.cit.aet.hephaestus.mentor.conversation.BasisSourceEdge;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationBasis;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextPathBuilder;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSearch;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnContextStore;
import de.tum.cit.aet.hephaestus.mentor.conversation.sandbox.TurnAttempt;
import de.tum.cit.aet.hephaestus.mentor.conversation.sandbox.TurnContextLoads;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationClaims;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest.Access;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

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
    private ConversationSearch searches;

    @Mock
    private ConversationService conversations;

    @Mock
    private WorkspaceContextBuilder documents;

    private ConversationTurnContexts contexts;

    @BeforeEach
    void setUp() {
        contexts = new ConversationTurnContexts(
                mock(ConversationContextPathBuilder.class),
                situations,
                turns,
                searches,
                conversations,
                documents,
                mock(AssessmentPort.class),
                mock(ConversationClaims.class),
                new JsonMapper(),
                Clock.systemUTC(),
                mock(TurnContextLoads.class),
                mock(RunModelStarts.class));
    }

    private String searchedTime() {
        var conversation = mock(Conversation.class);
        when(conversation.rootId()).thenReturn(TURN.conversationId());
        when(conversations.require(TURN.workspaceId(), TURN.conversationId())).thenReturn(conversation);
        var query = new ConversationSearch.SearchQuery("review", ConversationSearch.SearchScope.THIS, null, null, 5);
        when(searches.searchForTurn(TURN.workspaceId(), TURN.turnId(), query))
                .thenReturn(List.of(new ConversationSearch.SearchHit(
                        UUID.randomUUID(),
                        TURN.conversationId(),
                        WRITTEN,
                        ConversationEntry.Surface.APP,
                        ConversationEntry.Kind.USER,
                        "a review")));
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

    /** An erasure cannot see a comment that is deleted by then, and no profile names the author of an unlinked commit. */
    @Test
    void shouldNameEveryoneWithARoleOnAFetchedItem() {
        String path = "inputs/context/issue/41.json";
        when(turns.readsEverySurface(TURN.workspaceId(), TURN.turnId())).thenReturn(true);
        when(situations.zone(TURN)).thenReturn(DEVELOPER_ZONE);
        when(documents.read(eq(TURN.workspaceId()), eq(TURN.accountId()), eq(path), eq(Access.FULL), any()))
                .thenAnswer(call -> {
                    ConversationContextRequest.Sources sources = call.getArgument(4);
                    sources.scmItem(41L, path);
                    sources.scmItem(42L, path);
                    return Optional.of(JsonNodeFactory.instance.objectNode());
                });
        when(turns.peopleOn(Set.of(41L, 42L))).thenReturn(Map.of(41L, Set.of(7L, 8L), 42L, Set.of(8L)));
        when(turns.withUnlinkedAuthors(Set.of(41L, 42L))).thenReturn(Set.of(42L));

        assertThat(contexts.document(TURN, path).orElseThrow().sources())
                .containsExactlyInAnyOrder(
                        new ConversationBasis.Source(BasisSourceEdge.SourceKind.PERSON, 7L, path),
                        new ConversationBasis.Source(BasisSourceEdge.SourceKind.PERSON, 8L, path),
                        new ConversationBasis.Source(BasisSourceEdge.SourceKind.SCM_ITEM, 42L, path));
    }
}
