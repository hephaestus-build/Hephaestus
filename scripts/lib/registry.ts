import { setTimeout as delay } from "node:timers/promises";

import { isRecord } from "./json.ts";
import { output } from "./process.ts";

/** The waits before the second and third read: three tries over about two minutes. */
export const REGISTRY_RETRY_DELAYS_MS = [30_000, 90_000];

/**
 * A registry read that can succeed when repeated: a manifest the CDN does not serve yet, an HTTP 5xx,
 * the 429 that a registry gives hosted runners in bursts, a dropped connection, a CDN's TLS error, or
 * a read that hung until its own deadline. A digest mismatch is never transient: it means the content
 * changed. Nor is a refused login, a missing program, or an abort for any reason other than the
 * deadline, such as a cancelled job. The cause decides, not the text around it: `failed open` also
 * stands around a 403 and an unknown certificate, and a tag, a timestamp or a count in a scanner's own
 * progress lines can look like a status code.
 */
export function isTransientRegistryFailure(error: unknown): boolean {
	if (!isRecord(error)) {
		return false;
	}
	if (error.code === "ABORT_ERR") {
		return isRecord(error.cause) && error.cause.name === "TimeoutError";
	}
	const stderr =
		typeof error.stderr === "string"
			? error.stderr.replaceAll(/^.*\b(?:DEBUG|INFO|WARN)\b.*$/gmu, "")
			: "";
	if (
		/digest mismatch|unexpected digest|\bunauthorized\b|\bforbidden\b|error getting credentials|executable file not found/iu.test(
			stderr,
		)
	) {
		return false;
	}
	return /not found|(?:status(?: code)?:?|request to \S+:) (?:429|5\d\d)\b|too many requests|\bTOOMANYREQUESTS\b|internal server error|bad gateway|service unavailable|gateway timeout|connection (?:reset|refused)|context deadline exceeded|i\/o timeout|TLS handshake timeout|tls: internal error|stream error: stream ID|\bEOF\b/iu.test(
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

/**
 * The raw index or manifest of `reference`, as `docker buildx imagetools inspect --raw` prints it,
 * read again after a transient registry failure. Each read has a deadline of its own.
 */
export async function readImageIndex(
	reference: string,
	read: (reference: string) => Promise<string> = inspectRaw,
	wait?: (milliseconds: number) => Promise<unknown>,
): Promise<unknown> {
	return JSON.parse(
		await retryRegistryRead(reference, async () => read(reference), wait),
	) as unknown;
}

async function inspectRaw(reference: string): Promise<string> {
	return output("docker", ["buildx", "imagetools", "inspect", reference, "--raw"], {
		signal: AbortSignal.timeout(120_000),
	});
}
