/**
 * Off means silent: after an owner turned shared conversations off or paused the workspace, GitLab gets no comment, also when the
 * send had already begun.
 */
import { strict as assert } from "node:assert";
import { test } from "node:test";

import { begin, readyToSend, send, stateOf } from "./one-comment.ts";
import { eventually } from "./server.ts";
import { comments, release } from "./stand-in.ts";
import { nextTryIsNow } from "./state.ts";

void test("off means silent", async () => {
	const [off, paused, running] = await Promise.all([readyToSend(), readyToSend(), readyToSend()]);
	const settings = `${off.place}/mentoring-settings`;
	await Promise.all([off, paused].map(send));

	await off.owner.json("PATCH", settings, { sharedConversations: false });
	await paused.owner.json("PATCH", `${paused.place}/status`, { status: "SUSPENDED" });
	await Promise.all([release(off.project), release(paused.project)]);

	const ended = await eventually("the end of the send that is off", async () => {
		await nextTryIsNow(off.workspace);
		const now = await stateOf(off);
		return now === "SAYING" ? undefined : now;
	});
	assert.equal(ended, "STOPPED");
	await off.owner.json("PATCH", settings, { sharedConversations: true });

	// Its send starts last. When its comment arrives, the others have had their time, also the comment of the workspace that is on again.
	await begin(running);
	await eventually("the comment that nobody stopped", async () => {
		const { length } = await comments(running.project);
		return length === 0 ? undefined : length;
	});
	assert.deepEqual(await comments(off.project), []);
	assert.deepEqual(await comments(paused.project), []);
	assert.equal(await stateOf(off), "STOPPED", "the old comment is to be sent again");
});
