import assert from "node:assert/strict";
import { test } from "node:test";
import { asArray, asRecord } from "./lib/json.ts";
import { practiceIndex } from "./lib/practice-folders.ts";
import { shippedPractices } from "./lib/shipped-practices.ts";

const catalogue = shippedPractices;
void test("the catalog advertises exactly the 13 approved scan practices", () => {
	const numbers: number[] = [];
	let number = 0;
	for (const group of catalogue.groups) {
		for (const practice of group.practices) {
			number += 1;
			if (practice.definition.scan != null) {
				const { criteria } = practice.definition;
				numbers.push(number);
				assert.match(criteria, /## On a change/u);
				assert.match(criteria, /## In a scan/u);
				assert.doesNotMatch(criteria, /single most consequential/u);
			}
		}
	}
	assert.deepEqual(numbers, [19, 20, 21, 22, 23, 24, 26, 33, 43, 44, 45, 46, 49]);
});
/**
 * The words a developer and an admin read. A rename of the review output field `reasoning` to
 * `evidenceRationale` once ran over this file as plain text and shipped "Record significant
 * decisions and the evidenceRationale" (v0.74.0 to v0.80.x); workspaces copy these words on adoption,
 * so a slip here outlives the fix. Criteria may name code, so only names carry the identifier check.
 */
await test("no shipped text carries a review output field or a name a code identifier", () => {
	const raw = JSON.stringify(catalogue);
	assert.doesNotMatch(raw, /\b(?:evidenceRationale|practiceSlug)\b/u);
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
