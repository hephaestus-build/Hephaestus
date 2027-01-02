package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.access.scm.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class ProductItemQueryIntegrationTest extends BaseIntegrationTest {
    private static List<String> outsideTheRevision(IdentityProviderType tool) {
        // GitHub always gives the four counts, so its table refuses a missing one.
        return new ArrayList<>(
                tool == IdentityProviderType.GITHUB
                        ? List.of("base_ref_name", "head_ref_name")
                        : List.of(
                                "additions",
                                "deletions",
                                "commits",
                                "changed_files",
                                "source_branch",
                                "target_branch"));
    }

    @Autowired
    ScmItemSourceAccess sourceAccess;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewLookupData lookup;

    @Autowired
    ProductItemQuery items;

    @Autowired
    ItemIndexService index;

    @Autowired
    SqlReadMeasurement reads;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
    }

    @Test
    void shouldReadOnlyTheTargetWhenUnrelatedScmSlackAndOutlineItemsExist() {
        var scenario = data.scenario();
        var mirrored = lookup.mirror(scenario.workspace(), IdentityProviderType.GITHUB, true);
        StoredWorkFixtures.change(fixtureRows, mirrored.work(), Map.of("node_id", "PR_lookup"));
        var target = lookup.register(scenario.workspace(), mirrored);
        String url = lookup.url(target);
        OrganizationJobs.workspace(target.workspaceId()).run(() -> {
            var before = reads.measure(() -> items.atUrl(target.workspaceId(), url));
            assertThat(before.value()).contains(target);
            assertThat(items.atUrl(target.workspaceId(), url + "/files?diff=split#discussion_r1"))
                    .contains(target);
            assertThat(items.atUrl(
                            target.workspaceId(), url, Long.toString(Objects.requireNonNull(target.connectionId()))))
                    .contains(target);
            assertThat(items.atUrl(target.workspaceId(), url, "0")).isEmpty();
            for (var kind : List.of(ScmItemEvents.PULL_REQUEST, ThreadEvents.THREAD, DocumentEvents.DOCUMENT)) {
                for (int n = 0; n < 12; n++) {
                    data.onOtherWork(
                            scenario,
                            kind,
                            ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                            kind.isChange() ? target.connectionId() : null);
                }
            }
            var after = reads.measure(() -> items.atUrl(target.workspaceId(), url));
            assertThat(after.value()).contains(target);
            assertThat(after.cost()).isEqualTo(before.cost());
            assertThat(after.sql()).noneMatch(sql -> sql.contains("slack.thread") || sql.contains("outline.document"));
            assertThat(items.atUrl(target.workspaceId(), "https://github.com/unknown/project/pull/5"))
                    .isEmpty();
        });
        long other = data.scenario().workspace().getId();
        assertThat(OrganizationJobs.workspace(other).call(() -> items.atUrl(other, url)))
                .isEmpty();
    }

    @Test
    void shouldRejectTheAddressWhenWorkIsRemovedDeletedOrNoLongerMonitored() {
        var scenario = data.scenario();
        var mirrored = lookup.mirror(scenario.workspace(), IdentityProviderType.GITLAB, false);
        var target = lookup.register(scenario.workspace(), mirrored);
        String url = lookup.url(target);
        OrganizationJobs.workspace(target.workspaceId()).run(() -> {
            assertThat(items.atUrl(target.workspaceId(), url)).contains(target);
            assertThat(items.atUrl(target.workspaceId(), url.replace("/-/issues/", "/-/work_items/")))
                    .contains(target);
            WorkFixtures.withdraw(target.workspaceId(), Objects.requireNonNull(target.connectionId()), target.itemId());
            assertThat(items.atUrl(target.workspaceId(), url)).isEmpty();
            mirrored.work().select(target.workspaceId(), target.connectionId());
            fixtureRows.update(
                    "UPDATE gitlab.issue SET deleted_at = now() WHERE id = ?", StoredWorkFixtures.mirrorId(target));
            assertThat(items.atUrl(target.workspaceId(), url)).isEmpty();
            fixtureRows.update(
                    "UPDATE gitlab.issue SET deleted_at = NULL WHERE id = ?", StoredWorkFixtures.mirrorId(target));
            assertThat(items.atUrl(target.workspaceId(), url)).contains(target);
            fixtureRows.update("DELETE FROM gitlab.connected_project WHERE workspace_id = ?", target.workspaceId());
            assertThat(items.atUrl(target.workspaceId(), url)).isEmpty();
        });
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldKnowTheStoredRevisionWhenOnlyFieldsOutsideItAreMissing(IdentityProviderType provider) {
        var target = lookup.work(data.scenario().workspace(), provider, true);
        long source = StoredWorkFixtures.mirrorId(target);
        String recorded = OrganizationJobs.workspace(target.workspaceId())
                .call(() -> items.pin(target, null).version().value());
        assertThat(recorded)
                .isEqualTo(ScmVersion.pullRequest("a".repeat(40), "b".repeat(40), "Reviewed work", "Description")
                        .value());
        assertThat(currentVersion(target)).isEqualTo(new ProductItemQuery.CurrentWorkVersion.Known(recorded));

        clear(source, outsideTheRevision(provider));
        assertThat(currentVersion(target)).isEqualTo(new ProductItemQuery.CurrentWorkVersion.Known(recorded));
        assertThat(permits(target)).isTrue();

        fixtureRows.update(
                "UPDATE " + StoredWorkFixtures.workTable(jdbc, source) + " SET "
                        + (provider == IdentityProviderType.GITHUB ? "body" : "description") + "=? WHERE id=?",
                "Description that now explains why",
                source);
        String edited = ScmVersion.pullRequest(
                        "a".repeat(40), "b".repeat(40), "Reviewed work", "Description that now explains why")
                .value();
        assertThat(edited).isNotEqualTo(recorded);
        assertThat(currentVersion(target)).isEqualTo(new ProductItemQuery.CurrentWorkVersion.Known(edited));
        assertStillMissing(source, outsideTheRevision(provider));
    }

    @Test
    void shouldLeaveAPullRequestWithoutAStoredRevisionUnknownAndItsReadUsable() {
        var target = lookup.work(data.scenario().workspace(), IdentityProviderType.GITHUB, true);
        long source = StoredWorkFixtures.mirrorId(target);
        var missing = outsideTheRevision(IdentityProviderType.GITHUB);
        missing.addAll(List.of("base_sha", "head_sha", "draft", "merged"));
        clear(source, missing);

        var read = new TransactionTemplate(transactions);
        read.setReadOnly(true);
        var version = OrganizationJobs.workspace(target.workspaceId())
                .call(() -> read.execute(status -> {
                    var unknown = items.currentWorkVersion(target.workspaceId(), target.itemId());
                    assertThat(items.find(target.workspaceId(), target.itemId()))
                            .contains(target);
                    assertThat(status.isRollbackOnly()).isFalse();
                    return unknown;
                }));
        assertThat(version).isEqualTo(ProductItemQuery.CurrentWorkVersion.Unknown.INSTANCE);
        assertStillMissing(source, missing);
    }

    @Test
    void shouldKeepEverySourceAccessFenceWhenOnlyFieldsOutsideTheRevisionAreMissing() {
        var workspace = data.scenario().workspace();
        var mirrored = lookup.mirror(workspace, IdentityProviderType.GITLAB, true);
        var target = lookup.register(workspace, mirrored);
        long source = StoredWorkFixtures.mirrorId(target);
        var repository = OrganizationJobs.workspace(target.workspaceId())
                .call(() ->
                        items.find(target.workspaceId(), index.parentId(target).orElseThrow()))
                .orElseThrow();
        clear(source, outsideTheRevision(IdentityProviderType.GITLAB));
        assertThat(permits(target)).isTrue();

        var elsewhere = data.scenario();
        long otherId = elsewhere.workspace().getId();
        long otherConnection = WorkFixtures.active(otherId, repository.kind());
        var foreign = mirrored.work().select(otherId, otherConnection);
        assertThat(permits(foreign)).isFalse();
        var forged = WorkFixtures.supply(
                target.workspaceId(),
                Objects.requireNonNull(target.connectionId()),
                new ItemKind(ItemKind.GITLAB_WORK_ITEM),
                Long.toString(mirrored.work().nativeId()),
                repository.itemId());
        assertThat(permits(forged)).isFalse();

        WorkFixtures.withdraw(target.workspaceId(), target.connectionId(), target.itemId());
        assertThat(permits(target)).isFalse();
        mirrored.work().select(target.workspaceId(), target.connectionId());
        fixtureRows.update("UPDATE gitlab.merge_request SET deleted_at=now() WHERE id=?", source);
        assertThat(permits(target)).isFalse();
        fixtureRows.update("UPDATE gitlab.merge_request SET deleted_at=NULL WHERE id=?", source);
        assertThat(permits(target)).isTrue();
        fixtureRows.update("DELETE FROM gitlab.connected_project WHERE workspace_id = ?", target.workspaceId());
        assertThat(permits(target)).isFalse();
        assertStillMissing(source, outsideTheRevision(IdentityProviderType.GITLAB));
    }

    private boolean permits(ItemRef item) {
        return OrganizationJobs.workspace(item.workspaceId())
                .call(() -> sourceAccess.permits(item, SourceUsePurpose.CONVERSATIONAL_MENTORING));
    }

    private ProductItemQuery.CurrentWorkVersion currentVersion(ItemRef target) {
        return OrganizationJobs.workspace(target.workspaceId())
                .call(() -> items.currentWorkVersion(target.workspaceId(), target.itemId()));
    }

    private void clear(long source, List<String> columns) {
        fixtureRows.update(
                "UPDATE " + StoredWorkFixtures.workTable(jdbc, source) + " SET " + String.join("=NULL,", columns)
                        + "=NULL WHERE id=?",
                source);
    }

    private void assertStillMissing(long source, List<String> columns) {
        var row = fixtureRows.queryForMap(
                "SELECT " + String.join(",", columns) + " FROM " + StoredWorkFixtures.workTable(jdbc, source)
                        + " w WHERE w.id=?",
                source);
        assertThat(row).hasSize(columns.size());
        assertThat(row.values()).containsOnlyNulls();
    }
}
