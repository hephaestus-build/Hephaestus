import { strict as assert } from "node:assert";
import { randomUUID } from "node:crypto";
import { test } from "node:test";
// oxlint-disable-next-line no-restricted-imports -- The test shows that nothing leaves while time passes.
import { setTimeout as sleep } from "node:timers/promises";

import { asArray, asRecord } from "../../lib/json.ts";
import { questions, type Ready, readyToSend, send, stateOf } from "../one-comment.ts";
import { eventually, Person } from "../server.ts";
import { connectSlack } from "../slack-workspace.ts";
import { comments, emails, hold, release, slackMessages } from "../stand-in.ts";
import { backUp, neverRestored, restoredLongAgo, sendsOf, waitIsOver } from "../state.ts";

const commentOn = async ({ project }: Ready) =>
	eventually(`the comment on ${project}`, async () => {
		const [comment] = await comments(project);
		return comment;
	});

const testEmail = async (admin: Person, to: string) =>
	admin.request("POST", "/admin/email/test", { to });

void test("after a restore, no comment is there twice and nothing leaves before confirmation", async () => {
	const admin = await Person.signIn("restore", { instanceAdmin: true });
	const ready = await readyToSend();
	const slack = await connectSlack(ready.owner, ready.place);
	const address = `${randomUUID()}@example.invalid`;
	await send(ready);
	const restore = await backUp(ready.workspace);
	await release(ready.project);
	const comment = await commentOn(ready);
	await eventually("the end of the send", async () =>
		(await stateOf(ready)) === "SAID" ? true : undefined,
	);
	try {
		await restoredLongAgo();
		// The database of before the comment: the server believes that it still has to send it.
		await restore();
		assert.equal(await stateOf(ready), "SAYING");
		await hold(ready.project);
		const { heldSince, liftedAt } = asRecord(
			await admin.json("GET", "/admin/restore-barrier"),
			"the hold",
		);
		const raised = asRecord(
			await admin.json("POST", "/admin/restore-barrier/hold", { heldSince, liftedAt }),
			"the new hold",
		);
		const { length: before } = await questions(ready.project);
		await waitIsOver(ready.workspace);
		await slack.write("Is anybody there?");

		await eventually("the check of the comment at GitLab", async () => {
			const { length } = await questions(ready.project);
			return length > before ? true : undefined;
		});
		await eventually("the answer that waits", async () => {
			const [answer] = await sendsOf(ready.workspace, "SLACK_NOTICE");
			return answer;
		});
		const { status } = await testEmail(admin, address);
		assert.equal(status, 503);
		// The server looks every second for a message to send.
		await sleep(2000);
		assert.deepEqual(await sendsOf(ready.workspace, "SLACK_NOTICE"), [
			{ state: "ADMITTED", tried: false },
		]);
		assert.deepEqual(await slackMessages(slack.channel), []);
		assert.deepEqual(await emails(address), []);

		await release(ready.project);
		await eventually("the end of all restore checks", async () => {
			const report = asRecord(await admin.json("GET", "/admin/restore-barrier"), "the hold");
			assert.equal(report.state, "UP");
			assert.equal(report.heldSince, raised.heldSince);
			const pending = asArray(report.counts, "the checks").some(
				(count) => asRecord(count, "the outcome").outcome === "PENDING",
			);
			return pending ? undefined : true;
		});
		assert.deepEqual(await slackMessages(slack.channel), []);
		await admin.json("POST", "/admin/restore-barrier/confirm", { heldSince: raised.heldSince });
		await eventually("the cancellation of the old notice", async () => {
			const [notice] = await sendsOf(ready.workspace, "SLACK_NOTICE");
			return notice?.state === "CANCELLED" ? true : undefined;
		});
		assert.deepEqual(await slackMessages(slack.channel), []);
		await slack.write("Can I ask again?");
		await eventually("the answer to a new question after confirmation", async () => {
			const [answer] = await slackMessages(slack.channel);
			return answer;
		});
		await eventually("the end of the send after the check", async () =>
			(await stateOf(ready)) === "SAID" ? true : undefined,
		);
		assert.deepEqual(await comments(ready.project), [comment]);
	} finally {
		await Promise.all([neverRestored(), release(ready.project)]);
	}
});
