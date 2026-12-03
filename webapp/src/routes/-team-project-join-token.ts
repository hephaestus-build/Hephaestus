import { z } from "zod";

/**
 * The token of a team project join link, out of the URL. The link carries it in its fragment. The link's public entry
 * moves it here at once, before any sign-in, consent or passkey step copies the address into a `returnTo`. Session
 * storage belongs to this tab and this origin. The token waits there for the person's own act on the join page.
 */
const KEY_PREFIX = "hephaestus-team-join:";

/** Long enough for a sign-in and a first-login consent, short enough that a forgotten tab holds nothing. */
export const JOIN_TOKEN_LIFETIME_MS = 30 * 60_000;

/** The secret part of a team project join link, as the server issues it. */
export const JOIN_TOKEN = /^[A-Za-z0-9_-]{43}$/u;

const storedSchema = z.object({
	token: z.string().regex(JOIN_TOKEN),
	storedAt: z.number().nonnegative(),
});

/** The token that a link brought to this tab, and when. */
export type StoredJoinToken = z.infer<typeof storedSchema>;

const keyOf = (workspaceSlug: string) => `${KEY_PREFIX}${workspaceSlug}`;

/**
 * Keeps a link's token for its workspace, and answers when: each arrival is a new one. A link without a valid token
 * forgets the one that waited.
 */
export function storeJoinToken(workspaceSlug: string, fragment: string): number {
	// oxlint-disable-next-line no-restricted-properties -- The token expires in wall-clock time, across sign-in.
	const storedAt = Date.now();
	try {
		if (JOIN_TOKEN.test(fragment)) {
			sessionStorage.setItem(
				keyOf(workspaceSlug),
				JSON.stringify({ token: fragment, storedAt } satisfies StoredJoinToken),
			);
		} else {
			sessionStorage.removeItem(keyOf(workspaceSlug));
		}
	} catch {
		// Storage can be unavailable. Then the join page finds no token and says the link does not work.
	}
	return storedAt;
}

/** The token waiting for this workspace, if it is recent. */
export function readJoinToken(workspaceSlug: string): StoredJoinToken | undefined {
	let stored: unknown = null;
	try {
		stored = JSON.parse(sessionStorage.getItem(keyOf(workspaceSlug)) ?? "null");
	} catch {
		// Storage can be unavailable, and a stored value need not be JSON. Then no token waits.
	}
	const held = storedSchema.safeParse(stored).data;
	if (held === undefined) {
		return undefined;
	}
	// oxlint-disable-next-line no-restricted-properties -- The token expires in wall-clock time, across sign-in.
	const age = Date.now() - held.storedAt;
	// A token from the future, after the clock was set back, is not recent.
	return age >= 0 && age < JOIN_TOKEN_LIFETIME_MS ? held : undefined;
}

/** Forgets the token once the person joined or the server refused it. */
export function forgetJoinToken(workspaceSlug: string): void {
	try {
		sessionStorage.removeItem(keyOf(workspaceSlug));
	} catch {
		// Storage can be unavailable; then nothing was stored.
	}
}
