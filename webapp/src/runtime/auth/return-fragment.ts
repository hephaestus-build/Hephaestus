import { z } from "zod";

/**
 * A return address's fragment stays in this tab while the person signs in. Sign-in sends the return
 * address to the server in a query, and a fragment can hold a secret, such as the token of a team
 * project join link. The server sends the browser back to the path, and the authenticated layout puts
 * the fragment back with `takeReturnFragment`.
 */
const RETURN_FRAGMENT_KEY = "hephaestus-return-fragment";

const heldSchema = z.object({ path: z.string(), fragment: z.string().min(1) });

/** Keeps the fragment of `returnTo` in this tab and answers the address without it. */
export function holdReturnFragment(returnTo: string): string {
	const at = returnTo.indexOf("#");
	if (at === -1) {
		return returnTo;
	}
	const path = returnTo.slice(0, at);
	const fragment = returnTo.slice(at + 1);
	try {
		if (fragment.length > 0) {
			sessionStorage.setItem(RETURN_FRAGMENT_KEY, JSON.stringify({ path, fragment }));
		}
	} catch {
		// Storage can be unavailable. Then the person returns to the path and opens the link again.
	}
	return path;
}

/** The fragment held for `path`, once. A fragment held for another path is dropped. */
export function takeReturnFragment(path: string): string | undefined {
	let stored: unknown = null;
	try {
		stored = JSON.parse(sessionStorage.getItem(RETURN_FRAGMENT_KEY) ?? "null");
		sessionStorage.removeItem(RETURN_FRAGMENT_KEY);
	} catch {
		// Storage can be unavailable, and a stored value need not be JSON. Then nothing is held.
	}
	const held = heldSchema.safeParse(stored).data;
	return held?.path === path ? held.fragment : undefined;
}
