import assert from "node:assert/strict";
import { test } from "node:test";

import { borderProblems } from "./check-module-borders.ts";

const map =
	"# modules\nPractices\topen\nReviews\topen\nMentor\topen\n\nreviews\tReviews\nmentor\tMentor\n";
const list = "# debt: shrink-only\nMentor Told x2\nMentor Gone x1\n";
const problems = (source: string, now = map, base = map) =>
	borderProblems(
		{ map: now, lists: new Map([["reviews.txt", source]]) },
		{ map: base, lists: new Map([["reviews.txt", list]]) },
	);

void test("a list can lose lines and uses, and follow a rename", () => {
	assert.deepEqual(problems(list), []);
	assert.deepEqual(problems("Mentor Told x1"), []);
	assert.deepEqual(problems("Mentor Said x2\nMentor Gone x1"), []);
});

void test("the uses of one module by another cannot grow", () => {
	assert.match(
		problems("Mentor Told x4").join(","),
		/reviews\.txt: the uses of Mentor grew from 3 to 4/u,
	);
	assert.match(problems(`${list}Mentor New x1`).join(","), /from 3 to 4/u);
	assert.match(problems("Practices Practice x1").join(","), /Practices grew from 0 to 1/u);
});

void test("only the change that closes a module lists the uses of it", () => {
	const closed = map.replace("Practices\topen", "Practices\tclosed");
	const uses = `${list}Practices Practice x7`;
	assert.deepEqual(problems(uses, closed), []);
	const writes = "Practices practice writes x1";
	assert.match(
		borderProblems(
			{
				map: closed,
				lists: new Map([
					["reviews.txt", `${writes}\nPractices practice reads x1\nPractices review writes x1`],
				]),
			},
			{ map, lists: new Map([["reviews.txt", writes]]) },
		).join(","),
		/^reviews\.txt: the uses of Practices \(writes\) grew from 1 to 2[^,]*,[^,]*$/u,
	);
	assert.match(problems(uses, closed, closed).join(","), /Practices grew from 0 to 7/u);
	assert.match(problems(`${uses}\nMentor New x1`, closed).join(","), /Mentor grew from 3 to 4/u);
	assert.match(problems(list, map, closed).join(","), /Practices is closed and cannot open again/u);
});

void test("a line that gives code to another module shows the uses that were inside one", () => {
	const uses = `${list}Mentor Moved x3`;
	assert.deepEqual(problems(uses, `${map}reviews.told\tMentor\n`), []);
	assert.equal(problems(uses, map.replace("# modules", "# other words")).length, 1);
	const own = `${map}reviews.told\tMentor\n`;
	assert.equal(problems(uses, own, own).length, 1);
});

void test("a changed line hides no growth between modules that received no code", () => {
	const uses = `${list}Mentor New x1`;
	assert.equal(problems(uses, `${map}reviews.told\tReviews\n`).length, 1);
	assert.equal(problems(uses, `${map}mentor.told\tPractices\n`).length, 1);
	assert.equal(problems(uses, map, `${map}reviews.told\tMentor\n`).length, 1);
	assert.equal(problems(uses, map, `${map}mentor.told\tReviews\n`).length, 1);
});

void test("only the change that first counts the uses of tables lists them", () => {
	const withTables = (source: string, before: string) =>
		borderProblems(
			{ map, lists: new Map([["reviews.txt", source]]) },
			{
				map,
				lists: new Map([
					["reviews.txt", list],
					["practices.txt", before],
				]),
			},
		);
	const uses = `${list}Mentor feedback writes x1`;
	assert.deepEqual(withTables(uses, ""), []);
	assert.match(withTables(`${uses}\nMentor New x1`, "").join(","), /Mentor grew from 3 to 4/u);
	assert.match(
		withTables(uses, "Reviews observation reads x1").join(","),
		/Mentor \(writes\) grew from 0 to 1/u,
	);
});
