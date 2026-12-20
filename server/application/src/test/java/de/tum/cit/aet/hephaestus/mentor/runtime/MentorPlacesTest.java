package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.AuthorityGenerations;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * What the workspace place read answers for each membership hold. The database cases are in
 * {@link MentorPlaceStoreIntegrationTest}.
 */
@Tag("unit")
class MentorPlacesTest {
    private static final long ACCOUNT = 11;
    private static final long WORKSPACE = 21;

    private final MentorPlaceRepository repository = mock(MentorPlaceRepository.class);
    private final AuthorityGenerations authority = mock(AuthorityGenerations.class);
    private final MentorPlaces places = new MentorPlaces(repository, authority);

    @Test
    void shouldAnswerBusyWithoutReadingThePlaceWhileAWriterHoldsTheWorkspaceRow() {
        when(authority.holdMember(WORKSPACE, ACCOUNT)).thenReturn(new Hold.Busy<>());

        assertThat(places.workspace(ACCOUNT, WORKSPACE)).isEqualTo(new Hold.Busy<UUID>());
        verifyNoInteractions(repository);
    }

    @Test
    void shouldAnswerMissingWithoutReadingThePlaceWhenThePersonIsNoMember() {
        when(authority.holdMember(WORKSPACE, ACCOUNT)).thenReturn(Hold.missing());

        assertThat(places.workspace(ACCOUNT, WORKSPACE)).isEqualTo(Hold.missing());
        verifyNoInteractions(repository);
    }

    @Test
    void shouldAnswerMissingWhenAMemberHasNoPlaceUnderTheMount() {
        when(authority.holdMember(WORKSPACE, ACCOUNT)).thenReturn(new Hold.Held<>(4L));
        when(repository.findInWorkspace(ACCOUNT, WORKSPACE)).thenReturn(Optional.empty());

        assertThat(places.workspace(ACCOUNT, WORKSPACE)).isEqualTo(Hold.missing());
    }
}
