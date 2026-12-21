package de.tum.cit.aet.hephaestus.accounts.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonProviderInstanceRegistered;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.hibernate.Session;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class IdentityProviderLookupIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IdentityProviderLookup lookup;

    @Autowired
    private SqlStatementCounter statements;

    @Autowired
    private IdentityProviderLookup.Registration registration;

    @Autowired
    private SharedEventRecorder events;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void shouldRequireTheWritersTransactionForProviderRegistration() {
        String url = "https://mirror-" + UUID.randomUUID() + ".example.test";
        assertThatThrownBy(() -> registration.createIdentityProvider(IdentityProviderType.GITLAB, url))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> registration.registerIdentityProvider(IdentityProviderType.GITLAB, url))
                .isInstanceOf(IllegalTransactionStateException.class);
        var source = new PersonSourceNamespace("GITLAB", url);
        assertThatThrownBy(() -> registration.ensureSource(source))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(lookup.findId(IdentityProviderType.GITLAB, url)).isEmpty();
    }

    /** A mirror's provider row is a new instance row too, so it is registered once and inherits the restrictions. */
    @Test
    void shouldRetainTheMirrorProviderSpellingAndRegisterItsInstance() {
        String spelling = "HTTPS://mirror-" + UUID.randomUUID() + ".example.test:443/";
        long id = registration.createIdentityProvider(IdentityProviderType.GITLAB, spelling);
        assertThat(lookup.findId(IdentityProviderType.GITLAB, spelling)).contains(id);
        assertThat(lookup.findById(id))
                .contains(new IdentityProviderLookup.Provider(id, IdentityProviderType.GITLAB, spelling));
        assertThat(events.stream(
                        PersonProviderInstanceRegistered.class, PersonProviderInstanceRegistered::providerId, id))
                .hasSize(1);
    }

    @Test
    void shouldReuseOnlyTheExactSignInIssuerWhenItsHostServesMultipleRealms() {
        String origin = "https://issuer-" + UUID.randomUUID() + ".example.test";
        long first = registration.registerIdentityProvider(IdentityProviderType.OIDC, origin + "/first");
        long second = registration.registerIdentityProvider(IdentityProviderType.OIDC, origin + "/second");

        assertThat(second).isNotEqualTo(first);
        assertThat(registration.registerIdentityProvider(IdentityProviderType.OIDC, origin + "/first"))
                .isEqualTo(first);
        assertThat(lookup.findId(IdentityProviderType.OIDC, origin + "/second")).contains(second);
    }

    @Test
    void shouldReadEachRequestedProviderWithoutLoadingEntitiesAndRejectAnIncompleteBatch() {
        var session = Objects.requireNonNull(entityManager).unwrap(Session.class);
        String url = "https://batch-" + UUID.randomUUID() + ".example.test";
        long first = registration.createIdentityProvider(IdentityProviderType.GITLAB, url);
        long second = registration.createIdentityProvider(IdentityProviderType.GITHUB, url);
        session.clear();

        var batch = statements.measure(() -> lookup.requireByIds(Set.of(first, second)));
        assertThat(batch.statements()).isOne();
        assertThat(batch.value())
                .hasSize(2)
                .containsEntry(first, new IdentityProviderLookup.Provider(first, IdentityProviderType.GITLAB, url))
                .containsEntry(second, new IdentityProviderLookup.Provider(second, IdentityProviderType.GITHUB, url));
        assertThat(session.getStatistics().getEntityCount()).isZero();
        assertThat(lookup.requireByIds(Set.of())).isEmpty();
        providers.deleteById(second);
        providers.flush();
        assertThatThrownBy(() -> lookup.requireByIds(Set.of(first, second)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldReadProviderMetadataAndOmitADeletedProvider() {
        var session = Objects.requireNonNull(entityManager).unwrap(Session.class);
        String serverUrl = "https://lookup-" + UUID.randomUUID() + ".example.test";
        var provider = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, serverUrl));
        long id = Objects.requireNonNull(provider.getId());
        session.clear();
        assertThat(lookup.findById(id))
                .contains(new IdentityProviderLookup.Provider(id, IdentityProviderType.GITLAB, serverUrl));
        assertThat(lookup.findId(IdentityProviderType.GITLAB, serverUrl)).contains(id);
        assertThat(lookup.findId(IdentityProviderType.GITHUB, serverUrl)).isEmpty();
        assertThat(session.getStatistics().getEntityCount()).isZero();
        providers.deleteById(id);
        providers.flush();
        assertThat(lookup.findById(id)).isEmpty();
    }

    @Test
    void shouldPreferTheExactOriginAndStillReadARetainedAlias() {
        var session = Objects.requireNonNull(entityManager).unwrap(Session.class);
        String origin = "https://namespace-" + UUID.randomUUID() + ".example.test";
        var alias = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, origin + "/"));
        long aliasId = Objects.requireNonNull(alias.getId());
        session.clear();

        assertThat(lookup.findByOrigin(IdentityProviderType.GITLAB, origin))
                .contains(new IdentityProviderLookup.Provider(aliasId, IdentityProviderType.GITLAB, origin + "/"));
        assertThat(lookup.findByOrigin(IdentityProviderType.GITHUB, origin)).isEmpty();

        var exact = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, origin));
        long exactId = Objects.requireNonNull(exact.getId());
        session.clear();
        assertThat(lookup.findByOrigin(IdentityProviderType.GITLAB, origin))
                .contains(new IdentityProviderLookup.Provider(exactId, IdentityProviderType.GITLAB, origin));
        assertThat(session.getStatistics().getEntityCount()).isZero();
    }
}
