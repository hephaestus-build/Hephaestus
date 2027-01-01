package de.tum.cit.aet.hephaestus.reviews.triggers.handler;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLookupData;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceRequest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class PageSupportWorkDisplayIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewLookupData lookup;

    @Autowired
    ProductReferenceQuery references;

    @Autowired
    ItemIndexService index;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    SqlReadMeasurement reads;

    @BeforeEach
    void setup() {
        databaseTestUtils.cleanDatabase();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldNameTheCreatedSupportingWorkWithoutReadingAnotherWorkspace(IdentityProviderType provider) {
        var scenario = data.scenario();
        var workspace = scenario.workspace();
        var stored = lookup.mirror(workspace, provider, true);
        var current = lookup.register(workspace, stored);
        String connected =
                provider == IdentityProviderType.GITHUB ? "github.connected_repository" : "gitlab.connected_project";
        fixtureRows.update(
                "UPDATE " + connected + " SET repository_visibility_confirmed_at=now(), public_observation_at=now(), "
                        + WorkspaceTestFixtures.withCurrentAccess(connected)
                        + " WHERE workspace_id=? AND connection_id=?",
                workspace.getId(),
                current.connectionId());
        var earlier = earlier(current, stored.work().place());
        var foreign = lookup.work(data.scenario().workspace(), provider, true);

        assertThat(Objects.requireNonNull(references
                                .items(workspace.getId(), List.of(earlier.itemId()))
                                .get(earlier.itemId()))
                        .reference())
                .isEqualTo(ProviderReference.UNAVAILABLE);
        WorkspaceRequest.run(Objects.requireNonNull(scenario.account().getId()), workspace, WorkspaceRole.OWNER, () -> {
            var single = reads.measure(() -> references.items(workspace.getId(), List.of(current.itemId())));
            var batch = reads.measure(() ->
                    references.items(workspace.getId(), List.of(current.itemId(), earlier.itemId(), foreign.itemId())));
            assertThat(batch.value()).containsOnlyKeys(current.itemId(), earlier.itemId());
            assertThat(batch.cost().statements()).isEqualTo(single.cost().statements());
            var named = Objects.requireNonNull(batch.value().get(earlier.itemId()));
            assertThat(named.id()).isEqualTo(Long.toString(earlier.itemId()));
            var reference = (ProviderReference.Visible) named.reference();
            assertThat(reference.title()).isEqualTo("Earlier work with the same concern");
            assertThat(reference.nativeLabel()).endsWith(provider == IdentityProviderType.GITHUB ? "#900" : "!900");
            assertThat(reference.url()).endsWith("/900");
        });
    }

    private ItemRef earlier(ItemRef current, StoredWorkFixtures.Place place) {
        if (!place.gitHub()) WorkspaceTestFixtures.enabledGitLabFeatures(jdbc, place.id());
        var work =
                StoredWorkFixtures.work(jdbc, place, true, 900, "Earlier work with the same concern", "Earlier work.");
        return work.select(current.workspaceId(), Objects.requireNonNull(current.connectionId()));
    }
}
