package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.work.integrations.github.repository.Repository;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.RepositoryObservationStore.Observation;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReaders.ReadersRead;
import java.util.Map;

public final class RepositoryObservationTestFixtures {
    private RepositoryObservationTestFixtures() {}

    public static void confirm(RepositoryObservationStore store, ReadersRead read, boolean publicAnswer) {
        var visibility = publicAnswer ? Repository.Visibility.PUBLIC : Repository.Visibility.PRIVATE;
        store.observe(read, Observation.read(read, visibility, Map.of()));
    }
}
