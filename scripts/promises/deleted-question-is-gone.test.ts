/** A deleted question is gone: no answer to the person has it, no table and not their export. */
import { strict as assert } from "node:assert";
import { test } from "node:test";

import { exportOf, nothingStored } from "./own-data.ts";
import { found, reviewedWorkspace } from "./reviewed-workspace.ts";
import { readEverything } from "./routes.ts";
import { stored } from "./state.ts";

void test("a deleted question is gone", async () => {
	const { people, place, secrets, ids, more } = await reviewedWorkspace();
	// Only this person had it, and a search of the answers to them finds it: private-stays-private.test.ts.
	const { developer } = people;
	const { question, ...others } = secrets;
	assert.notDeepEqual(await stored({ question }), []);

	await developer.json("DELETE", `${place}/conversation/entries/${ids.entryId}`);

	await nothingStored({ question });
	const { answers } = await readEverything(developer, ids, more);
	assert.deepEqual(found(secrets, answers.map(({ text }) => text).join("\n")), Object.keys(others));
	assert.deepEqual(found({ question, goal: others.goal }, await exportOf(developer)), ["goal"]);
});
