package de.tum.cit.aet.hephaestus.work.integrations.github.common.listing;

import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlResponse;

/** What a page must say before a listing removes what it does not hold: whose page it is, and whether more follow. */
public final class GitHubListedPage {

    private GitHubListedPage() {}

    /**
     * Whether the page belongs to the stored repository or organization. A page without an ID does not. The queries ask
     * by name, and GitHub gives a free name to another repository or organization, also between two pages. Its list can
     * be whole and says nothing about the stored one, so a listing checks the ID on every page.
     *
     * @param idPath path of the {@code databaseId} in the response
     * @param nativeId GitHub's ID of the stored repository or organization
     */
    public static boolean belongsTo(ClientGraphQlResponse response, String idPath, @Nullable Long nativeId) {
        return response.field(idPath).getValue() instanceof Number answered
                && nativeId != null
                && answered.longValue() == nativeId;
    }

    /**
     * Whether the page carries {@code pageInfo.hasNextPage}. The generated {@code GHPageInfo} reads a missing one as
     * {@code false}, which would make any page the last one.
     *
     * @param connectionPath path of the connection in the response
     */
    public static boolean statesItsEnd(ClientGraphQlResponse response, String connectionPath) {
        return response.field(connectionPath + ".pageInfo.hasNextPage").getValue() instanceof Boolean;
    }
}
