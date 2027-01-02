package de.tum.cit.aet.hephaestus.mentoring.sessions.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.queries.AdmittedWorkItemDTO;
import de.tum.cit.aet.hephaestus.context.queries.VisibleWork;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationLinkDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Opened;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Outcome;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.OwnCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Work;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ConversationLinksTest extends BaseUnitTest {
    private static final long WORKSPACE = 11;
    private static final long READER = 7;
    private static final UUID OPEN = UUID.fromString("26ca21eb-34b3-4668-9816-edc4de0b0dde");
    private static final UUID CLOSED = UUID.fromString("36ca21eb-34b3-4668-9816-edc4de0b0dde");
    private static final UUID GONE = UUID.fromString("46ca21eb-34b3-4668-9816-edc4de0b0dde");

    private final JsonMapper json = new JsonMapper();
    private final OwnChecks own = mock(OwnChecks.class);
    private final VisibleWork work = mock(VisibleWork.class);
    private final ConversationLinks links = new ConversationLinks(own, work);

    @BeforeEach
    void signIn() {
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("token")
                        .header("alg", "none")
                        .subject(Long.toString(READER))
                        .jti(UUID.randomUUID().toString())
                        .build()));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private static Opened check(long item) {
        var check = new OwnCheck(
                UUID.randomUUID(),
                UUID.randomUUID(),
                item,
                "Does a test fail without the change?",
                Outcome.MET,
                null,
                null,
                Instant.EPOCH,
                null,
                List.of("tests", "reviews"),
                new Work(item, "#" + item, null, null));
        return new Opened(check, false, List.of(), List.of());
    }

    private JsonNode stored(UUID... ids) {
        var rows = json.createArrayNode();
        for (var id : ids)
            rows.addObject().put("kind", "CHECK").put("id", id.toString()).put("text", "Words of " + id);
        return rows;
    }

    @Test
    void shouldShowTheWordsOnlyWhileTheReaderMayReadTheCheckAndTheItemOnlyWhileTheyMayOpenIt() {
        var open = check(42L);
        var closed = check(43L);
        when(own.one(WORKSPACE, READER, OPEN)).thenReturn(Optional.of(open));
        when(own.one(WORKSPACE, READER, CLOSED)).thenReturn(Optional.of(closed));
        when(own.one(WORKSPACE, READER, GONE)).thenReturn(Optional.empty());
        var reference = mock(ProviderReference.Visible.class);
        var item = mock(AdmittedWorkItemDTO.class);
        when(item.reference()).thenReturn(reference);
        when(work.shown(eq(WORKSPACE), any(), eq(List.of(42L, 43L)))).thenReturn(Map.of(42L, item));

        assertThat(links.shown(WORKSPACE, stored(OPEN, CLOSED, GONE)))
                .containsExactly(
                        new ConversationLinkDTO(
                                ConversationLinkDTO.Kind.CHECK,
                                OPEN,
                                true,
                                "Words of " + OPEN,
                                "tests",
                                42L,
                                reference,
                                false),
                        new ConversationLinkDTO(
                                ConversationLinkDTO.Kind.CHECK,
                                CLOSED,
                                true,
                                "Words of " + CLOSED,
                                "tests",
                                null,
                                null,
                                true),
                        new ConversationLinkDTO(
                                ConversationLinkDTO.Kind.CHECK, GONE, false, null, null, null, null, false));
    }

    @Test
    void shouldAskNothingForAMessageWithoutLinks() {
        assertThat(links.shown(WORKSPACE, json.createArrayNode())).isEmpty();
        assertThat(links.shown(WORKSPACE, json.missingNode())).isEmpty();
        verifyNoInteractions(own, work);
    }
}
