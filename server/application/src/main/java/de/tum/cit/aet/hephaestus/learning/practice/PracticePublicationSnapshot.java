package de.tum.cit.aet.hephaestus.learning.practice;

import de.tum.cit.aet.hephaestus.learning.version.Publication.Expectation;
import de.tum.cit.aet.hephaestus.learning.version.Publication.TestState;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;
import org.jspecify.annotations.Nullable;

/** What the configuration audit keeps of a publication. The reason stays with the publication only. */
public record PracticePublicationSnapshot(
        int versionNumber,
        boolean published,
        @Nullable TestState testState,
        @Nullable Expectation expectation) implements ConfigAuditSnapshot {}
