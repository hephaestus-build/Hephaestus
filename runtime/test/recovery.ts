import assert from "node:assert/strict";
import { once } from "node:events";
import { mkdtempDisposableSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { setTimeout as delay } from "node:timers/promises";
import { build } from "esbuild";
import { z } from "zod";
import { questionRequests } from "#src/session/question.ts";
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
async function request(body?: string) {
	const r = await answered(async () =>
		fetch(`http://127.0.0.1:${host.port}/`, body === undefined ? {} : { method: "POST", body }),
	);
	assert.ok(r.ok);
	return r.json();
}
async function control(op: "status" | "erase" | "remembers" | "resume" | "alarm") {
	const response = await fetch(`http://127.0.0.1:${host.port}/${op}`);
	assert.ok(response.ok);
	return response.json();
}
const attempts = z.array(z.object({ details: z.string(), key: z.string() })).default([]);
const state = z.object({
	question: attempts,
	stopping: attempts,
	checking: attempts,
	stopConfirm: attempts,
	removalConfirm: attempts,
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
		messagePart: "discussion",
		messageMember: "review:11",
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
for (const field of ["messagePart", "messageMember", "messageVersion"]) {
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
	input: { item: "item:42", part: "discussion", member: "review:11", version: "v1" },
	cause,
});
assert.equal(final.open.length, 2);
assert.deepEqual(final.open[0], final.open[1]);
assert.deepEqual(JSON.parse(final.open[0]?.details ?? "null"), {
	input: { item: "item:42", part: "checks" },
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
			action: {
				name: "slack.reply",
				input: { text: "CI passed.", message: "review:11", thread: "9" },
			},
		}),
	},
]);
assert.deepEqual(
	final.done,
	Array.from({ length: 2 }, () => ({ key: id, details: JSON.stringify({ id, turn }) })),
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
		messagePart: "messages",
		messageMember: "1712345678.012345",
		messageVersion: "thread-v3",
	},
	{
		id: crypto.randomUUID(),
		message: "13",
		thread: "11",
		text: "No.",
		messagePart: "comments",
		messageMember: "11",
		messageVersion: "comment-v5",
	},
];
const accepted = await Promise.all(
	followUps.map(
		async ({ id: event, message, thread, messagePart, messageMember, messageVersion }) =>
			request(
				JSON.stringify({
					...wake,
					cause: { ...cause, id: event },
					body: {
						...wake.body,
						message,
						thread,
						messagePart,
						messageMember,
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
	messagePart,
	messageMember,
	messageVersion,
} of followUps) {
	const opened = settled.question.find((entry) => details(entry).cause.id === event);
	assert.ok(opened);
	const assigned = details(opened);
	assert.notEqual(assigned.turn, turn);
	assert.deepEqual(z.object({ input: z.unknown() }).parse(JSON.parse(opened.details)).input, {
		item: "item:42",
		part: messagePart,
		member: messageMember,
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
for (const version of [
	"stopping",
	"stop-send",
	"empty",
	"repeated",
	"privateLink",
	"stale",
	"silent",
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
const removeCopies = async (item: string, kill = false) => {
	const now = new Date().toISOString();
	const input = JSON.stringify({
		to: wake.to,
		at: now,
		cause: { source: "system", id: crypto.randomUUID(), at: now },
		body: { kind: "uncopy", from: at, to: now, items: [item] },
	});
	if (kill) {
		const interrupted = assert.rejects(request(input), TypeError);
		await wait("removalConfirm", 1);
		await restart();
		await interrupted;
	}
	assert.equal(typeof (await request(input)), "number");
};
await restart();
assert.equal(await control("remembers"), true);
await removeCopies("77");
assert.equal(await control("remembers"), true);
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
const erasing = crypto.randomUUID();
const whileSending = JSON.stringify({
	...wake,
	cause: { ...cause, id: erasing },
	body: { ...wake.body, messageVersion: "remove-copy" },
});
const beforeRemoval = state.parse(await request());
const admission = await request(whileSending);
await wait("checking", beforeRemoval.checking.length + 1);
await removeCopies("42", true);
await restart();
const afterRemoval = state.parse(await request());
assert.deepEqual(afterRemoval.reply, beforeRemoval.reply);
assert.equal(afterRemoval.done.at(-1)?.key, erasing);
assert.deepEqual(
	afterRemoval.removalConfirm.map((row) => row.key),
	[erasing, erasing],
);
assert.equal(await request(whileSending), admission);
assert.deepEqual(await control("erase"), { ok: true, value: { state: "canceled" } });
await restart();
assert.equal(await request(question), "gone");
assert.deepEqual(await control("status"), { ok: false, reason: "gone" });
