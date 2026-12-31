package de.tum.cit.aet.hephaestus.platform.persistence;

import org.junit.jupiter.api.Tag;

@Tag("database")
class GitHubRepositoryObservationDatabaseTest extends RepositoryObservationRules {
    GitHubRepositoryObservationDatabaseTest() {
        super(Tool.GITHUB);
    }
}
