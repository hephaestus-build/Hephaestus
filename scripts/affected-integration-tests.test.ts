import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { BUDGET_SECONDS, affected, estimate } from "./affected-integration-tests.ts";
import { environmentForGitFixture } from "./lib/git-environment.ts";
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

void test("a changed repository selects the database tests, and a class that only has the name does not", () => {
	const lineage = main("reviews/result/ProblemLineageRepository.java");
	const repositories = new Map([[lineage, "interface ProblemLineageRepository {}"]]);
	const changes = (file: string) => affected([file], testFiles, repositories, durations).repository;
	assert.equal(changes(lineage), true);
	assert.equal(changes(main("work/scm/domain/repository/Repository.java")), false);
	assert.equal(changes(main("accounts/auth/CookieRequestRepository.java")), false);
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

void test("the checkout selects tagged tests and Spring Data interfaces regardless of their filenames", (t) => {
	const cwd = mkdtempSync(path.join(tmpdir(), "affected-tests-"));
	t.after(() => rmSync(cwd, { recursive: true, force: true }));
	const env = environmentForGitFixture({ GITHUB_OUTPUT: undefined });
	const git = (...args: string[]) => execFileSync("git", args, { cwd, env });
	const commit = () =>
		git(
			"-c",
			"user.name=Test",
			"-c",
			"user.email=test@example.org",
			"commit",
			"-qm",
			"change",
			"--allow-empty",
		);
	const write = (file: string, source: string) => {
		mkdirSync(path.dirname(path.join(cwd, file)), { recursive: true });
		writeFileSync(path.join(cwd, file), source);
		git("add", file);
	};
	const select = () => {
		commit();
		return execFileSync(
			process.execPath,
			[path.join(import.meta.dirname, "affected-integration-tests.ts"), "--from", "HEAD^"],
			{ cwd, env, encoding: "utf8" },
		);
	};
	git("init", "--quiet");
	commit();
	write(tests("email/TransportTest.java"), '@Tag("integration")\nclass TransportTest {}');
	write(tests("email/DeliveryTest.java"), "class DeliveryTest extends BaseIntegrationTest {}");
	write(
		tests("email/ExternalTest.java"),
		"@LiveGitLabTest\nclass ExternalTest extends BaseIntegrationTest {}",
	);
	write(
		tests("email/SchemaIntegrationTest.java"),
		'@Tag("database")\nclass SchemaIntegrationTest {}',
	);
	write(
		tests("email/BaseIntegrationTest.java"),
		'@Tag("integration")\nabstract class BaseIntegrationTest {}',
	);
	assert.match(select(), /^classes=de\.tum\.email\.DeliveryTest,de\.tum\.email\.TransportTest$/mu);
	write(
		main("scm/SourceQuery.java"),
		"import org.springframework.data.repository.Repository;\ninterface SourceQuery extends Repository<Item, Long> {}",
	);
	assert.match(select(), /^repository=true$/mu);
	write(
		main("scm/ObservationQueries.java"),
		"interface ObservationQueries extends org.springframework.data.repository.Repository<Item, Long>, Observations {}",
	);
	assert.match(select(), /^repository=true$/mu);
	write(main("scm/ObservationsImpl.java"), "class ObservationsImpl {}");
	assert.match(select(), /^repository=true$/mu);
	git("rm", "--quiet", main("scm/SourceQuery.java"));
	assert.match(select(), /^repository=true$/mu);
	write(
		main("scm/ItemRepository.java"),
		"import org.springframework.data.jpa.repository.JpaRepository;\ninterface ItemRepository extends JpaRepository<Item, Long> {}",
	);
	assert.match(select(), /^repository=true$/mu);
	write(main("scm/Repository.java"), "@Entity\nclass Repository {}");
	assert.match(select(), /^repository=false$/mu);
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
