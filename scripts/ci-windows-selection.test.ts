import assert from "node:assert/strict";
import { existsSync } from "node:fs";
import { readFile } from "node:fs/promises";
import path from "node:path";
import { test } from "node:test";

import { data, Evaluator, Lexer, Parser } from "@actions/expressions";
import { minimatch } from "minimatch";
import { isMap, isSeq, parseDocument } from "yaml";

import { importClosure } from "./ci-contract-support.ts";
import { asArray, asRecord, asString } from "./lib/json.ts";
import { output as commandOutput } from "./lib/process.ts";

const cicd = parseDocument(await readFile(".github/workflows/cicd.yml", "utf8"));
const quality = parseDocument(await readFile(".github/workflows/ci-quality-gates.yml", "utf8"));
const steps = cicd.getIn(["jobs", "detect-changes", "steps"]);
assert.ok(isSeq(steps));
const filter = steps.items.find((step) => isMap(step) && step.get("id") === "filter");
assert.ok(isMap(filter));
assert.equal(filter.getIn(["with", "predicate-quantifier"]), "some-with-excludes");
const filters = parseDocument(asString(filter.getIn(["with", "filters"]), "path filters"));
// paths-filter uses picomatch; these paths, braces and ** globs share minimatch's dotfile semantics.
const matchesAny = (file: string, globs: string[]) =>
	globs.some((glob) => minimatch(file, glob, { dot: true }));

/** Whether the named path filter selects any of the paths. */
function selects(name: string, paths: string[]): boolean {
	const listed = filters.get(name, true);
	assert.ok(isSeq(listed), name);
	const patterns = asArray(listed.toJSON(), name).map((pattern) => asString(pattern, name));
	const excluded = patterns
		.filter((pattern) => pattern.startsWith("!"))
		.map((pattern) => pattern.slice(1));
	const included = patterns.filter((pattern) => !pattern.startsWith("!"));
	return paths.some((file) => matchesAny(file, included) && !matchesAny(file, excluded));
}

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

/** What the change detection gives a job's selection for the paths. */
function detected(
	name: "windows" | "clean-install" | "tooling",
	paths: string[],
	selection?: string,
) {
	return {
		[name]: evaluate(cicd.getIn(["jobs", "detect-changes", "outputs", name]), {
			steps: {
				filter: {
					outputs: {
						"windows-scripts": String(selects("windows-scripts", paths)),
						[name]: selection ?? String(selects(name, paths)),
					},
				},
			},
		}),
		"quality-config": String(selects("quality-config", paths)),
		unfiltered: "false",
	};
}

function windows(paths: string[], outputs: Record<string, string> = {}, selection?: string) {
	return evaluate(quality.getIn(["jobs", "windows", "if"]), {
		inputs: {
			should_skip: "false",
			tooling_changed: evaluate(cicd.getIn(["jobs", "Quality", "with", "tooling_changed"]), {
				needs: {
					"detect-changes": {
						outputs: { ...detected("tooling", paths), ...outputs },
					},
				},
			}),
			windows_changed: evaluate(cicd.getIn(["jobs", "Quality", "with", "windows_changed"]), {
				needs: {
					"detect-changes": { outputs: { ...detected("windows", paths, selection), ...outputs } },
				},
			}),
		},
	});
}

function cleanInstall(paths: string[], outputs: Record<string, string> = {}, selection?: string) {
	return evaluate(quality.getIn(["jobs", "clean-install", "if"]), {
		inputs: {
			should_skip: "false",
			tooling_changed: evaluate(cicd.getIn(["jobs", "Quality", "with", "tooling_changed"]), {
				needs: {
					"detect-changes": {
						outputs: { ...detected("tooling", paths), ...outputs },
					},
				},
			}),
			verified_legs: "[]",
			clean_install_changed: evaluate(
				cicd.getIn(["jobs", "Quality", "with", "clean_install_changed"]),
				{
					needs: {
						"detect-changes": {
							outputs: { ...detected("clean-install", paths, selection), ...outputs },
						},
					},
				},
			),
		},
	});
}

const jobInput = (name: string) =>
	quality.getIn(["on", "workflow_call", "inputs", name, "default"]);

void test("a change that behaves the same on every system does not start the Windows leg", () => {
	const paths = [
		"server/application/src/main/java/Example.java",
		"server/application/src/test/resources/fixture.json",
		"webapp/src/component.tsx",
		"extension/src/component.tsx",
		"deploy/chart/hephaestus/values.yaml",
		".github/workflows/release.yml",
		"docs/contributor/ci-cd.mdx",
		".changeset/example.md",
		"README.md",
		"AGENTS.md",
		"webapp/AGENTS.md",
	];
	assert.equal(windows(paths), "false");
	// No clause reads the event, so a merge group selects the leg as its pull requests did.
	assert.ok(!String(quality.getIn(["jobs", "windows", "if"])).includes("event_name"));
	assert.equal(windows(paths, { unfiltered: "true" }), "true", "a whole run or an unnamed path");
	assert.equal(windows(paths, {}, ""), "true", "a missing selection");
	assert.equal(jobInput("windows_changed"), "true");
});

void test("scripts, tool settings, packages and unknown paths start the Windows leg in a mixed change", () => {
	for (const file of [
		"scripts/check-toolchain.ts",
		"figma-plugin/build.ts",
		"webapp/package.json",
		"webapp/vite.config.ts",
		"webapp/tools/oxlint/index.ts",
		".github/workflows/ci-quality-gates.yml",
		".github/actions/setup-toolchain/action.yml",
		".vite-hooks/pre-push",
		".vale/words.json",
		"package.json",
		"pnpm-lock.yaml",
		"pnpm-workspace.yaml",
		"vite.config.ts",
		"new-tool.config.ts",
		"new-folder/tool.ts",
		// These trees are left out, but the leg runs their scripts and suites.
		"docs/src/lib/migration-entries.test.ts",
		"docs/package.json",
		"server/application/src/test/resources/integration/scm/sarif/schema.test.ts",
		"docker/agents/pi/tools.ts",
	]) {
		assert.equal(windows(["docs/contributor/ci-cd.mdx", file]), "true", file);
		assert.equal(windows([file], { "light-tier": "true" }), "false", `${file}: light tier`);
		assert.equal(windows([file], { "draft-tier": "true" }), "false", `${file}: draft tier`);
	}
});

void test("each package, patch and script of a first install starts the clean install", async () => {
	const workspace: unknown = parseDocument(await readFile("pnpm-workspace.yaml", "utf8")).toJS();
	const packages = asArray(asRecord(workspace, "workspace").packages, "workspace packages").map(
		(folder) => path.posix.join(asString(folder, "workspace package"), "package.json"),
	);
	assert.ok(packages.includes("package.json") && packages.includes("webapp/package.json"));
	const { prepare } = asRecord(
		asRecord(JSON.parse(await readFile("package.json", "utf8")), "package.json").scripts,
		"scripts",
	);
	assert.equal(prepare, "node scripts/enable-hooks.ts");
	const inputs = [
		...packages,
		"pnpm-lock.yaml",
		"pnpm-workspace.yaml",
		".npmrc",
		".pnpmfile.cjs",
		"patches/example.patch",
		"vite.config.ts",
		".vite-hooks/pre-push",
		".github/workflows/ci-quality-gates.yml",
		...(await importClosure("scripts/enable-hooks.ts")),
		...(await importClosure("scripts/check-toolchain.ts")),
		// check-toolchain.ts loads this file at run time, so its own imports do not name it.
		...(await importClosure("vite.config.ts")),
		".oxfmtrc.json",
	];
	for (const file of inputs) {
		assert.equal(cleanInstall([file]), "true", file);
	}
	const others = [
		"scripts/check-prose.ts",
		"docs/contributor/ci-cd.mdx",
		"webapp/src/component.tsx",
	];
	assert.equal(cleanInstall(others), "false");
	assert.equal(cleanInstall(others, { unfiltered: "true" }), "true");
	assert.equal(cleanInstall(others, {}, ""), "true", "a missing selection");
	assert.equal(jobInput("clean_install_changed"), "true");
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

function variants(outputs: Record<string, string>) {
	return evaluate(cicd.getIn(["jobs", "Kubernetes", "with", "variants"]), {
		needs: { "detect-changes": { outputs } },
	});
}

function pathsOf(name: string) {
	const listed = filters.get(name, true);
	assert.ok(isSeq(listed), name);
	const globs = asArray(listed.toJSON(), name).map((glob) => asString(glob, `${name} path`));
	const included = globs.filter((glob) => !glob.startsWith("!"));
	const excluded = globs.filter((glob) => glob.startsWith("!")).map((glob) => glob.slice(1));
	return {
		included,
		excluded,
		matches: (file: string) =>
			included.some((glob) => minimatch(file, glob, { dot: true })) &&
			!excluded.some((glob) => minimatch(file, glob, { dot: true })),
	};
}

void test("a file that decides the isolation of a sandbox runs the lowest minor and Calico", async () => {
	const narrow = pathsOf("cluster-variants");
	const stage = pathsOf("kubernetes");
	const chart = "deploy/chart/hephaestus";
	const java = "server/application/src/main/java/de/tum/cit/aet/hephaestus";
	for (const file of [
		...(await importClosure("scripts/sandbox-isolation.ts")),
		// The isolation script reads these four by name and runs them in the sandbox.
		"scripts/sandbox-isolation-hold.ts",
		"scripts/sandbox-isolation-listen.ts",
		"scripts/sandbox-isolation-listening.ts",
		"scripts/sandbox-isolation-probe.ts",
		"scripts/kubernetes-cluster.ts",
		"scripts/host-firewall.ts",
		...(await importClosure("scripts/prepare-kubernetes-runner.ts")),
		"scripts/lib/ci-tool-catalog.ts",
		"scripts/lib/ci-tool-resolver.ts",
		`${chart}/values.yaml`,
		`${chart}/profiles/dev.yaml`,
		`${chart}/profiles/small.yaml`,
		`${chart}/templates/networkpolicy.yaml`,
		`${chart}/templates/sandbox.yaml`,
		`${chart}/templates/sandbox-templates.yaml`,
		"deploy/platform/k3s-agent-sandbox.yaml",
		"docker/agents/pi/Dockerfile",
		"docker/postgres/Dockerfile",
		`${java}/agentruns/gateway/SandboxGatewayConnector.java`,
		`${java}/agentruns/gateway/SandboxGatewayPeerValve.java`,
		`${java}/agentruns/gateway/SandboxGatewayProperties.java`,
		`${java}/agentruns/sandbox/SandboxProperties.java`,
		`${java}/mentor/gateway/CompositionController.java`,
		"server/application/src/main/resources/application.yml",
		// The `small` profile, the external PostgreSQL or Calico's host name gives these classes another value.
		`${java}/accounts/auth/AuthProperties.java`,
		`${java}/agentruns/AgentCapacityProperties.java`,
		`${java}/agentruns/job/AgentProperties.java`,
		`${java}/operations/release/ReleaseProperties.java`,
		`${java}/platform/backup/BackupScheduleProperties.java`,
		`${java}/platform/persistence/DatabaseVolumeProperties.java`,
		`${java}/platform/web/ApplicationProperties.java`,
		`${java}/platform/web/CorsProperties.java`,
		`${java}/work/scm/domain/workdir/GitRepositoryProperties.java`,
		`${java}/workspaces/addresses/PublicWorkspaceHostProperties.java`,
		// The node images and the version of Calico.
		".github/workflows/ci-kubernetes.yml",
		".github/actions/docker-hub-mirror/k3s-registries.yaml",
		".github/actions/setup-kubernetes-tools/action.yml",
		".github/ci-tools/kind.json",
	]) {
		assert.ok(existsSync(file), file);
		assert.ok(narrow.matches(file), file);
	}

	const tracked = await commandOutput("git", ["ls-files"]);
	const files = tracked.split("\n");
	for (const glob of [...narrow.included, ...narrow.excluded]) {
		assert.ok(
			files.some((file) => minimatch(file, glob, { dot: true })),
			`${glob} names no file`,
		);
	}
	// The legs run inside the stage, so each selected file must also start it.
	for (const file of files.filter((name) => narrow.matches(name))) {
		assert.ok(stage.matches(file), file);
	}

	// Each Java file that this test names must run it, or a move of the file would fail the next change instead.
	const tooling = pathsOf("tooling");
	for (const file of files.filter((name) => name.endsWith(".java") && narrow.matches(name))) {
		assert.ok(tooling.matches(file), file);
	}

	// The two clusters install neither the dashboards nor the alert rules, which the filter leaves out.
	const { observability } = asRecord(
		parseDocument(await readFile(`${chart}/values.yaml`, "utf8")).toJSON(),
		"values",
	);
	const { alertRules, dashboards, stack } = asRecord(observability, "observability");
	assert.equal(asRecord(alertRules, "alertRules").configMap, false);
	assert.equal(asRecord(alertRules, "alertRules").prometheusRule, false);
	assert.equal(asRecord(dashboards, "dashboards").namespace, "");
	assert.equal(asRecord(stack, "stack").enabled, false);
	const upgrade = pathsOf("chart-upgrade");
	assert.ok(upgrade.matches(`${chart}/values.yaml`));
	assert.ok(!upgrade.matches(`${chart}/files/hephaestus-alerts.yml`));
	assert.ok(!upgrade.matches(`${chart}/files/hephaestus-alerts.test.yml`));
	for (const profile of ["dev", "small"]) {
		const values = parseDocument(await readFile(`${chart}/profiles/${profile}.yaml`, "utf8"));
		assert.equal(values.has("observability"), false, profile);
	}

	for (const file of [
		`${java}/connections/provider/slack/client/SlackProperties.java`,
		"server/application/src/main/resources/agent/turn.ts",
	]) {
		assert.ok(stage.matches(file) && existsSync(file) && !narrow.matches(file), file);
		assert.ok(tooling.matches(file), file);
	}

	// Only the latest k3s runs what these two packages do: the turn drills call the model through the
	// proxy, and the release history drill reads the revisions of the rollouts.
	for (const name of ["aimodels/proxy", "operations/release/kubernetes"]) {
		const members = files.filter((file) => file.startsWith(`${java}/${name}/`));
		assert.ok(members.length > 0, name);
		for (const file of members) {
			assert.ok(stage.matches(file) && !narrow.matches(file), file);
			assert.ok(tooling.matches(file), file);
			assert.equal(pathsOf("release-history").matches(file), name.startsWith("operations/"), file);
		}
	}
});

void test("a missing selection runs the lowest minor and Calico", () => {
	assert.equal(variants({ "cluster-variants": "false", unfiltered: "false" }), "false");
	assert.equal(variants({ "cluster-variants": "true", unfiltered: "false" }), "true");
	assert.equal(variants({ "cluster-variants": "false", unfiltered: "true" }), "true");
	assert.equal(variants({ "cluster-variants": "", unfiltered: "false" }), "true");
	assert.equal(variants({ unfiltered: "false" }), "true");
	const selected = cicd.getIn(["jobs", "detect-changes", "outputs", "cluster-variants"]);
	for (const value of ["true", "false", ""]) {
		const filtered = { filter: { outputs: { "cluster-variants": value } } };
		assert.equal(evaluate(selected, { steps: filtered }), value);
	}
});
