import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { existsSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import {
	BUDGET_SECONDS,
	REPOSITORY_CHECK,
	affected,
	annotation,
	estimate,
} from "./affected-integration-tests.ts";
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
			leftOut: [],
			repository: false,
			seconds: 12 * 0.81 + 40,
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
		{ classes: [], leftOut: [], repository: false, seconds: 0 },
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
		(12 + 20) * 0.81 + 40 + 30,
	);
});

void test("the single JVM can fit a package whose recorded work exceeds the budget", () => {
	const name = "de.tum.reviews.review.ReviewCommandSettlementIntegrationTest";
	const result = affected(
		[main("reviews/review/ReviewCommandListener.java")],
		testFiles,
		new Map(),
		{
			...durations,
			seconds: { [name]: 1000 },
		},
	);
	assert.deepEqual(result.classes, [name]);
	assert.equal(result.seconds, 850);
});

void test("a changed repository selects the database tests, and a class that only has the name does not", () => {
	const findings = main("reviews/findings/FindingRepository.java");
	const repositories = new Map([[findings, "interface FindingRepository {}"]]);
	const changes = (file: string) => affected([file], testFiles, repositories, durations).repository;
	assert.equal(changes(findings), true);
	assert.equal(
		changes(main("context/entities/items/scm/domain/repository/Repository.java")),
		false,
	);
	assert.equal(
		changes(main("accounts/signin/oauth/CookieOAuth2AuthorizationRequestRepository.java")),
		false,
	);
});

void test("a changed repository of any package selects the check of every repository, also above the time budget", () => {
	assert.ok(existsSync(REPOSITORY_CHECK), "the class moved: change REPOSITORY_CHECK too");
	const check =
		"de.tum.cit.aet.hephaestus.platform.tenancy.RepositoryMethodsTenancyIntegrationTest";
	const repository = main("wide/ItemRepository.java");
	const wide = Array.from({ length: BUDGET_SECONDS / 30 + 1 }, (_, index) =>
		tests(`wide/Wide${index}IntegrationTest.java`),
	);
	const select = (changed: string[], files: string[]) =>
		affected(
			changed,
			[...files, REPOSITORY_CHECK],
			new Map([[repository, "interface ItemRepository {}"]]),
			durations,
		);
	assert.deepEqual(select([repository], []).classes, [check]);
	assert.deepEqual(select([main("wide/Item.java")], []).classes, []);

	const exact = select([repository], wide.slice(1));
	assert.equal(exact.classes.length, wide.length, "the check pushes out no class");
	assert.equal(annotation(exact), undefined);

	const [first = ""] = wide;
	const some = select([repository, first], wide);
	assert.deepEqual(some.classes, [check, "de.tum.wide.Wide0IntegrationTest"]);
	assert.equal(some.leftOut.length, wide.length - 1);

	const all = select([repository, ...wide], wide);
	assert.deepEqual(all.classes, [check]);
	assert.equal(all.leftOut.length, wide.length);
	assert.match(annotation(all) ?? "", /runs 1 of them\. The merge group runs the other 31,/u);
});

void test("a changed fragment selects the database tests only when a repository extends it", () => {
	const repositories = new Map([
		[
			main("reviews/findings/FindingRepository.java"),
			"public interface FindingRepository extends JpaRepository<Finding, Finding.Key>, FindingStandingQueries {\n}",
		],
	]);
	const changes = (file: string) =>
		affected([main(file)], testFiles, repositories, durations).repository;
	assert.equal(changes("reviews/findings/FindingStandingQueriesImpl.java"), true);
	assert.equal(changes("context/commands/action/ActionSinkImpl.java"), false);
	assert.equal(
		changes("reviews/findings/FindingStandingImpl.java"),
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

void test("the step warns about the classes above the time budget and logs each name", (t) => {
	const cwd = mkdtempSync(path.join(tmpdir(), "affected-tests-"));
	t.after(() => rmSync(cwd, { recursive: true, force: true }));
	const env = environmentForGitFixture({ GITHUB_OUTPUT: undefined });
	const git = (...args: string[]) =>
		execFileSync("git", ["-c", "user.name=Test", "-c", "user.email=test@example.org", ...args], {
			cwd,
			env,
		});
	git("init", "--quiet");
	git("commit", "-qm", "base", "--allow-empty");
	const names = Array.from({ length: BUDGET_SECONDS / 30 + 1 }, (_, index) => `Wide${index}`);
	mkdirSync(path.join(cwd, path.dirname(tests("wide/x"))), { recursive: true });
	for (const name of names) {
		writeFileSync(path.join(cwd, tests(`wide/${name}IntegrationTest.java`)), "class X {}");
	}
	git("add", ".");
	git("commit", "-qm", "change");
	const log = execFileSync(
		process.execPath,
		[path.join(import.meta.dirname, "affected-integration-tests.ts"), "--from", "HEAD^"],
		{ cwd, env, encoding: "utf8" },
	);
	assert.match(log, /^::warning title=Integration classes not run::/mu);
	for (const name of names) {
		assert.match(log, new RegExp(`^  left out: de\\.tum\\.wide\\.${name}IntegrationTest$`, "mu"));
	}
	assert.match(log, /^classes=$/mu);
});

void test("above the time budget only the classes that the change touches run, and the rest is named", () => {
	const wide = Array.from({ length: BUDGET_SECONDS / 30 + 1 }, (_, index) =>
		tests(`wide/Wide${index}IntegrationTest.java`),
	);
	const select = (changed: string[], files = wide) =>
		affected(changed, files, new Map(), durations);

	const moved = select([main("wide/Moved.java")]);
	assert.deepEqual(moved.classes, []);
	assert.equal(moved.leftOut.length, wide.length);
	assert.match(
		annotation(moved) ?? "",
		/^::warning .*runs none of them\. The merge group runs the other 31,/u,
	);
	// A runner cuts an annotation at 4096 characters, and the names of a wide change are longer than that.
	assert.doesNotMatch(annotation(moved) ?? "", /IntegrationTest/u);

	// A deleted class is in the change and not in the checkout.
	const own = select([
		main("wide/Moved.java"),
		tests("wide/Wide3IntegrationTest.java"),
		tests("wide/DeletedIntegrationTest.java"),
	]);
	assert.deepEqual(own.classes, ["de.tum.wide.Wide3IntegrationTest"]);
	assert.equal(own.leftOut.length, wide.length - 1);
	assert.ok(!own.leftOut.includes("de.tum.wide.Wide3IntegrationTest"));
	assert.match(annotation(own) ?? "", /^::warning .*runs 1 of them\. /u);

	const all = select(wide);
	assert.deepEqual(all.classes, [], "the changed classes alone are above the budget");
	assert.equal(all.leftOut.length, wide.length);

	const exact = select([main("wide/Moved.java")], wide.slice(1));
	assert.equal(exact.classes.length, BUDGET_SECONDS / 30, "exactly the budget still runs");
	assert.equal(annotation(exact), undefined);
});
