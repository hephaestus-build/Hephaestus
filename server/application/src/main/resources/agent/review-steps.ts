// review-steps.ts — the only door through which a review program stores a step.
//
// A step is a named call that is worth showing. The server keeps one row for each place in the program. After a lost
// sandbox, the program runs again from its start. A model step that ended well with the same input then returns its stored
// output, and each other step runs again. A step is what the program says about itself: it is never proof that a source was
// read.

import { createHash } from "node:crypto";
import { setTimeout as sleep } from "node:timers/promises";

import {
	gatewayConnectionFailure,
	GATEWAY_RECONNECT_MS,
	GatewayUnavailableError,
	MAX_GATEWAY_RESPONSE_REPLAYS,
	untilGatewayTakes,
} from "./gateway-connection.ts";
import { ATTEMPT_ENDED } from "./pi-model-failure.ts";
import { answerText } from "./pi-runner-retry.ts";
import { z } from "./work/practice-scripts/lib/core/practice-script.ts";

export type Json =
	| string
	| number
	| boolean
	| null
	| readonly Json[]
	| { readonly [key: string]: Json };

export type StepKind = "WORKFLOW" | "READ" | "AGENT" | "CODE";

const REASONS = [
	"READ_DENIED",
	"SOURCE_UNAVAILABLE",
	"TIMED_OUT",
	"MODEL_FAILED",
	"LIMIT",
	"INVALID_OUTPUT",
	"PROGRAM_FAILED",
] as const;
/** The reasons that a program can send when it ends a step. */
export type StepReason = (typeof REASONS)[number];

/** The place of a step in its program. Only {@link reviewSteps} makes one. */
export type StepPath = string & { readonly stepPath: unique symbol };

export interface StepAt {
	/** The step that this one is a part of. */
	parent?: StepPath;
	/** The SHA-256 of the package whose program makes this call. */
	workflowDigest: string;
	/** A fixed word of the package: lower-case letters, digits and hyphens. It is stored longer than the contents. */
	name: string;
	kind: StepKind;
	/** What tells one round of a loop from the others, such as a file path. It may name work: the path holds its digest. */
	key?: string;
	/** Everything that a model step gets besides the captured work. A changed input never gets an old output. */
	input: Json;
}

export interface StepDone<T extends Json> {
	path: StepPath;
	output: T;
}

export interface ReviewSteps {
	/**
	 * Runs `work` and stores what it returns, or returns the stored output of a model step. Both give the same value: the
	 * keys of each object are sorted, and no credential of the sandbox is in it. `path` is the parent of the steps inside
	 * this one, and `stepId` names its row.
	 *
	 * @throws StepError that `stops` when the server refuses the step. CALL_UNKNOWN ends only the affected practice.
	 * @throws GatewayUnavailableError when the gateway stays away or names no code: another attempt goes on
	 * Any error of `work` is thrown again. The step then ends as failed, a step below the root when the root ends.
	 */
	step: <T extends Json>(
		at: StepAt,
		work: (signal: AbortSignal, path: StepPath, stepId: string) => Promise<T>,
	) => Promise<StepDone<T>>;
	/** The program inside this step starts once more in this attempt, so it can use the places of its steps again. */
	again: (parent: StepPath) => void;
}

/** The server refused the step. The same step cannot try again. */
const STOPS = [
	"ATTEMPT_ENDED",
	"CALL_UNKNOWN",
	"STEP_LIMIT",
	"STEP_REPEATED",
	"STEP_REFUSED",
] as const;
export type StepStop = (typeof STOPS)[number];

/**
 * A step without an output. The work of a step throws it with a {@link StepReason} to name why it failed. With a
 * {@link StepStop} it comes from the step itself, and `stops` tells the two apart.
 */
export class StepError extends Error {
	override name = "StepError";
	readonly code: StepReason | StepStop;

	constructor(code: StepReason | StepStop, message: string = code, options?: ErrorOptions) {
		super(message, options);
		this.code = code;
	}

	get stops(): boolean {
		return isStop(this.code);
	}
}

function isStop(code: string): code is StepStop {
	return STOPS.some((each) => each === code);
}

/** `ReviewStepLimits` of the server. */
export const STEP_LIMITS = {
	nameChars: 64,
	pathChars: 512,
	keyChars: 4096,
	outputBytes: 131_072,
	outputLevels: 100,
} as const;

const NAME = /^[a-z0-9]+(?:-[a-z0-9]+)*$/u;

const begunSchema = z.union([
	z.object({ stepId: z.uuid(), done: z.literal(true), output: z.json() }),
	z.object({ stepId: z.uuid(), done: z.literal(false) }),
]);

function sha256(text: string): string {
	return createHash("sha256").update(text).digest("hex");
}

/** The same value gives the same text, whatever the order in which a program set its keys. */
function canonical(value: Json): string {
	return JSON.stringify(value, (_key, each: unknown) =>
		typeof each === "object" && each !== null && !Array.isArray(each)
			? Object.fromEntries(Object.entries(each).toSorted(([a], [b]) => (a < b ? -1 : 1)))
			: each,
	);
}

function nestedDeeperThan(levels: number, value: Json): boolean {
	return (
		typeof value === "object" &&
		value !== null &&
		(levels === 0 || Object.values(value).some((each: Json) => nestedDeeperThan(levels - 1, each)))
	);
}

function pathOf(at: StepAt): StepPath {
	if (at.name.length > STEP_LIMITS.nameChars || !NAME.test(at.name)) {
		throw new StepError("STEP_REFUSED", "A step name has lower-case letters, digits and hyphens");
	}
	if ((at.key ?? "").length > STEP_LIMITS.keyChars) {
		throw new StepError("STEP_REFUSED", "The key is too long");
	}
	const round = at.key === undefined ? "" : `[${sha256(at.key).slice(0, 32)}]`;
	const path = `${at.parent === undefined ? "" : `${at.parent}/`}${at.name}${round}`;
	if (path.length > STEP_LIMITS.pathChars) {
		throw new StepError("STEP_REFUSED", "The steps are nested too deep");
	}
	// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- the one place that makes a path
	return path as StepPath;
}

/**
 * Only a code that the server names is final: any other status says nothing about the step, so another attempt goes on.
 * The text of such an answer can quote the call, so it stays out of the error.
 */
async function stopOf(response: Response): Promise<StepError | GatewayUnavailableError> {
	const text = await answerText(response);
	// Every route of a run says this end in the same words, and not as a code.
	const detail = text === ATTEMPT_ENDED ? "ATTEMPT_ENDED" : text;
	return isStop(detail)
		? new StepError(detail)
		: new GatewayUnavailableError(`The server did not take a step: HTTP ${response.status}`);
}

/** A nested step that stopped the program also ends the steps around it, and none of them has a reason of its own. */
function reasonOf(error: unknown): StepReason {
	const code = error instanceof StepError ? error.code : undefined;
	return REASONS.find((each) => each === code) ?? "PROGRAM_FAILED";
}

export interface StepGateway {
	/** `SANDBOX_STEPS_URL`: the steps of the run that this sandbox holds. */
	url: string;
	headers: Record<string, string>;
	/** Ends with the work of the run. */
	signal: AbortSignal;
	/** Takes the credentials of the sandbox out of a body before it leaves. */
	redact: (body: string) => string;
	transport?: typeof globalThis.fetch;
}

/** The steps of one run. A program uses one instance from its start to its end. */
export function reviewSteps(gateway: StepGateway): ReviewSteps {
	const { signal } = gateway;
	const transport = gateway.transport ?? globalThis.fetch;
	const used = new Set<StepPath>();
	/** What each step that ended well stored. The server keeps the first end of a step, so its output stays the same. */
	const outputs = new Map<StepPath, Json>();
	/**
	 * The steps below the root that failed. Their ends leave with the end of the root: until then the program can start
	 * again, and the server takes model calls only for a step without an end.
	 */
	const failedEnds = new Map<StepPath, () => Promise<unknown>>();

	/** Both routes accept the same call again, so a lost answer, a busy server and an error of the server are asked again. */
	async function post(route: string, body: object): Promise<{ status: number; answer: Response }> {
		const text = gateway.redact(JSON.stringify(body));
		for (let lost = 0, failed = 0; ;) {
			let answer: Response;
			try {
				answer = await untilGatewayTakes(async () => {
					const response = await transport(`${gateway.url}/${route}`, {
						method: "POST",
						signal,
						headers: { ...gateway.headers, "content-type": "application/json" },
						body: text,
					});
					// Read here, so that an answer that breaks off counts as lost.
					const content = response.status === 204 ? null : await response.arrayBuffer();
					return new Response(content, { status: response.status, headers: response.headers });
				}, signal);
			} catch (error) {
				lost += 1;
				if (
					signal.aborted ||
					gatewayConnectionFailure(error) !== "response" ||
					lost > MAX_GATEWAY_RESPONSE_REPLAYS
				) {
					throw new GatewayUnavailableError("The gateway did not answer for a step", {
						cause: error,
					});
				}
				await pause();
				continue;
			}
			if (![429, 502, 503, 504].includes(answer.status)) {
				failed += 1;
				if (answer.status < 500) {
					return { status: answer.status, answer };
				}
				if (failed > MAX_GATEWAY_RESPONSE_REPLAYS) {
					throw new GatewayUnavailableError("The server could not take a step");
				}
			}
			await pause();
		}
	}

	async function pause(): Promise<void> {
		try {
			await sleep(GATEWAY_RECONNECT_MS, undefined, { signal });
		} catch (error) {
			throw new GatewayUnavailableError("The work ended before the gateway took a step", {
				cause: error,
			});
		}
	}

	/** What a later attempt gets too: the database orders the keys of an object, and the gateway sees no credential. */
	function settled<T extends Json>(output: T): T {
		if (nestedDeeperThan(STEP_LIMITS.outputLevels, output)) {
			throw new StepError("INVALID_OUTPUT", "The output of the step is nested too deep");
		}
		const text = gateway.redact(canonical(output));
		if (Buffer.byteLength(text) > STEP_LIMITS.outputBytes) {
			throw new StepError("LIMIT", "The output of the step is too large");
		}
		// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- the same value with its keys in order
		return JSON.parse(text) as T;
	}

	/** Stores the end of a step. The answer is the reason why the server cannot store this output, or null. */
	async function finish(stepId: string, end: object): Promise<StepReason | null> {
		const { status, answer } = await post(`${stepId}/finish`, end);
		if (status === 204) {
			return null;
		}
		const stop = await stopOf(answer.clone());
		const detail = status === 422 ? await answerText(answer) : undefined;
		const reason = REASONS.find((each) => each === detail);
		if (reason === undefined) {
			throw stop;
		}
		return reason;
	}

	async function endFailed(root: StepPath): Promise<void> {
		for (const [path, send] of failedEnds) {
			if (path.startsWith(`${root}/`)) {
				await send();
				failedEnds.delete(path);
			}
		}
	}

	return {
		async step<T extends Json>(
			at: StepAt,
			work: (signal: AbortSignal, path: StepPath, stepId: string) => Promise<T>,
		) {
			const path = pathOf(at);
			if (used.has(path)) {
				throw new StepError(
					"STEP_REPEATED",
					"Two calls have the same place: give each round of a loop its key",
				);
			}
			used.add(path);
			const { status, answer } = await post("begin", {
				path,
				kind: at.kind,
				loopKey: at.key ?? null,
				workflowDigest: at.workflowDigest,
				inputDigest: sha256(canonical(at.input)),
			});
			if (status !== 200) {
				throw await stopOf(answer);
			}
			const begun = begunSchema.parse(await answer.json());
			const fail = async (reason: StepReason, error: string | null) => {
				const send = async () => finish(begun.stepId, { status: "FAILED", reason, error });
				if (at.parent === undefined) {
					await endFailed(path);
					await send();
				} else {
					failedEnds.set(path, send);
				}
			};
			failedEnds.delete(path);
			if (begun.done) {
				// The digest of the input is the same, so the output is what this work returned.
				// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- the work's own earlier value
				return { path, output: settled(begun.output as T) };
			}
			let output: T;
			try {
				output = settled(await work(signal, path, begun.stepId));
			} catch (error) {
				// The end of the work, or a gateway that stays away, is no failure of the step: the next attempt runs it again.
				if (!signal.aborted && !(error instanceof GatewayUnavailableError) && !outputs.has(path)) {
					await fail(
						reasonOf(error),
						// Redacted before the cut: half a credential at the limit would match nothing.
						error instanceof Error ? gateway.redact(error.message).slice(0, 500) : null,
					);
				}
				throw error;
			}
			const first = outputs.get(path);
			if (first !== undefined) {
				// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- the work's own earlier value
				return { path, output: first as T };
			}
			if (at.parent === undefined) {
				await endFailed(path);
			}
			const refused = await finish(begun.stepId, { status: "SUCCEEDED", output });
			if (refused !== null) {
				await fail(refused, null);
				throw new StepError(refused, "The server cannot store the output of the step");
			}
			outputs.set(path, output);
			return { path, output };
		},
		again(parent) {
			for (const path of used) {
				if (path.startsWith(`${parent}/`)) {
					used.delete(path);
				}
			}
		},
	};
}
