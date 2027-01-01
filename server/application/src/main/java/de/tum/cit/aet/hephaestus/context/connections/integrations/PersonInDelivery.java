package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * How a stored delivery of one tool names a person, so that an erasure finds it. A tool registers one bean, also while
 * the instance turns the tool off, because its deliveries can still be stored. Without a bean, {@link #WHOLE_ID} finds
 * a person, which can delete a delivery too many. It reads only the payload, which is empty once the event is handled.
 * So a tool whose subjects or headers name a person needs its own condition.
 */
public interface PersonInDelivery {
    /** The payload contains the person's ID as a whole word. */
    String WHOLE_ID = "CASE WHEN i.subject !~ '^[A-Za-z0-9-]{1,64}$' THEN false"
            + " ELSE convert_from(t.payload, 'UTF8')"
            + " ~ ('(^|[^A-Za-z0-9-])' || i.subject || '($|[^A-Za-z0-9-])') END";

    IntegrationKind kind();

    /**
     * The SQL condition on the stored event {@code t} and one identity {@code i} of the person at this tool, with the
     * columns {@code subject} and {@code "teamId"}. A name or an email address proves no identity.
     */
    String condition();

    /**
     * For a tool with numeric person IDs: one of the JSON paths finds the ID {@code $id} in the payload. PostgreSQL
     * evaluates the branches of a CASE in order, so no cast meets a value that the guard refused.
     */
    static String numericId(String... paths) {
        return "CASE WHEN i.subject !~ '^[0-9]{1,18}$'"
                + " OR NOT pg_input_is_valid(convert_from(t.payload, 'UTF8'), 'jsonb') THEN false"
                + " ELSE "
                + Arrays.stream(paths)
                        .map(path -> "jsonb_path_exists(CAST(convert_from(t.payload, 'UTF8') AS jsonb), '" + path
                                + "', jsonb_build_object('id', CAST(i.subject AS numeric)))")
                        .collect(Collectors.joining(" OR "))
                + " END";
    }
}
