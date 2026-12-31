package de.tum.cit.aet.hephaestus.platform.persistence;

import org.junit.jupiter.api.Tag;

@Tag("database")
class GitLabProjectObservationDatabaseTest extends RepositoryObservationRules {
    GitLabProjectObservationDatabaseTest() {
        super(Tool.GITLAB);
    }
}
