import { spawn } from "node:child_process";
import { createWriteStream } from "node:fs";
import { pipeline } from "node:stream/promises";
import { setTimeout as sleep } from "node:timers/promises";
import { createGunzip } from "node:zlib";

import {
	discoverCapabilities,
	fetchGatewayInput,
	GatewayInputRefusedError,
} from "./gateway-capabilities.ts";
/**
 * A cause that another attempt meets again: an archive past its budget, corrupt gzip or tar, or a change view that fails.
 * A signal or a process that could not start says nothing about the archive: it retries.
 */
export class WorkspaceUnpreparedError extends Error {
	override name = "WorkspaceUnpreparedError";
}

const DOWNLOAD_ATTEMPTS = 3;
const DOWNLOAD_BACKOFF_MS = 500;

/** Passes a transfer's chunks on and counts their bytes, and fails it once they exceed `budget`. */
async function* withinBudget(
	chunks: AsyncIterable<Uint8Array>,
	budget: number,
	transferred: { bytes: number },
): AsyncGenerator<Uint8Array> {
	for await (const chunk of chunks) {
		transferred.bytes += chunk.length;
		if (transferred.bytes > budget) {
			throw new WorkspaceUnpreparedError("Workspace exceeded its advertised byte budget");
		}
		yield chunk;
	}
}

/** Stage a complete, validated tar before extraction, so a broken transfer leaves no partial workspace. */
export async function downloadWorkspace(
	endpoint: string,
	headers: Readonly<Record<string, string>>,
	archive: string,
	signal: AbortSignal,
): Promise<void> {
	const { workspaceByteBudget: budget } = await discoverCapabilities(endpoint, headers, signal);
	for (let attempt = 1; attempt <= DOWNLOAD_ATTEMPTS; attempt += 1) {
		let retryable = true;
		const wait = DOWNLOAD_BACKOFF_MS * 2 ** (attempt - 1);
		try {
			const response = await fetchGatewayInput(`${endpoint}/workspace`, headers, signal);
			if (!response.ok || !response.body) {
				retryable = response.status === 425 || response.status >= 500;
				await response.body?.cancel();
				throw new GatewayInputRefusedError(response.status);
			}
			const length = response.headers.get("content-length");
			const expected = length !== null && /^[0-9]+$/u.test(length) ? Number(length) : Number.NaN;
			if (!Number.isSafeInteger(expected) || expected <= 0 || expected > budget) {
				await response.body.cancel();
				throw new WorkspaceUnpreparedError(
					expected > budget
						? "Workspace exceeded its advertised byte budget"
						: "Workspace requires a valid Content-Length",
				);
			}
			const transferred = { bytes: 0 };
			try {
				await pipeline(
					response.body,
					(chunks: AsyncIterable<Uint8Array>) => withinBudget(chunks, budget, transferred),
					createGunzip(),
					(chunks: AsyncIterable<Uint8Array>) => withinBudget(chunks, budget, { bytes: 0 }),
					createWriteStream(archive),
					{ signal },
				);
			} catch (error) {
				if (
					transferred.bytes === expected &&
					error instanceof Error &&
					"code" in error &&
					(error.code === "Z_DATA_ERROR" || error.code === "Z_BUF_ERROR")
				) {
					throw new WorkspaceUnpreparedError("Workspace gzip stream is corrupt", { cause: error });
				}
				throw error;
			}
			if (transferred.bytes !== expected) {
				throw new Error("Incomplete workspace download");
			}
			return;
		} catch (error) {
			if (
				error instanceof WorkspaceUnpreparedError ||
				!retryable ||
				attempt === DOWNLOAD_ATTEMPTS
			) {
				throw error;
			}
			console.error(`workspace download attempt ${attempt} failed: ${String(error)}`);
			await sleep(wait, undefined, { signal });
		}
	}
}

/**
 * The volumes mounted below /workspace (KubernetesPods.attemptVolumes; tmpfs mounts on Docker). On Kubernetes each is
 * an emptyDir mount point that root owns: the sandbox user may write into it but not change its mode or times.
 */
export const MOUNT_POINTS = ["work", "out", ".pi", ".sessions"];

/**
 * GNU tar's arguments for extracting the workspace into a directory. The archive's entries for the mount points
 * themselves are skipped, so tar never sets their mode or times; everything below them extracts as before.
 * `--no-recursion` keeps an excluded directory entry from excluding its contents. `--no-overwrite-dir` does not
 * help: tar still changes an existing directory's mode while it writes into it.
 */
export function extractArguments(
	archive: string,
	directory: string,
	mountPoints: readonly string[] = MOUNT_POINTS,
): string[] {
	return [
		"--extract",
		"--file",
		archive,
		"--directory",
		directory,
		"--no-same-owner",
		"--no-same-permissions",
		"--no-recursion",
		"--anchored",
		...mountPoints.map((name) => `--exclude=${name}`),
		"--delay-directory-restore",
	];
}

export async function extract(
	archive: string,
	directory = "/workspace",
	mountPoints: readonly string[] = MOUNT_POINTS,
): Promise<void> {
	const child = spawn("tar", extractArguments(archive, directory, mountPoints), {
		stdio: "inherit",
	});
	const extracted = Promise.withResolvers<undefined>();
	child.once("error", extracted.reject);
	child.once("exit", (code, signal) => {
		if (code === 0) {
			extracted.resolve(undefined);
		} else if (code === null) {
			extracted.reject(new Error(`Workspace extraction stopped: ${signal ?? "no exit status"}`));
		} else {
			extracted.reject(new WorkspaceUnpreparedError(`Workspace extraction failed: ${code}`));
		}
	});
	await extracted.promise;
}
