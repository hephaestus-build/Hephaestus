package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.practices.version.Publication.Expectation;
import de.tum.cit.aet.hephaestus.practices.version.Publication.TestState;
import org.jspecify.annotations.Nullable;

/** What the configuration audit keeps of a publication. The reason stays with the publication only. */
public record PracticePublicationSnapshot(
        int versionNumber,
        boolean published,
        @Nullable TestState testState,
        @Nullable Expectation expectation) implements ConfigAuditSnapshot {}
