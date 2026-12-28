import { chmod, lstat, mkdir, mkdtemp, readFile, readdir, rm } from "node:fs/promises";
import path from "node:path";
import { setTimeout as sleep } from "node:timers/promises";

import { z } from "zod";

import type { KindRunner, RunContext } from "./driver.ts";
import { GatewayInputRefusedError } from "./gateway-capabilities.ts";
import { gatewayConnectionFailure, GATEWAY_RECONNECT_MS } from "./gateway-connection.ts";
import { downloadWorkspace, extract, WorkspaceUnpreparedError } from "./gateway-init.ts";
import { capturedFiles } from "./pi-declared-sources.ts";
import { reviewAgent } from "./review-agent.ts";
import { AWAY_MS, reviewServer } from "./review-server.ts";
import { AGENT_DIR, VOLUME } from "./sandbox-paths.ts";
import {
	AttemptEndedError,
	AwayError,
	type ReviewInput,
	type RunReview,
} from "./work/practice-scripts/host/contract.ts";

const positive = z.number().int().positive().max(Number.MAX_SAFE_INTEGER);
const models = z.enum(["quick", "strong"]);
const inputSchema = z.object({
	kind: z.string(),
	name: z.string(),
	scope: z.enum(["ITEM", "SCAN"]),
	practices: z.array(
		z.object({
			key: z.string(),
			slug: z.string(),
			name: z.string(),
			criteria: z.string(),
			about: z.object({ role: z.string(), name: z.string() }).nullable(),
			workflow: z.string(),
			sources: z.array(z.object({ kind: z.string(), required: z.boolean() })),
			models: z.array(models),
		}),
	),
	workflows: z.record(
		z.string(),
		z.object({ digest: z.string(), files: z.record(z.string(), z.string()) }),
	),
	deadline: positive,
	budget: z.number().int().nonnegative().nullable(),
	limits: z.object({
		agentsAtOnce: positive,
		calls: positive,
		modelCallsOfAgent: positive,
		answerBytes: positive,
	}),
});

/** A sandbox can serve another attempt. Remove the last capture, including its read-only checkout. */
export async function emptyDirectory(directory: string): Promise<void> {
	for (const name of await readdir(directory)) {
		const target = path.join(directory, name);
		const entry = await lstat(target);
		if (entry.isDirectory()) {
			await chmod(target, 0o700);
			await emptyDirectory(target);
		}
		await rm(target, { force: true, recursive: true });
	}
}

function stopLeftovers() {
	// In the container the driver is PID 1. Outside it, -1 would signal other processes of the user.
	if (process.pid === 1) {
		try {
			process.kill(-1, "SIGKILL");
		} catch (error) {
			if (!(error instanceof Error && "code" in error && error.code === "ESRCH")) {
				throw error;
			}
		}
	}
}

async function prepareCapture(run: RunContext) {
	stopLeftovers();
	await emptyDirectory(VOLUME);
	await mkdir(AGENT_DIR, { recursive: true });
	const scratch = await mkdtemp(`${VOLUME}/.review-download-`);
	const archive = path.join(scratch, "capture.tar");
	const endpoint = `${run.gateway.url}/internal/agent/runs/${encodeURIComponent(run.assignment.runId)}/runtime`;
	const away = AbortSignal.timeout(AWAY_MS);
	const signal = AbortSignal.any([run.signal, away]);
	try {
		for (;;) {
			try {
				await downloadWorkspace(endpoint, run.gateway.headers, archive, signal);
				break;
			} catch (error) {
				run.signal.throwIfAborted();
				if (away.aborted) {
					throw new AwayError("SERVER_UNAVAILABLE");
				}
				if (error instanceof GatewayInputRefusedError && error.status === 409) {
					throw new AttemptEndedError();
				}
				if (gatewayConnectionFailure(error) === undefined) {
					throw error;
				}
				await sleep(GATEWAY_RECONNECT_MS, undefined, { signal }).catch(() => undefined);
			}
		}
		await extract(archive, VOLUME);
	} finally {
		await rm(scratch, { recursive: true, force: true });
	}
}

export function reviewKind(
	runReview: RunReview,
	prepare: (run: RunContext) => Promise<void> = prepareCapture,
	folder = VOLUME,
	agentDir = AGENT_DIR,
): KindRunner {
	return async (run) => {
		try {
			await prepare(run);
			const input: ReviewInput = inputSchema.parse(
				JSON.parse(await readFile(path.join(folder, "review.json"), "utf8")),
			);
			const index = capturedFiles(
				JSON.parse(await readFile(path.join(folder, "INDEX.json"), "utf8")),
			);
			const signal = AbortSignal.any([
				run.signal,
				AbortSignal.timeout(Math.min(2_147_483_647, Math.max(0, input.deadline - Date.now()))),
			]);
			const server = reviewServer({ ...run, signal });
			await runReview(input, {
				folder,
				signal,
				server,
				runAgent: reviewAgent({
					folder,
					index,
					agentDir,
					gateway: run.gateway,
					answerBytes: input.limits.answerBytes,
				}),
			});
			return { leaseLost: false, outcome: "completed" };
		} catch (error) {
			if (error instanceof AttemptEndedError || run.signal.aborted) {
				return { leaseLost: true };
			}
			if (error instanceof WorkspaceUnpreparedError) {
				return { leaseLost: false, outcome: "handed_on", cause: "NOT_CAPTURED" };
			}
			if (error instanceof AwayError) {
				const cause =
					error.message === "BUDGET" || error.message === "PROVIDER_UNAVAILABLE"
						? error.message
						: "SERVER_UNAVAILABLE";
				return { leaseLost: false, outcome: "handed_on", cause };
			}
			throw error;
		}
	};
}

export const runWorkflowReview: KindRunner = async (run) => {
	// The package is built in the image. Loading it here keeps the other kinds independent of the review host.
	const entry = new URL("work/practice-scripts/host/review.js", import.meta.url);
	// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- installed host module implements RunReview
	const { runReview } = (await import(entry.href)) as { runReview: RunReview };
	return reviewKind(runReview)(run);
};
