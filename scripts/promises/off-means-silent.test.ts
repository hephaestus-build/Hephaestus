/**
 * Off means silent: after an owner turned feedback off or paused the workspace, GitLab gets no comment, also when the
 * send had already begun.
 */
import { strict as assert } from "node:assert";
import { test } from "node:test";

import { readyToSend, send, stateOf } from "./one-comment.ts";
import { eventually } from "./server.ts";
import { comments, release } from "./stand-in.ts";

void test("off means silent", async () => {
	const [off, paused, running] = await Promise.all([readyToSend(), readyToSend(), readyToSend()]);
	const settings = `${off.place}/practices/review-settings`;
	await Promise.all([off, paused].map(send));

	await off.owner.change(settings, { deliveryStatus: "PAUSED" });
	await paused.owner.json("PATCH", `${paused.place}/status`, { status: "SUSPENDED" });
	await Promise.all([release(off.project), release(paused.project)]);

	const ended = await eventually("the end of the send that is off", async () => {
		const now = await stateOf(off);
		return now === "READY" ? undefined : now;
	});
	assert.equal(ended, "WITHHELD");
	await off.owner.change(settings, { deliveryStatus: "ACTIVE" });

	// Its send starts last. When its comment arrives, the others have had their time, also the feedback that is on again.
	await running.owner.json("POST", `${running.feedback}/retry`);
	await eventually("the comment that nobody stopped", async () => {
		const { length } = await comments(running.project);
		return length === 0 ? undefined : length;
	});
	assert.deepEqual(await comments(off.project), []);
	assert.deepEqual(await comments(paused.project), []);
	assert.equal(await stateOf(off), "WITHHELD", "the old comment is to be sent again");
});
