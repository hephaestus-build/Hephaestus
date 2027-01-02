import assert from "node:assert/strict";
import { once } from "node:events";
import { mkdtempDisposableSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { setTimeout as delay } from "node:timers/promises";
import { build } from "esbuild";
import { z } from "zod";
import { questionRequests } from "#src/mentoring/sessions/session/question.ts";
import { questionEnd, type QuestionEnd } from "#src/reviews/workflows/contract/question.ts";
import { png } from "./png.ts";
import { Workers, answered } from "./workers.ts";

using disk = mkdtempDisposableSync(path.join(tmpdir(), "recovery-"));
await using workers = new Workers();
const name = "recovery";
await build({
	entryPoints: ["test/recovery-worker.ts"],
	outfile: "dist/recovery.js",
	bundle: true,
	format: "esm",
	platform: "neutral",
	mainFields: ["module", "main"],
	conditions: ["worker", "workerd", "import"],
	external: ["cloudflare:*", "node:*"],
});
writeFileSync(
	"dist/recovery.capnp",
	`using Workerd = import "/workerd.capnp";
const config :Workerd.Config = (
 sockets=[(name="h",address="127.0.0.1:0",http=(),service="app")],
 services=[
  (name="do-storage",disk=(writable=true,path="/state")),
  (name="app",worker=(modules=[(name="recovery.js",esModule=embed "recovery.js")],
   compatibilityDate="2026-12-01",compatibilityFlags=["experimental"],
   durableObjectNamespaces=[(className="Room",uniqueKey="room",enableSql=true),(className="Receiver",uniqueKey="receiver",enableSql=true)],durableObjectStorage=(localDisk="do-storage"),
   bindings=[(name="IMAGE",json=${JSON.stringify(JSON.stringify(png))}),(name="PROVIDER",service="app"),(name="MODELS",text=${JSON.stringify(JSON.stringify({ "instance:17": { model: "test", imageTokens: 4096, url: "https://provider/v1/chat/completions" } }))}),(name="JAVA",service="app"),(name="ROOM",durableObjectNamespace="Room"),(name="RECEIVER",durableObjectNamespace="Receiver")]))
 ]);`,
);
const start = async () => workers.serve(name, [`--directory-path=do-storage=${disk.path}`]);
let host = await start();
async function restart() {
	const exit = once(host.worker, "exit");
	host.worker.kill("SIGKILL");
	await exit;
	host = await start();
}
async function request(body?: string, to = "") {
	const r = await answered(async () =>
		fetch(
			`http://127.0.0.1:${host.port}/${to}`,
			body === undefined ? {} : { method: "POST", body },
		),
	);
	assert.ok(r.ok);
	return r.json();
}
async function control(op: "status" | "erase" | `remembers${string}` | "resume" | "alarm") {
	const response = await fetch(`http://127.0.0.1:${host.port}/${op}`);
	assert.ok(response.ok);
	return response.json();
}
const attempts = z.array(z.object({ details: z.string(), key: z.string() })).default([]);
const state = z.object({
	question: attempts,
	news: attempts,
	told: attempts,
	stopping: attempts,
	checking: attempts,
	stopConfirm: attempts,
	reserve: attempts,
	dispatch: attempts,
	provider: attempts,
	settle: attempts,
	open: attempts,
	receipt: attempts,
	reply: attempts,
	refused: attempts,
	done: attempts,
});
async function wait(kind: keyof z.infer<typeof state>, count: number) {
	for (let i = 0; i < 300; i += 1) {
		const current = state.parse(await request());
		if (current[kind].length >= count) {
			return current;
		}
		await delay(50);
	}
	assert.fail(`Missing ${kind} attempt ${count}`);
}
// What the server hears about the end of the last question.
const endOf = ({ done }: z.infer<typeof state>) =>
	z.object({ end: questionEnd }).parse(JSON.parse(done.at(-1)?.details ?? "null")).end;
const id = crypto.randomUUID();
const at = "2026-04-04T12:00:00Z";
const cause = { source: "event", id, at, root: "event" };
const wake = {
	to: "shared:42",
	at,
	cause,
	body: {
		kind: "wake",
		cause: "event",
		item: "42",
		seen: 3,
		effect: "TURN",
		version: "head",
		messagePartType: "comment",
		messagePartKey: "review:11",
		messageVersion: "v1",
		message: "review:11",
		thread: "9",
		findings: [],
	},
};
const question = JSON.stringify(wake);
assert.equal(await request(JSON.stringify({ ...wake, to: "shared:43" })), "invalid");
assert.equal(
	await request(JSON.stringify({ ...wake, body: { ...wake.body, thread: undefined } })),
	"invalid",
);
for (const field of ["messagePartType", "messagePartKey", "messageVersion"]) {
	for (const value of [undefined, "", "x".repeat(513)]) {
		assert.equal(
			await request(JSON.stringify({ ...wake, body: { ...wake.body, [field]: value } })),
			"invalid",
		);
	}
}
const [first, second] = await Promise.all([request(question), request(question)]);
assert.equal(typeof first, "number");
assert.equal(first, second);
for (const kind of ["question", "open", "receipt", "reply", "done"] as const) {
	await wait(kind, 1);
	assert.deepEqual(await control("status"), { ok: true, value: { state: "running" } });
	await restart();
	// Only the independently committed receiver is polled. The room must resume by alarm.
}
const final = await wait("done", 2);
assert.equal(final.question.length, 2);
assert.deepEqual(final.question[0], final.question[1]);
const { turn } = z
	.object({ turn: z.uuid() })
	.parse(JSON.parse(final.question[0]?.details ?? "null"));
assert.notEqual(turn, id);
assert.deepEqual(JSON.parse(final.question[0]?.details ?? "null"), {
	turn,
	input: { item: "item:42", partType: "comment", partKey: "review:11", version: "v1" },
	cause,
});
assert.equal(final.open.length, 2);
assert.deepEqual(final.open[0], final.open[1]);
assert.deepEqual(JSON.parse(final.open[0]?.details ?? "null"), {
	input: { item: "item:42", partType: "ci_job" },
	turn,
	cause,
});
assert.equal(final.receipt.length, 3);
assert.equal(new Set(final.receipt.map((call) => call.key)).size, 1);
assert.deepEqual(final.reply, [
	{
		key: `reply:${id}`,
		details: JSON.stringify({
			item: "42",
			by: "shared:42",
			key: `reply:${id}`,
			kind: "tell",
			covers: [],
			dependsOn: ["revision", "thread:9"],
			seen: 3,
			text: "CI passed.",
			looked: ["42"],
			action: {
				name: "slack.reply",
				input: { text: "CI passed.", message: "review:11", thread: "9" },
			},
		}),
	},
]);
assert.deepEqual(
	final.done,
	Array.from({ length: 2 }, () => ({
		key: id,
		details: JSON.stringify({ id, turn, end: { outcome: "answered" } }),
	})),
);
assert.equal(await request(question), first);
assert.equal(
	await request(JSON.stringify({ ...wake, body: { ...wake.body, version: "v2" } })),
	"conflict",
);
for (const body of [
	{ ...wake.body, effect: "NOTE" },
	{ kind: "uncopy", from: at, to: at, items: ["42"] },
]) {
	assert.equal(await request(JSON.stringify({ ...wake, body })), "conflict");
}
const followUps = [
	{
		id: crypto.randomUUID(),
		message: "1712345678.012345",
		thread: "10",
		text: "CI.",
		messagePartType: "comment",
		messagePartKey: "1712345678.012345",
		messageVersion: "thread-v3",
	},
	{
		id: crypto.randomUUID(),
		message: "13",
		thread: "11",
		text: "No.",
		messagePartType: "comment",
		messagePartKey: "11",
		messageVersion: "comment-v5",
	},
];
const accepted = await Promise.all(
	followUps.map(
		async ({ id: event, message, thread, messagePartType, messagePartKey, messageVersion }) =>
			request(
				JSON.stringify({
					...wake,
					cause: { ...cause, id: event },
					body: {
						...wake.body,
						message,
						thread,
						messagePartType,
						messagePartKey,
						messageVersion,
						effect: "CLARIFY",
					},
				}),
			),
	),
);
assert.equal(new Set(accepted).size, followUps.length);
const settled = await wait("done", final.done.length + followUps.length);
assert.equal(settled.reply.length, final.reply.length + followUps.length);
assert.equal(settled.open.length, final.open.length + followUps.length);
const read = z.object({ turn: z.uuid(), cause: z.object({ id: z.uuid() }) });
const details = ({ details: raw }: { details: string }) => read.parse(JSON.parse(raw));
for (const {
	id: event,
	message,
	thread,
	text,
	messagePartType,
	messagePartKey,
	messageVersion,
} of followUps) {
	const opened = settled.question.find((entry) => details(entry).cause.id === event);
	assert.ok(opened);
	const assigned = details(opened);
	assert.notEqual(assigned.turn, turn);
	assert.deepEqual(z.object({ input: z.unknown() }).parse(JSON.parse(opened.details)).input, {
		item: "item:42",
		partType: messagePartType,
		partKey: messagePartKey,
		version: messageVersion,
	});
	assert.deepEqual(
		settled.open.map(details).find((row) => row.cause.id === event),
		assigned,
	);
	const reply = settled.reply.find((row) => row.key === `reply:${event}`);
	assert.ok(reply);
	const { action } = z.object({ action: z.unknown() }).parse(JSON.parse(reply.details));
	assert.deepEqual(action, { name: "slack.reply", input: { text, message, thread } });
	assert.equal(settled.done.filter((row) => row.key === event).length, 1);
}
assert.equal(settled.provider.length, 6);
assert.equal(new Set(settled.reserve.map((r) => r.key)).size, 6);
assert.deepEqual(settled.dispatch, settled.reserve);
assert.deepEqual(settled.settle, settled.reserve);
for (const event of [id, ...followUps.map((q) => q.id)]) {
	assert.equal(settled.reserve.filter((r) => r.details === event).length, 2);
}
{
	const beforeStop = state.parse(await request());
	const heldId = crypto.randomUUID();
	await request(
		JSON.stringify({
			...wake,
			cause: { ...cause, id: heldId },
			body: { ...wake.body, messageVersion: "unbound", effect: "CLARIFY" },
		}),
	);
	const parked = await wait("reserve", beforeStop.reserve.length + 1);
	await delay(500);
	assert.deepEqual(await control("status"), { ok: true, value: { state: "waiting" } });
	const stopped = await fetch(`http://127.0.0.1:${host.port}/`, { method: "DELETE" });
	assert.ok(stopped.ok);
	await control("resume");
	const ended = await wait("done", beforeStop.done.length + 1);
	assert.equal(ended.done.at(-1)?.key, heldId);
	assert.deepEqual(ended.reserve, parked.reserve);
	assert.deepEqual(ended.reply, beforeStop.reply);
}
// One message for each turn, in the place that the tool allows. The model tries a wrong place first in two of them.
const places: Record<
	string,
	{ text: string; thread: string; question?: string; reach?: string; requests: number }
> = {
	elsewhere: { text: "Said thread.", thread: "10", question: "9", requests: 2 },
	wide: { text: "Said top.", thread: "9", reach: "TOP", requests: 1 },
	unasked: { text: "It is open.", thread: "9", requests: 2 },
	everybody: { text: "Said top.", thread: "9", reach: "TOP", requests: 1 },
};
// The others are answered, or the question is not there.
const ends: Record<string, QuestionEnd> = {
	stopping: { outcome: "stopped" },
	"stop-send": { outcome: "stopped" },
	empty: { outcome: "silent" },
	repeated: { outcome: "silent" },
	stale: { outcome: "refused", reason: "stale" },
	silent: { outcome: "silent" },
	// The reply was still offered when the model was about to answer. So the model request fails.
	revoked: { outcome: "failed" },
	unavailable: { outcome: "failed" },
};
for (const version of [
	"stopping",
	"stop-send",
	"empty",
	"repeated",
	"privateLink",
	"stale",
	"silent",
	"beside",
	"elsewhere",
	"wide",
	"unasked",
	"everybody",
	"withdrawn",
	"v2",
	"truncated",
	"unbound",
	"budget",
	"workspacePaused",
	"paused-read",
	"early",
	"image",
	"ambiguous",
	"misnamed",
	"revoked",
	"unavailable",
	"blocked",
]) {
	const previous = state.parse(await request());
	const next = crypto.randomUUID();
	await request(
		JSON.stringify({
			...wake,
			cause: { ...cause, id: next },
			body: { ...wake.body, messageVersion: version, effect: "CLARIFY" },
		}),
	);
	if (version === "stopping" || version === "stop-send") {
		await wait(version === "stopping" ? "stopping" : "checking", 1);
		const stopped = await fetch(`http://127.0.0.1:${host.port}/`, { method: "DELETE" });
		assert.ok(stopped.ok);
		if (version === "stopping") {
			await wait("stopConfirm", 1);
			await restart();
		}
	}
	if (version === "early" || version === "paused-read") {
		if (version === "paused-read") {
			const heldQuestion = await wait("question", previous.question.length + 1);
			await delay(1300);
			const held = state.parse(await request());
			assert.deepEqual(held.done, previous.done);
			assert.deepEqual(held.question, heldQuestion.question);
			assert.deepEqual(held.reserve, previous.reserve);
			await control("resume");
		}
		const continued = await wait("done", previous.done.length + 1);
		assert.equal(continued.done.at(-1)?.key, next);
		assert.equal(continued.reply.length, previous.reply.length + 1);
		assert.equal(continued.dispatch.length, previous.dispatch.length + 2);
		continue;
	}
	if (["budget", "unbound", "workspacePaused"].includes(version)) {
		const initial = await wait("reserve", previous.reserve.length + 1);
		await delay(1500);
		const waiting = state.parse(await request());
		assert.deepEqual(waiting.reserve, initial.reserve, version);
		assert.deepEqual(waiting.dispatch, previous.dispatch);
		assert.deepEqual(waiting.done, previous.done);
		const queued = version === "budget" ? crypto.randomUUID() : undefined;
		if (queued !== undefined) {
			await request(
				JSON.stringify({
					...wake,
					cause: { ...cause, id: queued },
					body: { ...wake.body, messageVersion: "silent", effect: "CLARIFY" },
				}),
			);
			await delay(1200);
			assert.deepEqual(state.parse(await request()).reserve, initial.reserve);
		}
		await restart();
		z.object({ ok: z.literal(true) }).parse(await control("status"));
		const today = new Date();
		const month = Date.UTC(today.getUTCFullYear(), today.getUTCMonth() + 1, 1);
		assert.equal(await control("alarm"), version === "budget" ? month : null);
		await delay(1250);
		assert.deepEqual(state.parse(await request()).reserve, initial.reserve);
		await control("resume");
		await control("resume");
		const expected = queued === undefined ? [next] : [next, queued];
		const resumed = await wait("done", previous.done.length + expected.length);
		assert.deepEqual(
			resumed.done
				.slice(previous.done.length)
				.map((r) => r.key)
				.toSorted(),
			expected.toSorted(),
		);
		assert.equal(resumed.reply.length, previous.reply.length + 1);
		const sent = z
			.object({ action: z.object({ input: z.unknown() }) })
			.parse(JSON.parse(resumed.reply.at(-1)?.details ?? "null"));
		assert.deepEqual(sent.action.input, {
			thread: "9",
			message: "review:11",
			text: "CI passed.",
		});
		assert.equal(
			resumed.dispatch.length,
			previous.dispatch.length + (queued === undefined ? 2 : 3),
		);
		assert.equal(resumed.dispatch[previous.dispatch.length]?.key, initial.reserve.at(-1)?.key);
		continue;
	}
	const after = await wait("done", previous.done.length + 1);
	assert.equal(after.done.at(-1)?.key, next);
	const last = z
		.object({ turn: z.uuid() })
		.parse(JSON.parse(after.question.at(-1)?.details ?? "null"));
	assert.notEqual(last.turn, turn);
	const answeredIt = after.reply.length > previous.reply.length;
	assert.deepEqual(
		endOf(after),
		ends[version] ?? { outcome: answeredIt ? "answered" : "withdrawn" },
		version,
	);
	if (version === "stopping") {
		assert.deepEqual(
			after.stopConfirm.map((row) => row.key),
			[next, next],
		);
	}
	if (version === "stop-send") {
		assert.deepEqual(after.reply, previous.reply);
		assert.equal(after.receipt.length, previous.receipt.length + 1);
		continue;
	}
	if (version === "privateLink" || version === "stale") {
		assert.equal(after.provider.length, previous.provider.length + 2);
		assert.equal(after.refused.length, previous.refused.length + (version === "stale" ? 2 : 1));
		assert.equal(after.reply.length, previous.reply.length + (version === "stale" ? 0 : 1));
		if (version === "privateLink") {
			const repaired = after.reply.at(-1);
			assert.equal(repaired?.key, `repair:${next}`);
			z.object({ key: z.literal(`reply:${next}`), text: z.literal("The build passed.") }).parse(
				JSON.parse(repaired.details),
			);
		}
		continue;
	}
	if (version === "repeated") {
		assert.equal(after.provider.length, previous.provider.length + questionRequests);
		assert.equal(after.settle.filter((call) => call.details === next).length, questionRequests);
		// The provider asked to read again after its last request. The session refused it.
		assert.equal(after.open.length, previous.open.length + questionRequests - 2);
		assert.deepEqual(after.reply, previous.reply);
		continue;
	}
	if (version === "beside") {
		assert.equal(after.provider.length, previous.provider.length + 1);
		assert.equal(after.reply.length, previous.reply.length + 1, "text beside end is an answer");
		z.object({ text: z.literal("The nightly build passed.") }).parse(
			JSON.parse(after.reply.at(-1)?.details ?? "null"),
		);
		continue;
	}
	if (version in places) {
		const { text, thread, question: from, reach, requests } = places[version] ?? {};
		assert.equal(after.provider.length, previous.provider.length + Number(requests), version);
		assert.equal(after.reply.length, previous.reply.length + 1, version);
		const { action } = z
			.object({ action: z.object({ input: z.unknown() }) })
			.parse(JSON.parse(after.reply.at(-1)?.details ?? "null"));
		assert.deepEqual(
			action.input,
			Object.fromEntries(
				Object.entries({ text, message: "review:11", thread, question: from, reach }).filter(
					([, value]) => value !== undefined,
				),
			),
			version,
		);
		continue;
	}
	if (version === "image") {
		assert.equal(after.provider.length, previous.provider.length + 2);
		assert.equal(after.open.length, previous.open.length + 2);
		assert.equal(after.reply.length, previous.reply.length + 1);
		z.object({ text: z.literal("Image checked.") }).parse(
			JSON.parse(after.reply.at(-1)?.details ?? "null"),
		);
		continue;
	}
	if (version === "empty") {
		assert.equal(after.provider.length, previous.provider.length + 2);
		assert.equal(after.settle.filter((call) => call.details === next).length, 2);
	} else if (version === "silent") {
		assert.equal(after.provider.length, previous.provider.length + 1);
		assert.equal(after.settle.at(-1)?.details, next);
		assert.deepEqual(JSON.parse(after.provider.at(-1)?.details ?? "null"), {
			name: "end",
			arguments: { reason: "They asked for silence." },
		});
	} else {
		assert.deepEqual(after.dispatch, previous.dispatch);
		assert.deepEqual(after.provider, previous.provider);
	}
	assert.deepEqual(after.receipt, previous.receipt);
	assert.deepEqual(after.open, previous.open);
	assert.deepEqual(after.reply, previous.reply);
}
const held = async (words: string) => control(`remembers?words=${words}`);
const removeCopies = async (item: string) => {
	const now = new Date().toISOString();
	const input = JSON.stringify({
		to: wake.to,
		at: now,
		cause: { source: "system", id: crypto.randomUUID(), at: now },
		body: { kind: "uncopy", from: at, to: now, items: [item] },
	});
	assert.equal(typeof (await request(input)), "number");
};
// A tool reports that somebody deleted a message.
const remove = async (message = "review:11") => {
	const sent = JSON.stringify({
		...wake,
		cause: { ...cause, id: crypto.randomUUID() },
		body: { ...wake.body, effect: "NOTE", removed: true, message },
	});
	assert.equal(typeof (await request(sent)), "number");
};
// Somebody edits a message, and no notice reaches the session.
const edit = async (edited: string) => {
	const response = await fetch(`http://127.0.0.1:${host.port}/edit?id=${edited}`);
	assert.ok(response.ok);
};
// "away": the tool shows nothing. "broken": our own server fails. "stored" and "silent": the server has a copy of the question, and the earlier words
// cannot be compared. Only "stored" says when the tool answers again.
const tool = async (mode: "slow" | "away" | "broken" | "stored" | "silent" | "other" | "works") => {
	const response = await fetch(`http://127.0.0.1:${host.port}/tool?mode=${mode}`);
	assert.ok(response.ok);
};
const ask = async (messageVersion: string) => {
	const asked = crypto.randomUUID();
	const sent = JSON.stringify({
		...wake,
		cause: { ...cause, id: asked },
		body: { ...wake.body, messageVersion },
	});
	assert.equal(typeof (await request(sent)), "number");
	return asked;
};
const answerTo = async (messageVersion: string) => {
	const before = state.parse(await request());
	await ask(messageVersion);
	const after = await wait("done", before.done.length + 1);
	assert.equal(after.reply.length, before.reply.length + 1, messageVersion);
	return after;
};
const fromStart = ({ news }: z.infer<typeof state>) =>
	!(news.at(-1)?.details ?? "since").includes("since");
await restart();
assert.equal(await control("remembers"), true);
await removeCopies("77");
assert.equal(await control("remembers"), true);

// The words of a deleted message come back from nowhere: no question, no thought and no news holds them.
assert.equal(await held("heron"), true);
await remove("nobody-was-told");
assert.equal(await held("heron"), true, "a deletion that the session was never told costs nothing");
await remove();
assert.equal(await held("heron"), false, "a deleted message is gone from every transcript");
assert.equal(await request(question), first);

// An edit ends the old words before the next answer, also when no tool reports it.
await answerTo("wide");
assert.equal(await held("heron"), true);
await edit("never-told");
assert.equal(
	fromStart(await answerTo("beside")),
	false,
	"an edit of an untold message is only news",
);
assert.equal(await held("heron"), true);
await edit("review:11");
assert.equal(await held("heron"), true);
assert.ok(
	fromStart(await answerTo("beside")),
	"the new conversation hears its place from the start",
);
assert.equal(await held("heron"), false, "the next turn starts without the old words");

// A bot edits its comment all day. The turn that runs ends once, and the next one starts again once.
const beforeBot = state.parse(await request());
const slow = await ask("remove-copy");
await wait("checking", beforeBot.checking.length + 1);
for (let i = 0; i < 10; i += 1) {
	await edit("top");
	await delay(100);
}
const afterBot = await wait("done", beforeBot.done.length + 1);
assert.equal(afterBot.done.at(-1)?.key, slow);
assert.equal(afterBot.news.length, beforeBot.news.length + 1, "the turn started once");
assert.equal(afterBot.reply.length, beforeBot.reply.length + 1);
const afterNext = await answerTo("beside");
assert.equal(afterNext.news.length, afterBot.news.length + 1);
assert.ok(fromStart(afterNext));
assert.equal(fromStart(await answerTo("beside")), false, "nothing changed since");

// The tool is too slow for all the work that the session was told about. The person still gets an answer, and the
// words that nobody could compare in time are gone.
await tool("slow");
const many = await answerTo("beside");
await tool("works");
const slowly = await answerTo("beside");
assert.equal(slowly.told.length, many.told.length + 2, "a turn asks two times at most");
assert.ok(fromStart(slowly), "the words that were not compared in time are gone");
assert.equal(await held("item:147 before."), true, "the model hears what it lost");
assert.equal(fromStart(await answerTo("beside")), false);
// An edit ends the comparison. Nobody tried the rest to the end, so the model hears no such word about it.
await tool("slow");
await answerTo("beside");
await tool("works");
await edit("review:11");
assert.ok(fromStart(await answerTo("beside")));
assert.equal(await held("before. It could not be read again"), false);

// The tool is down, also for the words of the question. It waits and asks again with longer pauses. Nothing is dropped.
await tool("away");
const beforeDown = state.parse(await request());
const unreadable = await ask("beside");
await wait("question", beforeDown.question.length + 2);
await restart();
await tool("works");
const readable = await wait("done", beforeDown.done.length + 1);
assert.equal(readable.done.at(-1)?.key, unreadable);
assert.equal(readable.reply.length, beforeDown.reply.length + 1);
assert.equal(readable.told.length, beforeDown.told.length + 1, "nothing is compared for it before");
assert.equal(fromStart(readable), false, "nothing was lost");

// It stays down. Then the question ends without an answer, and without a word to the person.
await tool("away");
const beforeUnread = state.parse(await request());
const downFrom = Date.now();
const unread = await ask("beside");
const atEnd = await wait("done", beforeUnread.done.length + 1);
assert.equal(atEnd.done.at(-1)?.key, unread);
assert.deepEqual(endOf(atEnd), { outcome: "unread" });
assert.ok(Date.now() - downFrom >= 10_000, "it waits for the whole limit");
assert.ok(atEnd.question.length <= beforeUnread.question.length + 6, "the pauses grow");
for (const kind of ["told", "news", "provider", "reply"] as const) {
	assert.equal(atEnd[kind].length, beforeUnread[kind].length, kind);
}
await tool("works");
assert.equal(fromStart(await answerTo("beside")), false, "the earlier words stay for the next one");

// Our own server fails for longer than a question waits for a tool. Nobody asked the tool, so the question stays.
await tool("broken");
const beforeBroken = state.parse(await request());
const broken = await ask("beside");
await wait("question", beforeBroken.question.length + 1);
await delay(11_000);
assert.equal(state.parse(await request()).done.length, beforeBroken.done.length);
await tool("works");
const afterBroken = await wait("done", beforeBroken.done.length + 1);
assert.equal(afterBroken.done.at(-1)?.key, broken);
assert.equal(afterBroken.reply.length, beforeBroken.reply.length + 1);

// The transcripts go while the question waits for its tool. The time without the tool goes on.
await answerTo("wide");
await tool("away");
const beforeDrop = state.parse(await request());
const droppedFrom = Date.now();
const dropped = await ask("beside");
await wait("question", beforeDrop.question.length + 3);
await remove();
const afterDrop = await wait("done", beforeDrop.done.length + 1);
assert.equal(afterDrop.done.at(-1)?.key, dropped);
assert.equal(afterDrop.reply.length, beforeDrop.reply.length);
assert.ok(Date.now() - droppedFrom < 13_000, "the time did not start again");
assert.equal(await held("heron"), false, "the transcripts are gone");
await tool("works");

// The workspace is closed for longer than a question waits for a tool, and somebody edits an earlier message meanwhile.
// The tool works. So the question starts without the old words, and the person gets the answer.
const beforePause = state.parse(await request());
const paused = await ask("paused-read");
await wait("question", beforePause.question.length + 1);
await edit("review:11");
await delay(11_000);
assert.equal(state.parse(await request()).done.length, beforePause.done.length);
await control("resume");
const afterPause = await wait("done", beforePause.done.length + 1);
assert.equal(afterPause.done.at(-1)?.key, paused);
assert.equal(afterPause.reply.length, beforePause.reply.length + 1);
assert.ok(fromStart(afterPause), "the old words are gone");

// The question can be read, and the earlier words cannot be compared. It waits, no old word is used, and nothing asks
// the tool before its time.
await tool("stored");
const beforeAway = state.parse(await request());
const waits = await ask("beside");
await wait("told", beforeAway.told.length + 1);
await restart();
await delay(1500);
const during = state.parse(await request());
assert.equal(during.told.length, beforeAway.told.length + 1, "the tool named a later time");
assert.equal(during.news.length, beforeAway.news.length);
assert.equal(during.reply.length, beforeAway.reply.length);
await wait("told", beforeAway.told.length + 2);
await tool("works");
const back = await wait("done", beforeAway.done.length + 1);
assert.equal(back.done.at(-1)?.key, waits);
assert.equal(back.reply.length, beforeAway.reply.length + 1);
assert.equal(back.told.length, beforeAway.told.length + 3);
assert.equal(fromStart(back), false, "nothing was lost");

// Somebody stops a question that waits. A later one in the same thread has the whole time for itself.
await tool("stored");
const beforeStop = state.parse(await request());
await ask("beside");
await wait("told", beforeStop.told.length + 1);
const stopped = await fetch(`http://127.0.0.1:${host.port}/`, { method: "DELETE" });
assert.ok(stopped.ok);
await wait("done", beforeStop.done.length + 1);
await delay(8000);
const beforeLater = state.parse(await request());
const later = await ask("beside");
await wait("told", beforeLater.told.length + 2);
await tool("works");
const afterLater = await wait("done", beforeLater.done.length + 1);
assert.equal(afterLater.done.at(-1)?.key, later);
assert.equal(fromStart(afterLater), false, "the wait of the stopped question does not count");

// The tool never answers again. The question waits for a limited time. Then it is answered without the old words.
await tool("silent");
const beforeLimit = state.parse(await request());
const from = Date.now();
const limited = await ask("beside");
await wait("told", beforeLimit.told.length + 2);
assert.equal(state.parse(await request()).reply.length, beforeLimit.reply.length);
const atLimit = await wait("done", beforeLimit.done.length + 1);
assert.equal(atLimit.done.at(-1)?.key, limited);
assert.equal(atLimit.reply.length, beforeLimit.reply.length + 1);
// The pauses are 1, 2 and 4 seconds. The next one would end after 15.
assert.ok(Date.now() - from < 12_000, "the last pause ends at the limit");
assert.ok(atLimit.told.length <= beforeLimit.told.length + 6, "the pauses grow");
assert.ok(fromStart(atLimit), "nothing that could not be compared is used");

// Another tool gives no answer. Nobody waits for it. What it showed is gone, and the model knows that.
await tool("other");
await answerTo("v1");
assert.equal(await held("item:77 before."), false);
const other = await answerTo("beside");
assert.ok(fromStart(other), "the words of the other tool are gone");
assert.equal(await held("item:77 before."), true);
await tool("works");

// Two people have no name. Each kept their number over every turn and every stop of the process.
await answerTo("v1");
assert.equal(await held("Person 1"), true);
assert.equal(await held("Person 3"), false);

await restart();
await removeCopies("42");
await restart();
assert.equal(await control("remembers"), false);
assert.equal(await request(question), first);
assert.equal(
	await request(JSON.stringify({ ...wake, body: { ...wake.body, effect: "NOTE" } })),
	"conflict",
);
assert.equal(await control("remembers"), false);

// A question whose transcript goes before its answer is asked again, once, also after a stop of the process.
for (const end of ["source", "deletion"]) {
	const waiting = crypto.randomUUID();
	const whileSending = JSON.stringify({
		...wake,
		cause: { ...cause, id: waiting },
		body: { ...wake.body, messageVersion: "remove-copy" },
	});
	const before = state.parse(await request());
	assert.equal(typeof (await request(whileSending)), "number");
	await wait("checking", before.checking.length + 1);
	await (end === "source" ? removeCopies("42") : remove());
	await restart();
	const after = await wait("done", before.done.length + 1);
	assert.equal(after.done.at(-1)?.key, waiting);
	assert.equal(after.done.length, before.done.length + 1);
	assert.deepEqual(
		after.reply.slice(before.reply.length).map((row) => row.key),
		[`reply:${waiting}`],
	);
	assert.equal(typeof (await request(whileSending)), "number");
	assert.equal(state.parse(await request()).reply.length, after.reply.length);
}

// A question and a deletion reach a session that is not open yet. Both wait for the same opening,
// so the deletion can end the transcripts while the question is being written.
const besides = Array.from({ length: 24 }, (_, step) => ({
	gap: step * 8,
	id: crypto.randomUUID(),
}));
const beside = async ({ gap }: { gap: number }, events: object[]) => {
	const sent = events.map((event) => JSON.stringify(event));
	const positions = await request(JSON.stringify({ room: `beside-${gap}`, gap, sent }), "beside");
	assert.deepEqual(z.array(z.number()).parse(positions).length, events.length);
};
const asks = (asked: string) => ({
	...wake,
	cause: { ...cause, id: asked },
	body: { ...wake.body, messageVersion: "beside" },
});
const answersOf = async (ids: readonly string[]) => {
	for (let i = 0; i < 400; i += 1) {
		const { done, reply } = state.parse(await request());
		const ended = new Set(done.map(({ key }) => key));
		if (ids.every((asked) => ended.has(asked))) {
			const sent = new Set(reply.map(({ key }) => key));
			return ids.filter((asked) => sent.has(`reply:${asked}`));
		}
		await delay(50);
	}
	assert.fail("A question was lost");
};
const earlier = besides.map(({ gap }) => ({ gap, id: crypto.randomUUID() }));
await Promise.all(earlier.map(async (room) => beside(room, [asks(room.id)])));
await answersOf(earlier.map((room) => room.id));
await restart();
await Promise.all(
	besides.map(async (room) =>
		beside(room, [
			asks(room.id),
			{
				...wake,
				cause: { ...cause, id: crypto.randomUUID() },
				body: { ...wake.body, effect: "NOTE", removed: true },
			},
		]),
	),
);
const every = besides.map((room) => room.id);
assert.deepEqual(await answersOf(every), every, "every accepted question gets its answer");

// A channel holds many items. The question names its item, and everything that it writes belongs to that one.
{
	const before = state.parse(await request());
	const event = crypto.randomUUID();
	const sent = {
		...wake,
		to: "shared:17/3/T1/C1",
		cause: { ...cause, id: event },
		body: { ...wake.body, messageVersion: "beside", effect: "CLARIFY" },
	};
	assert.equal(typeof (await request(JSON.stringify(sent), "place")), "number");
	const after = await wait("done", before.done.length + 1);
	z.object({ item: z.literal("42"), by: z.literal("shared:42") }).parse(
		JSON.parse(after.reply.at(-1)?.details ?? "null"),
	);
	z.object({
		owner: z.object({ address: z.literal(sent.to) }),
		item: z.literal("42"),
		thread: z.literal("9"),
	}).parse(JSON.parse(after.news.at(-1)?.details ?? "null"));

	// The address names no item there. The practices are those of the item in question.
	const practice = {
		...sent,
		cause: { ...cause, id: crypto.randomUUID() },
		body: { ...sent.body, messageVersion: "practice" },
	};
	assert.equal(typeof (await request(JSON.stringify(practice), "place")), "number");
	const used = await wait("done", after.done.length + 1);
	assert.ok(used.reply.at(-1)?.details.includes("You use one practice.") === true);
}
assert.deepEqual(await control("erase"), { ok: true, value: { state: "canceled" } });
await restart();
assert.equal(await request(question), "gone");
assert.deepEqual(await control("status"), { ok: false, reason: "gone" });
