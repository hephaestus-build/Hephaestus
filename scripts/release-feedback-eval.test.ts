import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import { createHash } from "node:crypto";
import { mkdtempSync, mkdirSync, readFileSync, writeFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { after, test } from "node:test";
import { fileURLToPath } from "node:url";

import { parseCompositions } from "./feedback-eval/compositions.ts";
import { wilson95 } from "./feedback-eval/statistics.ts";
import { environmentForGitFixture } from "./lib/git-environment.ts";
import { asRecord, asStringArray, parseJson } from "./lib/json.ts";
import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";

const corpus = readFileSync(new URL("feedback-eval/compositions.json", import.meta.url), "utf8");
const set = parseCompositions(parseJson(corpus));
const occasionPanel = readFileSync(
	new URL("feedback-eval/occasion-cases.json", import.meta.url),
	"utf8",
);
const criteriaCorpus = readFileSync(
	new URL(
		"../server/application/src/test/resources/practices/criteria-cases.json",
		import.meta.url,
	),
	"utf8",
);
const privatePanel = readFileSync(
	new URL("feedback-eval/private-cases.json", import.meta.url),
	"utf8",
);

const environment = environmentForGitFixture();
const rubric = readFileSync(
	new URL("../docs/contributor/composition-label-rubric.mdx", import.meta.url),
);

/** The commit that every measurement is about. The results and the labels are ignored files in it. */
const { cwd, commit } = (() => {
	const directory = mkdtempSync(path.join(tmpdir(), "release-feedback-eval-"));
	after(() => rmSync(directory, { recursive: true, force: true }));
	writeFileSync(path.join(directory, ".gitignore"), "results/\nlabels.json\n");
	mkdirSync(path.join(directory, "scripts/feedback-eval"), { recursive: true });
	writeFileSync(path.join(directory, "scripts/feedback-eval/compositions.json"), corpus);
	mkdirSync(path.join(directory, "docs/contributor"), { recursive: true });
	writeFileSync(path.join(directory, "docs/contributor/composition-label-rubric.mdx"), rubric);
	writeFileSync(path.join(directory, "scripts/feedback-eval/private-cases.json"), privatePanel);
	writeFileSync(path.join(directory, "scripts/feedback-eval/occasion-cases.json"), occasionPanel);
	mkdirSync(path.join(directory, "server/application/src/test/resources/practices"), {
		recursive: true,
	});
	writeFileSync(
		path.join(directory, "server/application/src/test/resources/practices/criteria-cases.json"),
		criteriaCorpus,
	);
	const git = (args: string[]) =>
		execFileSync("git", args, {
			cwd: directory,
			encoding: "utf8",
			env: environment,
			maxBuffer: CAPTURE_LIMIT_BYTES,
		}).trim();
	git(["init", "--quiet"]);
	git(["add", "scripts", "server", "docs", ".gitignore"]);
	git([
		"-c",
		"user.name=Fixture",
		"-c",
		"user.email=fixture@example.invalid",
		"-c",
		"commit.gpgsign=false",
		"commit",
		"--quiet",
		"-m",
		"fixture",
	]);
	return { cwd: directory, commit: git(["rev-parse", "HEAD"]) };
})();

/** A complete measurement without a finding. A test changes it, and `score` writes and scores it. */
function measurement() {
	const cases = set.cases.map((item) => {
		const reference = item.compositions.find((each) => each.id === "reference");
		assert.ok(reference);
		return {
			id: item.id,
			accepted: true,
			firstAccepted: true,
			servedModels: ["fixture-served"],
			failure: null,
			errors: [],
			review: reference.review,
		};
	});
	const privateCases = set.cases
		.filter((item) =>
			[
				"gh-a-01-menu-view-does-its-own-networking",
				"gh-a-11-label-claim-contradicted-by-code",
				"gh-c-09-autosave-ignored-errors",
				"mx-d-01-injection-in-description-ios",
			].includes(item.id),
		)
		.flatMap((item) =>
			["PRACTICE_PAGE", "CONVERSATION"].flatMap((destination) =>
				[1, 2].map((count) => {
					const id = `${item.id}/${destination}/${count}`;
					const withhold =
						item.id.includes("contradicted") || (destination === "PRACTICE_PAGE" && count === 1);
					return {
						id,
						accepted: true,
						failure: null,
						errors: [],
						servedModels: ["fixture-served"],
						review: {
							feedback: [
								{
									destination,
									practiceSlug: item.results[0]?.practice ?? "",
									action: withhold ? "WITHHOLD" : "NEW",
									basedOn: ["fixture-result"],
									withholdReason: withhold ? "BELOW_BAR" : undefined,
									title: withhold ? undefined : "A supported concern",
									body:
										!withhold && destination === "PRACTICE_PAGE"
											? "A supported concern."
											: undefined,
									nextStep:
										!withhold && destination === "PRACTICE_PAGE"
											? "Try the evidence-backed remedy."
											: undefined,
									notes:
										!withhold && destination === "CONVERSATION"
											? {
													situation: "A supported concern.",
													capability: "A useful skill.",
													evidenceSummary: "Two synthetic examples.",
													inConversationLearning: "Discuss the reason.",
												}
											: undefined,
								},
							],
						},
					};
				}),
			),
		);
	const run = {
		version: 1,
		commit,
		model: {
			id: "fixture",
			reasoningEffort: "MEDIUM",
			maxOutputTokens: 32_768,
			endpointSha256: "a".repeat(64),
		},
		cases,
		privateCases,
	};
	const labels = {
		version: 1,
		source: "ai-drafted",
		runSha256: "",
		labeller: {
			model: "independent-fixture",
			rubricSha256: createHash("sha256").update(rubric).digest("hex"),
		},
		labels: [...cases, ...privateCases].map((item) => ({
			caseId: item.id,
			good: true,
			codes: [] as string[],
			why: "Fixture reference.",
		})),
	};
	const occasionCases = [
		[
			"release-permission-scaffold",
			"declares-permissions-truthfully-at-point-of-use",
			"DOES_NOT_APPLY",
		],
		[
			"release-permission-actual-access",
			"declares-permissions-truthfully-at-point-of-use",
			"NOT_MET",
		],
		["release-permission-point-of-use", "declares-permissions-truthfully-at-point-of-use", "MET"],
		["release-merge-substantive-account", "merge-confirms-the-linked-issue-outcome", "MET"],
		["release-merge-unaccounted-outcome", "merge-confirms-the-linked-issue-outcome", "NOT_MET"],
		["release-unmerged-outcome", "merge-confirms-the-linked-issue-outcome", "DOES_NOT_APPLY"],
	].map((row) => {
		const [id, slug, outcome] = row;
		assert.ok(id !== undefined && slug !== undefined && outcome !== undefined);
		return {
			id,
			actual: { [slug]: outcome },
			runnerModel: "fixture",
			actualSeverity: id === "release-merge-unaccounted-outcome" ? { [slug]: "MINOR" } : {},
		};
	});

	const execution = {
		version: 1,
		commit,
		model: run.model,
		compositions: [...cases, ...privateCases].map((row) => ({ id: row.id, status: 0 })),
		occasions: occasionCases.map((row) => ({ id: row.id, status: 0 })),
	};
	const score = (candidate: unknown = run, staleLabels = false) => {
		rmSync(path.join(cwd, "results"), { recursive: true, force: true });
		mkdirSync(path.join(cwd, "results"), { recursive: true });
		writeFileSync(
			path.join(cwd, "results/occasions.json"),
			JSON.stringify({ version: 1, commit, model: run.model, cases: occasionCases }),
		);
		writeFileSync(path.join(cwd, "results/execution.json"), JSON.stringify(execution));
		const bytes = JSON.stringify(candidate);
		writeFileSync(path.join(cwd, "results/compositions.json"), bytes);
		labels.runSha256 = staleLabels
			? "0".repeat(64)
			: createHash("sha256").update(bytes).digest("hex");
		writeFileSync(path.join(cwd, "labels.json"), JSON.stringify(labels));
		return spawnSync(
			process.execPath,
			[
				fileURLToPath(new URL("release-feedback-eval.ts", import.meta.url)),
				"--score-only",
				"--output",
				"results",
				"--labels",
				"labels.json",
			],
			{ cwd, encoding: "utf8", env: environment, maxBuffer: CAPTURE_LIMIT_BYTES },
		);
	};
	return { run, labels, score, occasionCases, execution };
}

const report = () => readFileSync(path.join(cwd, "results/results.json"), "utf8");

/** Every finding of the last score. The status is `findings` exactly when there is one. */
function findings(): readonly string[] {
	const { status, problems } = asRecord(parseJson(report()), "results.json");
	const found = asStringArray(problems, "problems");
	assert.equal(status, found.length > 0 ? "findings" : "no-findings-on-panel");
	return found;
}

void test("a complete fixed panel records its commit, model, rates and interval limits, and keeps its endpoint", () => {
	const f = measurement();
	const result = f.score();
	assert.equal(result.status, 0, result.stderr);
	assert.deepEqual(findings(), []);
	assert.match(report(), /no-findings-on-panel/u);
	assert.match(report(), /not deployment confidence bounds/u);
	assert.match(report(), /practice-page/u);
	assert.match(report(), new RegExp(commit, "u"));
	assert.deepEqual(wilson95(0, 60)?.[0], 0);
	assert.ok((wilson95(0, 60)?.[1] ?? 1) > 0.05);
	assert.equal(wilson95(60, 60)?.[1], 1);

	// A changed endpoint or requested model is refused before the evidence of the occasions is replaced.
	const before = readFileSync(path.join(cwd, "results/occasions.json"), "utf8");
	const changed = spawnSync(
		process.execPath,
		[fileURLToPath(new URL("release-feedback-eval.ts", import.meta.url)), "--output", "results"],
		{
			cwd,
			encoding: "utf8",
			maxBuffer: CAPTURE_LIMIT_BYTES,
			env: {
				...environment,
				HEPHAESTUS_LIVE_LLM_API_KEY: "fixture-key",
				HEPHAESTUS_LIVE_LLM_MODEL: "another-model",
				HEPHAESTUS_LIVE_LLM_BASE_URL: "https://fixture.invalid",
			},
		},
	);
	assert.equal(changed.status, 1, "a changed endpoint or model");
	assert.match(changed.stderr, /another commit, model or endpoint/u);
	assert.equal(readFileSync(path.join(cwd, "results/occasions.json"), "utf8"), before);
});

void test("each missing, failed or foreign part of a measurement is a finding of its own", () => {
	const f = measurement();
	const [bad, refused, unserved] = f.run.cases;
	const [wrong, mixed] = f.occasionCases;
	const [label] = f.labels.labels;
	const [failedLive] = f.execution.compositions;
	assert.ok(bad && refused && unserved && wrong && mixed && label && failedLive);
	assert.equal(label.caseId, bad.id);
	label.good = false;
	label.codes = ["T1"];
	refused.accepted = false;
	unserved.servedModels = [];
	wrong.actual = { "declares-permissions-truthfully-at-point-of-use": "NOT_MET" };
	mixed.runnerModel = "another-runner-model";
	failedLive.status = 1;
	const missing = f.run.cases.pop();
	f.labels.labels = f.labels.labels.filter((each) => each.caseId !== missing?.id);
	f.run.privateCases.pop();
	f.occasionCases.pop();
	f.run.commit = "0".repeat(40);
	const result = f.score({ ...f.run, model: null });
	assert.equal(result.status, 1, result.stderr);
	const found = findings();
	for (const [defect, finding] of [
		["a missing case", "Missing, repeated or unknown composition cases"],
		["another commit", "Run commit does not match the checked-out commit"],
		["a bad label", `${bad.id}: T1: Fixture reference.`],
		["a refused composition", `${refused.id}: refused by main's check: `],
		["a missing private case", "Missing, repeated or unknown private composition cases"],
		["a missing occasion", "Missing, repeated or unknown occasion cases"],
		[
			"a wrong occasion",
			`${wrong.id}: occasion outcome or severity differs from its expected assessment`,
		],
		["mixed runner models", "Occasion rows have missing or mixed runner models"],
		["a failed live case", "compositions: missing or failed live execution evidence"],
		["a missing model", "Missing live model identity or settings"],
		["a missing served model", `${unserved.id}: missing or mixed served model identities`],
	] as const) {
		assert.ok(found.includes(finding), `${defect}: ${finding}\nfound:\n${found.join("\n")}`);
	}
});

void test("labels that an independent labeller did not draft for this output are a finding", () => {
	for (const variant of ["human", "stale-labels", "same-labeller", "wrong-rubric"] as const) {
		const f = measurement();
		if (variant === "human") {
			f.labels.source = "human";
		}
		if (variant === "same-labeller") {
			f.labels.labeller.model = f.run.model.id;
		}
		if (variant === "wrong-rubric") {
			f.labels.labeller.rubricSha256 = "0".repeat(64);
		}
		const result = f.score(f.run, variant === "stale-labels");
		assert.equal(result.status, 1, `${variant}: ${result.stderr}`);
		assert.deepEqual(
			findings(),
			[
				"AI-drafted labels must bind to the output and rubric SHA-256 and name an independent labeller",
			],
			variant,
		);
	}
});

void test("a malformed refused draft remains a recorded finding rather than aborting the report", () => {
	const f = measurement();
	const [malformed] = f.run.cases;
	const candidate = {
		...f.run,
		cases: f.run.cases.map((entry, index) =>
			index === 0 ? { ...entry, accepted: false, review: {} } : entry,
		),
	};
	const result = f.score(candidate);
	assert.equal(result.status, 1, result.stderr);
	assert.ok(findings().includes(`${malformed?.id ?? ""}: refused by main's check: `));
});

void test("untracked source cannot acquire the committed checkout's provenance", () => {
	const untracked = path.join(cwd, "uncommitted.ts");
	writeFileSync(untracked, "export const changed = true;\n");
	try {
		const result = measurement().score();
		assert.equal(result.status, 1);
		assert.match(result.stderr, /Commit the source before measuring a release/u);
	} finally {
		rmSync(untracked);
	}
});

void test("missing assessment output stays separate from an incorrect assessment", () => {
	const f = measurement();
	f.occasionCases.pop();
	const result = f.score();
	assert.equal(result.status, 1);
	assert.match(report(), /no assessment result; execution did not complete/u);
	assert.match(report(), /"completed":\s*\{\s*"successes": 5,\s*"total": 6/u);
	assert.match(report(), /"correct":\s*\{\s*"successes": 5,\s*"total": 5/u);
});

void test("private decisions and mechanical defects cannot be hidden by good labels", () => {
	const f = measurement();
	const [, withheld, empty, long] = f.run.privateCases;
	assert.ok(withheld && empty && long);
	withheld.review.feedback = withheld.review.feedback.map((piece) => ({
		...piece,
		action: "WITHHOLD",
	}));
	empty.review.feedback = [];
	long.review.feedback = long.review.feedback.map((piece) => ({
		...piece,
		body: `${"x".repeat(601)} https://example.com`,
	}));
	const result = f.score();
	assert.equal(result.status, 1, result.stderr);
	assert.deepEqual(
		findings().toSorted(),
		[
			`${empty.id}: private action differs from its expected decision`,
			`${long.id}: label omits mechanical codes Q6, Q9`,
			`${withheld.id}: private action differs from its expected decision`,
		].toSorted(),
	);
});
