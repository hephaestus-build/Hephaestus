package de.tum.cit.aet.hephaestus.operations.contributors;

import java.util.List;

/** Names the people who contribute to Hephaestus itself. The adapter of the host of its repository answers. */
public interface ProjectContributors {
    /** Sorted by the number of contributions, highest first. Empty when the host cannot be asked. */
    List<ContributorDTO> getGlobalContributors();
}
