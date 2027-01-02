package de.tum.cit.aet.hephaestus.operations.installation.usage;

import org.jspecify.annotations.NonNull;

/**
 * The three totals of the public usage page. Trials count nowhere.
 *
 * @param workspaces workspaces with at least one result
 * @param reviewedPeople people with at least one result, each counted once in an organization
 * @param reviewedWork pieces of work with at least one result, such as a pull request
 */
public record PublicUsageFiguresDTO(
        @NonNull Long workspaces,
        @NonNull Long reviewedPeople,
        @NonNull Long reviewedWork) {}
