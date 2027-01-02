import assert from "node:assert/strict";
import { globSync, readFileSync } from "node:fs";
import path from "node:path";
import { test } from "node:test";
import { parse } from "yaml";
import { asArray, asRecord, asString, asStringArray } from "./lib/json.ts";

const root = new URL("../server/application/src/main/resources/learning/", import.meta.url);
const read = (file: string) => readFileSync(new URL(file, root), "utf8");

/** A link goes only towards the left, and never between two of the last column. */
const order = [
	["competency"],
	["learning-outcome"],
	["activity"],
	["practice"],
	["guide", "example", "case"],
];
const place = (type: string) => order.findIndex((types) => types.includes(type));

const catalog = asRecord(parse(read("catalog.yaml")), "catalog");
const types = new Map<string, string>();
const texts = new Map<string, string>();
const helpedBy = new Map<string, readonly string[]>();

for (const value of asArray(catalog.outcomes, "outcomes")) {
	const outcome = asRecord(value, "outcome");
	const key = asString(outcome.key, "key");
	assert.ok(!types.has(key), `${key} stands there twice`);
	types.set(key, asString(outcome.type, key));
	texts.set(key, `${asString(outcome.name, key)}\n${asString(outcome.summary, key)}`);
	helpedBy.set(key, asStringArray(outcome["helped-by"], key));
}
for (const file of globSync("{activities,resources}/*/*.md", { cwd: root })) {
	const key = path.basename(path.dirname(file));
	assert.ok(!types.has(key), `${key} stands there twice`);
	types.set(key, path.basename(file, ".md"));
	texts.set(key, read(file));
}
for (const [key, helpers] of Object.entries(asRecord(catalog["helped-by"], "helped-by"))) {
	assert.ok(!helpedBy.has(key), `${key} has its helpers beside its name`);
	helpedBy.set(key, asStringArray(helpers, key));
}
const keys = (type: string) => [...types].filter(([, of]) => of === type).map(([key]) => key);
const helpersOf = (key: string, type: string) =>
	(helpedBy.get(key) ?? []).filter((helper) => types.get(helper) === type);
const head = (key: string) =>
	asRecord(
		parse(/^---\n(?<head>[\s\S]*?)\n---\n/u.exec(texts.get(key) ?? "")?.groups?.head ?? ""),
		key,
	);

await test("every link of the shipped set leads to an entry, and only in the allowed direction", () => {
	for (const [key, helpers] of helpedBy) {
		const to = place(types.get(key) ?? "");
		assert.ok(to >= 0, `${key} is no entry`);
		assert.equal(new Set(helpers).size, helpers.length, `${key} names a helper twice`);
		for (const helper of helpers) {
			assert.ok(place(types.get(helper) ?? "") > to, `${helper} cannot help with ${key}`);
		}
	}
});

await test("every entry helps with something, and every practice offers something to try", () => {
	const helping = new Set([...helpedBy.values()].flat());
	for (const [key, type] of types) {
		assert.ok(type === "competency" || helping.has(key), `${key} helps with nothing`);
	}
	const tried = new Set([
		...keys("activity").flatMap((key) => helpersOf(key, "practice")),
		// Its learning outcome offers the activities: a link to the background is one step of each of them.
		"issue-points-to-relevant-context",
	]);
	assert.deepEqual(
		keys("practice").filter((key) => !tried.has(key)),
		[],
	);
});

await test("a competency has two to five learning outcomes, and each of them something to try", () => {
	for (const key of keys("competency")) {
		const count = helpersOf(key, "learning-outcome").length;
		assert.ok(count >= 2 && count <= 5, `${key} has ${count} learning outcomes`);
	}
	for (const key of keys("learning-outcome")) {
		assert.ok(helpersOf(key, "activity").length > 0, `${key} has no activity`);
	}
});

await test("the name of a learning outcome reads on after “I can” and does not grade", () => {
	for (const key of keys("learning-outcome")) {
		const [name = ""] = (texts.get(key) ?? "").split("\n");
		assert.doesNotMatch(
			name,
			/\b(?:I|you|your|my|good|well|better|best|properly|correctly)\b/iu,
			key,
		);
	}
});

await test("an activity fits between two tasks and says how you notice that it worked", () => {
	for (const key of keys("activity")) {
		const { minutes, "done-when": doneWhen } = head(key);
		assert.ok(
			typeof minutes === "number" && minutes >= 5 && minutes <= 30,
			`${key}: ${String(minutes)} minutes`,
		);
		assert.ok(asString(doneWhen, key).length <= 300, key);
	}
});

await test("a resource has a page or a web address, and not both", () => {
	for (const type of ["practice", "guide", "example", "case"]) {
		for (const key of keys(type)) {
			const address = head(key)["web-address"];
			const page = (texts.get(key) ?? "").replace(/^---\n[\s\S]*?\n---\n/u, "").trim();
			assert.equal(page === "", address !== undefined, key);
			assert.ok(
				address === undefined ||
					(type !== "practice" && URL.parse(asString(address, key))?.protocol === "https:"),
				key,
			);
		}
	}
});

await test("the shipped texts keep the product voice where Vale does not look", () => {
	for (const [key, text] of texts) {
		const prose = text.replaceAll(/```[\s\S]*?```|`[^`]*`|\]\([^)]*\)/gu, "");
		assert.doesNotMatch(prose, /\w'\w/u, `${key}: a straight apostrophe`);
		assert.doesNotMatch(prose, /—/u, `${key}: an em dash`);
	}
});
