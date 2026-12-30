package de.tum.cit.aet.hephaestus.work.evidence.pin;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceErased;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.node.JsonNodeFactory;

@Transactional
class ArtifactRecordsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ArtifactRecords records;

    @Autowired
    private ArtifactErasure erasure;

    @Test
    void shouldIndexEveryDependencyBeforePublicationAndEraseOnlyTheMatchingWorkspace() {
        long left = positiveId();
        long right = positiveId();
        long owner = positiveId();
        long contributor = positiveId();
        UUID id = UUID.randomUUID();
        String key = id.toString();
        Instant expiry = Instant.now().plusSeconds(1200);
        var pin = JsonNodeFactory.instance.objectNode().put("revision", "private");
        var metadata = new ArtifactIndex.Metadata(
                "input", "authority", pin, 42, List.of(owner, contributor), List.of("origin/item", "origin/thread"));
        assertThat(records.begin(left, key, id, expiry, metadata)).isTrue();
        assertThat(records.begin(left, key, UUID.randomUUID(), expiry, metadata))
                .isFalse();
        assertThat(records.begin(right, key, id, expiry, metadata)).isTrue();
        assertThat(records.hold(left, id)).isFalse();
        var store = (PersonDataCatalog.Store) erasure.contributors().getFirst();
        var person = new PersonScope(contributor, List.of(), List.of());
        assertThat(store.select(person).rows()).hasSize(2);
        assertThat(store.select(new PersonScope(owner, List.of(), List.of())).rows())
                .hasSize(2);
        assertThat(store.select(new PersonScope(positiveId(), List.of(), List.of()))
                        .rows())
                .isEmpty();
        assertThat(records.publish(left, id, "version")).isTrue();
        assertThat(records.hold(left, id)).isTrue();
        assertThat(records.find(left, key).orElseThrow().metadata()).isEqualTo(metadata);
        erasure.erased(new SourceErased(left, "peer/item"));
        assertThat(records.hold(left, id)).isTrue();
        erasure.erased(new SourceErased(left, "origin/thread"));
        assertThat(records.hold(left, id)).isFalse();
        assertThat(records.find(left, key).orElseThrow().metadata()).isNull();
        assertThat(records.publish(right, id, "version2")).isTrue();
        var selection = store.select(person);
        assertThat(store.export(selection, person)).singleElement().satisfies(row -> {
            assertThat(row.path("workspace_id").asLong()).isEqualTo(right);
            assertThat(row.propertyNames()).containsExactlyInAnyOrder("workspace_id", "id", "created_at", "expires_at");
        });
        assertThat(store.erase(selection, person)).isOne();
        assertThat(store.erase(selection, person)).isZero();
        assertThat(store.export(selection, person)).isEmpty();
        assertThat(store.select(person).rows()).isEmpty();
        assertThat(store.select(new PersonScope(owner, List.of(), List.of())).rows())
                .isEmpty();
        assertThat(records.find(right, key).orElseThrow().metadata()).isNull();
    }

    private static long positiveId() {
        return UUID.randomUUID().getLeastSignificantBits() & Long.MAX_VALUE;
    }
}
