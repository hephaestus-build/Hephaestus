import assert from "node:assert/strict";
import { test } from "node:test";

import {
	assertArchitectureInReview,
	assertCoverage,
	selectedTests,
} from "./verify-server-test-selection.ts";

void test("reads the tests of each selection and refuses a malformed report", () => {
	assert.deepEqual(
		selectedTests({ test: ["a", "b"], databaseTest: [] }),
		new Map([
			["test", new Set(["a", "b"])],
			["databaseTest", new Set()],
		]),
	);
	assert.throws(() => selectedTests([]), /JSON object/u);
	assert.throws(() => selectedTests({ test: "a" }), /no list of tests/u);
	assert.throws(() => selectedTests({ test: [1] }), /no list of tests/u);
	assert.throws(() => selectedTests({ test: ["a", "a"] }), /twice/u);
});
void test("rejects missing tests, overlapping shards, unexpected tests and empty discoveries", () => {
	const inventory = new Set(["a", "b"]);
	assert.doesNotThrow(() => assertCoverage(inventory, [new Set(["a"]), new Set(["b"])], true));
	assert.throws(() => assertCoverage(inventory, [new Set(["a"])], true));
	assert.throws(() => assertCoverage(inventory, [inventory, new Set(["b"])], true));
	assert.throws(() => assertCoverage(inventory, [new Set(["a", "b", "c"])], true));
	assert.throws(() => assertCoverage(new Set(), [new Set()], true));
	assert.throws(() => assertCoverage(inventory, [inventory, new Set()], true));
	assert.doesNotThrow(() => assertCoverage(inventory, [inventory, new Set(["b"])], false));
});

void test("requires every integration shard to own a non-empty, disjoint part of the tier", () => {
	const integration = new Set(["Provider#a", "Startup#b", "Application#c"]);
	const providers = new Set(["Provider#a"]);
	const runtimeAndStartup = new Set(["Startup#b"]);
	const application = new Set(["Application#c"]);
	assert.doesNotThrow(() =>
		assertCoverage(integration, [providers, runtimeAndStartup, application], true),
	);
	const empty = [providers, new Set<string>(), application];
	assert.throws(() => assertCoverage(integration, empty, true), /contains no tests/u);
	const omitted = [providers, runtimeAndStartup, providers];
	assert.throws(() => assertCoverage(integration, omitted, true), /omitted/u);
	const overlapping = [providers, runtimeAndStartup, new Set(["Application#c", "Provider#a"])];
	assert.throws(() => assertCoverage(integration, overlapping, true), /overlap/u);
});

void test("a complete partition still fails when a runtime architecture check misses review", () => {
	const check =
		"[engine:junit-jupiter]/[class:de.tum.cit.aet.hephaestus.architecture.ExampleTest]/[method:assertContract()]";
	const other =
		"[engine:junit-jupiter]/[class:de.tum.cit.aet.hephaestus.other.ExampleTest]/[method:assertContract()]";
	const integration = new Set([check, other]);
	const review = new Set([other]);
	assertCoverage(integration, [review, new Set([check])], true);
	assert.throws(
		() => assertArchitectureInReview(integration, review),
		/ExampleTest\]\/\[method:assertContract/u,
	);
	assertArchitectureInReview(integration, new Set([check]));
});
