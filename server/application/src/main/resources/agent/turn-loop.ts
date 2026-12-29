import type { AgentSession, AgentSessionEvent } from "@earendil-works/pi-coding-agent";

import { openRunSession, type RunDescriptor, type RunPlace } from "./pi-session.ts";

/**
 * The codes the worker's LLM proxy starts an error message with when the provider sent nothing for its idle bound,
 * when the provider's breaker refuses calls, or when a call lost its place in the model pool (`LlmProxyService`). The
 * turn then fails without a retry.
 */
const MODEL_UNAVAILABLE = ["upstream_stalled", "upstream_paused", "capacity_lease_ended"] as const;
export type ModelUnavailable = (typeof MODEL_UNAVAILABLE)[number];

export type ModelHalt = { reason: "calls" } | { reason: "stalled"; detail: ModelUnavailable };

interface TurnEnding<Result> {
	observe?: (event: AgentSessionEvent) => void;
	correction: () => Parameters<AgentSession["sendCustomMessage"]>[0] | undefined;
	finish: () => Promise<Result>;
	close?: () => void;
}

interface PiTurnInput<Result> {
	place: RunPlace;
	describe: (callsLeft: () => number) => RunDescriptor;
	prompt: string;
	maxModelCalls: number;
	stop: {
		signal: AbortSignal;
		bind: (session: AgentSession) => void;
		halt: (halt: ModelHalt) => void;
	};
	prepare: (session: AgentSession, signal: AbortSignal) => Promise<void>;
	ending: (session: AgentSession) => TurnEnding<Result>;
}

export async function runPiTurn<Result>({
	place,
	describe,
	prompt,
	maxModelCalls,
	stop,
	prepare,
	ending,
}: PiTurnInput<Result>): Promise<Result> {
	let calls = 0;
	const callsLeft = () => maxModelCalls - calls;
	const { session } = await openRunSession(place, describe(callsLeft));
	let completion: TurnEnding<Result> | undefined;
	let unsubscribe: (() => void) | undefined;
	try {
		stop.bind(session);
		completion = ending(session);
		const { observe, correction, finish } = completion;
		unsubscribe = session.subscribe((event) => {
			observe?.(event);
			if (event.type !== "message_end" || event.message.role !== "assistant") {
				return;
			}
			calls += 1;
			const { stopReason, errorMessage } = event.message;
			// Only a turn that goes on to a tool stops here. An answer, a cut answer or a failed call at the limit
			// ends the turn as it would anyway, with its own reason.
			if (callsLeft() <= 0 && stopReason === "toolUse") {
				stop.halt({ reason: "calls" });
			}
			if (stopReason === "error" && errorMessage !== undefined) {
				const detail = MODEL_UNAVAILABLE.find((code) => errorMessage.includes(code));
				if (detail !== undefined) {
					stop.halt({ reason: "stalled", detail });
				}
			}
		});
		if (!stop.signal.aborted) {
			await prepare(session, stop.signal);
		}
		if (!stop.signal.aborted) {
			await session.prompt(prompt);
		}
		// A tool call that a stop skipped needs nothing here: Pi stores an error result for it.
		await session.waitForIdle();
		if (!stop.signal.aborted && callsLeft() > 0) {
			const message = correction();
			if (message !== undefined) {
				await session.sendCustomMessage(message, { triggerTurn: true });
				await session.waitForIdle();
			}
		}
		return await finish();
	} finally {
		try {
			completion?.close?.();
		} finally {
			unsubscribe?.();
			session.dispose();
		}
	}
}
