package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class OutlineCollectionTest extends BaseUnitTest {
    private static OutlineCollection selected() {
        var collection = new OutlineCollection();
        collection.setId(42L);
        collection.setCollectionId("docs");
        return collection;
    }

    @Test
    void privateCollectionCanHaveDocumentUsersWithoutAnyTeamPermission() {
        var collection = selected();
        collection.recordAccess(collection.selection(), Instant.EPOCH, null);
        assertThat(collection.getPermission()).isNull();
        assertThat(collection.confirmAccess(collection.selection(), 1, 1)).isTrue();
        assertThat(collection.confirmAccess(collection.selection(), 1, 2)).isFalse();
        assertThat(collection.confirmAccess(collection.selection(), 2, 1)).isFalse();
    }

    @Test
    void olderCatalogCannotReopenAPrivateCollectionOrBackdateTheLastCheck() {
        var collection = selected();
        var selection = collection.selection();
        Instant newer = Instant.EPOCH.plusSeconds(5);
        collection.recordAccess(selection, newer, null);
        collection.recordAccess(selection, Instant.EPOCH, "read");
        assertThat(collection.getPermission()).isNull();
        assertThat(collection.getReadersSyncedAt()).isEqualTo(newer);
        assertThat(collection.selection()).isEqualTo(selection);
    }

    @Test
    void pauseAndResumeRejectAResponseFromBeforeThePause() {
        var collection = selected();
        collection.recordAccess(collection.selection(), Instant.EPOCH, "read");
        var before = collection.selection();
        collection.setState(OutlineCollection.MirrorState.PAUSED);
        collection.setState(OutlineCollection.MirrorState.ENABLED);
        collection.recordAccess(before, Instant.EPOCH.plusSeconds(5), "read");
        assertThat(collection.getReadersSyncedAt()).isNull();
        assertThat(collection.confirmAccess(before, 1, 1)).isFalse();
        collection.recordAccess(collection.selection(), Instant.EPOCH.plusSeconds(6), "read");
        assertThat(collection.confirmAccess(collection.selection(), 2, 2)).isTrue();
    }

    @Test
    void permissionChangeAndNewRegistrationInvalidateTheEarlierSelection() {
        var collection = selected();
        collection.recordAccess(collection.selection(), Instant.EPOCH, "read");
        var before = collection.selection();
        collection.recordAccess(before, Instant.EPOCH.plusSeconds(1), null);
        assertThat(collection.confirmAccess(before, 1, 1)).isFalse();
        var replacement = selected();
        replacement.setId(43L);
        replacement.recordAccess(before, Instant.EPOCH.plusSeconds(2), "read");
        assertThat(replacement.getReadersSyncedAt()).isNull();
    }
}
