package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account.Status;
import de.tum.cit.aet.hephaestus.accounts.identities.people.People;
import de.tum.cit.aet.hephaestus.accounts.identities.people.People.AccountView;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.TogetherCalls;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@Tag("unit")
class PlacePeopleTest {
    private static final PersonIdentity SIGNED_IN = new PersonIdentity(3, "ana", null);
    private static final PersonIdentity UNCLAIMED = new PersonIdentity(3, "lee", null);
    private static final PersonIdentity ERASED = new PersonIdentity(3, "kim", null);
    private static final PersonIdentity UNCLEAR = new PersonIdentity(3, "sam", null);
    private static final PersonIdentity UNKNOWN = new PersonIdentity(3, "max", null);

    private final PersonIdentityResolver identities = mock(PersonIdentityResolver.class);
    private final People accounts = mock(People.class);
    private final TogetherCalls together = mock(TogetherCalls.class);
    private final PlacePeople people = new PlacePeople(identities, accounts, together);

    private static AccountView account(long id, Status status) {
        return new AccountView(id, status, "", null, null, true);
    }

    /** The name in the session is the one that an erasure and a claim use. */
    @Test
    void namesAnAccountAndSaysThatItAppearsInThePlace() {
        when(identities.accountFor(any())).thenReturn(Optional.empty());
        when(identities.accountFor(SIGNED_IN)).thenReturn(Optional.of(7L));
        when(identities.accountFor(UNCLAIMED)).thenReturn(Optional.of(9L));
        when(identities.accountFor(ERASED)).thenReturn(Optional.of(5L));
        when(identities.accountFor(UNCLEAR)).thenThrow(new ResponseStatusException(HttpStatus.CONFLICT));
        when(accounts.findAll(any()))
                .thenReturn(Map.of(
                        7L, account(7, Status.ACTIVE),
                        9L, account(9, Status.UNCLAIMED),
                        5L, account(5, Status.DELETING)));
        var all = Set.of(SIGNED_IN, UNCLAIMED, ERASED, UNCLEAR, UNKNOWN);

        var here = people.subjects(1, "shared:42", all);
        assertThat(here).containsEntry(SIGNED_IN, "7").containsEntry(UNCLAIMED, "tool:9");
        assertThat(List.of(ERASED, UNCLEAR, UNKNOWN))
                .extracting(here::get)
                .doesNotHaveDuplicates()
                .allMatch(subject -> subject.matches("writer:[0-9a-f]{64}"));

        assertThat(people.subjects(1, "shared:42", all)).isEqualTo(here);
        assertThat(people.subjects(1, "shared:43", Set.of(UNKNOWN)).get(UNKNOWN))
                .isNotEqualTo(here.get(UNKNOWN));
        verify(together, times(2)).appears(1, "shared:42", List.of("7", "tool:9"));
        verifyNoMoreInteractions(together);
    }
}
