package de.tum.cit.aet.hephaestus.evaluation.studies.spi;

import org.jspecify.annotations.Nullable;

/** Identifies the version of the bundled catalog that a study cites. */
public interface StudyRelease {
    record Version(String version, String channel, @Nullable String commit) {}

    Version studyRelease();
}
