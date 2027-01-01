// An engine that stops waits for what its objects still have open, and cancels it after half of its
// stop time. A turn that has ended must leave nothing open, or each update waits that long.

import assert from "node:assert/strict";
import { env } from "node:process";

import { accepted, World } from "./session-world.ts";

const patience = Number(env.WORKERD_CLUSTER_STOP_TIMEOUT_MS);
assert.ok(patience > 0, "Only an engine with a cluster waits for its objects");
await using world = new World({
	workspace: "17",
	members: ["7"],
	admins: [],
	places: {},
	items: {},
	history: {},
});
world.script = ({ asked }) => ({
	name: "reply",
	arguments: { text: `You said: ${String(asked)}` },
});
await world.open();
await accepted(world.say("7", "Hello", "hello"));
await world.until("the answer", async () => {
	const answer = await world.inspect(
		world.personal("7"),
		{ op: "entries", conversation: "main", size: 10 },
		"7",
	);
	return JSON.stringify(answer).includes("You said: Hello");
});
const took = await world.leave();
assert.ok(took < patience / 2, `The stop took ${String(took)} ms`);
