import assert from "node:assert/strict";
import { randomBytes, randomUUID } from "node:crypto";
import { once } from "node:events";
import { mkdtempDisposableSync } from "node:fs";
import { createServer, type ServerResponse } from "node:http";
import { tmpdir } from "node:os";
import path from "node:path";
import { setTimeout as delay } from "node:timers/promises";
import { z } from "zod";
import { answered, Workers } from "./workers.ts";

using disk = mkdtempDisposableSync(path.join(tmpdir(), "mentor-absorption-"));
await using workers = new Workers();
const token = randomBytes(32).toString("hex");
const at = "2026-01-01T00:00:00Z";
const resolutions: string[] = [];
const release = Promise.withResolvers<undefined>();
const resumes: string[] = [];
async function finishAfterFence(response: ServerResponse) {
	await release.promise;
	response.end(JSON.stringify({ ok: false, reason: "denied" }));
}
const server = createServer((request, response) => {
	// No model. A work event must resolve its pin with the new owner's authority.
	if (request.url?.endsWith("/tools") === true) {
		resumes.push(String(request.headers["x-runtime-principal"]));
		if (resumes.length === 1) {
			response.statusCode = 503;
		}
		response.end(JSON.stringify({ ok: true, value: { tools: [] } }));
		return;
	}
	if (request.url?.endsWith("/resolve") === true) {
		const principal = String(request.headers["x-runtime-principal"]);
		resolutions.push(principal);
		if (principal === "account:8") {
			void finishAfterFence(response);
			return;
		}
	}
	response.end(JSON.stringify({ ok: false, reason: "denied" }));
});
server.listen(0, "127.0.0.1");
await once(server, "listening");
workers.defer(() => {
	server.closeAllConnections();
	server.close();
});
const address = server.address();
assert.ok(address !== null && typeof address === "object");
const java = `--external-addr=java=127.0.0.1:${address.port}`;
const boot = async () =>
	workers.serve("engine", [java, `--directory-path=do-storage=${disk.path}`], {
		HEPHAESTUS_RUNTIME_TOKEN: token,
		MODEL_BINDINGS: "{}",
	});
let host = await boot();
async function restart() {
	const exit = once(host.worker, "exit");
	host.worker.kill("SIGKILL");
	await exit;
	host = await boot();
}
async function post(
	person: string,
	op: string,
	key: string,
	body: object,
	principal = `account:${person}`,
	workspace = "17",
	owner = `mentor:${person}`,
	audience = "PERSONAL",
	status = 200,
) {
	const response = await answered(async () =>
		fetch(`http://127.0.0.1:${host.port}/internal/runtime/${op}`, {
			method: "POST",
			headers: {
				authorization: `Bearer ${token}`,
				"x-runtime-workspace": workspace,
				"x-runtime-principal": principal,
				"x-runtime-generation": "1",
				"x-runtime-owner": owner,
				"x-runtime-audience": audience,
			},
			body: JSON.stringify({ workspace, key, body, op }),
		}),
	);
	assert.equal(response.status, status);
	return response.ok ? response.json() : undefined;
}
const owner = (person: string) => ({ kind: "mentor", person });
const inspect = async (person: string, section = "page", workspace = "17") =>
	post(
		person,
		"inspect",
		"check",
		{ owner: owner(person), query: { op: "timeline", section } },
		undefined,
		workspace,
	);
const event = async (person: string, id: string, data: object) =>
	post(person, "event", id, { to: owner(person), cause: { source: "app", id, at }, event: data });
const mark = async (person: string, message: string, op: string) =>
	event(person, randomUUID(), { kind: "mark", conversation: "main", message, op });
const absorb = async (source = "8", target = "7", principal = "system") =>
	post(
		target,
		"control",
		`absorb/${source}`,
		{ owner: owner(target), generation: 1, op: "absorb", source },
		principal,
	);
const finished = { ok: true, value: { state: "finished" } };
const running = (progress: number) => ({ ok: true, value: { state: "running", progress } });
async function complete(source = "8", target = "7", start = 0) {
	for (let step = 0; step < 20; step += 1) {
		const response = await absorb(source, target);
		if (JSON.stringify(response) === JSON.stringify(finished)) {
			return;
		}
		assert.deepEqual(response, running(start + step));
	}
	assert.fail("Transfer did not finish");
}
const erase = async (person: string) =>
	post(person, "control", "erase", { owner: owner(person), generation: 1, op: "erase" }, "system");
const value = (wire: unknown) =>
	z
		.object({ ok: z.literal(true), value: z.object({ page: z.object({ value: z.unknown() }) }) })
		.parse(wire).value.page.value;
const page = async (person: string) =>
	z
		.object({
			content: z.array(
				z.object({
					id: z.uuid(),
					text: z.string(),
					nativeId: z.string(),
					seq: z.number(),
					vote: z.string().optional(),
					conversationId: z.uuid(),
				}),
			),
		})
		.parse(value(await inspect(person))).content;
const accepted = (wire: unknown) =>
	z.object({ ok: z.literal(true), value: z.object({ position: z.int().positive() }) }).parse(wire)
		.value.position;
async function seed(person: string, read: string, vote: string, slack?: string) {
	const conversation = randomUUID();
	const turn = slack === undefined ? null : randomUUID();
	const request = slack === undefined ? null : `slack:T1:D1:${slack}`;
	let previous = "";
	const rows = [
		{
			type: "room",
			workspace: "17",
			person,
			id: conversation,
			at,
			parent: null,
			fork: null,
			epoch: "1",
			read,
			cleared: null,
			active: at,
			team: null,
			user: null,
			channel: null,
		},
		...["USER", "ANSWER"].map((kind) => ({
			type: "entry",
			workspace: "17",
			person,
			id: randomUUID(),
			at,
			conversation,
			surface: slack === undefined ? "APP" : "SLACK",
			request: kind === "USER" ? request : null,
			basis: null,
			kind,
			seq: kind === "USER" ? "1" : "2",
			revision: "1",
			edited: null,
			cleared: false,
			redacted: null,
			vote: kind === "ANSWER" ? vote : null,
			turn,
			native: slack !== undefined && kind === "USER" ? slack : null,
			channel: slack === undefined ? null : "D1",
			team: slack === undefined ? null : "T1",
			words: `${kind} ${person}`,
			payload: null,
		})),
		...(turn === null
			? []
			: [
					{
						type: "turn",
						workspace: "17",
						person,
						at,
						id: turn,
						conversation,
						surface: "SLACK",
						request,
						basis: null,
						status: "DONE",
						run: randomUUID(),
						started: at,
						finished: at,
						error: null,
						details: { attempt: 1 },
					},
				]),
		null,
	];
	for (const [ordinal, row] of rows.entries()) {
		const wire = await post(
			person,
			"control",
			String(ordinal),
			{
				owner: owner(person),
				generation: 1,
				op: "import",
				ordinal,
				previous,
				row,
			},
			"system",
		);
		previous = z
			.object({ ok: z.literal(true), value: z.object({ digest: z.string() }) })
			.parse(wire).value.digest;
	}
	return conversation;
}
const occurrence = randomUUID();
const work = async (status = 200) =>
	post(
		"7",
		"event",
		occurrence,
		{ work: "42", event: "checks", revision: "abc", at },
		"system",
		"17",
		"mentor:work:42",
		"OPERATIONAL",
		status,
	);
const delivery = async (person: string, copy: string) =>
	post(person, "event", "settled", {
		to: owner(person),
		cause: { source: "delivery", id: "settled", at },
		event: { kind: "delivery", copy, status: { state: "confirmed", nativeId: "123" } },
	});
const kept = await seed("7", at, "HELPFUL");
const later = "2026-01-02T00:00:00Z";
await seed("8", later, "NOT_HELPFUL");
const [question] = await page("8");
assert.ok(question);
const rule = {
	kind: "editAutomation",
	expectedVersion: null,
	value: {
		id: "checks",
		version: 1,
		instruction: "Check again",
		conversation: "main",
		trigger: { work: "42", event: "checks" },
		stop: { kind: "once" },
		state: "enabled",
	},
};
accepted(await event("8", "rule", rule));
accepted(await delivery("8", "reply:42"));
const thread = `thread:${question.id}`;
const message = (sender: string) => ({
	kind: "message",
	message: {
		conversation: { kind: "app", id: thread },
		sender,
		nativeId: "follow-up",
		revision: "1",
		at,
		replyTo: question.id,
		text: "Why did it fail?",
		attachments: [],
	},
});
accepted(await event("8", "follow-up", message("8")));
const taskId = randomUUID();
const task = {
	kind: "startTask",
	instruction: {
		task: taskId,
		generation: 1,
		source: "42",
		revision: "abc",
		conversation: thread,
		cause: { source: "app", id: taskId, at },
		latestInstruction: { message: "follow-up", text: "Check the retry" },
	},
};
accepted(await event("8", taskId, task));
const activity = async (person: string) =>
	value(
		await post(person, "inspect", "activity", {
			owner: owner(person),
			query: { op: "activity", after: 0 },
		}),
	);
for (let i = 0; i < 100 && resolutions.length === 0; i += 1) {
	await delay(50);
}
assert.match(JSON.stringify(await activity("8")), /"running"/u);
assert.deepEqual(resolutions, ["account:8"]);
for (let i = 0; i < 20; i += 1) {
	accepted(
		await event("8", randomUUID(), {
			kind: "note",
			id: String(i),
			expectedRevision: null,
			text: `Private ${i}`,
		}),
	);
}
assert.deepEqual(await absorb("8", "7", "account:7"), { ok: false, reason: "denied" });
assert.deepEqual(await absorb("7", "7"), { ok: false, reason: "denied" });
assert.deepEqual(await absorb("8".repeat(20)), { ok: false, reason: "invalid" });
assert.deepEqual(await absorb("08"), { ok: false, reason: "invalid" });
// Let the old task finish after its owner loses authority.
const starting = absorb();
try {
	for (let i = 0; i < 100; i += 1) {
		if (JSON.stringify(await inspect("8")).includes('"conflict"')) {
			break;
		}
		await delay(20);
	}
	assert.deepEqual(await inspect("8"), { ok: false, reason: "conflict" });
} finally {
	release.resolve(undefined);
}
assert.deepEqual(await starting, running(0));
async function fenced() {
	for (const person of ["7", "8"]) {
		const refused = { ok: false, reason: "conflict" };
		assert.deepEqual(await inspect(person), refused);
		assert.deepEqual(
			await post(person, "stream", "frame", {
				owner: owner(person),
				conversation: "main",
				after: 0,
			}),
			refused,
		);
		assert.deepEqual(
			await post(person, "control", "export", {
				owner: owner(person),
				generation: 1,
				op: "export",
			}),
			refused,
		);
		assert.deepEqual(await mark(person, `at:${later}`, "read"), refused);
	}
}
await fenced();
await work(503);
await restart();
await fenced();
assert.deepEqual(await absorb(), running(1));
await restart();
await fenced();
await complete("8", "7", 2);
for (let i = 0; i < 100 && resumes.length === 0; i += 1) {
	await delay(50);
}
assert.deepEqual(resumes, ["account:7"]);
assert.deepEqual(resolutions, ["account:8"]);
// The next notice wakes the same task after the server commits the publication.
accepted(await mark("7", `at:${at}`, "read"));
for (let i = 0; i < 100 && !JSON.stringify(await activity("7")).includes('"blocked"'); i += 1) {
	await delay(50);
}
assert.deepEqual(resumes, ["account:7", "account:7"]);
assert.deepEqual(resolutions, ["account:8", "account:7"]);
await restart();
assert.deepEqual(await absorb(), finished);
assert.deepEqual(await inspect("8"), { ok: false, reason: "gone" });
assert.doesNotMatch(JSON.stringify(await inspect("7", "page", "18")), /USER|ANSWER/u);
const combined = await page("7");
assert.deepEqual(
	combined.map((m) => m.text),
	["USER 7", "ANSWER 7", "USER 8", "ANSWER 8"],
);
assert.deepEqual(
	combined.map((m) => m.vote),
	[undefined, "HELPFUL", undefined, "NOT_HELPFUL"],
);
assert.ok(
	combined.every((m, i) => m.conversationId === kept && m.seq > (combined[i - 1]?.seq ?? 0)),
);
assert.equal(combined[2]?.id, question.id);
assert.equal(
	z.object({ lastReadAt: z.string() }).parse(value(await inspect("7", "snapshot"))).lastReadAt,
	later,
);
accepted(await event("7", "rule", rule));
accepted(await delivery("7", "reply:8:42"));
assert.deepEqual(await delivery("7", "reply:8:43"), { ok: false, reason: "conflict" });
const changed = await work();
assert.deepEqual(changed, { ok: true, value: { recorded: true } });
assert.deepEqual(resolutions, ["account:8", "account:7", "account:7"]);
accepted(await event("7", taskId, task));
accepted(await event("7", "follow-up", message("7")));
assert.deepEqual(await event("8", "follow-up", message("8")), { ok: false, reason: "gone" });
const moved = await activity("7");
assert.equal(JSON.stringify(moved).match(/"blocked"/gu)?.length, 1);
const replies = value(
	await post("7", "inspect", "thread", {
		owner: owner("7"),
		query: { op: "timeline", section: "thread", id: question.id },
	}),
);
assert.equal(JSON.stringify(replies).match(/Why did it fail/gu)?.length, 1);
await complete("7", "9");
await complete("8", "7");
assert.deepEqual(await inspect("7"), { ok: false, reason: "gone" });
const chained = await page("9");
assert.deepEqual(
	chained.map((m) => m.id),
	combined.map((m) => m.id),
);
accepted(await mark("9", question.nativeId, "erase"));
const erased = await page("9");
assert.equal(erased[2]?.text, "");
await seed("10", at, "HELPFUL");
assert.deepEqual(await absorb("10", "9"), running(0));
assert.deepEqual(await absorb("10", "9"), running(1));
workers.holds(["USER 7"]);
await erase("9");
await restart();
await complete("10", "9");
for (const person of ["9", "10"]) {
	assert.deepEqual(await inspect(person), { ok: false, reason: "gone" });
}
await workers.forgets(["USER 7", "USER 8", "USER 10"]);

const ts = "1700000000.000001";
await seed("11", at, "HELPFUL", ts);
await seed("12", at, "NOT_HELPFUL");
const [original] = await page("11");
assert.ok(original);
await complete("11", "12");
await restart();
const retrySlack = async (text: string) => {
	const id = `slack:T1:D1:${ts}`;
	return post("12", "event", id, {
		to: owner("12"),
		cause: { source: "slack", id, at },
		event: {
			kind: "message",
			message: {
				conversation: { kind: "dm", id: "dm:T1:D1", connection: "T1", channel: "D1" },
				sender: "12",
				nativeId: ts,
				revision: ts,
				at,
				text,
				attachments: [],
			},
		},
	});
};
const priorPage = await page("12");
accepted(await retrySlack("USER 11"));
assert.deepEqual(await page("12"), priorPage);
assert.deepEqual(await retrySlack("Changed question"), { ok: false, reason: "conflict" });
const revise = async (
	person: string,
	sender: string,
	channel: string,
	revision: string,
	text?: string,
) => {
	const id = randomUUID();
	const room = `dm:T1:${channel}`;
	return post(person, "event", id, {
		to: owner(person),
		cause: { source: "slack-edit", id, at: later },
		event:
			text === undefined
				? { kind: "mark", conversation: room, message: ts, op: "erase" }
				: {
						kind: "message",
						message: {
							conversation: { kind: "dm", id: room, connection: "T1", channel },
							sender,
							nativeId: ts,
							revision,
							at: later,
							text,
							attachments: [],
						},
					},
	});
};
const edit = "1700000002.000001";
assert.deepEqual(await revise("11", "11", "D1", edit, "Stale owner"), {
	ok: false,
	reason: "gone",
});
assert.deepEqual(await revise("12", "11", "D1", edit, "Wrong sender"), {
	ok: false,
	reason: "conflict",
});
accepted(await revise("12", "12", "D2", edit, "Other channel"));
const unchanged = await page("12");
assert.equal(unchanged[2]?.text, "USER 11");
accepted(await revise("12", "12", "D1", edit, "Revised question"));
accepted(await revise("12", "12", "D1", "1700000001.000001", "Stale revision"));
const revised = await page("12");
assert.deepEqual(
	revised.map((m) => m.text),
	["USER 12", "ANSWER 12", "Revised question"],
);
assert.equal(revised[2]?.id, original.id);
assert.doesNotMatch(JSON.stringify(await inspect("12")), /dm:T1|1700000000\.000001/u);
await complete("12", "13");
accepted(await revise("13", "13", "D1", edit));
accepted(await revise("13", "13", "D1", "1700000003.000001", "Too late"));
const deleted = await page("13");
assert.deepEqual(
	deleted.map((m) => m.text),
	["USER 12", "ANSWER 12", ""],
);
