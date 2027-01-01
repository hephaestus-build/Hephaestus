package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit;

import java.util.Collection;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The one request about several commits. It has an alias for each commit, {@code commit0}, {@code commit1} and so on. An
 * alias is syntax that no GraphQL variable can stand in for, so the text is assembled here.
 */
final class GitHubCommitQuery {

    /** The most commits of one request. */
    static final int BATCH_SIZE = 50;

    private static final Pattern SHA = Pattern.compile("^[0-9a-f]{40}$");

    private GitHubCommitQuery() {}

    /** The SHAs that a request can hold. The text of a request has no other text from outside it in this place. */
    static List<String> readable(Collection<String> shas) {
        return shas.stream().filter(sha -> SHA.matcher(sha).matches()).toList();
    }

    /** @param selection what to read of each commit, for example the spread of a fragment */
    static String of(String owner, String repository, List<String> shas, String selection) {
        var query = new StringBuilder("query {\n  rateLimit { cost limit remaining resetAt }\n  repository(owner: \"")
                .append(owner)
                .append("\", name: \"")
                .append(repository)
                .append("\") {\n");
        for (int i = 0; i < shas.size(); i++)
            query.append("    commit")
                    .append(i)
                    .append(": object(oid: \"")
                    .append(shas.get(i))
                    .append("\") { ")
                    .append(selection)
                    .append(" }\n");
        return query.append("  }\n}\n").toString();
    }
}
