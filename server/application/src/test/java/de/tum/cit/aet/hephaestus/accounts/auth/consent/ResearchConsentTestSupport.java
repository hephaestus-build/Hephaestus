package de.tum.cit.aet.hephaestus.accounts.auth.consent;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import org.springframework.context.ApplicationContext;

/**
 * A {@link ConsentService} for a named study, built over the context's real ledger so tests in other
 * packages share the cached application context instead of configuring one with a study.
 */
public final class ResearchConsentTestSupport {

    /** The lock of the classes that ask what is owed: the check writes on every open research dataset. */
    public static final String REMOVAL_CHECK = "the removal check of the research datasets";

    private ResearchConsentTestSupport() {}

    public static ConsentService forOrganization(ApplicationContext context, String organization) {
        return new ConsentService(
                context.getBean(ConsentDecisionRepository.class),
                context.getBean(AccountRepository.class),
                new ConsentProperties(organization),
                mock(PrivacyJournal.class));
    }

    public static String wordingVersion() {
        return ConsentService.WORDING_VERSION;
    }
}
