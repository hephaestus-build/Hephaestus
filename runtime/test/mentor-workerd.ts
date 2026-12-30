import assert from "node:assert/strict";
import { createHash, randomBytes, randomUUID } from "node:crypto";
import { once } from "node:events";
import { mkdtempDisposableSync, readFileSync, writeFileSync, unlinkSync } from "node:fs";
import { createServer } from "node:http";
import { tmpdir } from "node:os";
import path from "node:path";
import { setTimeout as delay } from "node:timers/promises";
import { z } from "zod";
import { answered, Workers } from "./workers.ts";

const token = randomBytes(32).toString("hex");
const review = randomUUID();
const result = randomUUID();
let quiet = false;
let concise = false;
let pendingSlack = false;
const reviewRun = randomUUID();
let reviewReads = 0;
let attemptedWorkComment = false;
let reviewing = false;
const boardEvents: string[] = [];
const events: string[] = [];
const pin = {
	work: "42",
	revision: "abc",
	asOf: "2026-01-01T00:00:00Z",
	manifest: { id: "file", digest: "one" },
};
let release: (() => void) | undefined;
const checked: string[] = [];
await using workers = new Workers();
using disk = mkdtempDisposableSync(path.join(tmpdir(), "mentor-test-"));
function fakeProfile() {
	return {
		revision: concise ? "1" : "2",
		developmentAreas: ["private development area"],
		workPreferences: concise ? ["I prefer brief answers because of my private schedule."] : [],
	};
}
function fakeContext(op: string) {
	if (op === "result") {
		return {
			review,
			result,
			run: reviewRun,
			work: "42",
			revision: "abc",
			outcome: "needs_changes",
			summary: "Check the caller.",
			explanation: "The client test stubs the service.",
		};
	}
	return op === "app"
		? {
				goal: "Private saved goal",
				plans: [{ name: "Session plan", goal: "Check setup" }],
			}
		: {
				digest: "version2",
				messages: [
					{ id: "123", text: "The retry failed." },
					{ id: "124", text: "How do I reproduce it?" },
				],
			};
}
function toolArguments() {
	if (quiet) {
		return { reason: "No new evidence" };
	}
	if (reviewing) {
		if (!attemptedWorkComment) {
			attemptedWorkComment = true;
			return { text: "I withdraw my earlier claim.", workComment: "Stale comment." };
		}
		return { text: "I withdraw my earlier claim." };
	}
	return { text: "Check the saved score.", source: "123" };
}
let compare: string | undefined;
const diff = { op: "diff", base: "earlier" };
function toolCall() {
	if (compare !== undefined) {
		const message = compare;
		compare = undefined;
		return {
			name: "investigate",
			arguments: JSON.stringify({
				work: pin.work,
				revision: pin.revision,
				request: JSON.stringify(diff),
				history: JSON.stringify({
					op: "messages",
					conversation: "main",
					message,
					before: 0,
					after: 0,
				}),
			}),
		};
	}
	return { name: quiet ? "quiet" : "reply", arguments: JSON.stringify(toolArguments()) };
}
let readingChange = false;
function fakeRead() {
	const change = readingChange;
	readingChange = false;
	return change
		? { scope: "change", query: diff }
		: { scope: "discussion", query: { op: "source", scope: "discussion" } };
}
function verifyChange(content: string) {
	if (!content.includes("workEvidence")) {
		return;
	}
	const { messages } = z
		.object({ messages: z.array(z.object({ role: z.string(), content: z.unknown() })) })
		.parse(JSON.parse(content));
	const tool = z
		.string()
		.parse(
			messages.find(
				(message) =>
					message.role === "tool" &&
					typeof message.content === "string" &&
					message.content.includes("workEvidence"),
			)?.content,
		);
	const combined = z
		.object({
			workEvidence: z.object({
				receipt: z.object({
					query: z.object({ op: z.literal("diff"), base: z.literal("earlier") }),
				}),
				pages: z.array(z.object({ text: z.string() })),
			}),
			conversationHistory: z.object({
				messages: z.array(z.object({ text: z.string() })),
				coverage: z.literal("complete"),
			}),
		})
		.parse(JSON.parse(tool));
	assert.equal(combined.workEvidence.pages[0]?.text, "One test failed.");
	assert.equal(combined.conversationHistory.messages[0]?.text, "Did the retry work?");
	checked.push("comparison");
}
const server = createServer((req, res) => {
	const op = req.url?.split("/").at(-1) ?? "";
	events.push(op);
	if (req.headers["x-runtime-audience"] === "BOARD") {
		assert.equal(req.headers["x-runtime-review"], review);
		assert.equal(req.headers["x-runtime-result"], result);
		boardEvents.push(op);
		if (quiet && op === "deliver") {
			let request = "";
			req.setEncoding("utf8");
			req.on("data", (chunk: string) => {
				request += chunk;
			});
			req.on("end", () => {
				const wire = z.object({
					body: z.object({
						action: z.object({
							quiet: z.literal(true),
							reason: z.literal("No new evidence"),
							text: z.never().optional(),
						}),
					}),
				});
				assert.ok(wire.safeParse(JSON.parse(request)).success);
				checked.push("quiet");
			});
		}
	}
	if (op === "resolve") {
		const respond = () => {
			res.end(JSON.stringify({ ok: true, value: { state: "available", value: pin } }));
		};
		if (release) {
			respond();
		} else {
			release = respond;
		}
		return;
	}
	if (op === "read") {
		const receipt = {
			id: "receipt",
			pin,
			...fakeRead(),
			scanned: 1,
			total: 1,
			matches: 1,
			status: "complete",
			omitted: [],
		};
		if (reviewing) {
			reviewReads += 1;
		}
		const page = {
			id: "p",
			path: "thread",
			source: "S",
			revision: "abc",
			from: 1,
			to: 1,
			text: "One test failed.",
			plain: "One test failed.",
			receipt: "receipt",
		};
		res.end(JSON.stringify({ ok: true, value: { receipt, pages: [page] } }));
		return;
	}
	if (op === "context" && req.headers["x-runtime-audience"] !== "BOARD") {
		let request = "";
		req.setEncoding("utf8");
		req.on("data", (chunk: string) => {
			request += chunk;
		});
		req.on("end", () => {
			const { body } = z
				.object({ body: z.object({ op: z.enum(["app", "thread", "result"]) }) })
				.parse(JSON.parse(request));
			res.end(
				JSON.stringify({
					ok: true,
					value: fakeContext(body.op),
				}),
			);
		});
		return;
	}
	if (op === "completions") {
		let content = "";
		req.setEncoding("utf8");
		req.on("data", (chunk: string) => {
			content += chunk;
		});
		req.on("end", () => {
			verifyChange(content);
			if (reviewing && content.includes("Check the caller.")) {
				assert.ok(
					content.includes("sentence") &&
						content.includes("The client test stubs the service.") &&
						!content.includes("Private saved goal"),
				);
				const { tools } = z.object({ tools: z.array(z.unknown()) }).parse(JSON.parse(content));
				assert.ok(!JSON.stringify(tools).includes("workComment"));
				checked.push("correction");
			}
			if (content.includes("Private saved goal")) {
				checked.push("app");
			}
			if (content.includes("The retry failed.")) {
				assert.ok(!content.includes("Private saved goal") && !content.includes("Session plan"));
				assert.ok(
					!content.includes("private note") &&
						!content.includes("developmentAreas") &&
						!content.includes("One test failed."),
				);
				assert.ok(
					!content.includes("private schedule") && !content.includes("private development area"),
				);
				assert.equal(content.includes("Use one short, neutral paragraph."), concise);
				checked.push(concise ? "short" : "thread");
			}
		});
	}
	req.resume();
	if (op === "completions") {
		const chunk = {
			id: "one",
			created: 1,
			model: "test",
			object: "chat.completion.chunk",
			choices: [
				{
					index: 0,
					delta: {
						role: "assistant",
						tool_calls: [
							{
								index: 0,
								id: "reply-1",
								type: "function",
								function: toolCall(),
							},
						],
					},
					finish_reason: "tool_calls",
				},
			],
			usage: { prompt_tokens: 120, completion_tokens: 10 },
		};
		res.setHeader("Content-Type", "text/event-stream");
		res.end(`data: ${JSON.stringify(chunk)}\n\ndata: [DONE]\n\n`);
		return;
	}
	if (reviewing && op === "deliver") {
		let request = "";
		req.setEncoding("utf8");
		req.on("data", (chunk: string) => {
			request += chunk;
		});
		req.on("end", () => {
			assert.ok(!request.includes("workComment") && !request.includes("Stale comment."));
			checked.push("updated");
		});
	}
	const replies = new Map<string, object>([
		[
			"context",
			{
				review,
				result,
				work: "11",
				revision: "2",
				outcome: "passed",
				summary: null,
				explanation: null,
			},
		],
		["profile", fakeProfile()],
		[
			"reserve",
			{
				state: "granted",
				lease: "a",
				expires: "2030-01-01T00:00:00Z",
				binding: { id: "instance:17", digest: createHash("sha256").update("test").digest("hex") },
				maxOutput: 8192,
			},
		],
		["dispatch", { state: "send" }],
		["settle", { recorded: true }],
		[
			"deliver",
			pendingSlack
				? { state: "pending", reason: "Waiting for Slack" }
				: { state: "confirmed", nativeId: "r" },
		],
	]);
	res.end(JSON.stringify({ ok: true, value: replies.get(op) }));
});
server.listen(0, "127.0.0.1");
await once(server, "listening");
workers.defer(() => {
	server.closeAllConnections();
	server.close();
});
const address = server.address();
assert.ok(address !== null && typeof address === "object");
const config = `mentor-${randomUUID()}`;
const configPath = `dist/${config}.capnp`;
writeFileSync(
	configPath,
	readFileSync("dist/engine.capnp", "utf8").replace(
		/\(name="provider",network=.*\),/u,
		`(name="provider",external=(address="127.0.0.1:${address.port}",http=())),`,
	),
);
workers.defer(() => unlinkSync(configPath));
const host = await workers.serve(
	config,
	[`--external-addr=java=127.0.0.1:${address.port}`, `--directory-path=do-storage=${disk.path}`],
	{
		HEPHAESTUS_RUNTIME_TOKEN: token,
		MODEL_BINDINGS: JSON.stringify({
			"instance:17": { model: "test", url: "https://provider/v1/chat/completions" },
		}),
	},
);
const owner = { kind: "mentor", person: "7" };
async function post(
	op: string,
	key: string,
	body: object,
	workspace = "17",
	principal = "account:7",
	audience = "PERSONAL",
	ownerAddress = "mentor:7",
) {
	const response = await answered(async () =>
		fetch(`http://127.0.0.1:${host.port}/internal/runtime/${op}`, {
			method: "POST",
			headers: {
				authorization: `Bearer ${token}`,
				"x-runtime-workspace": workspace,
				"x-runtime-principal": principal,
				"x-runtime-generation": "1",
				"x-runtime-owner": ownerAddress,
				"x-runtime-audience": audience,
			},
			body: JSON.stringify({ workspace, key, body, op }),
		}),
	);
	assert.equal(response.status, 200);
	return response.json();
}
const at = "2026-01-01T00:00:00Z";
const conversation = { kind: "app", id: "main" };
const question = {
	to: owner,
	cause: { source: "app", id: "q", at },
	event: {
		kind: "message",
		message: {
			conversation,
			at,
			nativeId: "q",
			sender: "7",
			revision: "1",
			attachments: [],
			text: "Did the retry work?",
		},
	},
};
assert.deepEqual(await post("event", "q", question), { ok: true, value: { position: 1 } });
assert.deepEqual(await post("event", "q", question), { ok: true, value: { position: 1 } });
const inspect = async (workspace = "17") =>
	post(
		"inspect",
		"check",
		{ owner, query: { op: "entries", conversation: "main", size: 5 } },
		workspace,
	);
for (let i = 0; i < 80; i += 1) {
	if (JSON.stringify(await inspect()).includes("Check the saved score.")) {
		break;
	}
	await delay(50);
}
assert.deepEqual(events, [
	"profile",
	"context",
	"reserve",
	"dispatch",
	"completions",
	"settle",
	"deliver",
]);
assert.match(JSON.stringify(await inspect()), /Check the saved score/u);
assert.ok(checked.includes("app"));
assert.doesNotMatch(JSON.stringify(await inspect()), /Private saved goal|Session plan/u);
const board = {
	to: owner,
	cause: { source: "review", id: `${result}/7`, at },
	event: { kind: "result", review, result },
};
assert.match(
	JSON.stringify(await post("event", board.cause.id, board, "17", "account:7", "BOARD")),
	/"ok":true/u,
);
for (let i = 0; i < 80 && !boardEvents.includes("deliver"); i += 1) {
	await delay(50);
}
assert.deepEqual(boardEvents, ["context", "reserve", "dispatch", "settle", "deliver"]);
assert.doesNotMatch(JSON.stringify(await inspect()), /board:/u);

assert.doesNotMatch(JSON.stringify(await inspect("18")), /score|retry/u);
assert.match(
	JSON.stringify(
		await post("event", "remove", {
			to: owner,
			cause: { source: "app", id: "remove", at },
			event: { kind: "mark", conversation: "main", message: "q", op: "erase" },
		}),
	),
	/"ok":true/u,
);
assert.doesNotMatch(JSON.stringify(await inspect()), /score|retry/u);

const roomId = randomUUID();
const original = {
	workspace: "18",
	person: "7",
	at,
	id: roomId,
	type: "room",
	parent: null,
	fork: null,
	epoch: "1",
	read: at,
	cleared: at,
	active: at,
	team: null,
	user: null,
	channel: null,
};
const imported = { owner, generation: 1, op: "import", ordinal: 0, previous: "", row: original };
assert.match(JSON.stringify(await post("control", "0", imported, "18")), /"ok":false/u);
const transfer = async (row: object | null, ordinal: number, previous: string) =>
	post("control", String(ordinal), { ...imported, row, ordinal, previous }, "18", "system");
const receipt = z.object({
	ok: z.literal(true),
	value: z.object({ count: z.int(), digest: z.string() }),
});
const first = receipt.parse(await transfer(original, 0, ""));
assert.deepEqual(receipt.parse(await transfer(original, 0, "")), first);
const archived = {
	type: "entry",
	workspace: "18",
	person: "7",
	id: randomUUID(),
	at,
	conversation: roomId,
	surface: "APP",
	request: null,
	basis: null,
	kind: "ANSWER",
	seq: "1",
	revision: "3",
	edited: null,
	cleared: false,
	redacted: null,
	vote: "HELPFUL",
	turn: null,
	native: null,
	channel: null,
	team: null,
	words: "Archived answer",
	payload: null,
};
const second = receipt.parse(await transfer(archived, 1, first.value.digest));
const removed = {
	...archived,
	id: randomUUID(),
	cleared: true,
	redacted: at,
	words: "",
	vote: null,
	seq: "2",
};
assert.match(
	JSON.stringify(await transfer({ ...removed, redacted: null }, 2, second.value.digest)),
	/"ok":false/u,
);
const third = receipt.parse(await transfer(removed, 2, second.value.digest));
{
	const request = randomUUID();
	const turnId = randomUUID();
	const stimulus = {
		...archived,
		id: randomUUID(),
		kind: "USER",
		turn: turnId,
		request,
		words: "Original question",
		vote: null,
		seq: "3",
	};
	const fourth = receipt.parse(await transfer(stimulus, 3, third.value.digest));
	const completed = {
		type: "turn",
		workspace: "18",
		person: "7",
		at,
		id: turnId,
		conversation: roomId,
		surface: "APP",
		request,
		basis: null,
		status: "DONE",
		run: randomUUID(),
		started: at,
		finished: at,
		error: null,
		details: { attempt: 2 },
	};
	const last = receipt.parse(await transfer(completed, 4, fourth.value.digest));
	assert.deepEqual(receipt.parse(await transfer(null, 5, last.value.digest)), last);
	const retryQuestion = async (text: string, room = "main") =>
		post(
			"event",
			request,
			{
				to: owner,
				cause: { source: "app", id: request, at },
				event: {
					kind: "message",
					message: {
						...question.event.message,
						conversation: { kind: "app", id: room },
						nativeId: request,
						text,
					},
				},
			},
			"18",
		);
	const originalSubmission = async () =>
		post(
			"inspect",
			"submission",
			{ owner, query: { op: "timeline", section: "submission", id: request } },
			"18",
		);
	const beforeRetry = await originalSubmission();
	assert.match(JSON.stringify(await retryQuestion(stimulus.words)), /"ok":true/u);
	assert.deepEqual(
		await originalSubmission(),
		beforeRetry,
		"Retrying a transferred question started a new turn",
	);
	assert.match(JSON.stringify(beforeRetry), new RegExp(turnId, "u"));
	assert.match(JSON.stringify(beforeRetry), /"attempt":2/u);
	assert.match(JSON.stringify(await retryQuestion("Another question")), /"reason":"conflict"/u);
	assert.match(
		JSON.stringify(await retryQuestion(stimulus.words, "elsewhere")),
		/"reason":"conflict"/u,
	);
	const erased = await post(
		"event",
		"remove-old",
		{
			to: owner,
			cause: { source: "app", id: "remove-old", at },
			event: { kind: "mark", conversation: "main", message: stimulus.id, op: "erase" },
		},
		"18",
	);
	assert.match(JSON.stringify(erased), /"ok":true/u);
	assert.deepEqual(await retryQuestion(stimulus.words), { ok: false, reason: "conflict" });
	assert.doesNotMatch(JSON.stringify(await inspect("18")), /Original question/u);
}
assert.ok(
	!JSON.stringify(await inspect("18")).includes(removed.id),
	"A cleared entry returned after transfer",
);
assert.match(JSON.stringify(await inspect("18")), /Archived answer/u);
assert.match(JSON.stringify(await inspect("18")), /"vote":"up"/u);
assert.doesNotMatch(JSON.stringify(await inspect()), /Archived answer/u);

async function until(test: () => boolean) {
	for (let attempt = 0; attempt < 120; attempt += 1) {
		if (test()) {
			return;
		}
		await delay(50);
	}
	assert.fail("Expected runtime event did not arrive");
}
const event = async (id: string, data: object, source = "app") =>
	post("event", id, { to: owner, cause: { source, id, at }, event: data });
const activity = async () =>
	post("inspect", "activity", { owner, query: { op: "activity", after: 0 } });
const task = {
	task: "t1",
	generation: 1,
	source: "42",
	revision: "abc",
	latestInstruction: { message: "t1", text: "Check both." },
	cause: { source: "app", id: "t1", at },
	conversation: "main",
};
const start = { kind: "startTask", instruction: task };
const started = await event("t1", start);
await until(() => release !== undefined);
assert.deepEqual(await event("t1", start), started);
const correct = {
	kind: "correct",
	target: { task: "t1", generation: 1 },
	message: { ...question.event.message, nativeId: "new", text: "Check only the retry." },
};
const steer = {
	kind: "message",
	message: {
		...correct.message,
		conversation: { kind: "dm", id: "dm:T:D", connection: "T", channel: "D" },
		text: "For my running check task:t1, Check only the retry.",
	},
};
assert.match(JSON.stringify(await event("new", steer, "slack")), /"ok":true/u);
assert.match(JSON.stringify(await event("late", correct)), /conflict/u);
release?.();
await until(() => events.filter((op) => op === "deliver").length === 3);
const log = JSON.stringify(await activity());
assert.match(log, /One test failed/u);
assert.match(log, /Check only the retry/u);
assert.equal(log.match(/"state":"done"/gu)?.length, 1);
assert.match(
	JSON.stringify(
		await event("note", { kind: "note", id: "n", text: "private note", expectedRevision: null }),
	),
	/"ok":true/u,
);
const shared = {
	kind: "shared",
	connection: "T",
	channel: "C",
	thread: "123",
	id: "shared:T:C:123",
};
const mention = async (nativeId: string) =>
	event(
		`slack:T:C:${nativeId}`,
		{
			kind: "message",
			message: {
				...question.event.message,
				nativeId,
				text: "Read the thread.",
				conversation: shared,
			},
		},
		"slack",
	);
concise = true;
await mention("123");
await until(() => checked.includes("short"));
concise = false;
await mention("124");
await until(() => checked.includes("thread"));
const rule = {
	id: "r",
	version: 1,
	instruction: "Check again",
	conversation: "main",
	trigger: { work: "42", event: "checks" },
	stop: { kind: "once" },
	state: "enabled",
};
const edit = { kind: "editAutomation", expectedVersion: null, value: rule };
assert.match(JSON.stringify(await event("rule", edit)), /"ok":true/u);
assert.match(JSON.stringify(await event("stale", edit)), /conflict/u);
const occasion = { work: "42", revision: "abc", event: "checks", at };
const sendChecks = async (key: string, principal = "system") =>
	post("event", key, occasion, "17", principal, "OPERATIONAL", "mentor:work:42");
const occurrenceId = randomUUID();
assert.match(JSON.stringify(await sendChecks(occurrenceId, "account:7")), /denied/u);
assert.doesNotMatch(JSON.stringify(await activity()), /fulfilled/u);
assert.match(JSON.stringify(await sendChecks(occurrenceId)), /recorded/u);
await sendChecks(occurrenceId);
await sendChecks(randomUUID());
assert.equal(JSON.stringify(await activity()).match(/"state":"fulfilled"/gu)?.length, 1);
await until(() => events.filter((op) => op === "deliver").length === 5);
assert.ok(
	!JSON.stringify(await post("control", "export", { owner, generation: 1, op: "export" })).includes(
		"payment:",
	),
);
workers.holds([question.event.message.text]);
await post("control", "erase", { owner, generation: 1, op: "erase" }, "17", "system");
assert.match(JSON.stringify(await inspect()), /gone/u);
await workers.forgets([question.event.message.text]);
assert.match(JSON.stringify(await event("q", question.event)), /gone/u);

quiet = true;
await post("event", board.cause.id, board, "19", "account:7", "BOARD");
await until(() => checked.includes("quiet"));
const quietPage = async () =>
	post("inspect", "activity", { owner, query: { op: "activity", after: 0 } }, "19");
for (let i = 0; i < 80; i += 1) {
	if (JSON.stringify(await quietPage()).includes('"quiet"')) {
		break;
	}
	await delay(50);
}
assert.match(JSON.stringify(await quietPage()), /"state":"quiet"/u);
assert.doesNotMatch(JSON.stringify(await inspect("19")), /score|evidence/u);

quiet = false;
const side = { kind: "app", id: randomUUID() };
const timeline = async (section: string, options: object = {}) => {
	const response = await post(
		"inspect",
		"timeline",
		{ owner, query: { op: "timeline", section, ...options } },
		"20",
	);
	return z.object({ value: z.object({ page: z.object({ value: z.unknown() }) }) }).parse(response)
		.value.page.value;
};
const submit = async (id: string, data: object, source = "app") => {
	const ack = await post("event", id, { to: owner, cause: { source, id, at }, event: data }, "20");
	assert.ok(z.object({ ok: z.literal(true) }).safeParse(ack).success);
};
await submit(side.id, { kind: "conversation", op: "open", conversation: side });
const request = randomUUID();
const message = {
	...question.event.message,
	conversation: side,
	nativeId: request,
	pageContext: "Invented page",
};
await submit(request, { kind: "message", message });
await submit(request, { kind: "message", message });
const sideTurn = z
	.object({ turn: z.object({ id: z.uuid() }), question: z.object({ id: z.uuid() }) })
	.parse(await timeline("submission", { id: request }));
const answers = z.object({
	position: z.int().nonnegative(),
	scopeEpoch: z.number(),
	content: z.array(
		z.object({
			id: z.uuid(),
			nativeId: z.string(),
			position: z.int().positive(),
			kind: z.string(),
			used: z.object({ askedFromPage: z.boolean() }).optional(),
		}),
	),
});
const list = async () => answers.parse(await timeline("page", { conversation: side.id }));
async function listCount() {
	const pageValue = await list();
	return pageValue.content.length;
}
for (let i = 0; i < 80 && (await listCount()) < 2; i += 1) {
	await delay(50);
}
const page = await list();
assert.equal(page.content.length, 2);
assert.equal(page.content[0]?.id, sideTurn.question.id);
assert.equal(page.content[1]?.used?.askedFromPage, true);
const done = z
	.object({ position: z.int().positive(), status: z.literal("DONE") })
	.parse(await timeline("turn", { id: sideTurn.turn.id }));
assert.equal(page.content[0].position, done.position);
assert.ok(done.position <= page.position);
assert.equal(answers.parse(await timeline("page")).content.length, 0);
const answer = page.content[1];

const view = z.object({
	position: z.int().positive(),
	lastAnswerAt: z.string(),
	lastReadAt: z.string().optional(),
	scopeEpoch: z.number(),
});
const initial = view.parse(await timeline("snapshot", { conversation: side.id }));
await submit(randomUUID(), {
	kind: "mark",
	conversation: side.id,
	message: `at:${initial.lastAnswerAt}`,
	op: "read",
});
assert.equal(
	view.parse(await timeline("snapshot", { conversation: side.id })).lastReadAt,
	initial.lastAnswerAt,
);
await submit(randomUUID(), {
	kind: "mark",
	conversation: side.id,
	message: answer.nativeId,
	op: "up",
});
assert.ok(
	z
		.object({ vote: z.literal("HELPFUL"), room: z.literal(side.id) })
		.safeParse(await timeline("entry", { id: answer.id })).success,
);
const voted = z
	.object({ position: z.int().positive() })
	.parse(await timeline("entry", { id: answer.id }));
assert.ok(voted.position > initial.position);
const reply = randomUUID();
await submit(reply, {
	kind: "message",
	message: {
		...message,
		conversation: { kind: "app", id: `thread:${answer.id}` },
		replyTo: answer.id,
		nativeId: reply,
	},
});
assert.ok(
	z
		.object({
			position: z.int().gt(voted.position),
			parent: z.object({ id: z.literal(answer.id), position: z.int().gt(voted.position) }),
			replies: z.object({
				content: z.array(z.object({ parentEntryId: z.literal(answer.id) })).min(1),
			}),
		})
		.safeParse(await timeline("thread", { id: answer.id })).success,
);
assert.ok(
	z
		.object({ room: z.literal(side.id), status: z.literal("DONE") })
		.safeParse(await timeline("turn", { id: sideTurn.turn.id })).success,
);
const threadUpdate = z
	.object({
		position: z.int(),
		snapshot: z.object({ position: z.int(), threads: z.array(z.object({ position: z.int() })) }),
		entries: z.array(z.object({ id: z.uuid(), position: z.int() })),
	})
	.parse(await timeline("changes", { conversation: side.id, after: voted.position }));
assert.equal(threadUpdate.snapshot.position, threadUpdate.position);
const parentChange = threadUpdate.entries.find((row) => row.id === answer.id);
assert.ok(parentChange && parentChange.position > voted.position);
assert.equal(parentChange.position, threadUpdate.snapshot.threads[0]?.position);
const searchPage = await post(
	"inspect",
	"search",
	{ owner, query: { op: "search", query: "retry" } },
	"20",
);
const searchMatches = z
	.object({
		value: z.object({
			page: z.object({
				value: z.object({
					matches: z.array(
						z.object({ roomId: z.string(), entryId: z.uuid(), parentEntryId: z.uuid().optional() }),
					),
				}),
			}),
		}),
	})
	.parse(searchPage).value.page.value.matches;
assert.ok(searchMatches.some((m) => m.roomId === side.id && m.parentEntryId === answer.id));
assert.ok(searchMatches.some((m) => m.entryId === sideTurn.question.id && m.roomId === side.id));
await submit(randomUUID(), { kind: "mark", conversation: side.id, message: request, op: "erase" });
const erased = await list();
assert.equal(erased.scopeEpoch, page.scopeEpoch + 1);
assert.ok((erased.content[0]?.position ?? 0) > threadUpdate.position);
assert.equal(answers.parse(await timeline("page")).scopeEpoch, erased.scopeEpoch);
assert.doesNotMatch(JSON.stringify(erased), /retry|score/u);

pendingSlack = true;
const dm = { kind: "dm", connection: "T", channel: "D", id: "dm:T:D" };
const ts = "1700000000.000001";
const dmQuestion = { ...question.event.message, conversation: dm, nativeId: ts, revision: ts };
await submit(`slack:T:D:${ts}`, { kind: "message", message: dmQuestion }, "slack");
for (let i = 0; i < 80 && answers.parse(await timeline("page")).content.length < 2; i += 1) {
	await delay(50);
}
const dmPage = await timeline("page");
const sentCopy = answers.parse(dmPage).content[1]?.nativeId;
assert.ok(sentCopy !== undefined);
assert.match(JSON.stringify(dmPage), /"slackDelivery":"PENDING"/u);
await submit(
	"sent",
	{
		kind: "delivery",
		copy: sentCopy,
		status: { state: "confirmed", nativeId: "1700000000.999999" },
	},
	"delivery",
);
const settled = await timeline("page");
assert.match(JSON.stringify(settled), /"slackDelivery":"DELIVERED"/u);
const latestQuestion = z.object({ content: z.array(z.object({ position: z.int() })).min(1) });
const questionPosition = (data: unknown) => latestQuestion.parse(data).content[0]?.position ?? 0;
assert.ok(questionPosition(settled) > questionPosition(dmPage));
await submit(
	"edited",
	{
		kind: "message",
		message: { ...dmQuestion, revision: "1700000002.000001", text: "A correction." },
	},
	"slack-edit",
);
await submit(
	"late-edit",
	{
		kind: "message",
		message: { ...dmQuestion, revision: "1700000001.000001", text: "Stale edit." },
	},
	"slack-edit",
);
const editedPage = await timeline("page");
assert.ok(questionPosition(editedPage) > questionPosition(settled));
const updated = JSON.stringify(editedPage);
assert.match(updated, /A correction/u);
assert.doesNotMatch(updated, /Stale edit|retry|saved score/u);
await submit(
	"deleted",
	{ kind: "mark", conversation: dm.id, message: ts, op: "erase" },
	"slack-edit",
);
const deletedPage = await timeline("page");
assert.ok(questionPosition(deletedPage) > questionPosition(editedPage));
assert.doesNotMatch(JSON.stringify(deletedPage), /correction/u);

pendingSlack = false;
const privateRequest = randomUUID();
readingChange = true;
compare = privateRequest;
await submit(privateRequest, {
	kind: "message",
	message: { ...question.event.message, nativeId: privateRequest },
});
for (
	let i = 0;
	i < 80 && !JSON.stringify(await timeline("page")).includes("Check the saved score.");
	i += 1
) {
	await delay(50);
}
assert.ok(checked.includes("comparison"));
reviewing = true;
await submit(board.cause.id, board.event, "review");
await until(() => checked.includes("updated"));
assert.ok(checked.includes("correction"));
assert.equal(attemptedWorkComment, true);
assert.equal(checked.filter((item) => item === "updated").length, 1);
assert.equal(reviewReads, 1);
const reviewed = async () =>
	post("inspect", "activity", { owner, query: { op: "activity", after: 0 } }, "20");
for (let i = 0; i < 80 && !JSON.stringify(await reviewed()).includes(reviewRun); i += 1) {
	await delay(50);
}
assert.ok(JSON.stringify(await reviewed()).includes(reviewRun));
assert.match(JSON.stringify(await timeline("page")), /I withdraw my earlier claim/u);
