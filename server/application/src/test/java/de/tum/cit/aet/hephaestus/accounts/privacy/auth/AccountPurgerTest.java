package de.tum.cit.aet.hephaestus.accounts.privacy.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.signin.audit.SignInErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.AccountErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.AuditErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.RecordingPrivacyJournal;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.beans.factory.ObjectProvider;

/** The purge of an account's rows records the account erasure in the purge's transaction. */
class AccountPurgerTest extends BaseUnitTest {
    @Mock
    private ObjectProvider<AccountErasure> personErasure;

    @Test
    void shouldRecordTheAccountErasureWhenThePurgeDeletesTheAccountRows() {
        var erasures = mock(AccountErasureRepository.class);
        var journal = new RecordingPrivacyJournal();
        var modules = mock(AccountErasure.class);
        when(personErasure.getObject()).thenReturn(modules);
        var purger = new AccountPurger(
                mock(AccountRepository.class),
                erasures,
                personErasure,
                journal,
                mock(AuditErasure.class),
                mock(ActorPlaces.class),
                mock(SignInErasure.class));

        purger.purgeInCurrentTransaction(5L);

        // A module reads the identities of the account, so they go after its references.
        var order = inOrder(modules, erasures);
        order.verify(modules).eraseReferences(5L);
        order.verify(erasures).deleteIdentities(5L);
        assertThat(journal.facts())
                .containsExactly(
                        new RecordingPrivacyJournal.Fact(PrivacyJournalKind.ACCOUNT_ERASED, Map.of("accountId", 5L)));
    }
}
