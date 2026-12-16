import { setTimeout as delay } from "node:timers/promises";

import { isRecord } from "./json.ts";

/** The waits before the second and third read: three tries over about two minutes. */
export const REGISTRY_RETRY_DELAYS_MS = [30_000, 90_000];

/**
 * A registry read that can succeed when repeated: a manifest the CDN does not serve yet, an HTTP 5xx,
 * a rate limit (429), a dropped connection, a CDN's TLS error, or a read that hung until its own
 * deadline. Docker Hub's "incorrect username or password" is its token service failing an anonymous
 * read: CI never logs in to Docker Hub, so no credential can be wrong. A refused login elsewhere, such
 * as ghcr.io's "unauthorized", is not repeated. A digest mismatch is never transient: it means the
 * content changed. An abort for any reason other than the deadline, such as a cancelled job, is not
 * repeated either.
 */
export function isTransientRegistryFailure(error: unknown): boolean {
	if (!isRecord(error)) {
		return false;
	}
	if (error.code === "ABORT_ERR") {
		return isRecord(error.cause) && error.cause.name === "TimeoutError";
	}
	const stderr = typeof error.stderr === "string" ? error.stderr : "";
	if (/digest mismatch|unexpected digest/iu.test(stderr)) {
		return false;
	}
	return /not found|\b5\d\d\b|bad gateway|service unavailable|gateway timeout|too many requests|toomanyrequests|httpReadSeeker|failed open|connection (?:reset|refused)|i\/o timeout|TLS handshake timeout|tls: internal error|incorrect username or password|\bEOF\b/iu.test(
		stderr,
	);
}

/**
 * Repeats `read` after a transient registry failure, at most three times in all. Any other failure
 * stops at once. `read` makes a fresh request each time, with a deadline of its own.
 */
export async function retryRegistryRead<T>(
	label: string,
	read: () => Promise<T>,
	wait: (milliseconds: number) => Promise<unknown> = delay,
): Promise<T> {
	for (const milliseconds of REGISTRY_RETRY_DELAYS_MS) {
		try {
			return await read();
		} catch (error) {
			if (!isTransientRegistryFailure(error)) {
				throw error;
			}
			console.warn(`${label} could not be read; the next attempt is in ${milliseconds / 1000} s`);
			await wait(milliseconds);
		}
	}
	return read();
}
