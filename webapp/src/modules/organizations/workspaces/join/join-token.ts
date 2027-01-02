import { z } from "zod";

/**
 * The token of a workspace join link, out of the URL. The link carries it in its fragment. The link's public entry
 * moves it here at once, before any sign-in, consent or passkey step copies the address into a `returnTo`. Session
 * storage belongs to this tab and this origin. The token waits there for the person's own act on the join page.
 */
const KEY_PREFIX = "hephaestus-workspace-join:";

/** A sign-in and first-login consent must finish within this time. */
export const JOIN_TOKEN_LIFETIME_MS = 30 * 60_000;

/** The secret part of a workspace join link, as the server issues it. */
export const JOIN_TOKEN = /^[A-Za-z0-9_-]{43}$/u;

const storedSchema = z.object({
	token: z.string().regex(JOIN_TOKEN),
	/** Which opening of a link stored the token. Two links opened in one millisecond are still two arrivals. */
	arrival: z.uuid(),
	/** For the lifetime only. */
	storedAt: z.number().nonnegative(),
});

/** The token that a link brought to this tab, the arrival that brought it, and when. */
export type StoredJoinToken = z.infer<typeof storedSchema>;

const keyOf = (workspaceSlug: string) => `${KEY_PREFIX}${workspaceSlug}`;

/**
 * Keeps a link's token for its workspace, and answers this arrival's id. A link without a valid token forgets the one
 * that waited.
 */
export function storeJoinToken(workspaceSlug: string, fragment: string): string {
	const arrival = crypto.randomUUID();
	// oxlint-disable-next-line no-restricted-properties -- The token expires in wall-clock time, across sign-in.
	const storedAt = Date.now();
	try {
		if (JOIN_TOKEN.test(fragment)) {
			sessionStorage.setItem(
				keyOf(workspaceSlug),
				JSON.stringify({ token: fragment, arrival, storedAt } satisfies StoredJoinToken),
			);
			setTimeout(() => forgetJoinToken(workspaceSlug, arrival), JOIN_TOKEN_LIFETIME_MS);
		} else {
			sessionStorage.removeItem(keyOf(workspaceSlug));
		}
	} catch {
		// Storage can be unavailable. Then the join page finds no token and asks for the link again.
	}
	return arrival;
}

function joinEntry(workspaceSlug: string): unknown {
	try {
		return JSON.parse(sessionStorage.getItem(keyOf(workspaceSlug)) ?? "null");
	} catch {
		// Storage can be unavailable, and a stored value need not be JSON. Then nothing waits.
		return null;
	}
}

const stored = (workspaceSlug: string): StoredJoinToken | undefined =>
	storedSchema.safeParse(joinEntry(workspaceSlug)).data;

/**
 * The token that this arrival stored, while it is recent. A later link to the same workspace replaced the token of
 * an older arrival, so going back to that arrival finds none. An expired token is removed.
 */
export function readJoinToken(
	workspaceSlug: string,
	arrival: string | undefined,
): string | undefined {
	const held = stored(workspaceSlug);
	if (held === undefined || held.arrival !== arrival) {
		return undefined;
	}
	// oxlint-disable-next-line no-restricted-properties -- The token expires in wall-clock time, across sign-in.
	const age = Date.now() - held.storedAt;
	// A token from the future, after the clock was set back, is not recent.
	if (age >= 0 && age < JOIN_TOKEN_LIFETIME_MS) {
		// Sign-in can reload the page and cancel the timer set by the public entry.
		setTimeout(() => forgetJoinToken(workspaceSlug, arrival), JOIN_TOKEN_LIFETIME_MS - age);
		return held.token;
	}
	forgetJoinToken(workspaceSlug, arrival);
	return undefined;
}

/**
 * Forgets this arrival's token once the server refused it. A late answer for an older arrival leaves a newer link's
 * token alone.
 */
export function forgetJoinToken(workspaceSlug: string, arrival: string | undefined): void {
	if (stored(workspaceSlug)?.arrival !== arrival) {
		return;
	}
	try {
		sessionStorage.removeItem(keyOf(workspaceSlug));
	} catch {
		// Storage can be unavailable; then nothing was stored.
	}
}
