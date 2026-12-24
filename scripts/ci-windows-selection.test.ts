import assert from "node:assert/strict";
import { existsSync } from "node:fs";
import { readFile } from "node:fs/promises";
import { test } from "node:test";

import { data, Evaluator, Lexer, Parser } from "@actions/expressions";
import { minimatch } from "minimatch";
import { isMap, isSeq, parseDocument } from "yaml";

import { importClosure } from "./ci-contract-support.ts";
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

function windows(paths: string[], event = "pull_request", queueTier = "false", selection?: string) {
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
		needs: { "detect-changes": { outputs: { windows: output, "queue-tier": queueTier } } },
	});
	return evaluate(quality.getIn(["jobs", "windows", "if"]), {
		github: { event_name: event },
		inputs: { should_skip: "false", tooling_changed: "true", windows_changed: changed },
	});
}

void test("server, documentation, release notes and instructions keep Windows verification in the queue", () => {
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
	for (const event of ["merge_group", "push", "workflow_dispatch"]) {
		assert.equal(windows(paths, event), "true", event);
	}
	assert.equal(windows(paths, "pull_request", "true"), "true");
	assert.equal(windows(paths, "pull_request", ""), "true");
	assert.equal(windows(paths, "pull_request", "false", ""), "true");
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

// The Windows leg uses the tooling scope, so a file of an app must match that filter to start it.
void test("a file of an app that Node runs starts the Windows leg, and its page code does not", () => {
	const toolingFilter = filters.get("tooling", true);
	assert.ok(isSeq(toolingFilter));
	const tooling = asArray(toolingFilter.toJSON(), "tooling paths").map((pattern) =>
		asString(pattern, "tooling path"),
	);
	const starts = (file: string) =>
		tooling.some((pattern) => minimatch(file, pattern, { dot: true }));
	for (const app of ["webapp", "extension"]) {
		for (const file of ["package.json", "tsconfig.json", "vite.config.ts", ".storybook/main.ts"]) {
			assert.ok(existsSync(`${app}/${file}`), `${app}/${file}`);
			assert.ok(starts(`${app}/${file}`), `${app}/${file}`);
		}
		assert.ok(!starts(`${app}/src/component.tsx`), app);
	}
	assert.ok(starts("webapp/scripts/export-assets.ts"));
});

function alertCases(outputs: Record<string, string>) {
	return evaluate(cicd.getIn(["jobs", "Quality", "with", "alert_rules_changed"]), {
		needs: { "detect-changes": { outputs } },
	});
}

void test("only a change that promtool can judge differently runs the alert rule cases", async () => {
	const alertFilter = filters.get("alert-rules", true);
	const toolingFilter = filters.get("tooling", true);
	assert.ok(isSeq(alertFilter) && isSeq(toolingFilter));
	const matches = (list: typeof alertFilter, file: string) =>
		asArray(list.toJSON(), "paths").some((pattern) =>
			minimatch(file, asString(pattern, "path"), { dot: true }),
		);
	const known = { "quality-config": "false", unfiltered: "false" };
	const script = await readFile("scripts/check-alert-rules.ts", "utf8");
	const files = [...script.matchAll(/^const \w+File = "(?<name>hephaestus-alerts[^"]*)";$/gmu)].map(
		(match) => `deploy/chart/hephaestus/files/${match.groups?.name ?? ""}`,
	);
	assert.equal(files.length, 2, "the rules and their cases");
	for (const file of [...files, "scripts/check-alert-rules.ts"]) {
		assert.ok(existsSync(file), file);
		assert.ok(matches(alertFilter, file), file);
		// The cases run on the tooling leg, so the same file must start that leg.
		assert.ok(matches(toolingFilter, file), file);
	}
	assert.ok(!matches(alertFilter, "docs/admin/alert-rules.mdx"));
	assert.equal(alertCases({ ...known, "alert-rules": "false" }), "false");
	assert.equal(alertCases({ ...known, "alert-rules": "true" }), "true");
	assert.equal(alertCases(known), "true", "a missing selection runs the cases");
	assert.equal(alertCases({ ...known, "alert-rules": "false", unfiltered: "true" }), "true");
	assert.equal(alertCases({ ...known, "alert-rules": "false", "quality-config": "true" }), "true");
	assert.equal(
		quality.getIn(["on", "workflow_call", "inputs", "alert_rules_changed", "default"]),
		"true",
	);
});

function generators(event: string, outputs: Record<string, string>) {
	return evaluate(cicd.getIn(["jobs", "Quality", "with", "client_generators_changed"]), {
		github: { event_name: event },
		needs: {
			"detect-changes": {
				outputs: {
					"client-generators": "false",
					unfiltered: "false",
					"release-candidate": "false",
					...outputs,
				},
			},
		},
	});
}

void test("a pull request and a merge group run the client generators when an input changes, and a release always does", () => {
	for (const event of ["pull_request", "merge_group"]) {
		assert.equal(generators(event, {}), "false", event);
		for (const selected of ["client-generators", "unfiltered", "release-candidate"]) {
			assert.equal(generators(event, { [selected]: "true" }), "true", `${event}: ${selected}`);
		}
	}
});

void test("each script and action that the client generator job runs selects it", async () => {
	const listed = filters.get("client-generators", true);
	assert.ok(isSeq(listed));
	const globs = asArray(listed.toJSON(), "generator paths").map((glob) =>
		asString(glob, "generator path"),
	);
	const inputs = new Set<string>();
	for (const entry of [
		"scripts/check-client-generators.ts",
		"scripts/check-client-generators.test.ts",
		// setup-ci-tool runs this script.
		"scripts/ci-tool.ts",
	]) {
		for (const file of await importClosure(entry)) {
			inputs.add(file);
		}
	}
	const pending = [String(quality.getIn(["jobs", "client-generators"], true))];
	for (const source of pending) {
		for (const { groups } of source.matchAll(/\.\/(?<action>\.github\/actions\/[\w-]+)/gu)) {
			const file = `${asString(groups?.action, "action path")}/action.yml`;
			if (!inputs.has(file)) {
				inputs.add(file);
				pending.push(await readFile(file, "utf8"));
			}
		}
	}
	assert.ok(inputs.has(".github/actions/docker-hub-mirror/action.yml"));
	for (const file of inputs) {
		assert.ok(
			globs.some((glob) => minimatch(file, glob, { dot: true })),
			file,
		);
	}
});
