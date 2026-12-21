import assert from "node:assert/strict";
import { test } from "node:test";

import { BUDGET_SECONDS, affected, estimate } from "./affected-integration-tests.ts";
import type { Durations } from "./lib/integration-durations.ts";

const main = (file: string): string => `server/application/src/main/java/de/tum/${file}`;
const tests = (file: string): string => `server/application/src/test/java/de/tum/${file}`;

const durations: Durations = {
	shards: 8,
	recordedAt: "2026-12-20T00:00:00Z",
	seconds: {
		"de.tum.reviews.review.ReviewCommandSettlementIntegrationTest": 12,
		"de.tum.reviews.result.MigratedHistoryReadIntegrationTest": 20,
	},
	contexts: {
		"de.tum.reviews.review.ReviewCommandSettlementIntegrationTest": "full",
		"de.tum.reviews.result.MigratedHistoryReadIntegrationTest": "full",
	},
	boots: { full: 40 },
	dirties: [],
};

const testFiles = [
	tests("reviews/review/ReviewCommandSettlementIntegrationTest.java"),
	tests("reviews/review/ReviewCommandListenerTest.java"),
	tests("reviews/review/fixtures/ReviewFixturesIntegrationTest.java"),
	tests("reviews/result/MigratedHistoryReadIntegrationTest.java"),
	tests("platform/schema/ProductionSchemaContractIntegrationTest.java"),
];

void test("a changed main class selects the integration classes of its package, not of subpackages", () => {
	assert.deepEqual(
		affected([main("reviews/review/ReviewCommandListener.java")], testFiles, new Map(), durations),
		{
			classes: ["de.tum.reviews.review.ReviewCommandSettlementIntegrationTest"],
			repository: false,
			seconds: 52,
		},
	);
});

void test("a changed test file selects the integration classes of its package", () => {
	assert.deepEqual(
		affected(
			[tests("reviews/result/MigratedHistoryReadIntegrationTest.java")],
			testFiles,
			new Map(),
			durations,
		).classes,
		["de.tum.reviews.result.MigratedHistoryReadIntegrationTest"],
	);
});

void test("a class tagged database is left to the database tests", () => {
	assert.deepEqual(
		affected(
			[main("reviews/review/ReviewCommandListener.java")],
			testFiles,
			new Map(),
			durations,
			new Set([tests("reviews/review/ReviewCommandSettlementIntegrationTest.java")]),
		).classes,
		[],
	);
});

void test("files outside the server application's Java sources select nothing", () => {
	assert.deepEqual(
		affected(
			[
				"server/application/src/main/resources/db/changelog/next/20261221000000-x.xml",
				"webapp/src/routes/index.tsx",
				"docs/contributor/ci-cd.mdx",
			],
			testFiles,
			new Map(),
			durations,
		),
		{ classes: [], repository: false, seconds: 0 },
	);
});

void test("classes of one test context pay its boot once, and an unrecorded class pays its own", () => {
	assert.equal(
		estimate(
			[
				"de.tum.reviews.review.ReviewCommandSettlementIntegrationTest",
				"de.tum.reviews.result.MigratedHistoryReadIntegrationTest",
				"de.tum.NewIntegrationTest",
			],
			durations,
		),
		12 + 20 + 40 + 30,
	);
});

void test("a changed repository selects the database tests", () => {
	assert.equal(
		affected(
			[main("reviews/result/ProblemLineageRepository.java")],
			testFiles,
			new Map(),
			durations,
		).repository,
		true,
	);
});

void test("a changed fragment selects the database tests only when a repository extends it", () => {
	const repositories = new Map([
		[
			main("reviews/result/ProblemLineageRepository.java"),
			"public interface ProblemLineageRepository extends JpaRepository<ProblemLineage, UUID>, ProblemStandingQueries {\n}",
		],
	]);
	const changes = (file: string) =>
		affected([main(file)], testFiles, repositories, durations).repository;
	assert.equal(changes("reviews/result/ProblemStandingQueriesImpl.java"), true);
	assert.equal(changes("delivery/action/ActionSinkImpl.java"), false);
	assert.equal(
		changes("reviews/result/ProblemStandingImpl.java"),
		false,
		"the name must match a whole word",
	);
});

void test("classes above the time budget are left to the merge group", () => {
	const wide = Array.from({ length: BUDGET_SECONDS / 30 + 1 }, (_, index) =>
		tests(`wide/Wide${index}IntegrationTest.java`),
	);
	const result = affected([main("wide/Moved.java")], wide, new Map(), durations);
	assert.deepEqual(result.classes, []);
	assert.ok(result.seconds > BUDGET_SECONDS);
	assert.equal(
		affected([main("wide/Moved.java")], wide.slice(1), new Map(), durations).classes.length,
		BUDGET_SECONDS / 30,
		"exactly the budget still runs",
	);
});
