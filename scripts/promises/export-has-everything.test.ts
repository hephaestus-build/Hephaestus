/**
 * The export has everything: a question, a goal, a private board and a report of a person, the results of their reviews
 * and the feedback are in the export that they make or in the records that an instance admin sends them. Neither has a word of anybody
 * else, and the admin sees none of it.
 */
import { strict as assert } from "node:assert";
import { randomUUID } from "node:crypto";
import { test } from "node:test";

import { exportOf, recordsOf } from "./own-data.ts";
import {
	boardTexts,
	found,
	privateReviews,
	reviewedBoard,
	reviewedWorkspace,
} from "./reviewed-workspace.ts";
import { marker } from "./server.ts";

void test("the export has everything", async () => {
	const base = await reviewedWorkspace();
	const { people, place, secrets, onWork, ids } = base;
	const { developer, colleague, owner, instanceAdmin } = people;
	const report = marker("report");
	await developer.json("POST", `${place}/product-feedback`, { kind: "BUG", message: report });
	const board = boardTexts();
	const editor = await developer.inTheEditor(ids.accountId);
	await reviewedBoard(place, editor, await privateReviews(base), board);
	const theirs = { goal: marker("goal"), question: marker("question") };
	await colleague.json("PUT", "/user/ai-choice", { choice: "CLOUD" });
	await colleague.json("PUT", "/user/personal-goal", { words: theirs.goal, revision: 0 });
	await colleague.json("POST", `${place}/conversation/turns`, {
		requestId: randomUUID(),
		text: theirs.question,
	});
	const own = { ...secrets, onWork, report, ...board };
	const others = { ...theirs, colleague: colleague.name, owner: owner.name };

	const made = await exportOf(developer);
	assert.deepEqual(found(own, made), [
		"question",
		"goal",
		"practicePage",
		"conversation",
		"board",
		"boardResult",
	]);

	const records = await recordsOf(developer, instanceAdmin);
	assert.deepEqual(found(own, records.seen), []);

	const everything = `${made}\n${records.text}`;
	assert.deepEqual(found(own, everything), Object.keys(own));
	assert.deepEqual(found(others, everything), []);
});
