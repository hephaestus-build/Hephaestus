import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { test } from "node:test";

import { data, Evaluator, Lexer, Parser } from "@actions/expressions";
import { minimatch } from "minimatch";
import { isMap, isSeq, parseDocument } from "yaml";

import { asArray, asString } from "./lib/json.ts";

const cicd = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
const quality = parseDocument(await readFile(".github/workflows/ci-quality-gates.yml", "utf8"));
const steps = cicd.getIn(["jobs", "detect-changes", "steps"]);
assert.ok(isSeq(steps));
const filter = steps.items.find((step) => isMap(step) && step.get("id") === "filter");
assert.ok(isMap(filter));
assert.equal(filter.getIn(["with", "predicate-quantifier"]), "some-with-excludes");
const filters = parseDocument(asString(filter.getIn(["with", "filters"]), "path filters"));
const windowsFilter = filters.get("windows", true);
assert.ok(isSeq(windowsFilter));
const patterns = asArray(windowsFilter.toJSON(), "Windows paths").map((pattern) =>
	asString(pattern, "Windows path"),
);

function evaluate(expression: unknown, context: unknown): string {
	const source = asString(expression, "selection expression").replaceAll(
		/^\$\{\{\s*|\s*\}\}$/gu,
		"",
	);
	const parsed = new Parser(
		new Lexer(source).lex().tokens,
		["github", "needs", "inputs", "steps"],
		[],
	).parse();
	const dictionary: unknown = JSON.parse(JSON.stringify(context), data.reviver);
	assert.ok(dictionary instanceof data.Dictionary);
	return new Evaluator(parsed, dictionary).evaluate().coerceString();
}

function windows(
	paths: string[],
	event = "pull_request",
	{
		queueTier = event === "pull_request" ? "false" : "true",
		selection,
		release = "false",
	}: { queueTier?: string; selection?: string; release?: string } = {},
) {
	// paths-filter uses picomatch; these literal paths and ** globs share minimatch's dotfile semantics.
	const matches =
		selection ??
		String(
			paths.some(
				(path) =>
					patterns
						.filter((pattern) => !pattern.startsWith("!"))
						.some((pattern) => minimatch(path, pattern, { dot: true })) &&
					!patterns
						.filter((pattern) => pattern.startsWith("!"))
						.some((pattern) => minimatch(path, pattern.slice(1), { dot: true })),
			),
		);
	const output = evaluate(cicd.getIn(["jobs", "detect-changes", "outputs", "windows"]), {
		steps: { filter: { outputs: { windows: matches } } },
	});
	const changed = evaluate(cicd.getIn(["jobs", "Quality", "with", "windows_changed"]), {
		github: { event_name: event },
		needs: {
			"detect-changes": {
				outputs: { windows: output, "queue-tier": queueTier, "release-candidate": release },
			},
		},
	});
	return evaluate(quality.getIn(["jobs", "windows", "if"]), {
		github: { event_name: event },
		inputs: { should_skip: "false", tooling_changed: "true", windows_changed: changed },
	});
}

void test("server, documentation, release notes and instructions leave Windows to the nightly run", () => {
	const paths = [
		"server/application/src/main/java/Example.java",
		"server/application/src/test/resources/fixture.json",
		"docs/contributor/ci-cd.mdx",
		".changeset/example.md",
		"AGENTS.md",
		"webapp/AGENTS.md",
		"server/CLAUDE.md",
	];
	assert.equal(windows(paths), "false");
	for (const event of ["push", "workflow_dispatch"]) {
		assert.equal(windows(paths, event), "true", event);
	}
	const merged = [...paths, "scripts/check-toolchain.ts"];
	assert.equal(windows(merged, "merge_group"), "false");
	assert.equal(windows(paths, "merge_group", { release: "true" }), "true");
	assert.equal(windows(paths, "pull_request", { queueTier: "true" }), "true");
	assert.equal(windows(paths, "pull_request", { queueTier: "" }), "true");
	assert.equal(windows(paths, "pull_request", { selection: "" }), "true");
	assert.equal(
		quality.getIn(["on", "workflow_call", "inputs", "windows_changed", "default"]),
		"true",
	);
});

void test("Windows inputs and unknown paths also select the PR leg in a mixed change", () => {
	for (const path of [
		"scripts/check-toolchain.ts",
		"docker/agents/pi/tools.ts",
		"webapp/src/component.tsx",
		"extension/src/component.tsx",
		"deploy/chart/hephaestus/values.yaml",
		".github/workflows/ci-quality-gates.yml",
		".github/actions/setup-toolchain/action.yml",
		".vite-hooks/pre-push",
		".vale/words.json",
		"package.json",
		"pnpm-lock.yaml",
		"pnpm-workspace.yaml",
		"vite.config.ts",
		"new-tool.config.ts",
	]) {
		assert.equal(windows(["docs/contributor/ci-cd.mdx", path]), "true", path);
	}
});

void test("a merge group runs the client generators only for a release", () => {
	for (const [event, matched, release, runs] of [
		["pull_request", "true", "false", "true"],
		["pull_request", "false", "false", "false"],
		["merge_group", "true", "false", "false"],
		["merge_group", "false", "true", "true"],
	] as const) {
		const changed = evaluate(cicd.getIn(["jobs", "Quality", "with", "client_generators_changed"]), {
			github: { event_name: event },
			needs: {
				"detect-changes": {
					outputs: { "client-generators": matched, "release-candidate": release },
				},
			},
		});
		assert.equal(changed, runs, `${event}, release: ${release}`);
	}
});

void test("the nightly run on main selects the legs that a merge group leaves out", async () => {
	const nightly = parseDocument(await readFile(".github/workflows/quality-nightly.yml", "utf8"));
	assert.ok(nightly.hasIn(["on", "schedule"]));
	const inputs = nightly.getIn(["jobs", "Quality", "with"]);
	assert.ok(isMap(inputs));
	for (const name of ["tooling_changed", "windows_changed", "client_generators_changed"]) {
		assert.equal(evaluate(inputs.get(name), {}), "true", name);
	}
	const reporter = await readFile(".github/workflows/scheduled-failures.yml", "utf8");
	assert.ok(reporter.includes(`- "${asString(nightly.get("name"), "workflow name")}"`));
});
