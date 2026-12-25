/**
 * Off means silent: after an owner turned feedback off or paused the workspace, GitLab gets no comment, also when the
 * send had already begun.
 */
import { strict as assert } from "node:assert";
import { test } from "node:test";

import { asRecord } from "../lib/json.ts";
import { reviewedWorkspace } from "./reviewed-workspace.ts";
import { eventually } from "./server.ts";
import { comments, hold, received, release } from "./stand-in.ts";

/** A workspace that is connected and has one comment to send. */
const ready = async () => {
	const { people, workspace, place, keys, review } = await reviewedWorkspace();
	const { owner } = people;
	const { project } = workspace;
	await owner.json("PUT", `${place}/connections/${workspace.connectionId}/token`, {
		token: keys.token,
	});
	return {
		owner,
		place,
		project,
		feedback: `${place}/practices/reviews/feedback/${review.onWorkId}`,
	};
};

/** What the server has asked GitLab about the project. */
const questions = async (project: string) => {
	const all = await received();
	return all.filter(({ path, body }) => `${decodeURIComponent(path)} ${body}`.includes(project));
};

/** Begins to send the comment: the server then waits for the answer to its first question to GitLab. */
const send = async ({ owner, project, feedback }: Awaited<ReturnType<typeof ready>>) => {
	const { length: before } = await questions(project);
	await hold(project);
	await owner.json("POST", `${feedback}/retry`);
	await eventually("the first question about the merge request", async () => {
		const { length } = await questions(project);
		return length > before ? true : undefined;
	});
};

void test("off means silent", async () => {
	const [off, paused, running] = await Promise.all([ready(), ready(), ready()]);
	const settings = `${off.place}/practices/review-settings`;
	await Promise.all([off, paused].map(send));

	await off.owner.change(settings, { deliveryStatus: "PAUSED" });
	await paused.owner.json("PATCH", `${paused.place}/status`, { status: "SUSPENDED" });
	await Promise.all([release(off.project), release(paused.project)]);

	const state = async () => asRecord(await off.owner.json("GET", off.feedback), "feedback").state;
	const ended = await eventually("the end of the send that is off", async () => {
		const now = await state();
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
	assert.equal(await state(), "WITHHELD", "the old comment is to be sent again");
});
