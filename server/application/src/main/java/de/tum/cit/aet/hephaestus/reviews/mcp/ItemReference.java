package de.tum.cit.aet.hephaestus.reviews.mcp;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * A reference to work by its identifiers. The label goes out only for source control items, whose label is built from
 * the repository and the number; an Outline document's label is its title, and a Slack thread's container is a channel
 * name, so neither goes out.
 */
record ItemReference(
        String id,
        String kind,
        @Nullable String provider,
        @Nullable String label) {
    private static final Pattern NUMBER_LABEL = Pattern.compile("^(Review of )?([#!][1-9][0-9]*)$");

    /** A repository's {@code owner/name}, or a GitLab project's {@code group/subgroup/name}, as its provider spells it. */
    private static final Pattern REPOSITORY = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]*(/[A-Za-z0-9._-]+)+$");

    static final String SCHEMA = """
            {"type": "object", "required": ["id", "kind", "provider", "label"], "additionalProperties": false,
             "properties": {"id": {"type": "string", "description": "The item id, which list_reviews takes as itemId"},
                            "kind": {"type": "string", "description": "The item kind. create_practice lists each kind with its name"},
                            "provider": {"type": ["string", "null"]},
                            "label": {"type": ["string", "null"], "description": "owner/name#number, or owner/name!number for a GitLab merge request, for source control items; null otherwise"}}}
            """;

    /**
     * Only a source control item's number label goes out, such as {@code owner/name#12}, {@code group/name!12} or
     * {@code Review of owner/name#12}, so a client can tell work in two repositories apart. Its container is the
     * repository's name with owner. An item without a number is labelled by its title, and a file by its path, which
     * its author wrote.
     */
    static ItemReference of(ItemRefDTO item) {
        return new ItemReference(
                item.id(),
                item.kind(),
                item.provider() == null ? null : item.provider().name(),
                label(item));
    }

    private static @Nullable String label(ItemRefDTO item) {
        if (item.provider() == null || item.provider().family() != IntegrationFamily.SCM) {
            return null;
        }
        Matcher number = NUMBER_LABEL.matcher(item.label());
        if (!number.matches()) {
            return null;
        }
        String repository =
                item.container() != null && REPOSITORY.matcher(item.container()).matches() ? item.container() : "";
        return (number.group(1) == null ? "" : number.group(1)) + repository + number.group(2);
    }
}
