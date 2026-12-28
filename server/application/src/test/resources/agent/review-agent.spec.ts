import assert from "node:assert/strict";
import { mkdir, mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { test, type TestContext } from "node:test";

import {
	type AssistantMessage,
	createAssistantMessageEventStream,
	getCurrentTools,
	getCurrentSystemMessage,
} from "@earendil-works/pi-ai";
import type { AgentSession } from "@earendil-works/pi-coding-agent";

import { reviewAgent } from "../../../main/resources/agent/review-agent.ts";
import { AWAY_MS } from "../../../main/resources/agent/review-server.ts";
import {
	AttemptEndedError,
	AwayError,
	type AgentTask,
} from "../../../main/resources/agent/work/practice-scripts/host/contract.ts";

type Stream = AgentSession["agent"]["streamFunction"];
type Content = AssistantMessage["content"];
type Request = Parameters<Stream>[1];

const answer = (value: string): Content => [
	{ type: "toolCall", id: `answer-${value}`, name: "answer", arguments: { value } },
];
const text = (value: string): Content => [{ type: "text", text: value }];
const fixture = {
	call: "call-row",
	practice: "practice",
	system: "Exact system instruction.",
	prompt: "Exact task prompt.",
	model: "strong",
	effort: "medium",
	reads: { sources: ["public"] },
	schema: {
		type: "object",
		properties: { value: { type: "string" } },
		required: ["value"],
		additionalProperties: false,
	},
	answer: async (value) => ({ accepted: value }),
	searchedWhole: () => undefined,
	maxModelCalls: 5,
	signal: new AbortController().signal,
} satisfies AgentTask;

async function agent(
	t: TestContext,
	actions: ((request: Request) => Content)[],
	override: { awayMs?: number; stream?: Stream } = {},
) {
	const folder = await mkdtemp(path.join(tmpdir(), "review-agent-"));
	t.after(async () => rm(folder, { force: true, recursive: true }));
	const agentDir = path.join(folder, ".pi");
	await mkdir(agentDir);
	await writeFile(
		path.join(folder, "pi-provider.json"),
		JSON.stringify({
			modelId: "fake",
			apiProtocol: "openai-completions",
		}),
	);
	await writeFile(path.join(folder, "visible.txt"), "A captured public string\n");
	await writeFile(path.join(folder, "hidden.txt"), "HIDDEN_SOURCE\n");
	const requests: Request[] = [];
	const stream: Stream = (model, request, options) => {
		requests.push(request);
		assert.equal(getCurrentSystemMessage(request.messages)?.content, fixture.system);
		assert.ok(options?.headers);
		assert.equal(options.headers["X-Agent-Step"], fixture.call);
		assert.equal(options.headers["X-Agent-Practice"], fixture.practice);
		const action = actions.at(requests.length - 1);
		assert.ok(action);
		const content = action(request);
		const output = createAssistantMessageEventStream();
		const message = {
			role: "assistant",
			content,
			api: model.api,
			provider: model.provider,
			model: model.id,
			usage: {
				input: 1,
				output: 1,
				cacheRead: 0,
				cacheWrite: 0,
				totalTokens: 2,
				cost: { input: 0, output: 0, cacheRead: 0, cacheWrite: 0, total: 0 },
			},
			stopReason: content.some(({ type }) => type === "toolCall") ? "toolUse" : "stop",
			timestamp: Date.now(),
		} satisfies AssistantMessage;
		output.push({ type: "done", message, reason: message.stopReason });
		return output;
	};
	return {
		folder,
		requests,
		run: reviewAgent({
			folder,
			agentDir,
			gateway: { url: "http://localhost", headers: { authorization: "Bearer test-token" } },
			index: new Map([
				["visible.txt", "public"],
				["hidden.txt", "private"],
			]),
			answerBytes: 16_384,
			stream,
			...override,
		}),
	};
}

void test("a refusal is a tool error and the same agent can correct its answer", async (t) => {
	const { run } = await agent(t, [
		(request) => {
			assert.ok(
				request.messages.some(
					(message) =>
						message.role === "user" &&
						(message.content === fixture.prompt ||
							JSON.stringify(message.content) === JSON.stringify(text(fixture.prompt))),
				),
			);
			return answer("first");
		},
		(request) => {
			assert.ok(
				request.messages.some(
					(message) =>
						message.role === "toolResult" &&
						message.isError &&
						JSON.stringify(message.content).includes("Use the exact text"),
				),
			);
			return [
				{
					type: "toolCall",
					id: "correction",
					name: "answer",
					arguments: { args: { value: "second" } },
				},
			];
		},
	]);
	let answers = 0;
	const result = await run({
		...fixture,
		answer: async (value) => {
			answers += 1;
			return answers === 1 ? { refused: "Use the exact text" } : { accepted: value };
		},
	});
	assert.deepEqual(result, { answer: { value: "second" }, tokens: 4 });
});

void test("an agent that skips the answer tool is prompted once and then fails", async (t) => {
	const { run, requests } = await agent(t, [
		() => text("First text"),
		(request) => {
			assert.ok(
				request.messages.some(
					(message) =>
						message.role === "user" &&
						JSON.stringify(message.content).includes("Call the answer tool"),
				),
			);
			return text("Second text");
		},
	]);
	await assert.rejects(run(fixture), {
		cause: { reason: "MODEL_FAILED", message: "The agent ended without an accepted answer" },
	});
	assert.equal(requests.length, 2);
});

void test("the last model call exposes only the answer tool", async (t) => {
	const { run } = await agent(t, [
		(request) => {
			assert.ok(getCurrentTools(request.messages).some(({ name }) => name === "read"));
			return [{ type: "toolCall", id: "read-1", name: "read", arguments: { path: "visible.txt" } }];
		},
		(request) => {
			assert.deepEqual(
				getCurrentTools(request.messages).map(({ name }) => name),
				["answer"],
			);
			assert.ok(JSON.stringify(request.messages).includes("A captured public string"));
			return answer("done");
		},
	]);
	await run({ ...fixture, maxModelCalls: 2 });
});

void test("read rejects an undeclared file and Bash starts in a scoped directory with a clean environment", async (t) => {
	process.env.REVIEW_TEST_API_KEY = "credential-never-in-tool-output";
	t.after(() => {
		delete process.env.REVIEW_TEST_API_KEY;
	});
	const { run } = await agent(t, [
		(): Content => [
			{ type: "toolCall", id: "outside", name: "read", arguments: { path: "hidden.txt" } },
			{
				type: "toolCall",
				id: "env",
				name: "bash",
				arguments: { command: "printenv REVIEW_TEST_API_KEY" },
			},
			{
				type: "toolCall",
				id: "cat",
				name: "bash",
				arguments: { command: "cat hidden.txt; cat visible.txt | wc -l; test ! -e hidden.txt" },
			},
		],
		(request) => {
			const results = request.messages.filter((message) => message.role === "toolResult");
			assert.equal(results.length, 3);
			assert.equal(results.find(({ toolCallId }) => toolCallId === "outside")?.isError, true);
			assert.equal(results.find(({ toolCallId }) => toolCallId === "cat")?.isError, false);
			assert.ok(JSON.stringify(results).includes("No such file"));
			assert.doesNotMatch(
				JSON.stringify(results),
				/HIDDEN_SOURCE|credential-never-in-tool-output/u,
			);
			return answer("done");
		},
	]);
	await run(fixture);
});

void test("attempt ended during an answer escapes the agent as AttemptEndedError", async (t) => {
	const { run } = await agent(t, [() => answer("first")]);
	await assert.rejects(
		run({
			...fixture,
			answer: async () => {
				throw new AttemptEndedError();
			},
		}),
		AttemptEndedError,
	);
});

void test("a provider that stays away for the two-minute window stops inside the agent", async (t) => {
	assert.equal(AWAY_MS, 120_000);
	let calls = 0;
	const { run } = await agent(t, [], {
		awayMs: 20,
		stream: async () => {
			calls += 1;
			throw new TypeError("fetch failed", { cause: { code: "ECONNREFUSED" } });
		},
	});
	await assert.rejects(run(fixture), AwayError);
	assert.equal(calls, 1);
});

void test("a text task returns the last text and has no answer tool", async (t) => {
	const { run } = await agent(t, [
		(request) => {
			assert.deepEqual(getCurrentTools(request.messages), []);
			return text("A plain answer.");
		},
	]);
	const plain: AgentTask = { ...fixture, reads: false, schema: undefined };
	assert.deepEqual(await run(plain), { answer: "A plain answer.", tokens: 2 });
});

void test("only a complete, uncut grep records that it searched a source", async (t) => {
	const searched: string[] = [];
	const { run, folder } = await agent(t, [
		(): Content => [
			{
				type: "toolCall",
				id: "uncut",
				name: "grep",
				arguments: { pattern: "single", path: "visible.txt" },
			},
			{
				type: "toolCall",
				id: "glob",
				name: "grep",
				arguments: { pattern: "single", glob: "*.txt" },
			},
			{
				type: "toolCall",
				id: "paged",
				name: "grep",
				arguments: { pattern: "many", path: "visible.txt" },
			},
		],
		(request) => {
			const paged = request.messages.find(
				(message) => message.role === "toolResult" && message.toolCallId === "paged",
			);
			assert.match(JSON.stringify(paged), /Continue with grep page [0-9]+/u);
			assert.deepEqual(searched, ["public"]);
			return answer("done");
		},
	]);
	await writeFile(
		path.join(folder, "visible.txt"),
		`single\n${"many lines of captured work\n".repeat(1500)}`,
	);
	await run({
		...fixture,
		searchedWhole: (source) => {
			searched.push(source);
		},
	});
});

void test("short throttles and broken streams retry without taking another tool turn", async (t) => {
	let tries = 0;
	const { run } = await agent(t, [], {
		stream: (model) => {
			tries += 1;
			const result = createAssistantMessageEventStream();
			const message = {
				role: "assistant",
				content: answer("done"),
				api: model.api,
				provider: model.provider,
				model: model.id,
				usage: {
					input: 1,
					output: 1,
					cacheRead: 0,
					cacheWrite: 0,
					totalTokens: 2,
					cost: { input: 0, output: 0, cacheRead: 0, cacheWrite: 0, total: 0 },
				},
				timestamp: Date.now(),
			} as const;
			if (tries <= 2) {
				result.push({
					type: "error",
					reason: "error",
					error: {
						...message,
						stopReason: "error",
						diagnostics: [
							{
								type: "openai_completions_failure",
								timestamp: Date.now(),
								details:
									tries === 1 ? { kind: "HTTP_ERROR", status: 429 } : { kind: "STREAM_INCOMPLETE" },
							},
						],
					},
				});
			} else {
				result.push({
					type: "done",
					message: { ...message, stopReason: "toolUse" },
					reason: "toolUse",
				});
			}
			return result;
		},
	});
	const result = await run({ ...fixture, maxModelCalls: 1 });
	assert.equal(tries, 3);
	assert.deepEqual(result.answer, { value: "done" });
});
