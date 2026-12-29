import { setTimeout as sleep } from "node:timers/promises";

import type { AssistantMessage, AssistantMessageEventStream } from "@earendil-works/pi-ai";
import type { AgentSession } from "@earendil-works/pi-coding-agent";

import {
	gatewayBusyBackoff,
	gatewayConnectionFailure,
	GATEWAY_RECONNECT_MS,
	PROXY_REFUSAL_HEADER,
} from "./gateway-connection.ts";
import { providerFailure } from "./pi-model-failure.ts";
import { AWAY_MS } from "./review-server.ts";
import {
	AttemptEndedError,
	AwayError,
	type Failure,
} from "./work/practice-scripts/host/contract.ts";

export class AgentRunError extends Error {
	static limit() {
		return new AgentRunError("The agent reached its model call limit without an answer", "LIMIT");
	}
	override name = "AgentRunError";
	constructor(message: string, reason: Failure["reason"] = "MODEL_FAILED") {
		super(message, { cause: { reason, message } satisfies Failure });
	}
}

export type ModelStream = AgentSession["agent"]["streamFunction"];

export interface ModelClock {
	now: () => number;
	wait: (ms: number, signal: AbortSignal) => Promise<void>;
}

const liveClock: ModelClock = {
	now: () => performance.now(),
	wait: async (ms, signal) => sleep(ms, undefined, { signal }),
};
// Pool waits may last as long as a review. A lock refusal should clear within the gateway's restart window.
const MAX_REVIEW_MS = 3 * 60 * 60 * 1000;
const poolRefusals = new Map([
	["CALLS_IN_FLIGHT", MAX_REVIEW_MS],
	["CAPACITY", MAX_REVIEW_MS],
	["CONTEXT_BUSY", AWAY_MS],
]);

/** One provider outage window across all agents of the review. Pending requests may be waiting in the gateway's pool. */
export function providerCalls(clock: ModelClock = liveClock) {
	let open = 0;
	let failingSince: number | undefined;
	const progress = () => {
		failingSince = undefined;
	};
	const failed = () => {
		failingSince ??= clock.now();
	};

	function check() {
		if (open === 0 && failingSince !== undefined && clock.now() - failingSince >= AWAY_MS) {
			throw new AwayError("PROVIDER_UNAVAILABLE");
		}
	}

	return async function call(
		stream: ModelStream,
		model: Parameters<ModelStream>[0],
		context: Parameters<ModelStream>[1],
		options: NonNullable<Parameters<ModelStream>[2]>,
		count: (message: AssistantMessage) => void,
	) {
		const signal = options.signal ?? new AbortController().signal;
		const fetch = options.fetch ?? globalThis.fetch;
		const waiting = {
			reason: "",
			contextMs: 0,
			totalMs: 0,
			next: gatewayBusyBackoff(),
		};
		for (;;) {
			signal.throwIfAborted();
			let transient = false;
			let poolWait: { reason: string; limit: number } | undefined;
			open += 1;
			try {
				const { message, refusal, status } = await receive(
					stream,
					model,
					context,
					options,
					fetch,
					progress,
				);
				signal.throwIfAborted();
				const limit = refusal === null ? undefined : poolRefusals.get(refusal);
				if (refusal !== null && limit !== undefined) {
					poolWait = { reason: refusal, limit };
				} else {
					count(message);
					const failure = providerFailure(message);
					if (failure.ended || refusal === "ATTEMPT_ENDED") {
						throw new AttemptEndedError();
					}
					if (refusal === "BUDGET" || refusal === "BUDGET_HELD") {
						throw new AwayError("BUDGET");
					}
					if (refusal === "AGENT_LIMIT") {
						throw AgentRunError.limit();
					}
					if (hasAnswer(message)) {
						progress();
						return message;
					}
					if (!failure.retry && status !== 429 && (status ?? 0) < 500 && !emptyReply(message)) {
						throw new Error("The provider could not answer this task.");
					}
					transient = true;
				}
			} catch (error) {
				signal.throwIfAborted();
				if (gatewayConnectionFailure(error) === undefined) {
					throw error;
				}
				transient = true;
			} finally {
				open -= 1;
			}
			if (poolWait !== undefined) {
				if (waiting.reason !== poolWait.reason) {
					waiting.reason = poolWait.reason;
					waiting.contextMs = 0;
					waiting.next = gatewayBusyBackoff();
				}
				const contextBusy = poolWait.reason === "CONTEXT_BUSY";
				const remaining = Math.min(
					MAX_REVIEW_MS - waiting.totalMs,
					contextBusy ? poolWait.limit - waiting.contextMs : poolWait.limit,
				);
				if (remaining > 0) {
					const beforeWait = clock.now();
					await clock.wait(Math.min(waiting.next(), remaining), signal);
					signal.throwIfAborted();
					const waited = clock.now() - beforeWait;
					waiting.totalMs += waited;
					if (contextBusy) {
						waiting.contextMs += waited;
					}
					if (waited < remaining) {
						continue;
					}
				}
				throw new AgentRunError(
					contextBusy
						? "The server stayed busy and could not start the model call."
						: "The server stayed busy waiting for a place for the model call.",
					"WORKFLOW_FAILED",
				);
			}
			waiting.reason = "";
			if (transient) {
				failed();
			}
			await clock.wait(GATEWAY_RECONNECT_MS, signal);
			if (transient) {
				check();
			}
		}
	};
}

function emptyReply(message: AssistantMessage) {
	return message.stopReason === "stop" || message.stopReason === "toolUse";
}

function hasAnswer(message: AssistantMessage) {
	return (
		message.stopReason === "length" ||
		(emptyReply(message) &&
			message.content.some(
				(part) => part.type === "toolCall" || (part.type === "text" && part.text.trim() !== ""),
			))
	);
}

async function receive(
	stream: ModelStream,
	model: Parameters<ModelStream>[0],
	context: Parameters<ModelStream>[1],
	options: NonNullable<Parameters<ModelStream>[2]>,
	transport: typeof fetch,
	progress: () => void,
) {
	const responseInfo: { refusal: string | null; status?: number } = { refusal: null };
	const fetch: typeof globalThis.fetch = async (input, init) => {
		const response = await transport(input, { ...init, signal: options.signal, redirect: "error" });
		responseInfo.status = response.status;
		responseInfo.refusal = response.headers.get(PROXY_REFUSAL_HEADER);
		return response;
	};
	const incoming = await stream(model, context, { ...options, fetch, maxRetries: 0 });
	const message = await readResponse(incoming, progress);
	return { message, ...responseInfo };
}

async function readResponse(incoming: AssistantMessageEventStream, progress: () => void) {
	// Only tokens reset the failure window. Starting a stream or receiving headers may still end in an empty reply.
	for await (const event of incoming) {
		if (
			event.type === "text_delta" ||
			event.type === "thinking_delta" ||
			event.type === "toolcall_delta"
		) {
			progress();
		}
	}
	return incoming.result();
}
