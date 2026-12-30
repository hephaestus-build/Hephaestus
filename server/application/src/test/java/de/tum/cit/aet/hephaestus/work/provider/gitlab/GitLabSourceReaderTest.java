package de.tum.cit.aet.hephaestus.work.provider.gitlab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.people.People;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Access;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class GitLabSourceReaderTest extends BaseUnitTest {
    private static final Instant NOW = Instant.parse("2026-03-01T10:00:00Z");
    private static final ItemRef ITEM = new ItemRef(1, 2, ScmItemEvents.PULL_REQUEST, 3L, 4L, 5L, "GITLAB");
    private static final Access ACCESS = new Access(1, 6, "mentor", "conversation", 1, "PERSONAL");
    private static final String HOST = "https://gitlab.example.test";
    private final GitLabWorkRepository work = mock(GitLabWorkRepository.class);
    private final ActiveConnections connections = mock(ActiveConnections.class);
    private final IdentityProviderLookup providers = mock(IdentityProviderLookup.class);
    private final RepositoryReadAccess readers = mock(RepositoryReadAccess.class);
    private final ScmItemSourceAccess permissions = mock(ScmItemSourceAccess.class);
    private final PersonIdentityResolver identities = mock(PersonIdentityResolver.class);
    private final People people = mock(People.class);
    private final Removals removals = mock(Removals.class);
    private final ScmItemService items = mock(ScmItemService.class);
    private final ScmItemAccess rows = mock(ScmItemAccess.class);
    private final GitLabSourceReader reader = new GitLabSourceReader(
            work,
            connections,
            providers,
            readers,
            permissions,
            identities,
            people,
            removals,
            items,
            rows,
            Clock.fixed(NOW, ZoneOffset.UTC),
            new JsonMapper());

    private void connect(String host) {
        connect(host, 5, 1);
    }

    private void connect(String host, long id, long credential) {
        when(connections.findActive(1, 5))
                .thenReturn(Optional.of(new ActiveConnection(
                        new ConnectionFencingToken(id, IntegrationKind.GITLAB, 1, credential),
                        1,
                        AuthMode.ACCESS_TOKEN,
                        host,
                        "42",
                        42L,
                        "acme",
                        null,
                        Set.of(),
                        null)));
        when(work.origin(1, 2, 5, 3, ITEM.kind().value()))
                .thenReturn(Optional.of(new GitLabWorkRepository.Origin(7, 8, 42, 99, 18, 55, "acme/service")));
        when(providers.findById(8))
                .thenReturn(Optional.of(new IdentityProviderLookup.Provider(8, IdentityProviderType.GITLAB, HOST)));
    }

    @Test
    void sameProjectAndIidOnAnotherInstanceCannotUseThisReaderGrant() {
        connect(HOST, 6, 1);
        assertThat(reader.authorize(ACCESS, ITEM, "revision")).isEmpty();
        connect("https://peer.example.test");
        assertThat(reader.authorize(ACCESS, ITEM, "revision")).isEmpty();
        verifyNoInteractions(readers, people, items, rows);
    }

    @Test
    void rechecksRevisionAndWithdrawsTheRecordWhenItsAuthorIsErased() {
        connect(HOST);
        var version = ScmVersion.pullRequest("a".repeat(40), "b".repeat(40), "A title", "Description");
        when(readers.proof(1, 5, 7, 6, Set.of(Feature.CHANGES)))
                .thenReturn(Optional.of(new RepositoryReadAccess.Grant(NOW.plusSeconds(5), "grant")));
        when(permissions.permits(ITEM, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .thenReturn(true);
        when(identities.accountFor(new PersonIdentity(8, "55", null))).thenReturn(Optional.of(10L));
        when(people.find(10))
                .thenReturn(Optional.of(
                        new People.AccountView(10, Account.Status.ACTIVE, "Sam", AiChoice.CLOUD, NOW, true)));
        when(items.currentVersion(ITEM)).thenReturn(Optional.of(version));
        assertThat(reader.authorize(ACCESS, ITEM, "old")).isEmpty();
        var facts = mock(ScmItemQueryRepository.WorkFacts.class);
        when(facts.getBaseRefOid()).thenReturn("a".repeat(40));
        when(facts.getHeadRefOid()).thenReturn("b".repeat(40));
        when(facts.getTitle()).thenReturn("A title");
        when(facts.getBody()).thenReturn("Description");
        when(rows.work(ITEM.kind(), 3)).thenReturn(Optional.of(facts));
        when(facts.getHeadRefName()).thenReturn("work/114-fix");
        var proof = reader.authorize(ACCESS, ITEM, version.value()).orElseThrow();
        assertThat(proof.accounts()).containsExactly(10L);
        assertThat(proof.expiresAt()).isEqualTo(NOW.plusSeconds(5));
        var pinned = new ItemSnapshot(
                ITEM,
                version,
                null,
                Map.of(),
                List.of(),
                new ItemLabel(2, "!18", "A title", "merge request", 18, null, null, IntegrationKind.GITLAB));
        var record = reader.read(ACCESS, pinned).getFirst();
        assertThat(record.status()).isEqualTo("complete");
        assertThat(record.entries())
                .extracting(entry -> entry.path())
                .containsExactly("item/record.json", "item/description.md");
        assertThat(record.entries().getFirst().text())
                .contains(
                        "A title",
                        "Description",
                        "acme/service",
                        "\"headBranch\":\"work/114-fix\"",
                        "a".repeat(40),
                        "b".repeat(40));
        assertThat(record.entries().getLast().text()).isEqualTo("Description");
        when(facts.getHeadRefName()).thenReturn("work/rename");
        assertThat(reader.authorize(ACCESS, ITEM, version.value()).orElseThrow().dependencies())
                .isNotEqualTo(proof.dependencies());
        when(facts.getHeadRefOid()).thenReturn("c".repeat(40));
        assertThat(reader.read(ACCESS, pinned)).isEmpty();
        var calibration = new Access(1, 6, "calibration", "case", 1, "OPERATIONAL");
        when(permissions.permits(ITEM, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .thenReturn(true);
        var original = reader.authorize(calibration, ITEM, version.value()).orElseThrow();
        connect(HOST, 5, 2);
        assertThat(reader.authorize(calibration, ITEM, version.value())
                        .orElseThrow()
                        .dependencies())
                .isNotEqualTo(original.dependencies());
        when(removals.isRemoved(8, "55", null)).thenReturn(true);
        assertThat(reader.read(ACCESS, pinned)).isEmpty();
        assertThat(reader.authorize(ACCESS, ITEM, version.value())).isEmpty();
    }
}
