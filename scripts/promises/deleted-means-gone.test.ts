/**
 * Deleted means gone: after a person deleted their account, no answer to anybody has a word of theirs or their name, and
 * their colleagues keep what is theirs.
 */
import { strict as assert } from "node:assert";
import { randomUUID } from "node:crypto";
import { test } from "node:test";

import { nothingStored } from "./own-data.ts";
import { found, reviewedWorkspace } from "./reviewed-workspace.ts";
import { readEverything } from "./routes.ts";
import { marker, type Person } from "./server.ts";
import { accountOf, stored } from "./state.ts";

void test("deleted means gone", async () => {
	const { people, place, secrets, onWork, ids, more } = await reviewedWorkspace();
	const { developer, colleague, owner, admin, instanceAdmin } = people;
	const report = marker("report");
	await developer.json("POST", `${place}/product-feedback`, { kind: "BUG", message: report });
	const kept = { goal: marker("goal"), question: marker("question") };
	await colleague.json("PUT", "/user/ai-choice", { choice: "CLOUD" });
	await colleague.json("PUT", "/user/personal-goal", { words: kept.goal, revision: 0 });
	await colleague.json("POST", `${place}/conversation/turns`, {
		requestId: randomUUID(),
		text: kept.question,
	});

	const account = await accountOf(developer);
	const gone = {
		...secrets,
		onWork,
		report,
		name: developer.name,
		account: `"accountId":"${account}"`,
	};
	const seenBy = async (who: Person) => {
		const { answers } = await readEverything(who, ids, more);
		return answers.flatMap(({ route, text }) => found(gone, text).map((name) => ({ name, route })));
	};
	const seen = await Promise.all([developer, owner, instanceAdmin].map(seenBy));
	assert.deepEqual(
		new Set(seen.flat().map(({ name }) => name)),
		new Set(Object.keys(gone)),
		"a search of the answers would not find all of it",
	);

	const words = { ...secrets, onWork, report, name: developer.name, email: developer.email };
	const tables = await stored(words);
	assert.deepEqual(
		new Set(tables.map((table) => table.split(":")[0])),
		new Set(Object.keys(words)),
		"a search of the database would not find all of it",
	);

	await developer.json("DELETE", "/user", undefined, { "x-confirm-delete": account });

	const { status } = await developer.request("GET", "/user");
	assert.equal(status, 401);
	// The erasure goes on after the answer. It has ended when no table has a word of theirs, and from then on no answer has.
	await nothingStored(words);
	const after = await Promise.all([colleague, owner, admin, instanceAdmin].map(seenBy));
	assert.deepEqual(
		after.flat().map(({ name, route }) => `${name}: ${route}`),
		[],
	);
	const { answers } = await readEverything(colleague, ids);
	assert.deepEqual(
		found(kept, answers.map(({ text }) => text).join("\n")),
		Object.keys(kept),
		"the colleague lost something",
	);
});
