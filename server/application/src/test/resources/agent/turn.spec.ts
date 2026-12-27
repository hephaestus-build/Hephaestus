import assert from "node:assert/strict";
import { once } from "node:events";
import { existsSync, readFileSync, statSync } from "node:fs";
import { createServer, type IncomingMessage, type ServerResponse } from "node:http";
import { syncBuiltinESMExports } from "node:module";
import nodePath from "node:path";
import test, { type TestContext } from "node:test";
// oxlint-disable-next-line no-restricted-imports -- partial updates stream on a real interval, a race bounds a wait, and other tests run on fake timers
import timers, { setTimeout as sleep } from "node:timers/promises";

import {
	ModelRuntime,
	type SessionEntry,
	type SessionMessageEntry,
} from "@earendil-works/pi-coding-agent";

import {
	CONTEXT_FOLDER_TOOL_NAMES,
	CONVERSATION_TOOL_NAMES,
	isRecord,
	type PartialSnapshot,
	type TurnEnd,
} from "../../../main/resources/agent/conversation-host-protocol.ts";
import {
	breakpointBeforeSituation,
	CUT_OFF_STEER,
	failureSummary,
	forbidTools,
	httpTurnApi,
	leaseLost,
	type LinkAnswer,
	type ModelFactory,
	partialStream,
	proxyModels,
	THINKING_STAGE,
	theirLastWords,
	tooLarge,
	turnStage,
	type TurnApi,
	WorkerStatusError,
} from "../../../main/resources/agent/turn.ts";
import english from "../../../main/resources/copy/mentoring.en.json" with { type: "json" };
import {
	AGENT_DIR,
	contextOf,
	DOCUMENTS,
	fakeWorker,
	type FakeWorker,
	isSessionEntry,
	REPOSITORY,
	REPOSITORY_PATH,
	runTurn,
	partialReader,
	SITUATION,
	startTurn,
	toolRuns,
} from "./turn-worker.ts";

import { assertToolEnvironment } from "./tool-environment-check.ts";
import { assertRecoveredTurn, CUT_ANSWER, WHOLE_ANSWER } from "./turn-stream-cut.ts";

// The faux provider ships in pi-ai, which the root package reaches only through pi-coding-agent.
const piAi: unknown = await import(
	new URL("../../pi-ai/dist/index.js", import.meta.resolve("@earendil-works/pi-coding-agent")).href
);

interface FauxRequest {
	messages: unknown[];
}

type FauxStep = (context: FauxRequest, options?: { reasoning?: string }) => unknown;

interface FauxHandle {
	provider: Parameters<ModelRuntime["registerNativeProvider"]>[0];
	getModel: () => { id: string };
	appendResponses: (steps: FauxStep[]) => void;
}

interface FauxModule {
	getCurrentTools: (messages: unknown[]) => { name: string }[];
	fauxProvider: (options: {
		provider: string;
		tokensPerSecond?: number;
		models?: { id: string; reasoning?: boolean; contextWindow?: number; maxTokens?: number }[];
	}) => FauxHandle;
	fauxAssistantMessage: (
		content: unknown,
		options?: { stopReason?: string; errorMessage?: string },
	) => unknown;
	fauxText: (text: string) => unknown;
	fauxThinking: (thinking: string) => unknown;
	fauxToolCall: (name: string, args: Record<string, unknown>) => unknown;
}

function isFauxModule(value: unknown): value is FauxModule {
	return (
		typeof value === "object" &&
		value !== null &&
		"getCurrentTools" in value &&
		typeof value.getCurrentTools === "function" &&
		"fauxProvider" in value &&
		typeof value.fauxProvider === "function" &&
		"fauxAssistantMessage" in value &&
		typeof value.fauxAssistantMessage === "function"
	);
}

if (!isFauxModule(piAi)) {
	throw new Error("pi-ai ships no faux provider");
}
const faux = piAi;

function textOf(message: unknown): string {
	if (!isRecord(message)) {
		return "";
	}
	const { content } = message;
	if (typeof content === "string") {
		return content;
	}
	return Array.isArray(content)
		? content
				.map((block: unknown) =>
					isRecord(block) && typeof block.text === "string" ? block.text : "",
				)
				.join("")
		: "";
}

function roleOf(message: unknown): string {
	return isRecord(message) && typeof message.role === "string" ? message.role : "";
}

function idOf(entry: unknown): string {
	return isRecord(entry) && typeof entry.id === "string" ? entry.id : "";
}

/** A faux model whose answers a test scripts per request, streamed at `tokensPerSecond`, or without a wait at 0. */
function fauxModels(
	steps: FauxStep[],
	tokensPerSecond = 100_000,
	reasoning = false,
	limits?: { contextWindow: number; maxTokens: number },
	api?: string,
): ModelFactory {
	const provider = `faux-${crypto.randomUUID()}`;
	const handle = faux.fauxProvider({
		provider,
		tokensPerSecond,
		...(api === undefined ? {} : { api }),
		...(reasoning || limits ? { models: [{ id: "faux-model", reasoning, ...limits }] } : {}),
	});
	handle.appendResponses(steps);
	return async () => {
		const modelRuntime = await ModelRuntime.create({
			authPath: `${AGENT_DIR}/auth.json`,
			modelsPath: null,
			allowModelNetwork: false,
		});
		modelRuntime.registerNativeProvider(handle.provider);
		const model = modelRuntime.getModel(provider, handle.getModel().id);
		if (model === undefined) {
			throw new Error("faux model missing");
		}
		return { modelRuntime, model };
	};
}

function messages(entries: readonly SessionEntry[], role: string): SessionMessageEntry[] {
	return entries.filter(
		(entry): entry is SessionMessageEntry =>
			entry.type === "message" && entry.message.role === role,
	);
}

void test("a turn sends every entry Pi appended after the stored path once, with its end, the question first and the answer last", async () => {
	const worker = fakeWorker(contextOf([], "[Thu 2026-10-08 09:12 UTC · app] hello"));

	const end = await runTurn(worker, fauxModels([() => faux.fauxAssistantMessage("first answer")]));

	assert.equal(end.outcome, "DONE");
	assert.equal(end.entries.length, worker.appended.length);
	const [question] = messages(worker.appended, "user");
	const answer = messages(worker.appended, "assistant").at(-1);
	assert.equal(textOf(question?.message), "[Thu 2026-10-08 09:12 UTC · app] hello");
	assert.equal(textOf(answer?.message), "first answer");
	assert.ok(
		question !== undefined &&
			answer !== undefined &&
			worker.appended.indexOf(question) < worker.appended.indexOf(answer),
	);

	// The next turn starts from the stored ledger and appends after it, without repeating it.
	const following = fakeWorker(contextOf(worker.ledger(), "again"));
	const next = await runTurn(
		following,
		fauxModels([() => faux.fauxAssistantMessage("second answer")]),
	);
	assert.equal(next.outcome, "DONE");
	const stored = new Set(worker.ledger().map(idOf));
	assert.ok(following.appended.every((entry) => !stored.has(entry.id)));
	assert.deepEqual(
		messages(following.appended, "user").map((entry) => textOf(entry.message)),
		["again"],
	);
});

void test("a turn that keeps calling its model stops at the call limit and fails as an error", async () => {
	const worker = fakeWorker(contextOf([], "Why is this item not met?"));
	let requests = 0;
	const looping = Array.from({ length: 60 }, () => () => {
		requests += 1;
		const path = requests === 1 ? "absent.md" : "INDEX.md";
		return faux.fauxAssistantMessage([faux.fauxToolCall("read", { path })], {
			stopReason: "toolUse",
		});
	});

	const running = startTurn(worker.api(), fauxModels(looping));
	const end = await worker.waitForEnd();
	await running.done;

	assert.equal(end.outcome, "FAILED");
	assert.equal(end.reason, "ERROR");
	assert.equal(end.detail, "call_limit");
	assert.equal(requests, 40);
	assert.deepEqual(toolRuns(worker.appended), []);
	// The first file is absent. The host blocks the penultimate read and aborts the last one.
	assert.deepEqual(running.toolTrace(0), [
		"read!",
		...Array.from({ length: requests - 3 }, () => "read"),
		"read!",
		"read!",
	]);
});

void test("a turn whose answer comes with its last allowed model call ends as written", async () => {
	const worker = fakeWorker(contextOf([], "Why is this item not met?"));
	const requests: FauxRequest[] = [];
	const steps: FauxStep[] = [
		...Array.from({ length: 38 }, () => (request: FauxRequest) => {
			requests.push(request);
			return faux.fauxAssistantMessage([faux.fauxToolCall("read", { path: "INDEX.md" })], {
				stopReason: "toolUse",
			});
		}),
		(request) => {
			requests.push(request);
			return faux.fauxAssistantMessage([linkCall("Do not show this.")], { stopReason: "toolUse" });
		},
		(request) => {
			requests.push(request);
			return faux.fauxAssistantMessage("Here is why.");
		},
	];

	const end = await runTurn(worker, fauxModels(steps));

	assert.equal(end.outcome, "DONE");
	assert.equal(requests.length, 40);
	assert.ok(
		faux.getCurrentTools(requests[37]?.messages ?? []).some((tool) => tool.name === "read"),
	);
	for (const request of requests.slice(38)) {
		assert.deepEqual(faux.getCurrentTools(request.messages), []);
		assert.match(textOf(request.messages.at(-2)), /Answer now from what you have already read/u);
		assert.ok(textOf(request.messages.at(-1)).startsWith("<situation>"));
		assert.ok(resultsIn(request).some((result) => result.text.includes("Context folder")));
	}
	assert.deepEqual(worker.linked, []);
	assert.equal(resultsIn(requests.at(-1)).at(-1)?.isError, true);
	assert.doesNotMatch(
		JSON.stringify(worker.appended),
		/Answer now from what you have already read/u,
	);
	assert.deepEqual(
		messages(worker.appended, "assistant")
			.map((entry) => textOf(entry.message))
			.filter(Boolean),
		["Here is why."],
	);
});

void test("on Anthropic the last two model calls keep the tools declared and still run none", async () => {
	const worker = fakeWorker(contextOf([], "Why is this item not met?"));
	const requests: FauxRequest[] = [];
	const steps: FauxStep[] = [
		...Array.from({ length: 38 }, () => (request: FauxRequest) => {
			requests.push(request);
			return faux.fauxAssistantMessage([faux.fauxToolCall("read", { path: "INDEX.md" })], {
				stopReason: "toolUse",
			});
		}),
		(request) => {
			requests.push(request);
			return faux.fauxAssistantMessage([linkCall("Do not show this.")], { stopReason: "toolUse" });
		},
		(request) => {
			requests.push(request);
			return faux.fauxAssistantMessage("Here is why.");
		},
	];

	const end = await runTurn(
		worker,
		fauxModels(steps, undefined, false, undefined, "anthropic-messages"),
	);

	assert.equal(end.outcome, "DONE");
	for (const request of requests.slice(38)) {
		assert.ok(faux.getCurrentTools(request.messages).some((tool) => tool.name === "read"));
		assert.match(textOf(request.messages.at(-2)), /Answer now from what you have already read/u);
	}
	assert.deepEqual(worker.linked, []);
	assert.deepEqual(forbidTools({ tools: [{ name: "read" }], tool_choice: { type: "auto" } }), {
		tools: [{ name: "read" }],
		tool_choice: { type: "none" },
	});
});

void test("a model call that fails at the call limit keeps its own reason", async () => {
	const worker = fakeWorker(contextOf([], "Why is this item not met?"));
	const steps = [
		...Array.from(
			{ length: 39 },
			() => () =>
				faux.fauxAssistantMessage([faux.fauxToolCall("read", { path: "INDEX.md" })], {
					stopReason: "toolUse",
				}),
		),
		() => faux.fauxAssistantMessage("", { stopReason: "error" }),
	];

	const end = await runTurn(worker, fauxModels(steps));

	assert.equal(end.reason, "ERROR");
	assert.equal(end.detail, "model_error");
});

void test("a turn whose model fails ends failed, sends none of its entries, and tells the worker why", async () => {
	const worker = fakeWorker(contextOf([], "question"));

	const end = await runTurn(
		worker,
		fauxModels([() => faux.fauxAssistantMessage("", { stopReason: "error" })]),
	);

	assert.deepEqual(end, {
		outcome: "FAILED",
		entries: [],
		reason: "ERROR",
		detail: "model_error",
		lastPartial: worker.partials.at(-1) ?? null,
	});
});

void test("a failed turn names its kind of failure to the worker and in its log, never the provider's words", async (t) => {
	const canary = "sk-canary-7Qx9";
	const quoted = "my private question about the outage";
	const written: string[] = [];
	t.mock.method(process.stderr, "write", (chunk: unknown) => {
		written.push(String(chunk));
		return true;
	});
	const worker = fakeWorker(contextOf([], quoted));

	const end = await runTurn(
		worker,
		fauxModels([
			() =>
				faux.fauxAssistantMessage("", {
					stopReason: "error",
					errorMessage: `Incorrect API key provided: ${canary} for "${quoted}"`,
				}),
		]),
	);
	t.mock.restoreAll();

	assert.deepEqual(end, {
		outcome: "FAILED",
		entries: [],
		reason: "ERROR",
		detail: "model_error",
		lastPartial: worker.partials.at(-1) ?? null,
	});
	assert.ok(!JSON.stringify(end).includes(canary) && !JSON.stringify(end).includes(quoted));
	const log = written.join("");
	assert.match(log, /failed \(ERROR\): model_error/u);
	assert.ok(!log.includes(canary) && !log.includes(quoted), log);
});

void test("a failure in the host's log is its kind and the worker's status, whatever its message writes", () => {
	// A multi-line message puts a line that reads as a stack frame ahead of the real frames.
	const forged = "search failed with 500:\n    at sk-canary-7Qx9 private question";
	const answered = failureSummary(new WorkerStatusError(forged, 500));
	const refused = failureSummary(new WorkerStatusError(forged, 422));
	const thrown = failureSummary(new Error(forged));

	assert.equal(answered, "worker_unavailable status=500");
	assert.equal(refused, "worker_refused status=422");
	assert.equal(thrown, "host_error");
	for (const summary of [answered, refused, thrown]) {
		assert.ok(!summary.includes("sk-canary") && !summary.includes("private question"), summary);
	}
	assert.equal(failureSummary("text"), "host_error");
});

/** Pi's first wait before it repeats a failed model call: the `baseDelayMs` of a turn's session. */
const PI_RETRY_MS = 4000;

void test(
	"a model call that Pi retries leaves its cut-off text out of the end and the partial answer",
	{ timeout: 30_000 },
	async (t) => {
		// Pi waits before it repeats the call. The answer to the repeat cannot start before that wait ends, however short.
		const realSetTimeout = globalThis.setTimeout;
		t.mock.method(globalThis, "setTimeout", (run: () => void, delay?: number, ...rest: unknown[]) =>
			realSetTimeout(run, delay === PI_RETRY_MS ? 0 : delay, ...rest),
		);
		const interrupted = Promise.withResolvers<undefined>();
		const answered = Promise.withResolvers<undefined>();
		const worker = fakeWorker(contextOf([], "question"), DOCUMENTS, (snapshot) => {
			const text = JSON.stringify(snapshot);
			if (text.includes("first half")) {
				interrupted.resolve(undefined);
			}
			if (text.includes("whole answer")) {
				answered.resolve(undefined);
			}
		});
		let calls = 0;
		const server = createServer((request, response) => {
			request.resume();
			request.on("end", () => {
				void (async () => {
					response.writeHead(200, { "content-type": "text/event-stream" });
					calls += 1;
					if (calls === 1) {
						response.write(completionChunk({ role: "assistant", content: CUT_ANSWER }, null));
						await interrupted.promise;
						if (response.destroyed) {
							return;
						}
						// A terminating proxy loses the TCP connection before a completion or usage frame.
						response.destroy();
						return;
					}
					response.write(
						completionChunk({ role: "assistant", content: "Here is the whole answer. " }, null),
					);
					await answered.promise;
					if (response.destroyed) {
						return;
					}
					response.write(
						completionChunk(
							{ content: WHOLE_ANSWER.slice("Here is the whole answer. ".length) },
							null,
						),
					);
					response.write(completionChunk({}, "stop"));
					response.end("data: [DONE]\n\n");
				})();
			});
		});
		server.listen(0, "127.0.0.1");
		await once(server, "listening");
		const address = server.address();
		assert.ok(address !== null && typeof address !== "string");
		const turn = startTurn(
			worker.api(),
			proxyModels(`http://127.0.0.1:${address.port}`, AGENT_DIR),
		);
		const stop = () => {
			turn.stop("developer");
			server.closeAllConnections();
			server.close();
			interrupted.resolve(undefined);
			answered.resolve(undefined);
		};
		// A missing partial must fail this test, then abort the model and release the server's handshakes.
		t.signal.addEventListener("abort", stop, { once: true });
		let end: TurnEnd;
		try {
			end = await worker.waitForEnd();
			await turn.done;
		} finally {
			t.signal.removeEventListener("abort", stop);
			stop();
			await turn.done;
		}

		assert.equal(calls, 2);
		assertRecoveredTurn(worker, end);
	},
);

void test("the situation reaches every model request last and is never stored", async () => {
	const requests: FauxRequest[] = [];
	const { "inputs/context/user.json": document, ...initialDocuments } = DOCUMENTS;
	assert.ok(document !== undefined);
	// The tool returns once the worker heard that it runs, so the test sees that partial.
	const toolReported = Promise.withResolvers<undefined>();
	const worker = fakeWorker(contextOf([], "question"), initialDocuments, (snapshot) => {
		if (snapshot.activity === "tool" && snapshot.tool === "read") {
			toolReported.resolve(undefined);
		}
	});
	const api = worker.api();
	api.folder.document = async (path) => {
		assert.equal(path, "inputs/context/user.json");
		await toolReported.promise;
		return Buffer.from(document);
	};
	const models = fauxModels([
		(context) => {
			requests.push(context);
			return faux.fauxAssistantMessage(
				[
					faux.fauxText("let me look"),
					faux.fauxToolCall("read", { path: "inputs/context/user.json" }),
				],
				{ stopReason: "toolUse" },
			);
		},
		(context) => {
			requests.push(context);
			return faux.fauxAssistantMessage("done");
		},
	]);

	const end = await runTurn(worker, models, 10, api);

	assert.equal(end.outcome, "DONE");
	assert.equal(requests.length, 2);
	for (const request of requests) {
		assert.ok(textOf(request.messages.at(-1)).startsWith("<situation>"));
	}
	assert.equal(JSON.stringify(worker.appended).includes("<situation>"), false);
	assert.deepEqual(toolRuns(worker.appended), [
		{
			name: "read",
			arguments: { path: "inputs/context/user.json" },
			text: DOCUMENTS["inputs/context/user.json"],
			isError: false,
		},
	]);
	// The answer in progress keeps what Hephaestus wrote before the tool, though nothing is stored until the end. It carries
	// the text and nothing else the worker does not read.
	const tool = worker.partials.find(
		(partial) => partial.activity === "tool" && partial.tool === "read",
	);
	assert.deepEqual(tool?.messages, [{ content: [{ type: "text", text: "let me look" }] }]);
});

void test("a turn's session runs with the system prompt of its context", async () => {
	const requests: FauxRequest[] = [];
	const worker = fakeWorker(contextOf([], "question", "You are Hephaestus, for this workspace."));

	const end = await runTurn(
		worker,
		fauxModels([
			(context) => {
				requests.push(context);
				return faux.fauxAssistantMessage("done");
			},
		]),
	);

	assert.equal(end.outcome, "DONE");
	// Pi's request carries the system prompt as the preamble of its leading system message.
	const [first] = requests[0]?.messages ?? [];
	assert.ok(isRecord(first) && isRecord(first.sections));
	assert.equal(first.role, "system");
	assert.equal(first.sections.preamble, "You are Hephaestus, for this workspace.");
});

void test("text before a tool call stays in its message, and a message without a tool call ends the turn as written", async () => {
	// The host shows what the model wrote and adds nothing: a turn that ends on a sentence about a next read ended
	// because the model stopped there, not because the host cut it off (system.md § Your context has the rule).
	let requests = 0;
	const worker = fakeWorker(contextOf([], "How am I doing on describe-why?"));
	const end = await runTurn(
		worker,
		fauxModels([
			() => {
				requests += 1;
				return faux.fauxAssistantMessage(
					[
						faux.fauxText("Your standing is Needs attention."),
						faux.fauxToolCall("read", { path: "INDEX.md" }),
					],
					{ stopReason: "toolUse" },
				);
			},
			() => {
				requests += 1;
				return faux.fauxAssistantMessage("I need to read the merge readiness details.");
			},
			() => {
				requests += 1;
				return faux.fauxAssistantMessage("never asked for");
			},
		]),
	);

	assert.equal(end.outcome, "DONE");
	assert.equal(requests, 2);
	assert.deepEqual(
		messages(worker.appended, "assistant").map((entry) =>
			entry.message.role === "assistant"
				? entry.message.content.map((block) => (block.type === "text" ? block.text : block.type))
				: [],
		),
		[
			["Your standing is Needs attention.", "toolCall"],
			["I need to read the merge readiness details."],
		],
	);
});

void test("a slow partial answer write holds back only the newest snapshot, and a stop drops it", async (t) => {
	// Real windows of a few milliseconds pass or fail with the machine's load.
	t.mock.timers.enable({ apis: ["setTimeout", "Date"] });
	const intervalMs = 5;
	const writes: { tool: string | null; done: PromiseWithResolvers<undefined> }[] = [];
	const read = partialReader();
	let inFlight = 0;
	let mostInFlight = 0;
	const api: TurnApi = {
		...fakeWorker(contextOf([], "question")).api(),
		partial: async (update) => {
			const done = Promise.withResolvers<undefined>();
			writes.push({ tool: read(update).tool, done });
			inFlight += 1;
			mostInFlight = Math.max(mostInFlight, inFlight);
			await done.promise;
			inFlight -= 1;
		},
	};
	const partials = partialStream(api, intervalMs);
	const startTool = (toolName: string) => {
		partials.observe({ type: "tool_execution_start", toolCallId: toolName, toolName, args: {} });
	};
	const sent = () => writes.map((write) => write.tool);
	const release = (index: number) => writes[index]?.done.resolve(undefined);
	const windows = async () => {
		// The promise chains that a release or a fired timer started run before and after time moves.
		await timers.setImmediate();
		t.mock.timers.tick(intervalMs * 10);
		await timers.setImmediate();
	};

	startTool("first");
	await windows();
	for (const toolName of ["second", "third", "fourth"]) {
		startTool(toolName);
		await windows();
	}
	assert.deepEqual(sent(), ["first"]);

	release(0);
	await windows();
	assert.deepEqual(sent(), ["first", "fourth"]);
	release(1);
	await windows();
	assert.deepEqual(sent(), ["first", "fourth"]);

	startTool("fifth");
	await windows();
	startTool("sixth");
	await windows();
	partials.stop();
	const settled = (async () => {
		await partials.settled();
		return "settled";
	})();
	release(2);
	assert.equal(await Promise.race([settled, sleep(1000, "waiting")]), "settled");
	await windows();
	assert.deepEqual(sent(), ["first", "fourth", "fifth"]);
	assert.equal(mostInFlight, 1);
});

void test("partial answers keep their interval when a write returns before the next window", async (t) => {
	t.mock.timers.enable({ apis: ["setTimeout", "Date"] });
	const intervalMs = 50;
	const started: number[] = [];
	const api: TurnApi = {
		...fakeWorker(contextOf([], "question")).api(),
		partial: async () => {
			started.push(Date.now());
			// Through the module object, which the mock patches; the named import keeps the real timer.
			await timers.setTimeout(5);
		},
	};
	const partials = partialStream(api, intervalMs);
	for (let update = 0; update < (intervalMs * 8) / 2; update += 1) {
		partials.observe({
			type: "tool_execution_start",
			toolCallId: `tool-${update}`,
			toolName: "read",
			args: {},
		});
		t.mock.timers.tick(2);
		// The promise chains that a fired timer started run before time moves on.
		await timers.setImmediate();
	}
	partials.stop();
	t.mock.timers.tick(intervalMs);
	await timers.setImmediate();
	await partials.settled();

	assert.ok(started.length >= 3, `only ${started.length} writes`);
	const gaps = started.slice(1).map((at, index) => at - (started[index] ?? at));
	// A write right after the previous one returned would start 5 ms later.
	assert.ok(
		gaps.every((gap) => gap >= intervalMs),
		`writes ${gaps.join(", ")} ms apart`,
	);
});

void test("search_conversation asks the worker in the shape the worker binds", async () => {
	// ConversationTurnControllerIntegrationTest posts the same file to the real endpoint.
	const query: unknown = JSON.parse(
		readFileSync(
			new URL("conversation-turn-contract/search.request.json", import.meta.url),
			"utf8",
		),
	);
	assert.ok(isRecord(query));
	const worker = fakeWorker(contextOf([], "what did we decide?"));

	const end = await runTurn(
		worker,
		fauxModels([
			() =>
				faux.fauxAssistantMessage([faux.fauxToolCall("search_conversation", query)], {
					stopReason: "toolUse",
				}),
			() => faux.fauxAssistantMessage("found nothing"),
		]),
	);

	assert.equal(end.outcome, "DONE");
	assert.deepEqual(worker.searched, [query]);
});

const hit = (branch: string, createdAt: string, from: string, excerpt: string) => ({
	branch,
	createdAt,
	from,
	excerpt,
});

void test("a search ends with the developer's last words in the talk that matches best", () => {
	const talk = [
		hit("this", "Thu 2026-10-01 10:14 +02:00", "developer", "My updates get long."),
		hit("this", "Thu 2026-10-01 10:17 +02:00", "developer", 'Nobody cared about "the rest".'),
		hit("this", "Thu 2026-10-01 10:17 +02:00", "you", "Then stop there."),
	];
	const first = String.raw`the developer said last (Thu 2026-10-01): "Nobody cared about \"the rest\"."`;

	// Another branch, a long pause and a step back in time each start another talk.
	for (const other of [
		hit("this", "Fri 2026-10-02 09:00 +02:00", "developer", "Another day."),
		hit("main", "Thu 2026-10-01 10:20 +02:00", "developer", "Another branch."),
		hit("this", "Thu 2026-10-01 15:00 +02:00", "developer", "Later that day."),
		hit("this", "Thu 2026-10-01 10:02 +02:00", "developer", "Earlier that day."),
	]) {
		assert.ok((theirLastWords({ hits: [...talk, other] }) ?? "").includes(first));
	}
	assert.ok((theirLastWords({ hits: talk }) ?? "").includes(first));
	const overMidnight = [
		hit("this", "Thu 2026-10-01 23:58 +02:00", "developer", "Before midnight."),
		hit("this", "Fri 2026-10-02 00:03 +02:00", "developer", "After midnight."),
	];
	assert.ok((theirLastWords({ hits: overMidnight }) ?? "").includes("After midnight."));
	for (const none of [undefined, {}, { hits: [] }, { hits: talk.slice(2) }, { hits: [null] }]) {
		assert.equal(theirLastWords(none), undefined);
	}
});

void test("a turn keeps its own reasoning for the model calls after its tool calls", async () => {
	// The path that seeds a turn holds no earlier turn's reasoning (ConversationContextPathBuilder).
	const requests: FauxRequest[] = [];
	const worker = fakeWorker(contextOf([], "Is the release ready?"));

	const end = await runTurn(
		worker,
		fauxModels([
			() =>
				faux.fauxAssistantMessage(
					[
						faux.fauxThinking("Weigh the release notes first."),
						faux.fauxToolCall("search_conversation", { query: "release" }),
					],
					{ stopReason: "toolUse" },
				),
			(context) => {
				requests.push(context);
				return faux.fauxAssistantMessage("The release is ready.");
			},
		]),
	);

	assert.equal(end.outcome, "DONE");
	assert.equal(requests.length, 1);
	assert.ok(JSON.stringify(requests[0]).includes("Weigh the release notes first."));
});

/** Whether a model request offered a tool, as its definition or as one Pi added in a system message. */
function offers(request: FauxRequest | undefined, tool: string): boolean {
	return JSON.stringify(request ?? null).includes(`"name":"${tool}"`);
}

/** Every tool that a model request offered, sorted. A tool added later without an access rule shows up here. */
function offered(request: FauxRequest | undefined): string[] {
	const names = JSON.stringify(request ?? null).matchAll(/"name":"(?<name>[^"]+)"/gu);
	return [...new Set(Array.from(names, (match) => match.groups?.name ?? ""))].toSorted((a, b) =>
		a.localeCompare(b),
	);
}

void test("a Slack turn offers only read, bash and conversation search and gets only the staged documents", async () => {
	const files = {
		"INDEX.md": "inputs/context/practice_catalog.json and inputs/context/workspace.json",
		"FIELDS.md": "Workspace practices",
		"inputs/context/practice_catalog.json": '{"practices":["small changes"]}',
		"inputs/context/workspace.json": '{"workspace":{"slug":"test","displayName":"Test"}}',
	};
	const context = {
		...contextOf([], "Which practices apply?"),
		loadContext: false,
		linkFeedback: false,
	};
	const worker = fakeWorker(context, files);
	const end = await runTurn(
		worker,
		fauxModels([
			(request) => {
				assert.deepEqual(offered(request), ["bash", "read", "search_conversation"]);
				return faux.fauxAssistantMessage(
					[
						faux.fauxToolCall("read", { path: "inputs/context/practice_catalog.json" }),
						faux.fauxToolCall("bash", { command: "find . -type f | sort" }),
					],
					{ stopReason: "toolUse" },
				);
			},
			() => faux.fauxAssistantMessage("Keep changes small."),
		]),
	);
	assert.equal(end.outcome, "DONE");
	const [catalog, listing] = toolRuns(worker.appended);
	assert.equal(catalog?.text, files["inputs/context/practice_catalog.json"]);
	assert.equal(
		listing?.text,
		Object.keys(files)
			.toSorted()
			.map((name) => `./${name}\n`)
			.join(""),
	);
	assert.deepEqual(worker.loads, []);
});

void test("an app turn offers folder tools, feedback links and conversation search", async () => {
	const worker = fakeWorker(contextOf([], "question"));
	const end = await runTurn(
		worker,
		fauxModels([
			(request) => {
				for (const tool of [
					...CONTEXT_FOLDER_TOOL_NAMES,
					"link_result",
					"link_problem",
					"show_feedback",
					"search_conversation",
				]) {
					assert.ok(offers(request, tool), tool);
				}
				return faux.fauxAssistantMessage("answer");
			},
		]),
	);
	assert.equal(end.outcome, "DONE");
});

void test("a developer without a repository gets no tool that loads one and keeps the feedback links", async () => {
	const worker = fakeWorker({ ...contextOf([], "question"), loadContext: false });
	const end = await runTurn(
		worker,
		fauxModels([
			(request) => {
				assert.deepEqual(offered(request), [
					"bash",
					"link_problem",
					"link_result",
					"read",
					"search_conversation",
					"show_feedback",
				]);
				assert.doesNotMatch(JSON.stringify(request), /load_context|loaded repositories/u);
				return faux.fauxAssistantMessage("answer");
			},
		]),
	);
	assert.equal(end.outcome, "DONE");
});

function contract(name: string): Record<string, unknown> {
	const value: unknown = JSON.parse(
		readFileSync(new URL(`conversation-turn-contract/${name}`, import.meta.url), "utf8"),
	);
	assert.ok(isRecord(value));
	return value;
}

/** The tool results the model read in a request, with their error flags. */
function resultsIn(request: FauxRequest | undefined): { text: string; isError: unknown }[] {
	return (request?.messages ?? [])
		.filter((message) => roleOf(message) === "toolResult")
		.map((message) => ({ text: textOf(message), isError: isRecord(message) && message.isError }));
}

void test("read opens INDEX.md and a document of the turn's folder, and a missing file is Pi's error", async () => {
	const worker = fakeWorker(contextOf([], "who am I?"));

	const end = await runTurn(
		worker,
		fauxModels([
			() =>
				faux.fauxAssistantMessage(
					[
						faux.fauxToolCall("read", { path: "INDEX.md" }),
						faux.fauxToolCall("read", { path: "inputs/context/user.json" }),
						faux.fauxToolCall("read", { path: "inputs/context/nothing.json" }),
					],
					{ stopReason: "toolUse" },
				),
			() => faux.fauxAssistantMessage("You are ada."),
		]),
	);

	assert.equal(end.outcome, "DONE");
	const [index, user, missing] = toolRuns(worker.appended);
	assert.deepEqual(index, {
		name: "read",
		arguments: { path: "INDEX.md" },
		text: DOCUMENTS["INDEX.md"],
		isError: false,
	});
	assert.equal(user?.text, DOCUMENTS["inputs/context/user.json"]);
	assert.equal(missing?.isError, true);
	assert.match(missing.text, /ENOENT.*inputs\/context\/nothing\.json/u);
});

void test("bash runs in the turn's folder, and a timeout above 60 seconds runs as 60", async (t) => {
	// A command that ran for a minute would show the bound; the timer that the command's timeout sets shows it at once.
	const delays: unknown[] = [];
	const realSetTimeout = globalThis.setTimeout;
	t.mock.method(globalThis, "setTimeout", (...args: Parameters<typeof realSetTimeout>) => {
		delays.push(args[1]);
		return realSetTimeout(...args);
	});
	const worker = fakeWorker(contextOf([], "what is in my folder?"));

	const end = await runTurn(
		worker,
		fauxModels([
			() =>
				faux.fauxAssistantMessage(
					[
						faux.fauxToolCall("bash", { command: "ls", timeout: 600 }),
						faux.fauxToolCall("bash", { command: "sleep 5", timeout: 0.2 }),
						faux.fauxToolCall("bash", { command: "ls", timeout: -1 }),
					],
					{ stopReason: "toolUse" },
				),
			() => faux.fauxAssistantMessage("Three documents."),
		]),
	);
	t.mock.restoreAll();

	assert.equal(end.outcome, "DONE");
	assert.deepEqual(
		toolRuns(worker.appended).map(({ text, isError }) => ({ text, isError })),
		[
			{ text: "FIELDS.md\nINDEX.md\ninputs\n", isError: false },
			{ text: "Command timed out after 0.2 seconds", isError: true },
			{ text: "Invalid timeout: must be a finite number of seconds", isError: true },
		],
	);
	assert.ok(delays.includes(60_000), "the command's timeout is 60 seconds");
	assert.ok(!delays.includes(600_000), "not the 600 seconds asked");
	assert.ok(delays.includes(200), "a shorter timeout is kept");
});

void test("a turn's bash command gets only the tool environment, even where its process holds a stray secret", async (t) => {
	const secrets = {
		HEPHAESTUS_SANDBOX_TOKEN: "sandbox-token-sentinel",
		LLM_PROXY_TOKEN: "proxy-token-sentinel",
		SOME_SERVICE_API_KEY: "api-key-sentinel",
	};
	for (const [name, value] of Object.entries(secrets)) {
		const before = process.env[name];
		process.env[name] = value;
		t.after(() => {
			if (before === undefined) {
				Reflect.deleteProperty(process.env, name);
			} else {
				process.env[name] = before;
			}
		});
	}
	const worker = fakeWorker(contextOf([], "what can you see?"));

	const end = await runTurn(
		worker,
		fauxModels([
			() =>
				faux.fauxAssistantMessage([faux.fauxToolCall("bash", { command: "env" })], {
					stopReason: "toolUse",
				}),
			() => faux.fauxAssistantMessage("Nothing secret."),
		]),
	);

	assert.equal(end.outcome, "DONE");
	const [run] = toolRuns(worker.appended);
	assert.equal(run?.isError, false);
	assertToolEnvironment(run.text, Object.values(secrets));
});

void test("a turn's read opens only the context folder", async () => {
	const worker = fakeWorker(contextOf([], "what can you see?"));

	const end = await runTurn(
		worker,
		fauxModels([
			() =>
				faux.fauxAssistantMessage([faux.fauxToolCall("read", { path: "/proc/self/environ" })], {
					stopReason: "toolUse",
				}),
			() => faux.fauxAssistantMessage("Nothing there."),
		]),
	);

	assert.equal(end.outcome, "DONE");
	const [read] = toolRuns(worker.appended);
	assert.equal(read?.isError, true);
	assert.ok(read.text.includes("is outside"), "read refuses a path outside the context folder");
});

void test("a folder whose archive is invalid fails each tool with the refusal's text", async () => {
	const worker = fakeWorker(contextOf([], "who am I?"));
	const api = worker.api();

	const end = await runTurn(
		worker,
		fauxModels([
			() =>
				faux.fauxAssistantMessage(
					[
						faux.fauxToolCall("read", { path: "INDEX.md" }),
						faux.fauxToolCall("bash", { command: "ls" }),
					],
					{ stopReason: "toolUse" },
				),
			() => faux.fauxAssistantMessage("I cannot read your context now."),
		]),
		10,
		{
			...api,
			context: async () => ({
				...(await api.context()),
				documents: Buffer.from("not a tar archive").toString("base64"),
			}),
		},
	);

	assert.equal(end.outcome, "DONE");
	const refusal = "The context folder could not be prepared. Try again once.";
	assert.deepEqual(
		toolRuns(worker.appended).map(({ name, text, isError }) => ({ name, text, isError })),
		[
			{ name: "read", text: refusal, isError: true },
			{ name: "bash", text: refusal, isError: true },
		],
	);
});

void test("load_context asks for the path the worker binds, puts the repository under repos/ and cites it", async () => {
	// ConversationTurnGatewayIntegrationTest sends the same file to the real endpoint.
	const load = contract("sandbox-load.request.json");
	const worker = fakeWorker(contextOf([], "what changed in pull request 42?"));
	const requests: FauxRequest[] = [];
	const models = fauxModels([
		() =>
			faux.fauxAssistantMessage(
				[
					faux.fauxToolCall("load_context", load),
					faux.fauxToolCall("load_context", { path: "repos/github.com/other/x" }),
				],
				{ stopReason: "toolUse" },
			),
		() =>
			faux.fauxAssistantMessage(
				[faux.fauxToolCall("bash", { command: `cat ${REPOSITORY_PATH}/README.md` })],
				{ stopReason: "toolUse" },
			),
		(context) => {
			requests.push(context);
			return faux.fauxAssistantMessage("It is the api.");
		},
	]);

	const turn = startTurn(worker.api(), models);
	const end = await worker.waitForEnd();
	await turn.done;

	assert.equal(end.outcome, "DONE");
	assert.deepEqual(worker.loads, [load.path, "repos/github.com/other/x"]);
	assert.deepEqual(resultsIn(requests[0]), [
		{
			text:
				`Loaded ${REPOSITORY_PATH} at pull/42 (7044a8a0c0ffee0c0ffee0c0ffee0c0ffee0c0ff). Cite its code as ` +
				"`<file>:<line>@7044a8a`.\nStaged acme/api with its history.\nREADME.md\nsrc",
			isError: false,
		},
		{ text: "NOT_VISIBLE: Hephaestus cannot read repos/github.com/other/x.", isError: true },
		{ text: REPOSITORY["README.md"], isError: false },
	]);
	const readme = nodePath.join(turn.folder, REPOSITORY_PATH, "README.md");
	// oxlint-disable-next-line no-bitwise -- a file mode is a bit set
	assert.equal(statSync(readme).mode & 0o222, 0, "the loaded repository is read-only");
});

void test("after a completed turn only its own read, bash and load_context results stay verbatim", async () => {
	const firstCalls = [
		faux.fauxToolCall("read", { path: "inputs/context/user.json" }),
		faux.fauxToolCall("bash", { command: "ls inputs/context" }),
		faux.fauxToolCall("load_context", { path: "repos/github.com/acme/api@pull/42" }),
		faux.fauxToolCall("search_conversation", { query: "pin" }),
	];
	const documents = { ...DOCUMENTS, "inputs/context/workspace.json": '{"name":"acme"}\n' };
	const contextTurn = async (calls: unknown[], entries: unknown[], prompt: string) => {
		const worker = fakeWorker(contextOf(entries, prompt), documents);
		const end = await runTurn(
			worker,
			fauxModels([
				() => faux.fauxAssistantMessage(calls, { stopReason: "toolUse" }),
				() => faux.fauxAssistantMessage(`answered ${prompt}`),
			]),
		);
		assert.equal(end.outcome, "DONE");
		return worker;
	};
	const first = await contextTurn(firstCalls, [], "one");
	const second = await contextTurn(
		[faux.fauxToolCall("read", { path: "inputs/context/workspace.json" })],
		first.ledger(),
		"two",
	);

	const firstResults = messages(first.appended, "toolResult");
	const edits = second.appended.flatMap((entry) => (entry.type === "context_edit" ? [entry] : []));
	assert.deepEqual(
		edits.map((entry) => entry.targetId),
		firstResults.slice(0, 3).map((entry) => entry.id),
		"search_conversation keeps its result",
	);
	const at = String.raw`(?:Sun|Mon|Tue|Wed|Thu|Fri|Sat) \d{4}-\d{2}-\d{2} \d{2}:\d{2} UTC`;

	// The third turn's model sees the first turn's results as notes and the second's verbatim.
	const requests: FauxRequest[] = [];
	const third = fakeWorker(contextOf(second.ledger(), "three"), documents);
	const end = await runTurn(
		third,
		fauxModels([
			(context) => {
				requests.push(context);
				return faux.fauxAssistantMessage("three");
			},
		]),
	);
	assert.equal(end.outcome, "DONE");
	const results = resultsIn(requests[0]).map((result) => result.text);
	assert.equal(results.length, 5);
	assert.match(
		results[0] ?? "",
		new RegExp(String.raw`^\[read inputs/context/user\.json, read at ${at}\. .*read it again`, "u"),
	);
	assert.match(
		results[1] ?? "",
		new RegExp(
			String.raw`^\[bash ${"`"}ls inputs/context${"`"}, run at ${at}\. .*run it again`,
			"u",
		),
	);
	assert.match(
		results[2] ?? "",
		new RegExp(
			String.raw`^\[load_context repos/github\.com/acme/api@pull/42, loaded at ${at}\. .*load it again`,
			"u",
		),
	);
	assert.equal(results[3], JSON.stringify({ hits: [] }));
	assert.equal(results[4], documents["inputs/context/workspace.json"]);
	assert.ok(
		results.slice(0, 3).every((text) => !/"login"|workspace\.json|Staged/u.test(text)),
		"no output survives in a note",
	);
});

const LINK_CALLS = [
	[
		"link_result",
		{ resultId: "0b6c1f0e-8d3a-4c51-9a4e-2f7d5c9e1a33", text: "The review found the why missing." },
	],
	[
		"link_problem",
		{
			problemId: "6f2a9d14-3c7b-4e85-a1d0-9b8e2c4f7a16",
			text: "This one is the missing rollback.",
		},
	],
	[
		"show_feedback",
		{ feedbackId: "c3e8a5b2-71d4-4f9a-8e60-2d5b9f1c4a87", text: "Name why, not only what." },
	],
] as const;

const SHOWN = {
	link_result: "Shown to the developer: feedback on result 0b6c1f0e-8d3a-4c51-9a4e-2f7d5c9e1a33",
	link_problem: "Shown to the developer: feedback on problem 6f2a9d14-3c7b-4e85-a1d0-9b8e2c4f7a16",
	show_feedback:
		"Shown to the developer: feedback on prepared feedback c3e8a5b2-71d4-4f9a-8e60-2d5b9f1c4a87",
} as const;

/** A model that calls every tool that shows feedback in one message, and then answers. */
function linkingModels(): ModelFactory {
	return fauxModels([
		() =>
			faux.fauxAssistantMessage(
				[
					faux.fauxText("Here is what I see."),
					...LINK_CALLS.map(([name, args]) => faux.fauxToolCall(name, { ...args })),
				],
				{ stopReason: "toolUse" },
			),
		() => faux.fauxAssistantMessage("What do you make of it?"),
	]);
}

function toolResults(worker: FakeWorker): { name: string; text: string; isError: boolean }[] {
	return messages(worker.appended, "toolResult").flatMap((entry) =>
		entry.message.role === "toolResult"
			? [
					{
						name: entry.message.toolName,
						text: textOf(entry.message),
						isError: entry.message.isError,
					},
				]
			: [],
	);
}

void test("Hephaestus has the tools to read its context folder, show feedback and search, and nothing else", () => {
	assert.deepEqual([...CONTEXT_FOLDER_TOOL_NAMES], ["read", "bash", "load_context"]);
	assert.deepEqual(
		[...CONVERSATION_TOOL_NAMES],
		["link_result", "link_problem", "show_feedback", "search_conversation"],
	);
});

void test("a tool that shows feedback asks the worker to admit its id and then says what was shown", async () => {
	const worker = fakeWorker(contextOf([], "what did the review say?"));

	const end = await runTurn(worker, linkingModels());

	assert.equal(end.outcome, "DONE");
	assert.deepEqual(
		worker.linked,
		LINK_CALLS.map(([name, args]) => [name, Object.values(args)[0]]),
	);
	assert.deepEqual(
		toolResults(worker),
		LINK_CALLS.map(([name]) => ({ name, text: SHOWN[name], isError: false })),
	);
});

void test("a tool whose id the worker refuses fails, and nothing is shown", async () => {
	const worker = fakeWorker(
		contextOf([], "what did the review say?"),
		undefined,
		undefined,
		async (tool) =>
			tool === "show_feedback"
				? { admitted: false, reason: "That feedback was already shown elsewhere." }
				: { admitted: false, reason: null },
	);

	const end = await runTurn(worker, linkingModels());

	assert.equal(end.outcome, "DONE");
	assert.deepEqual(toolResults(worker), [
		{
			name: "link_result",
			text: "link_result: nothing was shown, the server did not admit result 0b6c1f0e-8d3a-4c51-9a4e-2f7d5c9e1a33",
			isError: true,
		},
		{
			name: "link_problem",
			text: "link_problem: nothing was shown, the server did not admit problem 6f2a9d14-3c7b-4e85-a1d0-9b8e2c4f7a16",
			isError: true,
		},
		{
			name: "show_feedback",
			text:
				"show_feedback: nothing was shown, the server did not admit prepared feedback " +
				"c3e8a5b2-71d4-4f9a-8e60-2d5b9f1c4a87: That feedback was already shown elsewhere.",
			isError: true,
		},
	]);
});

void test("a refused feedback link reaches the worker only once per turn, even in one batch", async () => {
	const [name, args] = LINK_CALLS[2];
	const worker = fakeWorker(contextOf([], "Anything new?"), undefined, undefined, async (tool) =>
		tool === name ? { admitted: false, reason: null } : { admitted: true },
	);
	const first = () => faux.fauxToolCall(name, { ...args });
	const repeat = () =>
		faux.fauxToolCall(name, {
			feedbackId: args.feedbackId.toUpperCase(),
			text: "A second wording.",
		});
	const end = await runTurn(
		worker,
		fauxModels([
			() => faux.fauxAssistantMessage([first(), repeat()], { stopReason: "toolUse" }),
			() =>
				faux.fauxAssistantMessage([repeat(), linkCall("One observation.")], {
					stopReason: "toolUse",
				}),
			() => faux.fauxAssistantMessage("That is all."),
		]),
	);
	assert.equal(end.outcome, "DONE");
	assert.deepEqual(worker.linked, [
		[name, args.feedbackId],
		["link_result", LINK_CALLS[0][1].resultId],
	]);
	assert.deepEqual(
		toolResults(worker).map((result) => result.isError),
		[true, true, true, false],
	);

	const next = fakeWorker(contextOf(worker.ledger(), "What about now?"));
	await runTurn(
		next,
		thenEmpty(() => faux.fauxAssistantMessage([first()], { stopReason: "toolUse" })),
	);
	assert.deepEqual(next.linked, [[name, args.feedbackId]]);
});

void test("a link can retry after a connection failure but stops after admission", async () => {
	let attempts = 0;
	const worker = fakeWorker(
		contextOf([], "What did the review say?"),
		undefined,
		undefined,
		async () => {
			attempts += 1;
			if (attempts === 1) {
				throw new Error("Connection failed");
			}
			return { admitted: true };
		},
	);
	const link = () =>
		faux.fauxAssistantMessage(
			[linkCall(attempts === 2 ? "A reworded observation." : "One observation.")],
			{ stopReason: "toolUse" },
		);
	const end = await runTurn(
		worker,
		fauxModels([link, link, link, () => faux.fauxAssistantMessage("That is all.")]),
	);
	assert.equal(end.outcome, "DONE");
	assert.equal(attempts, 2);
	assert.deepEqual(
		toolResults(worker).map((result) => result.isError),
		[true, false, true],
	);
});

void test("a tool that shows feedback refuses a text that is not a string, and nothing is shown", async () => {
	const worker = fakeWorker(contextOf([], "what did the review say?"));
	const [name, args] = LINK_CALLS[2];

	const end = await runTurn(
		worker,
		fauxModels([
			() =>
				faux.fauxAssistantMessage([faux.fauxToolCall(name, { ...args, text: null })], {
					stopReason: "toolUse",
				}),
			() => faux.fauxAssistantMessage("What do you make of it?"),
		]),
	);

	assert.equal(end.outcome, "DONE");
	assert.deepEqual(worker.linked, []);
	assert.deepEqual(toolResults(worker), [
		{ name, text: "show_feedback: feedbackId and text must be strings", isError: true },
	]);
});

void test("a tool that shows feedback in a stopped turn says nothing was shown", async () => {
	const linking = Promise.withResolvers<undefined>();
	const admit = Promise.withResolvers<LinkAnswer>();
	const worker = fakeWorker(contextOf([], "question"), undefined, undefined, async () => {
		linking.resolve(undefined);
		return admit.promise;
	});
	const turn = startTurn(worker.api(), linkingModels());
	await linking.promise;
	turn.stop("developer");
	admit.resolve({ admitted: true });
	const end = await worker.waitForEnd();
	await turn.done;

	assert.equal(end.outcome, "STOPPED");
	const [first] = toolResults(worker);
	assert.deepEqual(first, {
		name: "link_result",
		text: "link_result: the turn was stopped, so nothing was shown",
		isError: true,
	});
	assert.ok(
		toolResults(worker).every((result) => !result.text.startsWith("Shown to the developer")),
	);
});

void test("the partial answer carries the calls that show feedback, with their ids and words", async () => {
	const toolReported = Promise.withResolvers<undefined>();
	const worker = fakeWorker(
		contextOf([], "what did the review say?"),
		undefined,
		(snapshot) => {
			if (snapshot.activity === "tool") {
				toolReported.resolve(undefined);
			}
		},
		async () => {
			await toolReported.promise;
			return { admitted: true };
		},
	);

	const end = await runTurn(worker, linkingModels());

	assert.equal(end.outcome, "DONE");
	const tool = worker.partials.find((partial) => partial.activity === "tool");
	const [first] = tool?.messages ?? [];
	assert.ok(first !== undefined);
	assert.deepEqual(
		first.content.map((block) =>
			block.type === "text" ? block : { name: block.name, arguments: block.arguments },
		),
		[
			{ type: "text", text: "Here is what I see." },
			...LINK_CALLS.map(([name, args]) => ({ name, arguments: args })),
		],
	);
	assert.ok(
		first.content.every((block) => block.type === "text" || block.id !== ""),
		"every call keeps its id",
	);
});

const NO_USAGE = {
	input: 0,
	output: 0,
	cacheRead: 0,
	cacheWrite: 0,
	totalTokens: 0,
	cost: { input: 0, output: 0, cacheRead: 0, cacheWrite: 0, total: 0 },
};

/** One stored question and answer. `usage` is what the provider reported for the answer. */
function storedExchange(index: number, parentId: string | null, usage = NO_USAGE): unknown[] {
	const question = crypto.randomUUID().slice(0, 8);
	const answer = crypto.randomUUID().slice(0, 8);
	const timestamp = new Date(0).toISOString();
	return [
		{
			type: "message",
			id: question,
			parentId,
			timestamp,
			message: { role: "user", content: `question ${index} ${"q".repeat(4500)}`, timestamp: 0 },
		},
		{
			type: "message",
			id: answer,
			parentId: question,
			timestamp,
			message: {
				role: "assistant",
				content: [{ type: "text", text: `answer ${index} ${"a".repeat(4500)}` }],
				api: "openai-completions",
				provider: "faux",
				model: "faux",
				usage,
				stopReason: "stop",
				timestamp: 0,
			},
		},
	];
}

/** Whether a model request is one of Pi's summary requests rather than a turn of the conversation. */
function asksForSummary(request: FauxRequest): boolean {
	const text = request.messages.map(textOf).join("\n");
	return text.includes("<conversation>") || text.includes("# Conversation");
}

/**
 * A stored conversation past the working trigger. The last answer reports 40,000 tokens, below the working trigger
 * (CONVERSATION_WORKING_TOKENS). A question stored after it, from a turn that failed, adds about 10,000 more by Pi's
 * estimate of one token per four characters. Pi's own check before a prompt reads only the last answer's usage; the
 * host's counts both and compacts.
 */
function pastTheTrigger(): unknown[] {
	const earlier: unknown[] = [];
	for (let index = 0; index < 25; index += 1) {
		const parent = idOf(earlier.at(-1));
		const tokens = index === 24 ? 40_000 : 0;
		earlier.push(
			...storedExchange(index, parent === "" ? null : parent, {
				...NO_USAGE,
				input: tokens,
				totalTokens: tokens,
			}),
		);
	}
	earlier.push({
		type: "message",
		id: crypto.randomUUID().slice(0, 8),
		parentId: idOf(earlier.at(-1)),
		timestamp: new Date(0).toISOString(),
		message: { role: "user", content: `unanswered ${"u".repeat(40_000)}`, timestamp: 0 },
	});
	return earlier;
}

void test("a conversation past the working budget is compacted before the prompt, and the end carries the summary before the question", async () => {
	const earlier = pastTheTrigger();
	const answered: FauxRequest[] = [];
	// Pi may summarise a split turn's prefix in a call of its own, so every step answers what it is asked.
	const step: FauxStep = (request) => {
		if (asksForSummary(request)) {
			return faux.fauxAssistantMessage("## Goal\nthe summary");
		}
		answered.push(request);
		return faux.fauxAssistantMessage("the answer");
	};
	const worker = fakeWorker(contextOf(earlier, "the question"));

	const end = await runTurn(worker, fauxModels([step, step, step]));

	assert.equal(end.outcome, "DONE");
	const summary = worker.appended.findIndex((entry) => entry.type === "compaction");
	const question = worker.appended.findIndex(
		(entry) => entry.type === "message" && textOf(entry.message) === "the question",
	);
	const answer = worker.appended.findIndex(
		(entry) => entry.type === "message" && textOf(entry.message) === "the answer",
	);
	assert.notEqual(summary, -1, "the conversation was compacted");
	assert.ok(summary < question, "the summary precedes the question");
	assert.ok(question < answer, "the answer follows the question");
	// The question was answered from the summary, not from the conversation it replaced.
	assert.equal(answered.length, 1);
	const sent = answered[0]?.messages.map(textOf).join("\n") ?? "";
	assert.match(sent, /the summary/u);
	assert.doesNotMatch(sent, /question 0 /u);
});

/** A file of about 10,500 tokens by Pi's estimate. */
function largeFile(name: string): string {
	return `${name} ${"f".repeat(42_000)}`;
}

void test("a turn that passes the working budget with its answer and link is not summarised before it ends", async () => {
	// The shape of staging's turn 115fee59 (T2-2): two reads, then the whole answer with a link_result call, which
	// passed the trigger. Pi then summarised the older conversation inside the turn, and the continuation commented on
	// the answer. About 40,000 tokens of earlier conversation by Pi's estimate.
	const earlier: unknown[] = [];
	for (let index = 0; index < 18; index += 1) {
		const parent = idOf(earlier.at(-1));
		earlier.push(...storedExchange(index, parent === "" ? null : parent));
	}
	const requests: FauxRequest[] = [];
	const step =
		(answer: () => ReturnType<typeof faux.fauxAssistantMessage>): FauxStep =>
		(request) => {
			if (asksForSummary(request)) {
				return faux.fauxAssistantMessage("## Goal\nthe summary");
			}
			requests.push(request);
			return answer();
		};
	// About 5,000 tokens each: the turn stays inside Pi's recent messages, so Pi's cut falls in the older conversation.
	const worker = fakeWorker(
		contextOf(earlier, "what feedback did I get recently?"),
		Object.fromEntries(
			[
				"inputs/context/prepared_conversation_feedback.json",
				"inputs/context/results_history.json",
			].map((path) => [path, `${path} ${"r".repeat(20_000)}`]),
		),
	);

	const end = await runTurn(
		worker,
		fauxModels([
			step(() =>
				faux.fauxAssistantMessage(
					[
						faux.fauxToolCall("read", {
							path: "inputs/context/prepared_conversation_feedback.json",
						}),
						faux.fauxToolCall("read", { path: "inputs/context/results_history.json" }),
					],
					{ stopReason: "toolUse" },
				),
			),
			step(() =>
				faux.fauxAssistantMessage(
					[
						faux.fauxText("The review found five problems; the insecure file access matters most."),
						faux.fauxToolCall("link_result", { ...LINK_CALLS[0][1] }),
					],
					{ stopReason: "toolUse" },
				),
			),
			step(() => faux.fauxAssistantMessage("Want the details?")),
			step(() => faux.fauxAssistantMessage("unused")),
		]),
	);

	assert.equal(end.outcome, "DONE");
	assert.equal(requests.length, 3);
	assert.ok(
		worker.appended.every((entry) => entry.type !== "compaction"),
		"no summary was written inside the turn",
	);
	const last = requests.at(-1)?.messages.map(textOf).join("\n") ?? "";
	assert.ok(
		!last.includes("the summary"),
		"the continuation does not read a summary of the conversation",
	);
	assert.ok(last.includes("question 0 "), "the continuation still reads the earlier conversation");
});

void test("a turn whose reads pass the working budget answers from the files it read, not from a summary of them", async () => {
	// About 27,000 tokens by Pi's estimate of one token per four characters, below the working trigger.
	const earlier: unknown[] = [];
	for (let index = 0; index < 12; index += 1) {
		const parent = idOf(earlier.at(-1));
		earlier.push(...storedExchange(index, parent === "" ? null : parent));
	}
	// Each read is about 10,500 tokens: the third passes the trigger, and keeping the recent messages would cut the
	// turn after its first read.
	const read = (path: string) => (_request: FauxRequest) =>
		faux.fauxAssistantMessage([faux.fauxToolCall("read", { path })], { stopReason: "toolUse" });
	const answered: FauxRequest[] = [];
	const step: FauxStep = (request) => {
		if (asksForSummary(request)) {
			return faux.fauxAssistantMessage("## Goal\nthe summary");
		}
		answered.push(request);
		return faux.fauxAssistantMessage("the answer");
	};
	const worker = fakeWorker(
		contextOf(earlier, "walk me through the change"),
		Object.fromEntries(
			["the-diff", "the-old-file", "the-new-file"].map((path) => [path, largeFile(path)]),
		),
	);

	const end = await runTurn(
		worker,
		fauxModels([read("the-diff"), read("the-old-file"), read("the-new-file"), step, step, step]),
	);

	assert.equal(end.outcome, "DONE");
	assert.equal(answered.length, 1);
	const sent = answered[0]?.messages.map(textOf).join("\n") ?? "";
	assert.ok(
		sent.includes(largeFile("the-diff")),
		"the first file the turn read reaches the answer whole",
	);
	assert.ok(!sent.includes("the summary"), "the answer does not rest on a summary of this turn");
});

void test("a summary is written with thinking off and the answer with the configured effort, and no level is stored", async () => {
	const levels: { summary: (string | undefined)[]; answer: (string | undefined)[] } = {
		summary: [],
		answer: [],
	};
	const step: FauxStep = (request, options) => {
		if (asksForSummary(request)) {
			levels.summary.push(options?.reasoning);
			return faux.fauxAssistantMessage("## Goal\nthe summary");
		}
		levels.answer.push(options?.reasoning);
		return faux.fauxAssistantMessage("the answer");
	};
	const context = contextOf(pastTheTrigger(), "the question");
	context.model.reasoningEffort = "HIGH";
	const worker = fakeWorker(context);

	const end = await runTurn(worker, fauxModels([step, step, step], 100_000, true));

	assert.equal(end.outcome, "DONE");
	assert.ok(levels.summary.length > 0, "the conversation was compacted");
	assert.deepEqual(new Set(levels.summary), new Set([undefined]));
	assert.deepEqual(levels.answer, ["high"]);
	assert.equal(
		worker.appended.some(
			(entry) => entry.type === "thinking_level_change" && entry.thinkingLevel === "off",
		),
		false,
		"the summary's level is not stored in the conversation",
	);
});

void test("a conversation on the smallest window Hephaestus takes is shortened, keeps its summary and answers every later turn", async () => {
	// A 32,768-token model with a fixed prompt of about 6,000 tokens. The newest answer alone is about 17,000 tokens,
	// so Pi keeps it whole and the shortened conversation stays past a fixed working budget; the model still has room.
	const earlier: unknown[] = [];
	for (let index = 0; index < 6; index += 1) {
		const parent = idOf(earlier.at(-1));
		earlier.push(...storedExchange(index, parent === "" ? null : parent));
	}
	const long = storedExchange(6, idOf(earlier.at(-1)), {
		...NO_USAGE,
		input: 31_000,
		totalTokens: 31_000,
	});
	const longAnswer = long[1];
	if (isRecord(longAnswer) && isRecord(longAnswer.message)) {
		longAnswer.message.content = [{ type: "text", text: `answer 6 ${"a".repeat(68_000)}` }];
	}
	earlier.push(...long);
	const summaries: FauxRequest[] = [];
	const step: FauxStep = (request) => {
		if (asksForSummary(request)) {
			summaries.push(request);
			return faux.fauxAssistantMessage("## Goal\nthe summary");
		}
		return faux.fauxAssistantMessage("the answer");
	};
	const limits = { contextWindow: 32_768, maxTokens: 8192 };
	const systemPrompt = `You are Hephaestus. ${"p".repeat(24_000)}`;
	const runAt32k = async (worker: FakeWorker) =>
		runTurn(worker, fauxModels([step, step, step, step], 100_000, false, limits));

	const first = fakeWorker(contextOf(earlier, "the question", systemPrompt));
	const end = await runAt32k(first);

	assert.equal(end.outcome, "DONE", end.detail ?? "");
	assert.ok(summaries.length > 0, "the conversation was summarised");
	assert.ok(
		first.appended.some((entry) => entry.type === "compaction"),
		"the summary is stored",
	);
	for (const question of ["the next question", "and one more"]) {
		const next = fakeWorker(contextOf(first.ledger(), question, systemPrompt));
		const later = await runAt32k(next);
		assert.equal(later.outcome, "DONE", later.detail ?? "");
		first.appended.push(...next.appended);
	}
});

void test("a summary written before a turn fails is kept, so the next turn starts from it", async () => {
	let summaries = 0;
	let failAnswer = true;
	const step: FauxStep = (request) => {
		if (asksForSummary(request)) {
			summaries += 1;
			return faux.fauxAssistantMessage("## Goal\nthe summary");
		}
		return faux.fauxAssistantMessage(failAnswer ? "  " : "the answer");
	};
	const worker = fakeWorker(contextOf(pastTheTrigger(), "the question"));

	const end = await runTurn(worker, fauxModels([step, step, step]));

	assert.equal(end.outcome, "FAILED");
	assert.deepEqual(
		end.entries.map((entry) => (isRecord(entry) ? entry.type : "")),
		["compaction"],
		"only the summary is stored",
	);
	const written = summaries;

	failAnswer = false;
	const next = fakeWorker(contextOf(worker.ledger(), "the question again"));
	const later = await runTurn(next, fauxModels([step, step, step]));

	assert.equal(later.outcome, "DONE");
	assert.equal(summaries, written, "the next turn does not summarise again");
});

void test("a summary that fails leaves the history whole and is answered, and the next turn compacts again", async () => {
	let failSummaries = true;
	const step: FauxStep = (request) => {
		if (asksForSummary(request)) {
			return failSummaries
				? faux.fauxAssistantMessage("## Goal\nthe sum", { stopReason: "length" })
				: faux.fauxAssistantMessage("## Goal\nthe summary");
		}
		return faux.fauxAssistantMessage("the answer");
	};
	const worker = fakeWorker(contextOf(pastTheTrigger(), "the question"));

	const end = await runTurn(worker, fauxModels([step, step, step, step, step]));

	assert.equal(end.outcome, "DONE");
	assert.equal(worker.appended.filter((entry) => entry.type === "compaction").length, 0);
	assert.ok(
		worker.appended.some(
			(entry) => entry.type === "message" && textOf(entry.message) === "the answer",
		),
	);

	failSummaries = false;
	const next = fakeWorker(contextOf(worker.ledger(), "the next question"));
	const later = await runTurn(next, fauxModels([step, step, step, step, step]));

	assert.equal(later.outcome, "DONE");
	assert.ok(
		next.appended.some((entry) => entry.type === "compaction"),
		"the next turn compacts the conversation",
	);
});

void test("a conversation over the working budget with nothing older to summarise is answered, not failed", async () => {
	// One short exchange whose answer reports more than the working trigger: Pi keeps it whole as recent and has
	// nothing to compact. Each later question would meet the same history, so the turn must go ahead.
	const earlier = storedExchange(0, null, { ...NO_USAGE, input: 60_000, totalTokens: 60_000 });
	const answered: FauxRequest[] = [];
	const worker = fakeWorker(contextOf(earlier, "the question"));

	const end = await runTurn(
		worker,
		fauxModels([
			(request) => {
				answered.push(request);
				return faux.fauxAssistantMessage("the answer");
			},
		]),
	);

	assert.equal(end.outcome, "DONE");
	assert.equal(answered.length, 1);
	assert.equal(worker.appended.filter((entry) => entry.type === "compaction").length, 0);
	assert.ok(
		worker.appended.some(
			(entry) => entry.type === "message" && textOf(entry.message) === "the answer",
		),
		"the answer is stored",
	);
});

void test("a conversation past the model's window that cannot get shorter fails without asking the model", async () => {
	// Asked anyway, the model would answer and Pi would read the answer as an overflow and leave it out, so the turn
	// would end done with nothing to show.
	const earlier = storedExchange(0, null, { ...NO_USAGE, input: 200_000, totalTokens: 200_000 });
	const answered: FauxRequest[] = [];
	const worker = fakeWorker(contextOf(earlier, "the question"));

	const end = await runTurn(
		worker,
		fauxModels([
			(request) => {
				answered.push(request);
				return faux.fauxAssistantMessage("the answer");
			},
		]),
	);

	assert.equal(end.outcome, "FAILED");
	assert.equal(end.detail, "context_overflow");
	assert.equal(answered.length, 0);
});

void test("an answer with no words fails the turn instead of ending it done with nothing to show", async () => {
	const worker = fakeWorker(contextOf([], "the question"));

	const end = await runTurn(worker, fauxModels([() => faux.fauxAssistantMessage("  ")]));

	assert.equal(end.outcome, "FAILED");
	assert.equal(end.reason, "ERROR");
});

/** A model that answers with `first`, then ends with an empty message, as a model may after a tool. */
function thenEmpty(...first: FauxStep[]): ModelFactory {
	return fauxModels([...first, () => faux.fauxAssistantMessage("")]);
}

function linkCall(text: string) {
	return faux.fauxToolCall("link_result", { ...LINK_CALLS[0][1], text });
}

/** What the developer reads of the stored turn: its words and the text of each link call. */
function shownText(worker: FakeWorker): string[] {
	const shown: string[] = [];
	for (const entry of messages(worker.appended, "assistant")) {
		if (entry.message.role !== "assistant") {
			continue;
		}
		for (const part of entry.message.content) {
			if (part.type === "text" && part.text !== "") {
				shown.push(part.text);
			} else if (part.type === "toolCall" && typeof part.arguments.text === "string") {
				shown.push(part.arguments.text);
			}
		}
	}
	return shown;
}

void test("an answer that was whole with the feedback it links ends done with nothing more to say", async () => {
	const worker = fakeWorker(contextOf([], "what did the review say?"));

	const end = await runTurn(
		worker,
		thenEmpty(() =>
			faux.fauxAssistantMessage(
				[
					faux.fauxText("The review found the why missing on #46."),
					linkCall("The why is missing."),
				],
				{ stopReason: "toolUse" },
			),
		),
	);

	assert.equal(end.outcome, "DONE");
	assert.deepEqual(shownText(worker), [
		"The review found the why missing on #46.",
		"The why is missing.",
	]);
});

void test("an answer told only in the text of the feedback it links, or in a link batch after it, ends done", async () => {
	for (const answer of [
		[
			() =>
				faux.fauxAssistantMessage([linkCall("The why is missing on #46.")], {
					stopReason: "toolUse",
				}),
		],
		[
			() =>
				faux.fauxAssistantMessage(
					[
						faux.fauxText("The review found the why missing on #46."),
						faux.fauxToolCall("link_problem", { ...LINK_CALLS[1][1] }),
					],
					{ stopReason: "toolUse" },
				),
			() => faux.fauxAssistantMessage([linkCall("The why is missing.")], { stopReason: "toolUse" }),
		],
	] satisfies FauxStep[][]) {
		const worker = fakeWorker(contextOf([], "what did the review say?"));

		const end = await runTurn(worker, thenEmpty(...answer));

		assert.equal(end.outcome, "DONE");
		assert.ok(
			shownText(worker).some((text) => text.includes("#46")),
			shownText(worker).join(" | "),
		);
	}
});

void test("a turn that announced a read, or whose answer was a link the worker refused, still fails when it ends empty", async () => {
	const announced = fakeWorker(contextOf([], "what did the review say?"));
	const refused = fakeWorker(
		contextOf([], "what did the review say?"),
		undefined,
		undefined,
		async () => ({ admitted: false, reason: null }),
	);

	const ends = [
		await runTurn(
			announced,
			thenEmpty(() =>
				faux.fauxAssistantMessage(
					[
						faux.fauxText("Let me look."),
						faux.fauxToolCall("read", { path: "inputs/context/user.json" }),
					],
					{ stopReason: "toolUse" },
				),
			),
		),
		await runTurn(
			refused,
			thenEmpty(() =>
				faux.fauxAssistantMessage(
					[faux.fauxText("Here is what the review found:"), linkCall("The why is missing on #46.")],
					{ stopReason: "toolUse" },
				),
			),
		),
	];

	for (const end of ends) {
		assert.equal(end.outcome, "FAILED");
		assert.equal(end.reason, "ERROR");
	}
});

void test("an answer of only chat-template control tokens fails the turn and stores no answer", async () => {
	const worker = fakeWorker(contextOf([], "the question"));

	const end = await runTurn(
		worker,
		fauxModels([() => faux.fauxAssistantMessage("<|channel|> <|message|>\n")]),
	);

	assert.equal(end.outcome, "FAILED");
	assert.equal(end.reason, "ERROR");
	assert.deepEqual(end.entries, []);
});

void test("a read in flight names the stage of what it reads, in the developer's words", async () => {
	const toolReported = Promise.withResolvers<undefined>();
	const worker = fakeWorker(contextOf([], "is my pull request ready?"), undefined, (snapshot) => {
		if (snapshot.activity === "tool") {
			toolReported.resolve(undefined);
		}
	});
	const api = worker.api();
	api.folder.document = async (path) => {
		assert.equal(path, "inputs/context/merge_readiness/42.json");
		await toolReported.promise;
		return Buffer.from('{"mergeable":true}\n');
	};

	const end = await runTurn(
		worker,
		fauxModels([
			() =>
				faux.fauxAssistantMessage(
					[faux.fauxToolCall("read", { path: "inputs/context/merge_readiness/42.json" })],
					{ stopReason: "toolUse" },
				),
			() => faux.fauxAssistantMessage("It is ready."),
		]),
		10,
		api,
	);

	assert.equal(end.outcome, "DONE");
	const tool = worker.partials.find((partial) => partial.activity === "tool");
	assert.equal(tool?.stage, "conversation.stage.work");
});

void test("a fast read's stage reaches the worker though Hephaestus thinks again within the same window", async () => {
	// The read returns at once and the model's next answer streams slowly: without holding the tool's stage, the
	// window's snapshot would carry only "conversation.stage.thinking".
	const worker = fakeWorker(contextOf([], "what did the review say?"));

	const end = await runTurn(
		worker,
		fauxModels(
			[
				() =>
					faux.fauxAssistantMessage(
						[
							faux.fauxToolCall("read", {
								path: "inputs/context/results_history.json",
							}),
						],
						{ stopReason: "toolUse" },
					),
				() => faux.fauxAssistantMessage("It found two points to work on. ".repeat(20)),
			],
			400,
		),
		250,
	);

	assert.equal(end.outcome, "DONE");
	assert.ok(
		worker.partials.some((partial) => partial.stage === "conversation.stage.practice"),
		JSON.stringify(worker.partials.map((partial) => partial.stage)),
	);
});

function fetching(path: string): string {
	return turnStage("read", { path });
}

const DOCUMENT_NAMES = [
	"user",
	"workspace",
	"recent_authored_work",
	"activity",
	"merge_readiness",
	"review_attempts",
	"results_history",
	"delivered_feedback",
	"prepared_conversation_feedback",
	"practice_profile",
	"practice_catalog",
	"slack_conversations",
	"outline_docs",
];

void test("every context document and tool has one stage label, and anything else is thinking", () => {
	assert.equal(fetching("inputs/context/recent_authored_work.json"), "conversation.stage.work");
	assert.equal(fetching("inputs/context/issue/77.json"), "conversation.stage.work");
	assert.equal(fetching("inputs/context/activity.json"), "conversation.stage.work");
	assert.equal(
		fetching("inputs/context/results_history/0b6c1f0e-8d3a-4c51-9a4e-2f7d5c9e1a33.json"),
		"conversation.stage.practice",
	);
	assert.equal(
		fetching("inputs/context/review_attempts/issue/21.json"),
		"conversation.stage.practice",
	);
	assert.equal(fetching("inputs/context/practice_profile.json"), "conversation.stage.practice");
	assert.equal(fetching("inputs/context/slack_conversations.json"), "conversation.stage.slack");
	assert.equal(fetching("inputs/context/outline_docs.json"), "conversation.stage.docs");
	assert.equal(turnStage("search_conversation", { query: "x" }), "conversation.stage.search");
	assert.equal(turnStage("link_result", {}), THINKING_STAGE);
	assert.equal(turnStage("link_problem", {}), THINKING_STAGE);
	assert.equal(turnStage("show_feedback", {}), THINKING_STAGE);
	assert.equal(fetching("../etc/passwd"), THINKING_STAGE);
	assert.equal(fetching("INDEX.md"), THINKING_STAGE);
	assert.equal(fetching("/workspace/inputs/context/activity.json"), "conversation.stage.work");
	assert.equal(fetching("repos/github.com/acme/api/README.md"), "conversation.stage.repository");
	assert.equal(
		turnStage("bash", { command: "jq '.pullRequests[0]' inputs/context/merge_readiness.json" }),
		"conversation.stage.work",
	);
	assert.equal(
		turnStage("bash", { command: "rg -n Money repos/github.com/acme/api" }),
		"conversation.stage.repository",
	);
	assert.equal(
		turnStage("bash", { command: "cd repos && git log -n 5" }),
		"conversation.stage.repository",
	);
	assert.equal(turnStage("bash", { command: "ls" }), THINKING_STAGE);
	assert.equal(
		turnStage("load_context", { path: "repos/github.com/acme/api" }),
		"conversation.stage.load-repository",
	);
	for (const document of DOCUMENT_NAMES) {
		assert.notEqual(fetching(`inputs/context/${document}.json`), THINKING_STAGE, document);
	}
});

/**
 * A `bash` call whose command runs until the turn is stopped; it leaves `started` in the folder once it runs. The shell
 * becomes `sleep` rather than forking it: a child that a fork makes while the stop kills the process group can miss
 * the kill.
 */
const BLOCKING = faux.fauxToolCall("bash", { command: "touch started && exec sleep 30" });

/** Resolves once the command of `BLOCKING` runs in `folder`. */
async function blocking(folder: string): Promise<void> {
	await until(() => existsSync(nodePath.join(folder, "started")));
}

void test("a stop while a tool runs ends the turn stopped, and Pi answers every open tool call on the next request", async () => {
	const worker = fakeWorker(contextOf([], "question"));
	const turn = startTurn(
		worker.api(),
		fauxModels([
			() => faux.fauxAssistantMessage([BLOCKING], { stopReason: "toolUse" }),
			() => faux.fauxAssistantMessage("never"),
		]),
	);
	await blocking(turn.folder);
	turn.stop("developer");
	const end = await worker.waitForEnd();
	await turn.done;
	assert.equal(end.outcome, "STOPPED");
	const calls = messages(worker.appended, "assistant").flatMap((entry) =>
		entry.message.role === "assistant"
			? entry.message.content.filter((block) => block.type === "toolCall")
			: [],
	);
	assert.notEqual(calls.length, 0);

	// The next turn reads the stopped one cut after its tool calls, the worst a stop can leave. A provider refuses a
	// tool call without its result; Pi's transformMessages adds one to the request.
	const requests: unknown[] = [];
	const proxy = await fakeProxy(async (_request, body) => {
		requests.push(JSON.parse(body));
		return "after the stop";
	});
	try {
		const ledger = worker.ledger();
		const calling = ledger.findIndex(
			(entry) => isRecord(entry) && isRecord(entry.message) && entry.message.role === "assistant",
		);
		const open = ledger.slice(0, calling + 1);
		const following = fakeWorker(contextOf(open, "go on"));
		const next = await runTurn(following, proxyModels(proxy.url, AGENT_DIR));
		assert.equal(next.outcome, "DONE");
	} finally {
		proxy.close();
	}
	const [request] = requests;
	const sent = isRecord(request) && Array.isArray(request.messages) ? request.messages : [];
	const answered = new Set(
		sent.flatMap((message: unknown) =>
			isRecord(message) && message.role === "tool" && typeof message.tool_call_id === "string"
				? [message.tool_call_id]
				: [],
		),
	);
	for (const call of calls) {
		assert.ok(answered.has(call.id), `the request answers tool call ${call.id}`);
	}
});

void test("a stop before the session exists ends the turn stopped without a model call", async () => {
	let calls = 0;
	const worker = fakeWorker(contextOf([], "question"));
	const contextAsked = Promise.withResolvers<undefined>();
	const stopSent = Promise.withResolvers<undefined>();
	const api = worker.api();
	const turn = startTurn(
		{
			...api,
			context: async () => {
				contextAsked.resolve(undefined);
				await stopSent.promise;
				return api.context();
			},
		},
		fauxModels([
			() => {
				calls += 1;
				return faux.fauxAssistantMessage("never");
			},
		]),
	);
	await contextAsked.promise;
	turn.stop("developer");
	stopSent.resolve(undefined);
	const end = await worker.waitForEnd();
	await turn.done;
	assert.equal(end.outcome, "STOPPED");
	assert.equal(calls, 0);
});

function completionChunk(
	delta: Record<string, unknown>,
	finish: string | null,
	usage?: Record<string, number>,
): string {
	const chunk = {
		id: "c",
		object: "chat.completion.chunk",
		created: 1,
		model: "m",
		...(usage === undefined ? {} : { usage }),
	};
	return `data: ${JSON.stringify({ ...chunk, choices: [{ index: 0, delta, finish_reason: finish }] })}\n\n`;
}

/**
 * What the stand-in answers: an answer's text, thinking that the output limit cuts off before any words, or a 400 with
 * the provider's reason.
 */
type ProxyReply = string | { thinkingCutOff: string } | { refused: string };

/** An OpenAI-compatible endpoint standing in for the worker's LLM proxy. */
async function fakeProxy(answer: (request: IncomingMessage, body: string) => Promise<ProxyReply>) {
	const server = createServer((request, response) => {
		// Another local process can probe a newly opened port. Only the provider call counts.
		if (request.method !== "POST") {
			response.writeHead(404).end();
			return;
		}
		let body = "";
		request.on("data", (chunk: Buffer) => {
			body += chunk.toString("utf8");
		});
		request.on("end", () => {
			void (async () => {
				const reply = await answer(request, body);
				if (typeof reply !== "string" && "refused" in reply) {
					response.writeHead(400, { "content-type": "application/json" });
					response.end(JSON.stringify({ error: { message: reply.refused } }));
					return;
				}
				response.writeHead(200, { "content-type": "text/event-stream" });
				if (typeof reply === "string") {
					response.write(completionChunk({ role: "assistant", content: reply }, null));
					response.write(completionChunk({}, "stop"));
				} else {
					response.write(
						completionChunk({ role: "assistant", reasoning_content: reply.thinkingCutOff }, null),
					);
					// The whole limit spent: Pi compacts and retries a cut below it itself (isRecoverableLength).
					const { max_completion_tokens: completion, max_tokens: tokens } = parsedBody(body);
					const limit = typeof completion === "number" ? completion : Number(tokens);
					response.write(
						completionChunk({}, "length", {
							prompt_tokens: 1,
							completion_tokens: limit,
							total_tokens: 1 + limit,
						}),
					);
				}
				response.end("data: [DONE]\n\n");
			})();
		});
	});
	server.listen(0, "127.0.0.1");
	await once(server, "listening");
	const address = server.address();
	if (address === null || typeof address === "string") {
		throw new Error("no port");
	}
	return { url: `http://127.0.0.1:${address.port}`, close: () => server.close() };
}

void test("a summary asks for thinking off through the standard control only, with no provider-specific field", async () => {
	const bodies: { summary: Record<string, unknown>[]; answer: Record<string, unknown>[] } = {
		summary: [],
		answer: [],
	};
	const proxy = await fakeProxy(async (_request, body) => {
		const parsed: unknown = JSON.parse(body);
		const request = isRecord(parsed) ? parsed : {};
		const summary = body.includes("<conversation>") || body.includes("# Conversation");
		(summary ? bodies.summary : bodies.answer).push(request);
		return summary ? "## Goal\nthe summary" : "the answer";
	});
	try {
		const context = contextOf(pastTheTrigger(), "the question");
		context.model.reasoningEffort = "HIGH";
		const worker = fakeWorker(context);
		const end = await runTurn(worker, proxyModels(proxy.url, AGENT_DIR));

		assert.equal(end.outcome, "DONE");
		assert.ok(bodies.summary.length > 0, "the conversation was summarised");
		for (const summary of bodies.summary) {
			// Thinking off: no effort at all, and no field a single provider's template reads.
			for (const field of [
				"reasoning_effort",
				"enable_thinking",
				"chat_template_kwargs",
				"thinking",
			]) {
				assert.equal(field in summary, false, field);
			}
		}
		assert.equal(bodies.answer.length, 1);
		const answer = bodies.answer.at(0);
		assert.ok(answer);
		assert.equal(answer.reasoning_effort, "high", "the answer keeps the configured effort");
		assert.equal("chat_template_kwargs" in answer, false);
	} finally {
		proxy.close();
	}
});

/** A request body that a stand-in proxy received, as an object. */
function parsedBody(body: string): Record<string, unknown> {
	const parsed: unknown = JSON.parse(body);
	return isRecord(parsed) ? parsed : {};
}

void test("a turn asks its model for temperature 0, its summary included", async () => {
	const temperatures: { summary: unknown[]; answer: unknown[] } = { summary: [], answer: [] };
	const proxy = await fakeProxy(async (_request, body) => {
		const summary = body.includes("<conversation>") || body.includes("# Conversation");
		(summary ? temperatures.summary : temperatures.answer).push(parsedBody(body).temperature);
		return summary ? "## Goal\nthe summary" : "the answer";
	});
	try {
		const worker = fakeWorker(contextOf(pastTheTrigger(), "the question"));
		const end = await runTurn(worker, proxyModels(proxy.url, AGENT_DIR));

		assert.equal(end.outcome, "DONE");
		assert.ok(temperatures.summary.length > 0, "the conversation was summarised");
		assert.deepEqual(new Set(temperatures.summary), new Set([0]));
		assert.deepEqual(temperatures.answer, [0]);
	} finally {
		proxy.close();
	}
});

void test("a model that refuses a temperature still summarises and answers, and is asked for one only once in the turn", async () => {
	const temperatures: unknown[] = [];
	const proxy = await fakeProxy(async (_request, body) => {
		const request = parsedBody(body);
		temperatures.push(request.temperature);
		if ("temperature" in request) {
			return { refused: "Unsupported parameter: 'temperature' is not supported with this model." };
		}
		return body.includes("<conversation>") || body.includes("# Conversation")
			? "## Goal\nthe summary"
			: "the answer";
	});
	try {
		const worker = fakeWorker(contextOf(pastTheTrigger(), "the question"));
		const end = await runTurn(worker, proxyModels(proxy.url, AGENT_DIR));

		assert.equal(end.outcome, "DONE");
		assert.equal(textOf(messages(worker.appended, "assistant").at(-1)?.message), "the answer");
		assert.ok(
			worker.appended.some((entry) => entry.type === "compaction"),
			"the summary was written",
		);
		// One refused call, its repeat, then the rest of the summary and the answer.
		assert.deepEqual(temperatures, [0, undefined, undefined, undefined]);
	} finally {
		proxy.close();
	}
});

void test("a call refused for another reason is not repeated and fails the turn", async () => {
	let calls = 0;
	const proxy = await fakeProxy(async () => {
		calls += 1;
		return { refused: "This model's maximum output is lower." };
	});
	try {
		const worker = fakeWorker(contextOf([], "the question"));
		const end = await runTurn(worker, proxyModels(proxy.url, AGENT_DIR));

		assert.equal(end.outcome, "FAILED");
		assert.equal(calls, 1);
	} finally {
		proxy.close();
	}
});

void test("an answer cut off before any words gets one more call with thinking stopped, and only its answer is stored", async () => {
	const bodies: Record<string, unknown>[] = [];
	const proxy = await fakeProxy(async (_request, body) => {
		bodies.push(parsedBody(body));
		return bodies.length === 1
			? { thinkingCutOff: "Let me weigh every file once more." }
			: "The release is ready.";
	});
	try {
		const context = contextOf([], "Is the release ready?");
		context.model.reasoningEffort = "HIGH";
		const worker = fakeWorker(context);
		const end = await runTurn(worker, proxyModels(proxy.url, AGENT_DIR));

		assert.equal(end.outcome, "DONE");
		assert.equal(bodies.length, 2);
		const [first, second] = bodies;
		assert.ok(first !== undefined && second !== undefined);
		assert.equal(first.reasoning_effort, "high");
		assert.equal(second.reasoning_effort, "none", "the second call stops the thinking");
		assert.ok(!JSON.stringify(first.messages).includes(CUT_OFF_STEER));
		assert.ok(JSON.stringify(second.messages).includes(CUT_OFF_STEER));
		// Later turns read one answer: neither the cut answer nor the request for another is stored.
		assert.deepEqual(
			messages(worker.appended, "assistant").map((entry) => textOf(entry.message)),
			["The release is ready."],
		);
		assert.equal(
			worker.appended.some((entry) => entry.type === "custom_message"),
			false,
		);
	} finally {
		proxy.close();
	}
});

void test("an answer cut off before any words a second time fails the turn at the output limit", async () => {
	let calls = 0;
	const proxy = await fakeProxy(async () => {
		calls += 1;
		return { thinkingCutOff: "Let me weigh every file once more." };
	});
	try {
		const context = contextOf([], "Is the release ready?");
		context.model.reasoningEffort = "HIGH";
		const end = await runTurn(fakeWorker(context), proxyModels(proxy.url, AGENT_DIR));

		assert.equal(end.outcome, "FAILED");
		assert.equal(end.reason, "ERROR");
		assert.equal(end.detail, "output_limit");
		assert.deepEqual(end.entries, []);
		assert.equal(calls, 2, "a turn asks once more, not twice");
	} finally {
		proxy.close();
	}
});

void test("an answer cut off before any words on a route at the provider's default effort fails the turn at once", async () => {
	let calls = 0;
	const proxy = await fakeProxy(async () => {
		calls += 1;
		return { thinkingCutOff: "Let me weigh every file once more." };
	});
	try {
		const end = await turnAgainst(proxy.url);

		assert.equal(end.outcome, "FAILED");
		assert.equal(end.reason, "ERROR");
		assert.equal(end.detail, "output_limit");
		assert.deepEqual(end.entries, []);
		assert.equal(calls, 1, "no effort to lower, so no second call");
	} finally {
		proxy.close();
	}
});

/** A stand-in for the worker's LLM proxy that answers every model call with `answer`. */
async function proxyAnswering(answer: (response: ServerResponse) => void) {
	const server = createServer((request, response) => {
		// Another local process can probe a newly opened port. Only the provider call counts.
		if (request.method !== "POST") {
			response.writeHead(404).end();
			return;
		}
		request.resume();
		request.on("end", () => answer(response));
	});
	server.listen(0, "127.0.0.1");
	await once(server, "listening");
	const address = server.address();
	if (address === null || typeof address === "string") {
		throw new Error("no port");
	}
	return { url: `http://127.0.0.1:${address.port}`, close: () => server.close() };
}

async function turnAgainst(proxyUrl: string, protocol = "openai-completions"): Promise<TurnEnd> {
	const context = contextOf([], "Is the release ready?");
	context.model.apiProtocol = protocol;
	return runTurn(fakeWorker(context), proxyModels(proxyUrl, AGENT_DIR));
}

// The proxy's words, which Pi would retry (pi-provider-usage.spec.ts): the host must stop on the code first.
const STALL_PAYLOAD = {
	error: {
		message:
			"upstream_stalled: the model provider's stream timed out: it sent nothing for 120 seconds",
		type: "upstream_stalled",
		code: "upstream_stalled",
	},
};
const STALL_ERROR = JSON.stringify(STALL_PAYLOAD);

void test("a turn fails as stalled at once when the proxy ends its stream with a stall error", async () => {
	let calls = 0;
	const proxy = await proxyAnswering((response) => {
		calls += 1;
		response.writeHead(200, { "content-type": "text/event-stream" });
		response.write(completionChunk({ role: "assistant", content: "Let me" }, null));
		response.end(`data: ${STALL_ERROR}\n\n`);
	});
	try {
		const end = await turnAgainst(proxy.url);

		assert.equal(end.outcome, "FAILED");
		assert.equal(end.reason, "STALLED");
		assert.deepEqual(end.entries, []);
		assert.equal(calls, 1, "a stall is not retried");
		assert.equal(
			end.detail,
			"upstream_stalled",
			"the proxy's code, not its words, reaches the worker log",
		);
	} finally {
		proxy.close();
	}
});

void test("a native turn records a named proxy stall and makes no repair call", async () => {
	let calls = 0;
	const proxy = await proxyAnswering((response) => {
		calls += 1;
		response.writeHead(200, { "content-type": "text/event-stream" });
		response.write(
			`event: message_start\ndata: ${JSON.stringify({
				type: "message_start",
				message: {
					id: "m",
					role: "assistant",
					model: "model",
					content: [],
					stop_reason: null,
					usage: { input_tokens: 13, output_tokens: 0 },
				},
			})}\n\n`,
		);
		response.end(`event: error\ndata: ${JSON.stringify({ type: "error", ...STALL_PAYLOAD })}\n\n`);
	});
	try {
		const end = await turnAgainst(proxy.url, "anthropic-messages");
		assert.equal(end.outcome, "FAILED");
		assert.equal(end.reason, "STALLED");
		assert.equal(end.detail, "upstream_stalled");
		assert.equal(calls, 1);
		assert.deepEqual(end.entries, []);
	} finally {
		proxy.close();
	}
});

void test("a turn fails as stalled when the proxy answers a call with a stall, a paused provider or the end of a capacity lease", async () => {
	for (const code of ["upstream_stalled", "upstream_paused", "capacity_lease_ended"]) {
		const proxy = await proxyAnswering((response) => {
			response.writeHead(code === "upstream_stalled" ? 504 : 503, {
				"content-type": "application/json",
			});
			response.end(
				JSON.stringify({ error: { message: `${code}: provider unavailable`, type: code, code } }),
			);
		});
		try {
			const end = await turnAgainst(proxy.url);

			assert.equal(end.outcome, "FAILED", code);
			assert.equal(end.reason, "STALLED", code);
			assert.equal(end.detail, code);
		} finally {
			proxy.close();
		}
	}
});

void test("the cache breakpoint moves from the situation to the end of the stored conversation", () => {
	const payload = {
		messages: [
			{ role: "user", content: [{ type: "text", text: "question" }] },
			{
				role: "user",
				content: [{ type: "text", text: SITUATION, cache_control: { type: "ephemeral" } }],
			},
		],
	};
	assert.equal(breakpointBeforeSituation(payload), payload);
	assert.deepEqual(payload.messages[0]?.content[0], {
		type: "text",
		text: "question",
		cache_control: { type: "ephemeral" },
	});
	assert.equal("cache_control" in (payload.messages[1]?.content[0] ?? {}), false);
	assert.equal(
		breakpointBeforeSituation({ messages: [{ role: "user", content: "no situation" }] }),
		undefined,
	);
});

/** One turn whose command runs until the turn is stopped, once the command runs. */
async function turnInATool() {
	const worker = fakeWorker(contextOf([], "question"));
	const api = worker.api();
	let ends = 0;
	const turn = startTurn(
		{
			...api,
			end: async (end) => {
				ends += 1;
				await api.end(end);
			},
		},
		fauxModels([() => faux.fauxAssistantMessage([BLOCKING], { stopReason: "toolUse" })]),
	);
	await blocking(turn.folder);
	return { turn, worker, ends: () => ends };
}

void test("a stop at the deadline ends the turn failed and sends none of its entries", async () => {
	const { turn, worker } = await turnInATool();

	turn.stop("deadline");
	const end = await worker.waitForEnd();
	await turn.done;

	assert.deepEqual(end, {
		outcome: "FAILED",
		entries: [],
		reason: "DEADLINE",
		detail: "deadline",
		lastPartial: worker.partials.at(-1) ?? null,
	});
});

void test("a stop for a lost lease ends the turn without a word to the worker", async () => {
	const { turn, ends } = await turnInATool();

	turn.stop("lease");

	assert.equal(await turn.done, false);
	assert.equal(ends(), 0);
});

void test("an unchanged partial answer is sent again, and no more once the stream stopped", async () => {
	const sent: PartialSnapshot[] = [];
	const read = partialReader();
	const api: TurnApi = {
		...fakeWorker(contextOf([], "question")).api(),
		partial: async (update) => {
			sent.push(read(update));
		},
	};
	const partials = partialStream(api, 5, 40);
	partials.observe({ type: "turn_start" });
	await timers.setTimeout(150);
	assert.ok(sent.length >= 2, `sent ${sent.length}`);
	assert.ok(sent.every((snapshot) => snapshot.stage === sent[0]?.stage));

	partials.stop();
	await partials.settled();
	const count = sent.length;
	await timers.setTimeout(150);
	assert.equal(sent.length, count);
});

void test("a stop that the turn's first call learns of ends the turn stopped, not abandoned", async () => {
	const worker = fakeWorker(contextOf([], "question"));
	const turn = startTurn(
		(onStop) => ({
			...worker.api(),
			context: async () => {
				// As httpTurnApi does with a 409 that names a stop: report it, then fail the call.
				onStop("developer");
				throw leaseLost("the turn must stop");
			},
		}),
		fauxModels([]),
	);

	const end = await worker.waitForEnd();
	await turn.done;

	assert.equal(end.outcome, "STOPPED");
});

void test("an end the worker refuses for its size is sent again with the context folder results as notes", async () => {
	const worker = fakeWorker(contextOf([], "question"));
	const refused: TurnEnd[] = [];
	const api = worker.api();
	const end = await runTurn(
		worker,
		fauxModels([
			() =>
				faux.fauxAssistantMessage(
					[faux.fauxToolCall("read", { path: "inputs/context/user.json" })],
					{ stopReason: "toolUse" },
				),
			() => faux.fauxAssistantMessage("read it"),
		]),
		10,
		{
			...api,
			end: async (ending) => {
				if (refused.length === 0) {
					refused.push(structuredClone(ending));
					throw tooLarge("end of turn is larger than the worker accepts");
				}
				await api.end(ending);
			},
		},
	);

	const resultOf = (entries: unknown[]) =>
		textOf(messages(entries.filter(isSessionEntry), "toolResult")[0]?.message);
	assert.equal(resultOf(refused[0]?.entries ?? []), DOCUMENTS["inputs/context/user.json"]);
	assert.doesNotMatch(resultOf(refused[0]?.entries ?? []), /read at/u);
	assert.equal(end.outcome, "DONE");
	assert.equal(end.entries.length, refused[0]?.entries.length);
	assert.match(resultOf(end.entries), /^\[read inputs\/context\/user\.json, read at /u);
	assert.equal(textOf(messages(worker.appended, "assistant").at(-1)?.message), "read it");

	// The next turn finds the note already stored and edits nothing.
	const next = fakeWorker(contextOf(worker.ledger(), "again"));
	await runTurn(next, fauxModels([() => faux.fauxAssistantMessage("again")]));
	assert.ok(next.appended.every((entry) => entry.type !== "context_edit"));
});

async function until(condition: () => boolean): Promise<void> {
	while (!condition()) {
		await sleep(2);
	}
}

/** Shortens the wait before a call connects again, and resolves `started` when such a wait starts. */
function shortReconnects(t: TestContext): { started: () => Promise<undefined> } {
	const wait = timers.setTimeout;
	let next = Promise.withResolvers<undefined>();
	t.mock.method(
		timers,
		"setTimeout",
		async (_delay?: number, value?: unknown, options?: { signal?: AbortSignal }) => {
			next.resolve(undefined);
			next = Promise.withResolvers<undefined>();
			return wait(5, value, options);
		},
	);
	syncBuiltinESMExports();
	t.after(() => {
		t.mock.restoreAll();
		syncBuiltinESMExports();
	});
	return { started: async () => next.promise };
}

void test("a turn's call waits while its worker restarts, and its run's end stops the wait", async (t) => {
	const served = readFileSync(
		new URL("conversation-turn-contract/context.response.json", import.meta.url),
		"utf8",
	);
	// A port that nothing listens on until the worker comes back: every connection is refused.
	const probe = createServer();
	probe.listen(0, "127.0.0.1");
	await once(probe, "listening");
	const address = probe.address();
	assert.ok(isRecord(address) && typeof address.port === "number");
	const { port } = address;
	probe.close();
	await once(probe, "close");
	const endpoint = {
		base: `http://127.0.0.1:${port}/turn/turn-1`,
		headers: {},
		label: "turn turn-1",
	};

	const reconnects = shortReconnects(t);
	const run = new AbortController();
	const refused = reconnects.started();
	// Without a repeat of an unanswered call, so only the wait for the worker bridges the restart.
	const read = httpTurnApi({ ...endpoint, patience: run.signal }, undefined, []).context();
	await refused;
	const worker = createServer((_request, response) => {
		response.writeHead(200, { "content-type": "application/json" });
		response.end(served);
	});
	worker.listen(port, "127.0.0.1");
	await once(worker, "listening");
	try {
		assert.ok(isRecord(await read));
	} finally {
		worker.close();
		await once(worker, "close");
	}

	const ended = new AbortController();
	const waiting = reconnects.started();
	const unanswered = httpTurnApi({ ...endpoint, patience: ended.signal }).context();
	await waiting;
	ended.abort();
	await assert.rejects(unanswered);
});

void test("a turn's call that its worker took but never answered ends with its run, and is not repeated", async () => {
	let requests = 0;
	const taken = Promise.withResolvers<undefined>();
	const silent = createServer((request) => {
		requests += 1;
		request.resume();
		taken.resolve(undefined);
	});
	silent.listen(0, "127.0.0.1");
	await once(silent, "listening");
	try {
		const address = silent.address();
		assert.ok(isRecord(address) && typeof address.port === "number");
		const run = new AbortController();
		const read = httpTurnApi({
			base: `http://127.0.0.1:${address.port}/turn/turn-1`,
			headers: {},
			label: "turn turn-1",
			patience: run.signal,
		}).context();
		await taken.promise;
		const ended = Date.now();
		const reason = new Error("the run's lease ended");
		run.abort(reason);

		await assert.rejects(read, (error) => error === reason);
		assert.ok(Date.now() - ended < 2000, "the call ended with its run, not at its timeout");
		assert.equal(requests, 1);
	} finally {
		silent.closeAllConnections();
		silent.close();
		await once(silent, "close");
	}
});

void test("excludes a progress stage absent from the English catalog", () => {
	const unregistered = "conversation.stage.unregistered";
	const excluded: typeof unregistered extends PartialSnapshot["stage"] ? never : true = true;
	assert.equal(Object.hasOwn(english, unregistered), false);
	assert.ok(excluded);
});

/**
 * The ledger as a server of this release replays it (`ContextToolNotes.rendered`): each `read` result is its note, and
 * each answer after a read in its turn has a zero usage, because that usage counted the outputs. Such an answer that
 * stopped at the output limit replays as stopped, so Pi keeps it.
 */
function asTheServerReplays(ledger: readonly unknown[]): unknown[] {
	let readInTurn = false;
	return ledger.map((entry) => {
		if (!isRecord(entry) || entry.type !== "message" || !isRecord(entry.message)) {
			return entry;
		}
		const { message } = entry;
		if (message.role === "user") {
			readInTurn = false;
		}
		if (message.role === "toolResult" && message.toolName === "read") {
			readInTurn = true;
			const note =
				"[read a file, read at Thu 2026-10-08 07:00 UTC. This result is from an earlier turn.]";
			return {
				...entry,
				message: {
					role: "toolResult",
					toolCallId: message.toolCallId,
					toolName: "read",
					content: [{ type: "text", text: note }],
					isError: message.isError,
					timestamp: message.timestamp,
				},
			};
		}
		if (message.role === "assistant" && readInTurn && isRecord(message.usage)) {
			const stopReason = message.stopReason === "length" ? "stop" : message.stopReason;
			return { ...entry, message: { ...message, stopReason, usage: zeroed(message.usage) } };
		}
		return entry;
	});
}

function zeroed(usage: Record<string, unknown>): Record<string, unknown> {
	const counts: Record<string, unknown> = {};
	for (const [name, value] of Object.entries(usage)) {
		if (typeof value === "number") {
			counts[name] = 0;
		} else if (isRecord(value)) {
			counts[name] = zeroed(value);
		} else {
			counts[name] = value;
		}
	}
	return counts;
}

/** A faux answer, or the summary when Pi asks the model to compact. */
const answerOrSummary: FauxStep = (request) =>
	faux.fauxAssistantMessage(
		JSON.stringify(request.messages).includes("<conversation>")
			? "## Goal\nthe summary"
			: "the answer",
	);

void test("the question after a turn that read large files is answered when the server replays notes with a zero usage", async () => {
	const limits = { contextWindow: 32_768, maxTokens: 8192 };
	const names = ["file-0.txt", "file-1.txt", "file-2.txt"];
	const documents = {
		...DOCUMENTS,
		...Object.fromEntries(names.map((name) => [name, `${"f".repeat(99)}\n`.repeat(380)])),
	};
	const reads: FauxStep[] = names.map(
		(path) => () =>
			faux.fauxAssistantMessage([faux.fauxToolCall("read", { path })], { stopReason: "toolUse" }),
	);
	const first = fakeWorker(contextOf([], "walk me through these files"), documents);
	const firstEnd = await runTurn(
		first,
		fauxModels([...reads, answerOrSummary], 1_000_000, false, limits),
	);
	assert.equal(firstEnd.outcome, "DONE");

	// The last answer's usage counted three outputs that the replay shows as notes.
	const next = fakeWorker(
		contextOf(asTheServerReplays(first.ledger()), "and the tests?"),
		documents,
	);
	const end = await runTurn(
		next,
		fauxModels([answerOrSummary, answerOrSummary, answerOrSummary], 1_000_000, false, limits),
	);

	assert.equal(end.outcome, "DONE");
});

void test("an answer that the output limit cut after a read stays in the conversation when the server replays it", async () => {
	const limits = { contextWindow: 128_000, maxTokens: 8192 };
	const cut = `CUTMARKER ${"word ".repeat(8000)}`;
	const first = fakeWorker(contextOf([], "explain the whole index"));
	const firstEnd = await runTurn(
		first,
		fauxModels(
			[
				() =>
					faux.fauxAssistantMessage([faux.fauxToolCall("read", { path: "INDEX.md" })], {
						stopReason: "toolUse",
					}),
				() => faux.fauxAssistantMessage(cut, { stopReason: "length" }),
			],
			// No pace: any other one waits a millisecond for each few words of the long answer.
			0,
			false,
			limits,
		),
	);
	assert.equal(firstEnd.outcome, "DONE");
	const answer = messages(first.appended, "assistant").at(-1);
	assert.ok(answer);

	const seen: boolean[] = [];
	const continuing: FauxStep = (request) => {
		seen.push(JSON.stringify(request.messages).includes("CUTMARKER"));
		return faux.fauxAssistantMessage("the rest");
	};
	const next = fakeWorker(contextOf(asTheServerReplays(first.ledger()), "please continue"));
	const end = await runTurn(next, fauxModels([continuing, continuing], 1_000_000, false, limits));

	assert.equal(end.outcome, "DONE");
	assert.equal(seen[0], true, "the model reads the answer it is asked to continue");
	assert.equal(
		next.appended.filter(
			(entry) =>
				entry.type === "context_edit" && entry.replacement === null && entry.targetId === answer.id,
		).length,
		0,
	);
});

/**
 * What the server stores of an attempt that Pi's overflow recovery shortened (`ContextToolNotes.stored`), linked as its
 * path is: no summary after the question, and a zero usage for each answer after one.
 */
function asTheServerStores(earlier: readonly unknown[], appended: readonly unknown[]): unknown[] {
	const stored: unknown[] = [];
	let asked = false;
	let shortened = false;
	for (const entry of appended) {
		assert.ok(isRecord(entry));
		const message = isRecord(entry.message) ? entry.message : {};
		asked ||= message.role === "user";
		if (asked && entry.type === "compaction") {
			shortened = true;
			continue;
		}
		const parentId = idOf(stored.at(-1) ?? earlier.at(-1)) || null;
		const { usage } = message;
		stored.push(
			shortened && message.role === "assistant" && isRecord(usage)
				? { ...entry, parentId, message: { ...message, usage: zeroed(usage) } }
				: { ...entry, parentId },
		);
	}
	assert.ok(shortened, "Pi summarised the conversation after the question");
	return [...earlier, ...stored];
}

void test("a turn whose request overflowed is answered, and the next turn compacts before its prompt although that summary is not stored", async () => {
	const limits = { contextWindow: 32_768, maxTokens: 8192 };
	const earlier: unknown[] = [];
	// About 20,000 tokens: below the trigger of 24,576 without the question, past it with the question.
	for (let index = 0; index < 9; index += 1) {
		const parent = idOf(earlier.at(-1));
		earlier.push(...storedExchange(index, parent === "" ? null : parent));
	}
	let overflows = true;
	const step: FauxStep = (request) => {
		if (asksForSummary(request)) {
			return faux.fauxAssistantMessage("## Goal\nthe summary");
		}
		if (overflows) {
			overflows = false;
			return faux.fauxAssistantMessage("", {
				stopReason: "error",
				errorMessage: "Your input exceeds the context window of this model",
			});
		}
		return faux.fauxAssistantMessage("the answer");
	};
	const models = () => fauxModels([step, step, step, step, step], 1_000_000, false, limits);
	const first = fakeWorker(contextOf(earlier, `the question ${"w".repeat(32_000)}`));

	const firstEnd = await runTurn(first, models());

	assert.equal(firstEnd.outcome, "DONE", firstEnd.detail ?? "");
	assert.equal(overflows, false);

	const next = fakeWorker(contextOf(asTheServerStores(earlier, first.appended), "and the tests?"));
	const end = await runTurn(next, models());

	assert.equal(end.outcome, "DONE", end.detail ?? "");
	const summary = next.appended.findIndex((entry) => entry.type === "compaction");
	const question = next.appended.findIndex(
		(entry) => entry.type === "message" && entry.message.role === "user",
	);
	assert.notEqual(summary, -1, "the next turn compacts the conversation again");
	assert.ok(summary < question, "it compacts before its prompt, so the summary is stored");
});
