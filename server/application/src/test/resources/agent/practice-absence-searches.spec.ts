/**
 * A practice whose result may say that the repository lacks something hands its session the search
 * that shows it. The program prepares a plain pattern from the declarations that the change adds.
 */
import assert from "node:assert/strict";
import { test } from "node:test";

import { CASES } from "../../../../../../docker/agents/practice-scripts/corpus-cases.ts";
import { runBundled } from "../../../../../../docker/agents/practice-scripts/run-bundled.ts";
/** Words, each with an optional word boundary, joined by |. */
const PLAIN = /^(?:\\b)?[\w$]+(?:\\b)?(?:\|(?:\\b)?[\w$]+(?:\\b)?)*$/u;
const polyglot = CASES.find((entry) => entry.name === "every-language")?.run;
// `export function total()` is a declaration of the case; these are only called in it.
const DECLARED = "total";
const CALLED = new Set(["print", "log", "parseInt", "fetch", "get", "panic"]);

for (const slug of ["documents-public-api-and-behaviour-changes", "ships-tests-with-the-change"]) {
	void test(`${slug} prepares a search for the declarations that the change adds`, async () => {
		assert.ok(polyglot !== undefined, "the corpus has its every-language case");
		const { directions = [] } = await runBundled(slug, polyglot);
		const pattern = directions.find(
			(direction) => direction.startsWith(String.raw`\b`) && PLAIN.test(direction),
		);
		assert.ok(pattern !== undefined, `a plain pattern among: ${directions.join(" / ")}`);
		const names = pattern.split("|").map((term) => term.replaceAll(String.raw`\b`, ""));

		assert.ok(names.includes(DECLARED), `the pattern names a declaration: ${pattern}`);
		assert.deepEqual(
			names.filter((name) => CALLED.has(name)),
			[],
			"a call is no declaration",
		);
	});
}

void test("documents-public-api-and-behaviour-changes names the symbols in the claim of each outcome", async () => {
	assert.ok(polyglot !== undefined, "the corpus has its every-language case");
	const { directions = [] } = await runBundled(
		"documents-public-api-and-behaviour-changes",
		polyglot,
	);
	const at = directions.findIndex(
		(direction) => direction.startsWith(String.raw`\b`) && PLAIN.test(direction),
	);
	assert.ok(at > 1, `a plain pattern after its two directions among: ${directions.join(" / ")}`);
	const direction = directions[at - 1] ?? "";
	assert.match(
		directions[at - 2] ?? "",
		/search the whole checkout with the grep tool.*the pattern after the next direction/u,
	);
	// Each outcome's example claim, with the case's declaration in place of <symbol>.
	const examples = [...direction.matchAll(/"(?<claim>[^"]*<symbol>[^"]*)"/gu)].map((match) =>
		(match.groups?.claim ?? "").replace("<symbol>", DECLARED),
	);
	assert.deepEqual(examples, [
		`a separate consumer of ${DECLARED}`,
		`consumer documentation of ${DECLARED}`,
	]);
	assert.match(
		direction,
		/scm\.repository\.tree consulted.*DOES_NOT_APPLY prerequisite.*NOT_MET lookedFor.*hits says what the matches are/u,
	);
});

void test("documents-public-api-and-behaviour-changes without a declared name keeps a documentation claim off the checkout", async () => {
	const empty = CASES.find((entry) => entry.name === "empty-change-nothing-captured")?.run;
	assert.ok(empty !== undefined, "the corpus has its empty change");
	const { directions = [] } = await runBundled("documents-public-api-and-behaviour-changes", empty);
	assert.equal(
		directions.some((direction) => direction.startsWith(String.raw`\b`) && PLAIN.test(direction)),
		false,
	);
	const fallback = directions.find((direction) =>
		direction.startsWith("This program found no declared name to search for."),
	);
	assert.match(
		fallback ?? "",
		/name it in lookedFor or prerequisite\. Else name only the diff and description as consulted\./u,
	);
});
