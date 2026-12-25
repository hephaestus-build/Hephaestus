/**
 * A deleted workspace is gone: none of its texts is left, also not in what the server holds about a person. Only an
 * instance admin still reads that the workspace was there. What belongs to a person and not to the workspace stays, and
 * so does another workspace. GitLab no longer has the webhook that the server registered there.
 */
import { strict as assert } from "node:assert";
import { test } from "node:test";

import { connectWebhook } from "./gitlab-events.ts";
import { exportOf, recordsOf } from "./own-data.ts";
import { found, reviewedWorkspace } from "./reviewed-workspace.ts";
import { readEverything } from "./routes.ts";
import { eventually, type Person } from "./server.ts";
import { webhookOf } from "./stand-in.ts";
import { stored } from "./state.ts";

void test("a deleted workspace is gone", async () => {
	const [closed, other] = await Promise.all([reviewedWorkspace(), reviewedWorkspace()]);
	const { developer, owner, instanceAdmin } = closed.people;
	const { goal, ...ofTheWorkspace } = closed.secrets;
	const texts = { ...ofTheWorkspace, onWork: closed.onWork };

	const kept = { ...other.secrets, onWork: other.onWork };
	const before = await stored(kept);
	assert.deepEqual(new Set(before.map((entry) => entry.split(":")[0])), new Set(Object.keys(kept)));

	// Each group at GitLab gets a webhook.
	await Promise.all(
		[closed, other].map(async ({ workspace, people }) => connectWebhook(workspace, people.owner)),
	);

	// The new webhook starts a sync, and the server deletes no workspace while one runs: 409. After a 202, the deletion has
	// started and not ended. The server goes on with it by itself, and also when the owner asks again.
	await eventually("the deletion of the workspace", async () => {
		const { status, text } = await owner.request("DELETE", closed.place);
		assert.ok([202, 204, 409].includes(status), `the deletion answered ${status}: ${text}`);
		return status === 204 ? true : undefined;
	});

	await eventually("the removal of the webhook at GitLab", async () =>
		(await webhookOf(closed.workspace.project)) === undefined ? true : undefined,
	);
	assert.ok(await webhookOf(other.workspace.project), "the other workspace lost its webhook");

	const seenBy = async (who: string, reader: Person) => {
		const { answers } = await readEverything(reader, closed.ids, closed.more);
		const inIt = answers.filter(
			({ status, route }) => status === 200 && route.startsWith("/workspaces/{workspaceSlug}"),
		);
		// An instance admin still reads that the workspace was there and is deleted.
		assert.deepEqual(
			inIt.map(({ route }) => route),
			reader === instanceAdmin ? ["/workspaces/{workspaceSlug}"] : [],
			`the ${who} still gets in`,
		);
		assert.deepEqual(
			answers.flatMap(({ route, text }) => found(texts, text).map((name) => `${route}: ${name}`)),
			[],
			`the ${who} still finds something`,
		);
	};
	await Promise.all(
		Object.entries({ developer, owner, instanceAdmin }).map(async ([who, reader]) =>
			seenBy(who, reader),
		),
	);
	assert.deepEqual(await stored(texts), [], "a table still has something");
	const records = await recordsOf(developer, instanceAdmin);
	const all = `${await exportOf(developer)}\n${records.text}`;
	assert.deepEqual(found({ ...texts, goal }, all), ["goal"]);

	const after = new Set(await stored(kept));
	assert.deepEqual(
		before.filter((entry) => !after.has(entry)),
		[],
		"the other workspace lost something",
	);
	await other.people.developer.json("GET", other.place);
});
