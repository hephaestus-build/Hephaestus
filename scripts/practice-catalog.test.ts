import assert from "node:assert/strict";
import { globSync, readFileSync } from "node:fs";
import { test } from "node:test";
import { asArray, asRecord } from "./lib/json.ts";
import { practiceIndex, practiceText } from "./lib/practice-folders.ts";
import { shippedPractices } from "./lib/shipped-practices.ts";

const catalogue = shippedPractices;

/**
 * The words a developer and an admin read. A rename of the review output field `reasoning` to
 * `evidenceRationale` once ran over the catalog as plain text and shipped "Record significant
 * decisions and the evidenceRationale" (v0.74.0 to v0.80.x); workspaces copy these words on adoption,
 * so a slip here outlives the fix. Criteria may name code, so only names carry the identifier check.
 *
 * No reader writes a `context/` directory, so a text that names one sends the review to a file that is not there.
 */
await test("no shipped text carries a review output field or a context/ path, or a name a code identifier", () => {
	const practices = new URL("../server/application/src/main/resources/practices/", import.meta.url);
	const files = ["catalog.yaml", ...globSync("*/*/practice.md", { cwd: practices })];
	assert.ok(files.length > 1);
	for (const file of files) {
		const text = readFileSync(new URL(file, practices), "utf8");
		assert.doesNotMatch(text, /\b(?:evidenceRationale|practiceSlug)\b/u, file);
		assert.doesNotMatch(text, /\bcontext\//u, file);
	}
	const camelCase = /\b[a-z]{2,}[A-Z][a-z]+/u;
	for (const groupValue of asArray(catalogue.groups, "groups")) {
		const group = asRecord(groupValue, "group");
		assert.doesNotMatch(String(group.name), camelCase, `group ${String(group.slug)}`);
		for (const practiceValue of asArray(group.practices, "practices")) {
			const practice = asRecord(practiceValue, "practice");
			assert.doesNotMatch(
				String(asRecord(practice.definition, "definition").name),
				camelCase,
				`name of ${String(practice.slug)}`,
			);
		}
	}
});

for (const [name, text] of [
	["the catalog", "version: 2.1.0\ngroups: []\nretiredIdentites: []\n"],
	["a group", "version: 2.1.0\ngroups: [{ slug: a, name: A, colour: sky, practices: [] }]\n"],
	[
		"an identity",
		"version: 2.1.0\ngroups: [{ slug: a, name: A, practices: [{ slug: b, identity: { clases: [] } }] }]\n",
	],
] as const) {
	void test(`a mistyped key of ${name} is refused`, () => {
		assert.throws(() => practiceIndex(text), /unrecognized_keys/u);
	});
}

const practiceWith = (reads: string) => `---
format: hephaestus.practice/1
group: design
kind: scm.pull_request
name: Explain why
reviewOn: { events: [] }
reviewedBy: { by: HEPHAESTUS }
reads:
  ${reads}
  sources: []
---
Give a reason.
`;

void test("a contract in reads tells the author how to fix the file", () => {
	assert.throws(
		() => practiceText("design", "why", practiceWith("contract: 3.0.0")),
		/Remove the contract line from reads\./u,
	);
});

void test("reads accepts file extensions and refuses one without its dot", () => {
	assert.doesNotThrow(() => practiceText("design", "why", practiceWith('extensions: [".ts"]')));
	assert.throws(() => practiceText("design", "why", practiceWith('extensions: ["ts"]')));
});
