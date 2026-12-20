import assert from "node:assert/strict";
import { existsSync } from "node:fs";
import { readFile } from "node:fs/promises";
import { test } from "node:test";

import { minimatch } from "minimatch";
import { type Document, isCollection } from "yaml";

import {
	evaluateTierOutput,
	jobRuns,
	namedStep,
	parseDocument,
	runScript,
	step,
} from "./ci-contract-support.ts";
import { asArray, asRecord, asString, isRecord } from "./lib/json.ts";

// docs/contributor/ci-cd.mdx § Quality gates owns the reasons for these tests.
const cicd = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
const quality = parseDocument(await readFile(".github/workflows/ci-quality-gates.yml", "utf8"));
const nightly = parseDocument(await readFile(".github/workflows/story-plays-nightly.yml", "utf8"));
const patterns = asArray(
	asRecord(
		parseDocument(
			String(step(cicd, ["jobs", "detect-changes"], "dorny/paths-filter").get("filters")),
		).toJSON(),
		"filters",
	)["story-plays"],
	"story-plays filter",
).map((pattern) => asString(pattern, "path pattern"));

/** The plain value at `path`: a map or a list as JavaScript, not as a YAML node. */
function at(document: Document, path: readonly (string | number)[]): unknown {
	const value = document.getIn(path);
	return isCollection(value) ? value.toJSON() : value;
}

const selects = (file: string) =>
	patterns.some((pattern) => minimatch(file, pattern, { dot: true }));

void test("the story plays run when the Storybook setup changes, not for a story or a component", () => {
	for (const file of [
		"webapp/.storybook/preview.tsx",
		"webapp/.storybook/main.ts",
		"webapp/vite.config.ts",
		"scripts/check-story-plays.ts",
		".github/playwright-image.json",
	]) {
		assert.ok(selects(file), file);
	}
	for (const file of [
		"webapp/src/areas/mentor/conversation/ConversationTimeline.tsx",
		"webapp/src/areas/mentor/conversation/ConversationTimeline.stories.tsx",
		"webapp/package.json",
		"docs/contributor/ci-cd.mdx",
	]) {
		assert.equal(selects(file), false, file);
	}
});

void test("a pull request and a merge group run the selected plays; a push to main does not", () => {
	const output = asString(
		cicd.getIn(["jobs", "detect-changes", "outputs", "story-plays"]),
		"story-plays output",
	);
	const selected = { filter: { "story-plays": "true" } };
	assert.equal(evaluateTierOutput(output, "pull_request", selected), "true");
	assert.equal(evaluateTierOutput(output, "merge_group", selected), "true");
	assert.equal(evaluateTierOutput(output, "push", selected), "false");
	assert.equal(evaluateTierOutput(output, "pull_request", { filter: {} }), "false");
	assert.equal(
		cicd.getIn(["jobs", "Quality", "with", "story_plays"]),
		`\${{ needs.detect-changes.outputs.story-plays }}`,
	);
});

void test("four independent shards each build Storybook and check their quarter under a deadline", async () => {
	const plays = ["jobs", "webapp-story-plays"];
	assert.equal(quality.getIn([...plays, "name"]), "Webapp story plays");
	assert.equal(quality.getIn([...plays, "strategy", "fail-fast"]), false);
	assert.deepEqual(
		asArray(at(quality, [...plays, "strategy", "matrix", "shard"]), "shards"),
		[1, 2, 3, 4],
	);
	const build = runScript(quality, plays, "Build Storybook");
	assert.match(build, /vp run --filter webapp build-storybook/u);
	const check = runScript(quality, plays, "Open every story in a plain frame");
	// ci-deadline.ts runs a `vp` task, and ci-browser.ts carries the shard into the browser image.
	assert.match(
		check,
		/^node scripts\/ci-browser\.ts node scripts\/ci-deadline\.ts \d+ vp run ci:webapp-story-plays$/u,
	);
	assert.equal(
		namedStep(quality, plays, "Open every story in a plain frame").getIn([
			"env",
			"HEPHAESTUS_NODE_TEST_SHARD",
		]),
		`\${{ matrix.shard }}/4`,
	);
	assert.match(
		await readFile("vite.config.ts", "utf8"),
		/"ci:webapp-story-plays": run\(\s*`node scripts\/check-story-plays\.ts webapp\/storybook-static --shard \$\{webappTestShard\}`,?\s*\)/u,
	);
	assert.match(await readFile("scripts/ci-browser.ts", "utf8"), /"HEPHAESTUS_NODE_TEST_SHARD"/u);
	const deadline = Number(/ci-deadline\.ts (?<seconds>\d+)/u.exec(check)?.groups?.seconds);
	const limit = Number(quality.getIn([...plays, "timeout-minutes"]));
	assert.ok(
		deadline < limit * 60,
		"the deadline names a hung check before the job limit cancels it",
	);
	// The Quality stage's own cancel job in cicd.yml ends a merge group whose shard failed. A nested
	// one would add a sidebar level and a job per leg.
	const jobs = Object.keys(asRecord(asRecord(quality.toJSON(), "quality").jobs, "quality jobs"));
	assert.deepEqual(
		jobs.filter((name) => name.startsWith("fail-fast-")),
		[],
	);
});

/** Whether the story plays run on a pull request whose Quality call passes `inputs`. */
const playsRun = (inputs: Record<string, string>) =>
	jobRuns(quality, "webapp-story-plays", "pull_request", {}, false, {
		should_skip: "false",
		light_tier: "false",
		draft_tier: "false",
		story_plays: "false",
		...inputs,
	});

void test("the plays run only when selected, and the light and draft tiers skip them", () => {
	assert.equal(playsRun({ story_plays: "true" }), true);
	assert.equal(playsRun({}), false);
	assert.equal(playsRun({ story_plays: "true", light_tier: "true" }), false);
	assert.equal(playsRun({ story_plays: "true", draft_tier: "true" }), false);
	assert.equal(playsRun({ story_plays: "true", should_skip: "true" }), false);
});

void test("the nightly run checks the plays on main and nothing else of the quality stage", () => {
	assert.equal(
		nightly.getIn(["jobs", "Quality", "uses"]),
		"./.github/workflows/ci-quality-gates.yml",
	);
	// Each value is an expression, `${{ 'false' }}`, so that actionlint reads it as a string.
	const inputs = Object.fromEntries(
		Object.entries(asRecord(at(nightly, ["jobs", "Quality", "with"]), "nightly inputs")).map(
			([name, value]) => [
				name,
				/^\$\{\{ '(?<literal>[^']*)' \}\}$/u.exec(String(value))?.groups?.literal,
			],
		),
	);
	const declared = asRecord(
		asRecord(asRecord(quality.toJSON(), "quality").on, "on").workflow_call,
		"workflow_call",
	);
	// Every leg that a caller selects by default.
	const selections = Object.entries(asRecord(declared.inputs, "inputs"))
		.filter(([name, input]) => asRecord(input, name).default === "true")
		.map(([name]) => name);
	assert.ok(selections.includes("webapp_changed"));
	for (const name of selections) {
		assert.equal(inputs[name], "false", `the nightly run turns ${name} off`);
	}
	assert.deepEqual(
		at(nightly, ["jobs", "Quality", "permissions"]),
		at(cicd, ["jobs", "Quality", "permissions"]),
		"the nightly run grants what cicd.yml's Quality call grants",
	);
	assert.equal(inputs.story_plays, "true");
	const quietly = (job: string) =>
		jobRuns(quality, job, "schedule", {}, false, {
			should_skip: "false",
			light_tier: "false",
			draft_tier: "false",
			pmd_canary: "false",
			...inputs,
		});
	assert.equal(quietly("webapp-story-plays"), true);
	for (const job of [
		"quality",
		"webapp",
		"webapp-stories",
		"extension",
		"tooling",
		"windows",
		"clean-install",
		"client-generators",
	]) {
		assert.equal(quietly(job), false, job);
	}
});

void test("the story tests take their page setup from the preview, which a plain frame runs too", async () => {
	// Page setup in a Vitest setup file runs only in the story tests, so a play could pass there and
	// fail in the Storybook interface (#5911). The Vitest plugin applies the preview's annotations
	// itself, so the story project needs no setup file at all.
	// The resolved config, as Vitest sees it, in and out of CI: a setup file cannot hide in any shape.
	for (const ci of [undefined, "1"]) {
		const story = await storyProject(ci);
		assert.equal(
			story.setupFiles,
			undefined,
			`the story project has no setup file (CI=${ci ?? "unset"})`,
		);
	}
	assert.equal(existsSync("webapp/.storybook/vitest.setup.ts"), false);
});

/** The `test` options of the project named "storybook" in webapp/vite.config.ts, loaded with `CI` set as given. */
async function storyProject(ci: string | undefined): Promise<Record<string, unknown>> {
	const previous = process.env.CI;
	if (ci === undefined) {
		delete process.env.CI;
	} else {
		process.env.CI = ci;
	}
	try {
		const url = new URL("../webapp/vite.config.ts", import.meta.url);
		// A fresh module per environment: the config reads it when the module loads.
		url.search = `ci=${ci ?? ""}`;
		const loaded: unknown = await import(url.href);
		const config = asRecord(asRecord(loaded, "webapp/vite.config.ts").default, "the config");
		const projects = asArray(asRecord(config.test, "config.test").projects, "test.projects");
		const stories = projects
			.map((project) => (isRecord(project) && isRecord(project.test) ? project.test : undefined))
			.filter((options) => options?.name === "storybook");
		assert.equal(stories.length, 1, 'one project named "storybook" in webapp/vite.config.ts');
		return asRecord(stories[0], "the story project's test options");
	} finally {
		if (previous === undefined) {
			delete process.env.CI;
		} else {
			process.env.CI = previous;
		}
	}
}
