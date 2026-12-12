// pi-verified-search.ts — whether a search that the tools side ran can stand as proof.
//
// A receipt for a search proves an absence: a result may say that the work has no such thing. The tools side is not
// trusted, and no hash shows a match that it left out, so the loop searches the same files itself. Anything that it
// cannot settle in time proves nothing, and the result then rests on what it read. A command in the sandbox can change
// the files, so the proof also names the digest of the bytes it searched, and admission compares that with the capture.

import { once } from "node:events";
import { readFileSync } from "node:fs";
import { stripTypeScriptTypes } from "node:module";
import path from "node:path";
import { setTimeout as sleep } from "node:timers/promises";
import { Worker } from "node:worker_threads";

import type { SearchClaim, SearchJob, SearchProof } from "./pi-search-worker.ts";

/** How long the loop gives one proof: a pattern that backtracks is ended here. */
const PROOF_TIMEOUT_MS = 20_000;
const TERMINATE_TIMEOUT_MS = 250;

/** The most bytes of a checkout that a proof reads. */
const PROOF_BYTES = 512 * 1024 * 1024;

const WORKER = loadedWorker(
	new URL(`pi-search-worker${path.extname(import.meta.filename)}`, import.meta.url),
);

/**
 * A worker's code, read once when the loop starts, before any command runs. The commands that a session runs share the
 * loop's user and can write the staged files. A worker loaded from its file at each call would run what a command wrote
 * there: inside the loop, beside its credential, and as the search that a proof trusts.
 */
export function loadedWorker(file: URL): URL {
	const source = readFileSync(file, "utf8");
	const code = file.pathname.endsWith(".ts") ? stripTypeScriptTypes(source) : source;
	return new URL(`data:text/javascript;base64,${Buffer.from(code).toString("base64")}`);
}

/** Waits for the worker's answer and gives it a bounded time to stop. */
export async function onWorker(
	file: URL,
	workerData: unknown,
	timeoutMs: number,
	signal?: AbortSignal,
): Promise<unknown> {
	signal?.throwIfAborted();
	const worker = new Worker(file, { workerData });
	const stop = new AbortController();
	const waiting = signal === undefined ? stop.signal : AbortSignal.any([signal, stop.signal]);
	let answer: readonly unknown[] | null | undefined;
	let exitCode: number | null;
	try {
		answer = await Promise.race([
			once(worker, "message", { signal: waiting }),
			sleep(timeoutMs, null, { signal: waiting }),
		]);
	} catch {
		// A worker can exit without answering.
	} finally {
		// The message listener can go away before a stuck worker emits its last error.
		worker.on("error", () => undefined);
		stop.abort();
		const cleanup = new AbortController();
		try {
			exitCode = await Promise.race([
				worker.terminate(),
				sleep(TERMINATE_TIMEOUT_MS, null, { signal: cleanup.signal }),
			]);
		} finally {
			cleanup.abort();
			worker.unref();
		}
	}
	signal?.throwIfAborted();
	if (exitCode === null) {
		throw new DOMException("The worker did not stop in time.", "TimeoutError");
	}
	if (answer === null && signal !== undefined) {
		throw new DOMException("The worker did not answer in time.", "TimeoutError");
	}
	return answer?.[0] ?? null;
}

/**
 * For each claim, whether it stands, with the checkout digest of what it searched. A worker that fails or runs out of
 * time proves none.
 */
export async function proveSearches(
	root: string,
	claims: readonly SearchClaim[],
	{
		timeoutMs = PROOF_TIMEOUT_MS,
		maxBytes = PROOF_BYTES,
		signal,
	}: { timeoutMs?: number; maxBytes?: number; signal?: AbortSignal } = {},
): Promise<SearchProof> {
	const none: SearchProof = { proved: claims.map(() => false), checkoutDigest: null };
	if (claims.length === 0) {
		return none;
	}
	const answer = await onWorker(
		WORKER,
		{ root, maxBytes, claims } satisfies SearchJob,
		timeoutMs,
		signal,
	);
	signal?.throwIfAborted();
	if (
		typeof answer !== "object" ||
		answer === null ||
		!("proved" in answer) ||
		!("checkoutDigest" in answer)
	) {
		return none;
	}
	const { proved, checkoutDigest } = answer;
	return Array.isArray(proved) &&
		proved.length === claims.length &&
		typeof checkoutDigest === "string" &&
		/^[0-9a-f]{64}$/u.test(checkoutDigest)
		? { proved: proved.map((value) => value === true), checkoutDigest }
		: none;
}
