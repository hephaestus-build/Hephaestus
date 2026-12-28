import assert from "node:assert/strict";
import { test } from "node:test";

import { borderProblems } from "./check-module-borders.ts";

const map =
	"# modules\nPractices\topen\nReviews\topen\nMentor\topen\n\nreviews\tReviews\nmentor\tMentor\n";
const list = "# debt: shrink-only\nMentor Told\nMentor Gone\n";
const problems = (source: string, now = map, base = map) =>
	borderProblems(
		{ map: now, lists: new Map([["reviews.txt", source]]) },
		{ map: base, lists: new Map([["reviews.txt", list]]) },
	);

void test("a list can lose lines, and follow a rename", () => {
	assert.deepEqual(problems(list), []);
	assert.deepEqual(problems("Mentor Told"), []);
	assert.deepEqual(problems("Mentor Said\nMentor Gone"), []);
});

void test("the uses of one module by another cannot grow", () => {
	assert.match(problems(`${list}Mentor New`).join(","), /from 2 to 3/u);
	assert.match(problems("Practices Practice").join(","), /Practices grew from 0 to 1/u);
});

void test("only the change that closes a module lists the uses of it", () => {
	const closed = map.replace("Practices\topen", "Practices\tclosed");
	const uses = `${list}Practices Practice`;
	assert.deepEqual(problems(uses, closed), []);
	const writes = "Practices practice writes";
	assert.match(
		borderProblems(
			{
				map: closed,
				lists: new Map([
					["reviews.txt", `${writes}\nPractices practice reads\nPractices review writes`],
				]),
			},
			{ map, lists: new Map([["reviews.txt", writes]]) },
		).join(","),
		/^reviews\.txt: the uses of Practices \(writes\) grew from 1 to 2[^,]*,[^,]*$/u,
	);
	assert.match(problems(uses, closed, closed).join(","), /Practices grew from 0 to 1/u);
	assert.match(problems(`${uses}\nMentor New`, closed).join(","), /Mentor grew from 2 to 3/u);
	assert.match(problems(list, map, closed).join(","), /Practices is closed and cannot open again/u);
});

void test("a module can close its tables first, and its classes later", () => {
	const tables = map.replace("Practices\topen", "Practices\ttables-closed");
	const closed = map.replace("Practices\topen", "Practices\tclosed");
	const reads = `${list}Practices practice reads\nPractices practice database-reads`;
	const grown = `${reads}\nPractices Practice`;
	assert.deepEqual(problems(reads, tables), []);
	assert.equal(problems(grown, tables).length, 1);
	assert.match(problems(grown, tables).join(","), /Practices grew from 0 to 1/u);
	assert.equal(problems(reads, tables, tables).length, 2);
	const higher = map.replace("Mentor\topen", "Mentor\ttables-closed");
	assert.equal(problems(`${list}Mentor answer reads`, higher).length, 1);
	assert.deepEqual(problems(`${list}Practices Practice`, closed, tables), []);
	assert.equal(problems(reads, closed, tables).length, 2);
	assert.match(problems(list, map, tables).join(","), /tables-closed and cannot open again/u);
	assert.match(problems(list, tables, closed).join(","), /is closed and cannot open again/u);
});

void test("a line that gives code to another module shows the uses that were inside one", () => {
	const uses = `${list}Mentor Moved`;
	assert.deepEqual(problems(uses, `${map}reviews.told\tMentor\n`), []);
	assert.equal(problems(uses, map.replace("# modules", "# other words")).length, 1);
	const own = `${map}reviews.told\tMentor\n`;
	assert.equal(problems(uses, own, own).length, 1);
});

void test("a changed line hides no growth between modules that received no code", () => {
	const uses = `${list}Mentor New`;
	assert.equal(problems(uses, `${map}reviews.told\tReviews\n`).length, 1);
	assert.equal(problems(uses, `${map}mentor.told\tPractices\n`).length, 1);
	assert.equal(problems(uses, map, `${map}reviews.told\tMentor\n`).length, 1);
	assert.equal(problems(uses, map, `${map}mentor.told\tReviews\n`).length, 1);
});
