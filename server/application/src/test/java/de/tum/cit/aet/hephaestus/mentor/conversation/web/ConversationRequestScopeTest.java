package de.tum.cit.aet.hephaestus.mentor.conversation.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.web.AccountPrincipal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLinkDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationThreadDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationWorkLinks;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.contract.OpenableItems;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** The work that the messages of a conversation name for the signed-in person. */
class ConversationRequestScopeTest extends BaseUnitTest {
    private static final long WORKSPACE = 7;
    private static final long PERSON = 9;

    private final OpenableItems tools = mock(OpenableItems.class);
    private final ConversationRequestScope scope =
            new ConversationRequestScope(mock(OwnerScope.class), new ConversationWorkLinks(tools));

    @BeforeEach
    void signIn() {
        AccountPrincipal principal = mock();
        when(principal.sessionId()).thenReturn(UUID.randomUUID());
        when(principal.accountId()).thenReturn(PERSON);
        SecurityContextHolder.getContext()
                .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldNameOnlyTheWorkOfAThreadThatThePersonCanOpenNow() {
        var opening = mock(OpenableItems.Opening.class);
        when(opening.items()).thenReturn(Set.of(421L));
        when(tools.open(WORKSPACE, PERSON, Set.of(421L, 433L))).thenReturn(opening);
        var conversation = UUID.randomUUID();
        var thread = new ConversationThreadDTO(
                message(421L), conversation, new CursorPageDTO<>(List.of(message(433L), message(null)), "older"));

        var shown = scope.withOpenWork(WORKSPACE, thread);

        assertThat(shown.conversationId()).isEqualTo(conversation);
        assertThat(shown.replies().nextCursor()).isEqualTo("older");
        assertThat(Stream.concat(Stream.of(shown.parent()), shown.replies().content().stream()))
                .allSatisfy(entry -> assertThat(entry.text()).isEqualTo("An answer."))
                .flatExtracting(ConversationEntryDTO::links)
                .extracting(
                        ConversationLinkDTO::itemId,
                        ConversationLinkDTO::itemUnavailable,
                        ConversationLinkDTO::available,
                        ConversationLinkDTO::text,
                        ConversationLinkDTO::practiceSlug)
                .containsExactly(
                        tuple(421L, false, true, "Say why.", "explain-decisions"),
                        tuple(null, true, true, "Say why.", "explain-decisions"),
                        tuple(null, false, true, "Say why.", "explain-decisions"));
    }

    @Test
    void shouldAskNoToolWhenNoMessageNamesWork() {
        var page = new CursorPageDTO<>(List.of(message(null)), null);
        assertThat(scope.withOpenWork(WORKSPACE, page)).isEqualTo(page);
        verifyNoInteractions(tools);
    }

    private static ConversationEntryDTO message(@Nullable Long item) {
        return new ConversationEntryDTO(
                UUID.randomUUID(),
                UUID.randomUUID(),
                null,
                1,
                ConversationEntryDTO.Kind.ANSWER,
                ConversationEntry.Surface.APP,
                "An answer.",
                null,
                UUID.randomUUID(),
                null,
                null,
                Instant.EPOCH,
                null,
                null,
                false,
                null,
                List.of(new ConversationLinkDTO(
                        ConversationLinkDTO.Kind.FEEDBACK,
                        UUID.randomUUID(),
                        true,
                        "Say why.",
                        "explain-decisions",
                        item,
                        false)),
                null,
                null,
                0);
    }
}
