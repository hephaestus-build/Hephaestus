package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemWriterSource;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.RoleHolder;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class ReviewWritersTest extends BaseUnitTest {
    private static final PersonIdentity WRITER = new PersonIdentity(3L, "writer", null);
    private static final PersonIdentity COLLEAGUE = new PersonIdentity(3L, "colleague", null);

    @Mock
    private PersonIdentityResolver identities;

    @Mock
    private ReviewModelBindings bindings;

    @Mock
    private ItemWriterSource source;

    private ReviewWriters writers;

    @BeforeEach
    void setUp() {
        writers = new ReviewWriters(identities, bindings);
        lenient().when(identities.accountFor(WRITER)).thenReturn(Optional.of(5L));
        lenient().when(identities.accountFor(COLLEAGUE)).thenReturn(Optional.of(6L));
        lenient().when(bindings.choiceExcludesReadyModel(1L, List.of(5L))).thenReturn(true);
    }

    @Test
    void shouldNameTheAuthorOfAPullRequestAndNobodyWhoOnlyHoldsAnotherRole() {
        assertThat(writers.refusing(source, work("github.pull_request", holder(AboutRole.AUTHOR, WRITER))))
                .containsExactly(5L);
        assertThat(writers.refusing(
                        source,
                        work(
                                "github.pull_request",
                                holder(AboutRole.AUTHOR, COLLEAGUE),
                                holder(AboutRole.MERGER, WRITER))))
                .isEmpty();
    }

    @Test
    void shouldNameTheReviewerOfASubmittedReviewAndNotTheAuthorOfItsPullRequest() {
        assertThat(writers.refusing(
                        source,
                        work(
                                "github.pull_request_review",
                                holder(AboutRole.AUTHOR, COLLEAGUE),
                                holder(AboutRole.REVIEWER, WRITER))))
                .containsExactly(5L);
        assertThat(writers.refusing(
                        source,
                        work(
                                "github.pull_request_review",
                                holder(AboutRole.AUTHOR, WRITER),
                                holder(AboutRole.REVIEWER, COLLEAGUE))))
                .isEmpty();
    }

    /** Another address of the same team can link the person when this one does not. */
    @Test
    void shouldFindTheWriterThroughAnotherAddressOfTheirTeam() {
        when(identities.accountFor(WRITER)).thenReturn(Optional.empty());
        when(identities.accountsAtOtherAddresses(WRITER)).thenReturn(List.of(5L));

        assertThat(writers.refusing(source, work("github.pull_request", holder(AboutRole.AUTHOR, WRITER))))
                .containsExactly(5L);
    }

    @Test
    void shouldNameNobodyWhenAnIdentityHasMoreThanOneOwner() {
        when(identities.accountFor(WRITER)).thenThrow(new ResponseStatusException(HttpStatus.CONFLICT));

        assertThat(writers.refusing(source, work("github.pull_request", holder(AboutRole.AUTHOR, WRITER))))
                .isEmpty();
    }

    @Test
    void shouldAskTheSourceAboutTheRefusingWritersOnlyAndKeepWorkThatSomebodyElseAlsoWrote() {
        var thread = work("slack.thread", holder(AboutRole.AUTHOR, WRITER), holder(AboutRole.AUTHOR, COLLEAGUE));
        when(source.hasOtherWriters(thread, Set.of(WRITER))).thenReturn(true);

        assertThat(writers.refusing(source, thread)).isEmpty();
        verify(source).hasOtherWriters(thread, Set.of(WRITER));
    }

    @Test
    void shouldPassOnTheAnswerOfASourceThatRefusesTheWork() {
        var document = work("outline.document", holder(AboutRole.AUTHOR, WRITER));
        when(source.hasOtherWriters(document, Set.of(WRITER)))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Document is not available"));

        assertThatThrownBy(() -> writers.refusing(source, document)).isInstanceOf(ItemCaptureException.class);
    }

    @Test
    void shouldNotAskTheSourceWhenNoWriterRefuses() {
        assertThat(writers.refusing(source, work("outline.document", holder(AboutRole.AUTHOR, COLLEAGUE))))
                .isEmpty();
        verify(source, never()).hasOtherWriters(any(), any());
    }

    /** An attempt asks about its own model, whatever else is ready in the workspace. */
    @Test
    void shouldAskTheGivenQuestionInsteadOfTheReadyModels() {
        var work = work("github.pull_request", holder(AboutRole.AUTHOR, COLLEAGUE));

        assertThat(writers.refusing(source, work, account -> account == 6L)).containsExactly(6L);
        assertThat(writers.refusing(source, work, account -> account == 5L)).isEmpty();
    }

    private static RoleHolder holder(AboutRole role, PersonIdentity person) {
        return new RoleHolder(role, person, true, false);
    }

    private static ItemSnapshot work(String kind, RoleHolder... holders) {
        return ItemFixtures.snapshot(new ItemRef(1L, 2L, new ItemKind(kind), null), Map.of())
                .roles(List.of(holders))
                .build();
    }
}
