package de.tum.cit.aet.hephaestus.organizations.membership.onboarding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.identities.people.People;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class MemberAiPreferencesAdapterTest extends BaseUnitTest {
    private final People accounts = mock(People.class);
    private final MemberAiPreferencesAdapter preferences = new MemberAiPreferencesAdapter(accounts);

    @Test
    void shouldCarryTheAccountChoiceOfTheDeveloper() {
        when(accounts.find(10L))
                .thenReturn(Optional.of(new People.AccountView(
                        10L, Account.Status.ACTIVE, "Developer", AiChoice.NO_AI, Instant.now(), true)));

        assertThat(preferences.forDeveloper(10L).choice()).isEqualTo(AiChoice.NO_AI);
        assertThat(preferences.forDeveloper(10L).permitsAi()).isFalse();
    }

    @Test
    void shouldPermitAnAccountThatHasNotAnswered() {
        when(accounts.find(10L))
                .thenReturn(Optional.of(
                        new People.AccountView(10L, Account.Status.UNCLAIMED, "Roster developer", null, null, true)));

        assertThat(preferences.forDeveloper(10L).choice()).isNull();
        assertThat(preferences.forDeveloper(10L).permitsAi()).isTrue();
    }

    @Test
    void shouldRejectMissingAccountInsteadOfTreatingItAsUnanswered() {
        assertThatThrownBy(() -> preferences.forDeveloper(10L)).isInstanceOf(EntityNotFoundException.class);
    }
}
