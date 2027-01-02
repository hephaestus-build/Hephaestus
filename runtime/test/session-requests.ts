// A comment asked for a review, and none started. The shared session decides by a fixed rule. It asks no model, also not
// when none is bound, and a lost answer or a stop of the process never leads to a second decision.

import assert from "node:assert/strict";
import { setTimeout as delay } from "node:timers/promises";

import { accepted, World } from "./session-world.ts";

const work = "shared:pr1" as const;
async function open() {
	const world = new World({
		workspace: "17",
		members: ["7"],
		admins: [],
		places: { repo: { readers: ["7"] } },
		items: { pr1: { place: "repo", readers: ["7"], people: ["7"], revision: "A" } },
		history: {},
	});
	await world.open();
	return world;
}
async function wake(world: World, key: string) {
	const at = new Date().toISOString();
	await accepted(
		world.post(work, "event", key, {
			to: work,
			at,
			cause: { source: "event", id: key, root: key, at },
			body: { kind: "wake", cause: key, effect: "WAKE" },
		}),
	);
}
const calls = (world: World, op: string) => world.calls.filter((one) => one.op === op);

for (const when of ["inbox", "ended"]) {
	await using world = await open();
	world.script = () => ({ name: "end", arguments: { reason: "Read the message" } });
	const arrive = async () => {
		world.db.reply("pr1", "question", "arrived-late");
		world.db.takeWakes();
		await wake(world, "second");
	};
	if (when === "inbox") {
		world.afterInbox = arrive;
	} else {
		world.during.set("ended", arrive);
	}
	await wake(world, "first");
	await world.settled(`a wake during ${when}`, work);
	assert.equal(calls(world, "inbox").length, 2);
	assert.equal(world.prompts.length, 1);
	assert.match(world.prompts[0]?.raw ?? "", /thread:arrived-late/u);
}
console.log("ok an empty inbox does not consume a later wake");

{
	await using world = await open();
	world.refuses.add("model");
	world.requests.push(
		{ id: "asked:GITHUB:1", offered: true },
		{ id: "asked:GITHUB:2", offered: false },
	);
	await wake(world, "first");
	await world.settled("one answer and one decision for no answer", work);
	assert.deepEqual(
		world.requests.map((one) => one.decided),
		[true, false],
	);
	assert.equal(calls(world, "answer").length, 2);
	await wake(world, "second");
	await world.settled("a second wake", work);
	assert.equal(calls(world, "answer").length, 2, "what is decided is not decided again");
	assert.equal(world.asked, 0, "no model was asked");
}
console.log("ok one permitted answer, no answer, and no model");

for (const when of ["before", "after"] as const) {
	await using world = await open();
	world.requests.push({ id: "asked:GITHUB:1", offered: true });
	world.dieOn("answer", when);
	await wake(world, "first");
	await world.settled(`a stop ${when} Java has the decision`, work);
	assert.deepEqual(
		world.requests.map((one) => one.decided),
		[true],
	);
	assert.equal(calls(world, "answer").length, when === "before" ? 2 : 1);
	assert.equal(world.asked, 0);
}
console.log("ok a stop of the process");

{
	await using world = await open();
	world.requests.push({ id: "asked:GITHUB:1", offered: true });
	world.lose("answer");
	await wake(world, "first");
	await world.settled("a lost answer", work);
	assert.equal(calls(world, "answer").length, 1, "Java has the decision, so it is not sent again");
	assert.equal(world.asked, 0);
}
console.log("ok a lost answer");

{
	await using world = await open();
	world.requests.push({ id: "asked:GITHUB:1", offered: true });
	world.otherNews = true;
	await wake(world, "first");
	await world.until("the decision", () => world.requests[0]?.decided === true);
	await world.until("the session reads the other news", () => calls(world, "inbox").length > 0);
}
console.log("ok other news still reaches the session");

{
	await using world = await open();
	world.requests.push({ id: "asked:GITHUB:1", offered: true });
	world.db.reply("pr1", "question", "t9");
	await wake(world, "first");
	await world.until("the decision", () => world.requests[0]?.decided === true);
	await world.until("a turn reads the message of the same wake", () =>
		world.prompts.some((one) => one.raw.includes("thread:t9")),
	);
}
console.log("ok a message in the same wake still reaches the session");

for (const otherNews of [false, true]) {
	await using world = await open();
	// Practice review is off, so Java refuses everything but the decision.
	for (const op of ["model", "inbox", "look", "offers"]) {
		world.refuses.add(op);
	}
	world.requests.push({ id: "asked:GITHUB:1", offered: true });
	world.otherNews = otherNews;
	await wake(world, "first");
	await world.until("the decision", () => world.requests[0]?.decided === true);
	await delay(1000);
	const before = calls(world, "model").length;
	await delay(7000);
	assert.equal(calls(world, "model").length, before, "a refusal is not asked again every 5 s");
	assert.equal(calls(world, "answer").length, 1);
}
console.log(
	"ok a workspace with practice review off gets the answer, and nothing asks again and again",
);

{
	await using world = await open();
	world.otherNews = true;
	// A second request arrives while Java reads the inbox.
	world.during.set("inbox", async () => {
		world.requests.push({ id: "asked:GITHUB:1", offered: true });
		world.lose("asked");
		await wake(world, "second");
	});
	await wake(world, "first");
	await world.until("the decision", () => world.requests[0]?.decided === true, 20);
	assert.equal(calls(world, "answer").length, 1);
}
console.log("ok a request that arrives while a turn starts");

{
	await using world = await open();
	const at = new Date().toISOString();
	const id = crypto.randomUUID();
	await accepted(
		world.post(work, "event", id, {
			to: work,
			at,
			cause: { source: "event", id, root: "closed", at },
			body: {
				kind: "wake",
				cause: "closed",
				effect: "TURN",
				item: "pr1",
				seen: 1,
				version: "head",
				findings: [],
			},
		}),
	);
}

{
	await using world = await open();
	const at = new Date().toISOString();
	const key = crypto.randomUUID();
	const body = {
		kind: "wake",
		cause: "review:11",
		effect: "TURN",
		item: "pr1",
		seen: 3,
		version: "head",
		message: "review:11",
		messagePartType: "comment",
		messagePartKey: "review:11",
		messageVersion: "comment-v3",
		parent: "review:9",
		thread: "9",
		findings: [{ check: "a", finding: "b", version: "1" }],
	};
	const send = async (changes: object = {}, id: string = key) =>
		world.post(work, "event", id, {
			to: work,
			at,
			cause: { source: "event", id: key, root: body.cause, at },
			body: { ...body, ...changes },
		});
	for (const changes of [
		{ cause: "other" },
		{ effect: "UNKNOWN" },
		{ effect: "WAKE" },
		{ item: "pr2" },
		{ item: undefined },
		{ seen: undefined },
		{ seen: 0 },
		{ findings: undefined },
		{ version: "a".repeat(513) },
		{ findings: [{}] },
	]) {
		assert.deepEqual(await send(changes), { ok: false, reason: "invalid" });
	}
	assert.deepEqual(await send({}, "other"), { ok: false, reason: "invalid" });
	const acceptedEvent = await send();
	assert.ok(acceptedEvent.ok);
	assert.deepEqual(await send(), acceptedEvent);
	assert.deepEqual(await send({ effect: "NOTE" }), { ok: false, reason: "conflict" });
	assert.deepEqual(await send({ version: "changed" }), { ok: false, reason: "conflict" });
}

{
	await using world = await open();
	world.hold = (address) => address !== work;
	world.unbound = "reserve";
	world.script = () => ({ name: "end", arguments: { reason: "Read the new revision" } });
	world.db.reviewStarted("pr1", "r1 started");
	world.db.reviewCompleted("pr1", "r1", "A", [
		{
			problem: "p1",
			people: ["7"],
			state: "open",
			text: "The retry has no limit.",
			names: ["retry"],
		},
	]);
	await world.until("the Review waits", () => calls(world, "reserve").length === 1);
	await world.settled("the model is not assigned", work);
	await world.restart();
	world.db.push("pr1", "push-2", "B");
	world.db.takeWakes();
	world.unbound = undefined;
	await accepted(
		world.post(work, "control", "resume", {
			owner: { kind: "session", address: work },
			op: "resume",
			generation: 1,
		}),
	);
	await world.until("the old Review ends", () => world.ends.length === 1);
	await world.settled("the old Review stays quiet", work);
	assert.equal(world.prompts.length, 0);
	assert.match(
		JSON.stringify(await world.inspect(work, { op: "activity", after: 0 })),
		/The work changed while Hephaestus waited/u,
	);
	await wake(world, "push-2");
	await world.settled("the newer revision is still unread", work);
	assert.equal(world.prompts.length, 1);
}
console.log("ok the work changed while the Review waited for a model");
