/**
 * Silent Mode and a restore stop everything: while one of them holds the instance, no comment, no email and no Slack
 * message leaves it. Both are one for all workspaces, so these tests run alone, after all others.
 */
import { strict as assert } from "node:assert";
import { randomUUID } from "node:crypto";
import { test } from "node:test";
// oxlint-disable-next-line no-restricted-imports -- The test shows that nothing leaves while time passes.
import { setTimeout as sleep } from "node:timers/promises";

import { asArray, asRecord } from "../../lib/json.ts";
import { questions, type Ready, readyToSend, send, stateOf } from "../one-comment.ts";
import { eventually, Person } from "../server.ts";
import { connectSlack } from "../slack-workspace.ts";
import { addComment, comments, emails, hold, release, slackMessages } from "../stand-in.ts";
import {
	backUp,
	neverRestored,
	nextTryIsNow,
	postedEarlier,
	restoredLongAgo,
	sendsOf,
	waitIsOver,
} from "../state.ts";

const silentMode = async (admin: Person, engaged: boolean) =>
	admin.change("/admin/settings/silent-mode", { engaged });

const commentOn = async ({ project }: Ready) =>
	eventually(`the comment on ${project}`, async () => {
		const [comment] = await comments(project);
		return comment;
	});

const testEmail = async (admin: Person, to: string) =>
	admin.request("POST", "/admin/email/test", { to });

void test("Silent Mode stops everything", async () => {
	const admin = await Person.signIn("silence", { instanceAdmin: true });
	const [posted, begun] = await Promise.all([readyToSend(), readyToSend()]);
	const slack = await connectSlack(posted.owner, posted.place);
	const address = `${randomUUID()}@example.invalid`;
	// An earlier release posted this one. Only such a comment can its developer ask to remove.
	const comment = `${posted.text}\n\n<!-- hephaestus-diff-note-ck=${randomUUID()} -->`;
	await postedEarlier(posted.earlier, await addComment(posted.project, comment));
	await send(begun);
	try {
		await silentMode(admin, true);
		await release(begun.project);
		await posted.developer.json("PUT", posted.response, {
			resolution: "DISAGREE",
			removeComment: true,
		});
		await slack.write("Is anybody there?");
		const { text } = await testEmail(admin, address);
		assert.match(text, /"SILENT_MODE"/u);

		await eventually("the end of the comment that had begun", async () => {
			await nextTryIsNow(begun.workspace);
			return (await stateOf(begun)) === "STOPPED" ? true : undefined;
		});
		await eventually("the end of the answer in Slack", async () => {
			const [answer] = await sendsOf(posted.workspace, "SLACK_NOTICE");
			return answer?.state === "CANCELLED" ? true : undefined;
		});
		await eventually("a try to remove the comment", async () => {
			const [removal] = await sendsOf(posted.workspace, "WORK_COMMENT RETRACT");
			return removal?.tried === true ? true : undefined;
		});
		assert.deepEqual(await comments(begun.project), []);
		assert.deepEqual(await comments(posted.project), [comment]);
		assert.deepEqual(await slackMessages(slack.channel), []);
		assert.deepEqual(await emails(address), []);
	} finally {
		await Promise.all([silentMode(admin, false), release(begun.project)]);
	}

	// The comment that the developer asked to remove goes now. Nothing else of before comes later.
	await waitIsOver(posted.workspace);
	await eventually("the removal of the comment", async () => {
		const { length } = await comments(posted.project);
		return length === 0 ? true : undefined;
	});
	await slack.write("And now?");
	await eventually("an answer in Slack", async () => {
		const [answer] = await slackMessages(slack.channel);
		return answer;
	});
	const { text } = await testEmail(admin, address);
	assert.match(text, /"SENT"/u);
	const answers = await slackMessages(slack.channel);
	assert.equal(answers.length, 1);
	const arrived = await emails(address);
	assert.equal(arrived.length, 1);
	assert.deepEqual(await comments(begun.project), []);
	assert.equal(await stateOf(begun), "STOPPED");
});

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
		await eventually("the answer after confirmation", async () => {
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
