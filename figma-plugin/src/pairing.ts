/** ADR 0166 rule 2: the host binds its redemption to itself with an S256 code challenge (RFC 7636). */
export interface CodePair {
	verifier: string;
	challenge: string;
}

function base64Url(bytes: Uint8Array): string {
	let binary = "";
	for (const byte of bytes) {
		binary += String.fromCodePoint(byte);
	}
	return btoa(binary).replaceAll("+", "-").replaceAll("/", "_").replace(/[=]+$/u, "");
}

/**
 * A fresh verifier of 43 characters (32 random bytes) and its challenge. Only the panel can make one: Figma's main thread
 * has no Web Crypto. Without it the plugin cannot pair, and says so instead of using a weaker random source.
 */
export async function createCodePair(webCrypto: Crypto | undefined): Promise<CodePair> {
	if (webCrypto?.subtle === undefined) {
		throw new Error("NO_WEB_CRYPTO");
	}
	const verifier = base64Url(webCrypto.getRandomValues(new Uint8Array(32)));
	const digest = await webCrypto.subtle.digest("SHA-256", new TextEncoder().encode(verifier));
	return { verifier, challenge: base64Url(new Uint8Array(digest)) };
}

/** The server sends 8 characters; the member reads them as `BCDF-GHJK`. */
export function formatUserCode(code: string): string {
	return code.length === 8 ? `${code.slice(0, 4)}-${code.slice(4)}` : code;
}

/** The host asks at most every 5 seconds (H1 host contract). */
export const POLL_INTERVAL_MS = 5000;

/** What the panel does after one redemption answer. */
export type PollStep =
	| { kind: "GRANTED" }
	| { kind: "WAIT"; afterMs: number }
	/** The request is unknown, ended, refused, redeemed or the verifier was wrong: one answer, start again. */
	| { kind: "ENDED" }
	/** An answer the contract does not name. The panel stops rather than ask again in a loop. */
	| { kind: "FAILED" };

/** An HTTP delay or date, with at least the poll interval. */
function waitFor(retryAfter: string | null, now: number): number {
	const header = retryAfter?.trim() ?? "";
	const delay = /^\d+$/u.test(header) ? Number(header) * 1000 : Date.parse(header) - now;
	return Number.isFinite(delay) ? Math.max(POLL_INTERVAL_MS, delay) : POLL_INTERVAL_MS;
}

/** The slug of a problem's `type` URI, the only code a client branches on (api-error-handling.mdx). */
function problemSlug(type: string | undefined): string | undefined {
	return type?.slice(type.lastIndexOf("#") + 1);
}

/** A 409 with one of these types means "ask again": approval is pending, or the account is busy. */
const WAIT_TYPES: ReadonlySet<string | undefined> = new Set([
	"pairing-pending",
	"concurrent-modification",
]);

/** Maps a redemption answer to the next step: a 409 of `WAIT_TYPES` waits, 404 ends, 429 waits as told. */
export function pollStep(
	status: number,
	problemType: string | undefined,
	retryAfter: string | null,
	now = Date.now(),
): PollStep {
	if (status === 200) {
		return { kind: "GRANTED" };
	}
	if (status === 409 && WAIT_TYPES.has(problemSlug(problemType))) {
		return { kind: "WAIT", afterMs: POLL_INTERVAL_MS };
	}
	if (status === 429 && problemSlug(problemType) === "rate-limited") {
		return { kind: "WAIT", afterMs: waitFor(retryAfter, now) };
	}
	return status === 404 && problemSlug(problemType) === "pairing-unavailable"
		? { kind: "ENDED" }
		: { kind: "FAILED" };
}

/** Whether a wait of `afterMs` from `now` still ends before the request does; after that, no answer can come. */
export function canWait(now: number, afterMs: number, expiresAt: number): boolean {
	return now + afterMs < expiresAt;
}
