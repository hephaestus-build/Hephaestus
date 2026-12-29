import { setTimeout as sleep } from "node:timers/promises";

import { z } from "zod";

import type { RunContext } from "./driver.ts";
import { retryAfterMs } from "./gateway-capabilities.ts";
import { gatewayConnectionFailure, GATEWAY_RECONNECT_MS } from "./gateway-connection.ts";
import { redactCredentials } from "./pi-agent-sandbox.ts";
import { ATTEMPT_ENDED } from "./pi-model-failure.ts";
import {
	AttemptEndedError,
	JournalFullError,
	AwayError,
	type Server,
} from "./work/practice-scripts/host/contract.ts";
import { answered, begun, evidence, readers } from "./work/practice-scripts/host/input.ts";

export const AWAY_MS = 120_000;

export function reviewRedactor(headers: RunContext["gateway"]["headers"]) {
	const token = headers.authorization?.replace(/^Bearer /iu, "");
	return (text: string) =>
		redactCredentials(
			token === undefined || token === "" ? text : text.replaceAll(token, "[credential]"),
		);
}

const problem = z.object({ detail: z.string() });
export function reviewServer(
	{ assignment, gateway, signal }: RunContext,
	transport: typeof fetch = globalThis.fetch,
): Server {
	const base = `${gateway.url}/internal/agent/runs/${encodeURIComponent(assignment.runId)}/review`;
	const redact = reviewRedactor(gateway.headers);

	async function request(method: "GET" | "POST" | "PUT", route: string, value?: object) {
		const away = AbortSignal.timeout(AWAY_MS);
		const patience = AbortSignal.any([signal, away]);
		const body = value === undefined ? undefined : redact(JSON.stringify(value));
		for (;;) {
			let wait = GATEWAY_RECONNECT_MS;
			try {
				const response = await transport(`${base}/${route}`, {
					method,
					signal: patience,
					redirect: "error",
					headers: { ...gateway.headers, "content-type": "application/json" },
					body,
				});
				if (response.status !== 429 && response.status < 500) {
					// Read inside the retry boundary. Each route accepts the same request after a lost response.
					const text = await response.text();
					// Error bodies can come from an intermediary and need not be JSON.
					const data: unknown =
						text === "" ||
						(!response.ok && response.headers.get("content-type")?.includes("json") !== true)
							? undefined
							: JSON.parse(text);
					const detail = problem.safeParse(data).data?.detail;
					if (response.status === 409 && (detail === "ATTEMPT_ENDED" || detail === ATTEMPT_ENDED)) {
						throw new AttemptEndedError();
					}
					if (response.ok || response.status === 422) {
						return {
							status: response.status,
							data,
							detail: detail === undefined ? undefined : redact(detail),
						};
					}
					throw new Error(`The review server refused ${method} (HTTP ${response.status})`);
				}
				wait = retryAfterMs(response);
				await response.body?.cancel();
			} catch (error) {
				signal.throwIfAborted();
				if (!away.aborted && gatewayConnectionFailure(error) === undefined) {
					throw error;
				}
			}
			await sleep(wait, undefined, { signal: patience }).catch(() => undefined);
			signal.throwIfAborted();
			if (away.aborted) {
				throw new AwayError(
					"SERVER_UNAVAILABLE",
					"The review server did not answer for two minutes",
				);
			}
		}
	}
	async function accepted(method: "GET" | "POST" | "PUT", route: string, value?: object) {
		const result = await request(method, route, value);
		if (result.status === 422) {
			if (method === "POST" && route === "calls" && result.detail === "LIMIT") {
				throw new JournalFullError(result.detail);
			}
			throw new Error(result.detail ?? "The review server refused the value");
		}
		return result.data;
	}

	return {
		begin: async (call) => begun.parse(await accepted("POST", "calls", call)),
		start: async (id) => {
			await accepted("PUT", `calls/${encodeURIComponent(id)}/start`);
		},
		end: async (id, end) => {
			const data = await accepted("PUT", `calls/${encodeURIComponent(id)}`, end);
			return "answer" in end ? answered.parse(data) : undefined;
		},
		log: async (id, lines) => {
			await accepted("PUT", `calls/${encodeURIComponent(id)}/log`, lines);
		},
		evidence: async (call, values) => {
			const response = await request("POST", "evidence", { call, values });
			const places = evidence.parse(response.data);
			if (places.length !== values.length) {
				throw new Error("The review server returned the wrong number of evidence checks");
			}
			return places;
		},
		save: async (practice, end) => {
			await accepted("PUT", `results/${encodeURIComponent(practice)}`, end);
		},
		readers: async () => readers.parse(await accepted("GET", "feedback/readers")),
		checkFeedback: async (reader, answer) => {
			const result = await request("POST", "feedback/check", { reader, answer });
			return result.status === 422
				? (result.detail ?? "The server refused the feedback.")
				: undefined;
		},
		feedback: async (end) => {
			await accepted("PUT", "feedback", end);
		},
		finish: async () => {
			await accepted("POST", "end");
		},
	};
}
