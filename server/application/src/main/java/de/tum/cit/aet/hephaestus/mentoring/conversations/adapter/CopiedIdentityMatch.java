package de.tum.cit.aet.hephaestus.mentoring.conversations.adapter;

/**
 * The one predicate that finds a person's copied identity. It matches the row {@code copy} of
 * {@code review_item_copied_identity} to the requested identity {@code person}, an element of a JSON array of
 * {@code PersonCopyIdentity}. The server ID stays fixed when a server's display name changes. An Outline request
 * without a team covers the person in every team, as the receipt store reads it.
 *
 * <p>An opt-out matches one exact team. This predicate also covers requests without a team. {@code NativeIdProviderBindingArchTest} pins this text.
 */
public final class CopiedIdentityMatch {
    // One literal: the gate reads each string literal by itself, so the whole predicate must be one.
    public static final String PERSON =
            "(copy.provider_type = person->>'providerType' AND copy.server_id = CAST(person->>'serverId' AS bigint) AND copy.subject = person->>'subject' AND (copy.team_id IS NOT DISTINCT FROM person->>'teamId' OR (copy.provider_type = 'OUTLINE' AND person->>'teamId' IS NULL)))";

    private CopiedIdentityMatch() {}
}
