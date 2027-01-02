package de.tum.cit.aet.hephaestus.learning.entry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.contract.OpenableItems;
import de.tum.cit.aet.hephaestus.learning.LearningKind;
import de.tum.cit.aet.hephaestus.learning.LearningRefDTO;
import de.tum.cit.aet.hephaestus.learning.LearningSource;
import de.tum.cit.aet.hephaestus.learning.LearningState;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningContentDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningEntryDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningPlaceDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

/** An example can lie in an item that not every reader can open. Account 1 can open item 7, and nobody item 8. */
@Tag("unit")
class LearningPagesTest {
    private static final WorkspaceContext CTX = new WorkspaceContext(5L, "team", "Team", null, null, Set.of());

    private final OpenableItems items = mock(OpenableItems.class);
    private final LearningReads reads = mock(LearningReads.class);
    private final LearningPlaces places = new LearningPlaces(items);
    private final LearningPages pages = new LearningPages(reads, places);

    @BeforeEach
    void items() {
        var nothing = opening(Set.of());
        var seven = opening(Set.of(7L));
        when(items.open(anyLong(), anyLong(), any())).thenReturn(nothing);
        when(items.open(5L, 1L, Set.of(7L))).thenReturn(seven);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldShowAPlaceOnlyToWhoCanOpenIt() {
        var place = new LearningPlaceDTO("7", "file", "docs/review.md");
        var stored = example(place);
        when(reads.stored(eq(CTX), eq("our-example"))).thenReturn(stored);

        signIn(1);
        assertThat(pages.entry(CTX, "our-example")).isEqualTo(stored);

        signIn(2);
        var closed = pages.entry(CTX, "our-example");
        assertThat(closed.place()).isNull();
        assertThat(closed.placeHidden()).isTrue();
        assertThat(closed).isEqualTo(stored.withoutPlace());
        assertThat(closed.name()).isEqualTo("Our example");
    }

    @Test
    void shouldRefuseToPointOthersToAnItemThatTheAdminCannotOpen() {
        signIn(1);

        assertThatCode(() -> places.requireOpen(CTX, content(new LearningPlaceDTO("7", null, null))))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> places.requireOpen(CTX, content(new LearningPlaceDTO("8", null, null))))
                .hasMessageContaining("You cannot open this item");
    }

    private static OpenableItems.Opening opening(Set<Long> open) {
        var opening = mock(OpenableItems.Opening.class);
        when(opening.items()).thenReturn(open);
        return opening;
    }

    private static void signIn(long account) {
        var token = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(Long.toString(account))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(token, null));
    }

    private static LearningContentDTO content(LearningPlaceDTO place) {
        return new LearningContentDTO(
                "Our example", "One of ours.", null, List.of(), null, null, LearningSource.ITEM, null, place);
    }

    private static LearningEntryDTO example(LearningPlaceDTO place) {
        return LearningEntryDTO.of(
                new LearningRefDTO(
                        "our-example",
                        LearningKind.RESOURCE,
                        LearningType.EXAMPLE,
                        "Our example",
                        LearningState.ACTIVE),
                content(place),
                null,
                null,
                1,
                Instant.EPOCH,
                List.of(),
                List.of());
    }
}
