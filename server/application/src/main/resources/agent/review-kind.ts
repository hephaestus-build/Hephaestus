import { chmod, lstat, mkdir, mkdtemp, readFile, readdir, rm } from "node:fs/promises";
import path from "node:path";
import { setTimeout as sleep } from "node:timers/promises";

import { z } from "zod";

import type { KindRunner, RunContext, RunOutcome } from "./driver.ts";
import { GatewayInputRefusedError } from "./gateway-capabilities.ts";
import { gatewayConnectionFailure, GATEWAY_RECONNECT_MS } from "./gateway-connection.ts";
import { downloadWorkspace, extract, WorkspaceUnpreparedError } from "./gateway-init.ts";

import { errorText } from "./pi-error-text.ts";
import { reviewAgent } from "./review-agent.ts";
import { AWAY_MS, reviewRedactor, reviewServer } from "./review-server.ts";

import { AGENT_DIR, VOLUME } from "./sandbox-paths.ts";
import {
	AttemptEndedError,
	AwayError,
	type ReviewInput,
	type RunReview,
} from "./work/practice-scripts/host/contract.ts";
import { reviewInputSchema } from "./work/practice-scripts/host/input.ts";
import { runReview } from "./work/practice-scripts/host/review.ts";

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

const repository = "repos/reviewed";
const manifest = z.object({
	citableTexts: z.array(z.object({ path: z.string(), stagedPath: z.string() })).default([]),
});

/** A tool opens a staged file. The journal and the facts use the path from the captured work. */
function capturedPath(folder: string, index: unknown) {
	const names = new Map(
		manifest.parse(index).citableTexts.map((text) => [text.stagedPath, text.path]),
	);
	return (file: string) => {
		const relative = path.relative(folder, path.resolve(folder, file.replace(/^@/u, "")));
		return (
			names.get(relative) ??
			(relative.startsWith(`${repository}/`) ? relative.slice(repository.length + 1) : relative)
		);
	};
}

export function reviewKind({
	prepare = prepareCapture,
	folder = VOLUME,
	agentDir = AGENT_DIR,
	runHost = runReview,
}: {
	prepare?: (run: RunContext) => Promise<void>;
	folder?: string;
	agentDir?: string;
	runHost?: RunReview;
} = {}): KindRunner {
	return async (run) => {
		let deadline: number | undefined;
		try {
			await prepare(run);
			const input: ReviewInput = reviewInputSchema.parse(
				JSON.parse(await readFile(path.join(folder, "review.json"), "utf8")),
			);
			deadline = input.deadline;
			if (deadline <= Date.now()) {
				throw new AttemptEndedError();
			}
			const signal = AbortSignal.any([
				run.signal,
				AbortSignal.timeout(Math.min(2_147_483_647, Math.max(0, input.deadline - Date.now()))),
			]);
			const server = reviewServer({ ...run, signal });
			await runHost(input, {
				folder,
				signal,
				server,
				runAgent: reviewAgent({
					capturedPath: capturedPath(
						folder,
						JSON.parse(await readFile(path.join(folder, "INDEX.json"), "utf8")),
					),
					folder,
					agentDir,
					gateway: run.gateway,
					answerBytes: input.limits.answerBytes,
				}),
			});
			return { leaseLost: false, outcome: "completed" };
		} catch (error) {
			if (!run.signal.aborted && deadline !== undefined && Date.now() >= deadline) {
				return { leaseLost: false, outcome: "handed_on", cause: "DEADLINE" };
			}
			return reviewOutcome(error, run);
		}
	};
}

function reviewOutcome(error: unknown, run: RunContext): RunOutcome {
	if (error instanceof AttemptEndedError || run.signal.aborted) {
		return { leaseLost: true };
	}
	if (error instanceof WorkspaceUnpreparedError) {
		return { leaseLost: false, outcome: "handed_on", cause: "NOT_CAPTURED" };
	}
	if (error instanceof AwayError) {
		return { leaseLost: false, outcome: "handed_on", cause: error.cause };
	}
	return {
		leaseLost: false,
		outcome: "handed_on",
		cause: "WORKFLOW_FAILED",
		answer: reviewRedactor(run.gateway.headers)(errorText(error)).slice(0, 2000).toWellFormed(),
	};
}

export const runWorkflowReview = reviewKind();
