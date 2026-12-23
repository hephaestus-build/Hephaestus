/**
 * A deleted workspace is gone: nobody finds anything of it any more, also not in what the server holds about a person.
 * What belongs to a person and not to the workspace stays, and so does another workspace.
 */
import { strict as assert } from "node:assert";
import { test } from "node:test";

import { exportOf, recordsOf } from "./own-data.ts";
import { found, reviewedWorkspace } from "./reviewed-workspace.ts";
import { readEverything } from "./routes.ts";
import type { Person } from "./server.ts";
import { stored } from "./state.ts";

void test("a deleted workspace is gone", async () => {
	const [closed, other] = await Promise.all([reviewedWorkspace(), reviewedWorkspace()]);
	const { developer, owner, instanceAdmin } = closed.people;
	const { goal, ...ofTheWorkspace } = closed.secrets;
	const texts = { ...ofTheWorkspace, onWork: closed.onWork };

	const kept = { ...other.secrets, onWork: other.onWork };
	const before = await stored(kept);
	assert.deepEqual(new Set(before.map((entry) => entry.split(":")[0])), new Set(Object.keys(kept)));

	await owner.json("DELETE", closed.place);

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
