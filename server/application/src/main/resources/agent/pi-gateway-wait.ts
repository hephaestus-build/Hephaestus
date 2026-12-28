import { setTimeout as sleep } from "node:timers/promises";

import { createAssistantMessageEventStream, type AssistantMessage } from "@earendil-works/pi-ai";
import type { AgentSession } from "@earendil-works/pi-coding-agent";

import {
	gatewayConnectionFailure,
	GatewayUnavailableError,
	GATEWAY_RECONNECT_MS,
	PROXY_REFUSAL_HEADER,
	MAX_GATEWAY_RESPONSE_REPLAYS,
	untilGatewayDecides,
	untilGatewayTakes,
} from "./gateway-connection.ts";
import { diagnose } from "./pi-diagnostics.ts";
import { errorText } from "./pi-error-text.ts";

type Stream = AgentSession["agent"]["streamFunction"];

/** The lease wrapper stops the process at lease expiry; this wait also obeys the model call's cancellation and work bound. */
export function waitForGateway(
	stream: Stream,
	workDeadline: number,
	observer: {
		waiting?: () => void;
		unavailable?: () => void;
		/** Gets the rule by which the proxy refused the call. Answers whether that rule ends the review of the call. */
		refused?: (rule: string) => boolean;
	} = {},
): Stream {
	return async (model, context, options) => {
		const deadline = AbortSignal.timeout(Math.max(0, workDeadline - Date.now()));
		const unavailable = new AbortController();
		const signal = AbortSignal.any([
			deadline,
			unavailable.signal,
			...(options?.signal === undefined ? [] : [options.signal]),
		]);
		const isAborted = () => signal.aborted;
		const transport = options?.fetch ?? globalThis.fetch;
		let failure: "connection" | "response" | undefined;
		const failureKind = () => failure;
		// The work ended after the gateway refused the call: that is the gateway's loss, not a cancelled call.
		let lostAtWorkEnd = false;
		const lostWithWork = () => lostAtWorkEnd;
		let waits = 0;
		const waited = () => {
			waits += 1;
			observer.waiting?.();
			if (Number.isInteger(Math.log2(waits))) {
				diagnose("gateway.waiting", { waits });
			}
		};
		const fetchGateway: typeof fetch = async (input, init) => {
			failure = undefined;
			// The deadline can cut a retry that hangs instead of refusing; the earlier refusal makes it the gateway's loss.
			let refusals = 0;
			let response: Response;
			try {
				// A refused connection reached no server, so the call waits here until the gateway takes it. A busy gateway
				// answered, so it is not lost: the session sees neither a failed call nor a lost gateway.
				response = await untilGatewayDecides(
					async () => {
						const taken = await untilGatewayTakes(
							async () => transport(input, init),
							signal,
							() => {
								refusals += 1;
								waited();
							},
						);
						refusals = 0;
						return taken;
					},
					signal,
					waited,
				);
				signal.throwIfAborted();
			} catch (error) {
				failure = isAborted() ? undefined : gatewayConnectionFailure(error);
				lostAtWorkEnd =
					deadline.aborted &&
					options?.signal?.aborted !== true &&
					(refusals > 0 || gatewayConnectionFailure(error) === "connection");
				throw error;
			}
			const rule = response.status === 403 ? response.headers.get(PROXY_REFUSAL_HEADER) : null;
			if (rule !== null && observer.refused?.(rule) === true) {
				await response.body?.cancel();
				// The SDK reads the text of a failure to decide on a retry, so this one says nothing that it retries.
				return Response.json(
					{ error: { message: "The gateway refused this call." } },
					{ status: 403 },
				);
			}
			if (response.body === null) {
				return response;
			}
			const reader = response.body.getReader();
			const body = new ReadableStream<Uint8Array>({
				async pull(controller) {
					try {
						const next = await reader.read();
						if (next.done) {
							reader.releaseLock();
							controller.close();
						} else {
							controller.enqueue(next.value);
						}
					} catch (error) {
						failure =
							!isAborted() && gatewayConnectionFailure(error) !== undefined
								? "response"
								: undefined;
						reader.releaseLock();
						controller.error(error);
					}
				},
				async cancel(reason) {
					try {
						await reader.cancel(reason);
					} finally {
						reader.releaseLock();
					}
				},
			});
			return new Response(body, {
				status: response.status,
				statusText: response.statusText,
				headers: response.headers,
			});
		};
		const call = async () => {
			failure = undefined;
			return stream(model, context, { ...options, signal, fetch: fetchGateway });
		};
		let current = await call();
		const output = createAssistantMessageEventStream();
		void (async () => {
			let started = false;
			let lastFailure: AssistantMessage | undefined;
			let lostResponses = 0;
			function countResponseLoss(): void {
				if (failureKind() !== "response") {
					return;
				}
				lostResponses += 1;
				if (lostResponses <= MAX_GATEWAY_RESPONSE_REPLAYS) {
					return;
				}
				const error = new GatewayUnavailableError(
					"The gateway repeatedly disconnected a model response",
				);
				unavailable.abort(error);
				observer.unavailable?.();
				throw error;
			}
			try {
				for (;;) {
					let again = false;
					for await (const event of current) {
						if (event.type === "error" && lostWithWork()) {
							observer.unavailable?.();
						}
						if (event.type === "error" && failureKind() !== undefined && !isAborted()) {
							lastFailure = event.error;
							countResponseLoss();
							again = true;
							break;
						}
						// Agent core appends on start; replay partials replace that same assistant message.
						const repeatedStart = event.type === "start" && started;
						started ||= event.type === "start";
						if (!repeatedStart) {
							output.push(event);
						}
					}
					if (!again) {
						output.end(await current.result());
						return;
					}
					waited();
					await sleep(GATEWAY_RECONNECT_MS, undefined, { signal });
					current = await call();
				}
			} catch (error) {
				const previous = lastFailure ?? (await current.result());
				const stopReason = isAborted() ? "aborted" : "error";
				const failed: AssistantMessage = {
					...previous,
					content: [],
					stopReason,
					errorMessage: errorText(error),
				};
				output.push({ type: "error", reason: stopReason, error: failed });
				output.end();
			}
		})();
		return output;
	};
}
