/** Deterministic OpenAI chat replay for synthetic workspaces. Never forwards a request. */
import { createHash } from "node:crypto";
import { once } from "node:events";
import { readFile } from "node:fs/promises";
import { createServer, type ServerResponse } from "node:http";
import { setTimeout as sleep } from "node:timers/promises";
import { parseArgs } from "node:util";

import {
	parseReplay,
	claimReplayTool,
	rollStep,
	SEEN_LIMIT,
	seenCounts,
	selectReplayCall,
	sensitivityGrid,
	type ReplaySample,
} from "./lib/capacity-replay.ts";
import {
	claimTurn,
	parseScript,
	renderReply,
	unusedTurns,
	type Script,
	type ToolCall,
} from "./lib/capacity-script.ts";
import { asArray, asRecord, isRecord, parseJson } from "./lib/json.ts";

const { values } = parseArgs({
	options: {
		replay: { type: "string" },
		script: { type: "string" },
		grid: { type: "boolean" },
		"tool-mode": { type: "string", default: "mixed-read" },
		port: { type: "string", default: "8080" },
	},
});
if (values.grid === true) {
	process.stdout.write(`${JSON.stringify(sensitivityGrid(), null, 2)}\n`);
} else {
	if (values.replay === undefined || values.replay === "") {
		throw new Error("--replay is required; generate assumed cases with --grid");
	}
	const replay = parseReplay(parseJson(await readFile(values.replay, "utf8")));
	const runLabel = process.env.CAPACITY_RUN_LABEL;
	if (runLabel !== undefined && !/^[a-z0-9-]+$/u.test(runLabel)) {
		throw new Error("Invalid run label");
	}
	const toolMode = values["tool-mode"];
	if (!["none", "mixed-read", "roll", "script"].includes(toolMode)) {
		throw new Error("--tool-mode must be none|mixed-read|roll|script");
	}
	if ((toolMode === "script") !== (values.script !== undefined && values.script !== "")) {
		throw new Error("--script goes with --tool-mode script, and only with it");
	}
	const script: Script | null =
		toolMode === "script"
			? parseScript(parseJson(await readFile(values.script ?? "", "utf8")))
			: null;
	// Script mode keeps every request body, synthetic by contract, for the drill's canary scans; `/requests` serves
	// them and no log line holds one.
	const scriptUsed = new Map<string, number>();
	const scripted: { call: number; turn: string | null; sha256: string; body: string }[] = [];
	// Model calls that script mode refused before any turn could see them: too large, malformed, or to another path.
	let refused = 0;
	const port = Number(values.port);
	if (!Number.isSafeInteger(port) || port < 1 || port > 65_535) {
		throw new Error("--port must be 1..65535");
	}
	let sequence = 0;
	const toolSent = new Set<string>();
	const callOrdinals = new Map<string, number>();
	// The turn-roll drill releases its turn once the servers rolled. A drill after it on the same fake holds again.
	let released = false;
	// The turn-removal drill asks whether text it removed still reached the model. Only roll mode keeps the
	// bodies, which hold the drill's synthetic questions, and only `/seen` reads them, as two counts.
	const received: string[] = [];
	/** The request's scripted reply: undefined outside script mode, null when no turn answers it. */
	const scriptTurn = (raw: string, call: number): Scripted | null | undefined => {
		if (script === null) {
			return undefined;
		}
		const turn = claimTurn(script, scriptUsed, raw);
		const rendered = turn === null ? null : renderReply(turn, raw);
		scripted.push({
			call,
			// A turn whose capture found nothing did not answer, so it counts as unscripted.
			turn: turn === null || rendered === null ? null : turn.id,
			sha256: createHash("sha256").update(raw).digest("hex"),
			body: raw,
		});
		return rendered;
	};
	/** The reply of this request, in the shape that both response paths write. */
	const reply = (
		body: Record<string, unknown>,
		call: number,
		sample: ReplaySample,
		requestKey: string,
		turn: Scripted | undefined,
	) => {
		if (turn !== undefined) {
			return scriptCompletion(body, call, sample, turn);
		}
		if (toolMode === "roll") {
			return rollCompletion(body, call, sample, released);
		}
		return completion(body, call, sample, toolSent, requestKey, toolMode === "mixed-read");
	};
	const server = createServer((request, response) => {
		void handle();
		async function handle() {
			try {
				await serve();
			} catch {
				if (script !== null) {
					refused += 1;
				}
				if (!response.headersSent) {
					response.writeHead(400);
				}
				response.end();
			}
		}
		/** Script mode's account of its turns, and the requests it received; false for any other request. */
		function scriptControl(): boolean {
			if (script === null || request.method !== "GET") {
				return false;
			}
			const url = new URL(request.url ?? "/", "http://provider");
			if (url.pathname === "/script") {
				response.writeHead(200, { "content-type": "application/json" }).end(
					JSON.stringify({
						used: Object.fromEntries(scriptUsed),
						unused: unusedTurns(script, scriptUsed),
						unscripted: scripted.filter((entry) => entry.turn === null).length + refused,
						refused,
						requests: scripted.length,
					}),
				);
				return true;
			}
			if (url.pathname === "/requests") {
				const after = Number(url.searchParams.get("after") ?? "0");
				response
					.writeHead(200, { "content-type": "application/json" })
					.end(JSON.stringify(scripted.filter((entry) => entry.call > after)));
				return true;
			}
			return false;
		}
		/** Refuses the request; in script mode a refused POST counts as an unscripted model call. */
		function refuse(status: number) {
			if (script !== null && request.method === "POST") {
				refused += 1;
			}
			response.writeHead(status).end();
		}
		/** Answers a request that is not a completion; false for a completion. */
		function control(): boolean {
			if (request.method === "GET" && request.url === "/v1/models") {
				response.writeHead(200, { "content-type": "application/json" }).end(
					JSON.stringify({
						object: "list",
						data: [
							{ id: "capacity-replay", object: "model", created: 0, owned_by: "capacity-bench" },
						],
					}),
				);
			} else if (request.url === "/health") {
				response.end("ok");
			} else if (
				toolMode === "roll" &&
				request.method === "POST" &&
				(request.url === "/release" || request.url === "/hold")
			) {
				released = request.url === "/release";
				response.writeHead(204).end();
			} else if (
				toolMode === "roll" &&
				request.method === "GET" &&
				request.url?.startsWith("/seen?") === true
			) {
				const text = new URL(request.url, "http://provider").searchParams.get("text") ?? "";
				response
					.writeHead(200, { "content-type": "application/json" })
					.end(JSON.stringify(seenCounts(received, text)));
			} else if (scriptControl()) {
				return true;
			} else if (request.method !== "POST" || request.url !== "/v1/chat/completions") {
				refuse(404);
			} else {
				return false;
			}
			return true;
		}
		async function serve() {
			if (control()) {
				return;
			}
			const chunks: Buffer[] = [];
			let size = 0;
			for await (const part of request) {
				const chunk = Buffer.isBuffer(part) ? part : Buffer.from(String(part));
				size += chunk.length;
				if (size > 4 * 1024 * 1024) {
					refuse(413);
					return;
				}
				chunks.push(chunk);
			}
			const raw = Buffer.concat(chunks).toString("utf8");
			const body = asRecord(parseJson(raw), "request");
			asArray(body.messages, "messages");
			if (toolMode === "roll") {
				received.push(raw);
				if (received.length > SEEN_LIMIT) {
					received.shift();
				}
			}
			const { sample, logicalKey, ordinal, marker, requestKey } = selectReplayCall(
				raw,
				replay.samples,
				runLabel,
				callOrdinals,
			);
			sequence += 1;
			const call = sequence;
			const log = (phase: string) =>
				process.stdout.write(
					`${JSON.stringify({
						call,
						syntheticMarker: marker,
						runLabel,
						replayKey: logicalKey,
						callOrdinal: ordinal,
						phase,
						at: new Date().toISOString(),
						provenance: replay.provenance,
						status: sample.status,
						inputTokens: sample.inputTokens,
						outputTokens: sample.outputTokens,
					})}\n`,
				);
			log("arrival");
			// Request/response bodies and headers never enter logs.
			const turn = scriptTurn(raw, call);
			if (turn === null) {
				// No synthetic text may stand in for a scripted answer.
				response.writeHead(500).end('{"error":{"type":"unscripted"}}');
				log("unscripted");
				return;
			}
			if (sample.status === 429) {
				response.writeHead(429, { "retry-after": "1" }).end('{"error":{"type":"rate_limit"}}');
				log("end");
				return;
			}
			const { tool, text, model, usage } = reply(body, call, sample, requestKey, turn);
			await sleep(sample.ttftMs);
			if (response.destroyed) {
				log("cancelled");
				return;
			}
			if (body.stream === true) {
				response.writeHead(200, { "content-type": "text/event-stream" });
				log("first_token");
				for (let index = 0; index < 20; index += 1) {
					await write(response, {
						id: `capacity-${call}`,
						object: "chat.completion.chunk",
						model,
						choices: [
							{
								index: 0,
								delta: {
									content: text.slice(
										Math.floor((index * text.length) / 20),
										Math.floor(((index + 1) * text.length) / 20),
									),
								},
								finish_reason: null,
							},
						],
					});
					await sleep((sample.durationMs - sample.ttftMs) / 20);
					if (isDestroyed(response)) {
						log("cancelled");
						return;
					}
				}
				await write(response, {
					id: `capacity-${call}`,
					object: "chat.completion.chunk",
					model,
					choices: [
						{
							index: 0,
							delta: tool ? { tool_calls: [tool] } : {},
							finish_reason: tool ? "tool_calls" : "stop",
						},
					],
					usage,
				});
				response.end("data: [DONE]\n\n");
			} else {
				await sleep(sample.durationMs - sample.ttftMs);
				response.writeHead(200, { "content-type": "application/json" }).end(
					JSON.stringify({
						id: `capacity-${call}`,
						object: "chat.completion",
						model,
						choices: [
							{
								index: 0,
								message: {
									role: "assistant",
									content: text,
									...(tool ? { tool_calls: [tool] } : {}),
								},
								finish_reason: tool ? "tool_calls" : "stop",
							},
						],
						usage,
					}),
				);
			}
			log("end");
		}
	});
	server.listen(port, "0.0.0.0", () => {
		// Stdout carries the per-call log lines, so the start goes to stderr, where a test can wait for it.
		process.stderr.write(`capacity provider listening on ${port}\n`);
	});
	for (const signal of ["SIGTERM", "SIGINT"] as const) {
		process.once(signal, () => {
			server.close();
		});
	}
}

function isDestroyed(response: ServerResponse): boolean {
	return response.destroyed;
}

function completion(
	body: Record<string, unknown>,
	call: number,
	sample: ReplaySample,
	toolSent: Set<string>,
	requestKey: string,
	toolsEnabled: boolean,
) {
	const tools = asArray(body.tools ?? [], "tools").map((tool) => asRecord(tool, "tool"));
	const useTools = (createHash("sha256").update(requestKey).digest()[0] ?? 0) % 2 === 0;
	const read = tools.find((tool) => isRecord(tool.function) && tool.function.name === "read");
	const tool =
		toolsEnabled && useTools && read && claimReplayTool(toolSent, requestKey)
			? {
					index: 0,
					id: `call_${call}`,
					type: "function",
					function: { name: "read", arguments: '{"path":"INDEX.md"}' },
				}
			: null;
	return {
		tool,
		text: " Synthetic benchmark response.".repeat(Math.ceil(sample.outputTokens / 4)),
		model: typeof body.model === "string" ? body.model : "capacity-replay",
		usage: usageOf(sample),
	};
}

function usageOf(sample: ReplaySample) {
	return {
		prompt_tokens: sample.inputTokens,
		completion_tokens: sample.outputTokens,
		total_tokens: sample.inputTokens + sample.outputTokens,
	};
}

/** The turn-roll drill's turn: `bash` while the turn waits for its release, then the answer. */
function rollCompletion(
	body: Record<string, unknown>,
	call: number,
	sample: ReplaySample,
	released: boolean,
) {
	const tools = asArray(body.tools ?? [], "tools").map((tool) => asRecord(tool, "tool"));
	const bash = tools.some((tool) => isRecord(tool.function) && tool.function.name === "bash");
	const step = bash
		? rollStep(asArray(body.messages, "messages"), released)
		: { text: "Synthetic turn-roll response." };
	return {
		tool:
			"command" in step
				? {
						index: 0,
						id: `call_${call}`,
						type: "function",
						function: { name: "bash", arguments: JSON.stringify({ command: step.command }) },
					}
				: null,
		text: "command" in step ? "Running the command." : step.text,
		model: typeof body.model === "string" ? body.model : "capacity-replay",
		usage: usageOf(sample),
	};
}

/** A scripted turn's reply for one request, its captures filled in. */
interface Scripted {
	content: string | null;
	toolCall: ToolCall | null;
}

/** A scripted turn's reply, in the shape that both response paths write. */
function scriptCompletion(
	body: Record<string, unknown>,
	call: number,
	sample: ReplaySample,
	turn: Scripted,
) {
	return {
		tool:
			turn.toolCall === null
				? null
				: {
						index: 0,
						id: `call_${call}`,
						type: "function",
						function: {
							name: turn.toolCall.name,
							arguments: JSON.stringify(turn.toolCall.arguments),
						},
					},
		text: turn.content ?? "",
		model: typeof body.model === "string" ? body.model : "capacity-replay",
		usage: usageOf(sample),
	};
}

async function write(response: ServerResponse, value: unknown) {
	if (!response.write(`data: ${JSON.stringify(value)}\n\n`)) {
		const abort = new AbortController();
		const closed = () => {
			abort.abort();
		};
		response.once("close", closed);
		try {
			if (!response.destroyed) {
				await once(response, "drain", {
					signal: AbortSignal.any([abort.signal, AbortSignal.timeout(30_000)]),
				});
			}
		} catch (error) {
			if (!response.destroyed) {
				throw error;
			}
		} finally {
			response.off("close", closed);
		}
	}
}
