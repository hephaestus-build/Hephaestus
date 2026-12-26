import path from "node:path";

import { defineConfig } from "vite-plus";

import { asStringArray } from "./scripts/lib/json.ts";
import {
	agentStaticGates,
	appStaticGates,
	changesetGates,
	docsStaticGates,
	extensionGates,
	formatGlobs,
	oxlintTargets,
	serverStaticGates,
	webappGates,
} from "./scripts/lib/push-gates.ts";
import { readJsonc } from "./webapp/tools/jsonc.ts";

const formatConfig = readJsonc(new URL(".oxfmtrc.json", import.meta.url));
const fmt = {
	...formatConfig,
	ignorePatterns: [
		...asStringArray(formatConfig.ignorePatterns, ".oxfmtrc.json#ignorePatterns"),
		"**/*.md",
		"**/*.html",
	],
};

// The one home of every repository command; `package.json` keeps only `prepare`, which pnpm runs
// itself. A cached task owns its command and its verdict is a pure function of tracked files;
// anything that spawns outside the tree, reads the environment, runs tests or has side effects is
// uncached. `scripts/check-runner-contract.ts` proves the runner facts this file relies on.
const run = (
	command: string | string[],
	{ cwd, dependsOn = [] }: { cwd?: string; dependsOn?: string[] } = {},
) => ({ command, cwd, dependsOn, cache: false as const });
type CacheableCommand<Command extends string> = Command extends
	| `${string}vp ${"run" | "exec"}${string}`
	| `${string}tsc${"" | ` ${string}`}`
	? never
	: Command;
// pnpm rewrites node_modules/.modules.yaml on every install; no verdict reads it.
const cached = <Command extends string>(command: CacheableCommand<Command>) => ({
	command,
	cache: { input: [{ auto: true }, "!node_modules/.modules.yaml"] },
});
// For a verdict the tracker cannot see through a subprocess: the inputs are named. A cached task
// runs with a filtered environment, so anything the command reads from it is named in `env` and
// becomes part of the fingerprint.
const cachedOn = <Command extends string>(
	command: CacheableCommand<Command>,
	input: string[],
	{ env = [], dependsOn = [] }: { env?: string[]; dependsOn?: string[] } = {},
) => ({ command, cache: { input, output: [], env }, dependsOn });
// A rejection nothing exercises stops rejecting: these four calls must not compile.
// @ts-expect-error `vp run <task>` resolves to another node, which the runner never caches
void cached("vp run check");
// @ts-expect-error `vp exec` runs a bundled binary the runner does not fingerprint, wherever it sits
void cachedOn("node scripts/x.ts && vp exec oxlint .", ["package.json"]);
// @ts-expect-error TypeScript 7 compiles in a native program. On macOS the tracker does not see
// what it reads, so a cached verdict replays after an edit. A list of inputs goes stale at the next
// import across trees.
void cached("tsc -p tsconfig.json --noEmit");
// @ts-expect-error a bare `tsc` is the same compiler
void cached("tsc");
// Each `tsc` type check runs every time.
const tsc = (project: string) => run(`tsc -p ${project} --noEmit`);
// No command of its own: runs its dependencies in parallel and fails when any of them fails.
const group = (dependsOn: readonly string[]) => ({
	command: [],
	dependsOn: [...dependsOn],
	cache: false as const,
});

const quoted = (globs: readonly string[]) => globs.map((glob) => `'${glob}'`).join(" ");
const webappSources = quoted(formatGlobs.webapp);
const extensionSources = quoted(formatGlobs.extension);
const agentSources = quoted(formatGlobs.agents);
const loadSources = quoted(formatGlobs.load);
const docsSources = quoted(formatGlobs.docs);
// Two passes: a negation applies to the whole invocation, so `!*/**` would also drop the nested set.
const rootConfigSources = `${quoted(formatGlobs.rootConfig)} '!*/**'`;
const nestedConfigSources = quoted(formatGlobs.nestedConfig);
const chartConfigSources = quoted(formatGlobs.chartConfig);
const alertRuleSources = quoted(formatGlobs.alertRules);
// `as const` keeps the command a literal type, so `cached` can still read what it runs.
const configFormatCommand = (mode: "--check" | "--write") =>
	`vp fmt ${mode} ${rootConfigSources} && vp fmt ${mode} ${nestedConfigSources} && vp fmt ${mode} ${chartConfigSources} && vp fmt ${mode} ${alertRuleSources}` as const;
// Decided when the config loads; a command never uses shell expansion.
const oxlintFormat = process.env.GITHUB_ACTIONS === "true" ? "-f github " : "";

// The docs lint's file set, plus the trees markdownlint reaches outside `docs/`, read from its own
// config so the fingerprint cannot miss a scope change.
const markdownlintConfig = readJsonc(new URL("docs/.markdownlint-cli2.jsonc", import.meta.url));
const markdownScope = asStringArray(markdownlintConfig.globs, "docs/.markdownlint-cli2.jsonc#globs")
	.filter((glob) => glob.startsWith("../"))
	.map((glob) => path.posix.normalize(`docs/${glob}`));
const docsLintInputs = [
	"docs/**",
	"!docs/dist/**",
	"!docs/.astro/**",
	"!docs/node_modules/**",
	...markdownScope,
	"webapp/tools/oxlint/**",
	".oxlintrc.json",
	"oxlint.react.jsonc",
	"oxlint.app.jsonc",
	"tsconfig.json",
	"pnpm-lock.yaml",
];

const gradlew = "node scripts/run-gradlew.ts";
// server/gradle.properties allows two workers, for a contributor's machine. A GitHub runner has four cores.
const serverGateWorkers = process.env.GITHUB_ACTIONS === "true" ? " --max-workers=4" : "";
// `test:tooling` and `test:agents` can split across jobs with Node's own file sharding. CI runs them as shard
// `1/1`, which is the whole of each (ci-cd.mdx § Parallelism and concurrency). Unset, each suite runs whole too.
const nodeTestShard = process.env.HEPHAESTUS_NODE_TEST_SHARD ?? "";
if (nodeTestShard !== "" && !/^[1-9]\d*\/[1-9]\d*$/u.test(nodeTestShard)) {
	throw new Error(`HEPHAESTUS_NODE_TEST_SHARD must be <index>/<total>, not '${nodeTestShard}'`);
}
// Each native test file can start subprocesses. Bound file workers independently of task concurrency:
// the suites run beside each other locally. A CI job runs one of them at a time, on four cores.
const nodeTestConcurrency = nodeTestShard !== "" || process.env.GITHUB_ACTIONS === "true" ? 4 : 2;
const nodeTestFiles = `--test-concurrency=${nodeTestConcurrency}${nodeTestShard === "" ? "" : ` --test-shard=${nodeTestShard}`}`;
// The web app's unit tests take the same shard with Vitest's own sharding. Each shard writes a blob report
// without the coverage floors; ci:webapp-test-report merges them and checks the floors on the whole
// suite (docs/contributor/testing.mdx § Web app coverage).
const webappTestShard = nodeTestShard === "" ? "1/1" : nodeTestShard;
// The story tests take it too. The last shard also runs the check that is no story.
const [shardIndex, shardTotal] = webappTestShard.split("/");
const noCoverageFloors = ["statements", "branches", "functions", "lines"]
	.map((metric) => `--coverage.thresholds.${metric}=0`)
	.join(" ");
// The gates, by the tree they judge. `quality` runs all of them; each CI job runs one tree's set.
const policyGates = [
	"gate:toolchain",
	"gate:owned-code",
	"gate:runner-contract",
	"gate:lint-contract",
	"gate:agent-runtime-pins",
	"gate:dependency-baseline",
	"gate:changesets",
	"gate:instructions",
	"gate:prose",
	"gate:contracts",
	"gate:env",
	"gate:quarantine",
	"gate:test-faults",
	"gate:no-legacy",
	"gate:docs-addresses",
	"gate:api-pagination",
	"gate:promise-inputs",
	"gate:architecture-debt",
	"gate:configuration-reference",
	"gate:shell",
];
const serverGates = [...serverStaticGates, "gate:server"];
const agentGates = ["gate:agents", "gate:agent-tests"];
const docsGates = [
	"gate:docs",
	"gate:diagrams",
	"gate:system-diagrams",
	"gate:docs-pages",
	"gate:adr-confirmation",
];
const loadGates = ["gate:load-format"];
// A change to any tree can break these.
const repositoryGates = ["gate:adr-confirmation", "gate:no-legacy", "gate:docs-addresses"];
const checkTasks = [
	...policyGates,
	...serverGates,
	...webappGates,
	...extensionGates,
	...agentGates,
	...docsGates,
	...loadGates,
];
// What the Windows runner cannot run: Gradle against a JDK it does not provision, and the
// agent specs, which run the Linux sandbox runtime. Everything else is expected to pass there; a
// gate that fails on Windows is a portability defect, not a reason to add it here.
const linuxOnly = new Set(["gate:server", "gate:agent-tests"]);

export default defineConfig({
	fmt,
	defaultPackage: "./webapp",
	run: {
		tasks: {
			// `check` and `verify` are the names people type; `quality` and `verification` are the
			// graphs they run.
			check: group(["quality"]),
			verify: group(["verification"]),
			quality: group(checkTasks),
			// Each leg saturates the machine on its own, so they run one after another.
			verification: run([
				"vp run quality",
				"vp run test:evals",
				"vp run verification:webapp-tests",
				"vp run verification:storybook-tests",
				"vp run verification:extension-tests",
				"vp run verification:server-tests",
				"vp run verification:webapp-build",
				"vp run verification:storybook-build",
				"vp run verification:extension-build",
				"vp run verification:docs-build",
			]),
			"check:affected": run("node scripts/check-affected.ts"),
			"check:push": run("node scripts/check-push.ts"),

			// Formatting
			format: group([
				"format:java:changed",
				"format:webapp",
				"format:extension",
				"format:agents",
				"format:load",
				"format:docs",
				"format:config",
			]),
			"format:check": group([
				"format:java:check",
				"gate:webapp-format",
				"gate:extension-format",
				"gate:agents-format",
				"gate:load-format",
				"gate:docs-format",
				"gate:config-format",
			]),
			"format:java": run(`${gradlew} :spotlessApply :application:spotlessApply --quiet`),
			// `format` starts Gradle only where scripts/format-java-changed.ts needs Spotless.
			"format:java:changed": run("node scripts/format-java-changed.ts"),
			"format:java:check": run(`${gradlew} :spotlessCheck :application:spotlessCheck --quiet`),
			"format:webapp": run(`vp fmt --write ${webappSources}`),
			"format:webapp:check": group(["gate:webapp-format"]),
			"format:extension": run(`vp fmt --write ${extensionSources}`),
			"format:extension:check": group(["gate:extension-format"]),
			"format:agents": run(`vp fmt --write ${agentSources}`),
			"format:agents:check": group(["gate:agents-format"]),
			"format:load": run(`vp fmt --write ${loadSources}`),
			"format:load:check": group(["gate:load-format"]),
			"format:docs": run(`vp fmt --write ${docsSources}`),
			"format:docs:check": group(["gate:docs-format"]),
			"format:config": run(configFormatCommand("--write")),
			"format:config:check": group(["gate:config-format"]),

			// Lint and typecheck
			lint: group([
				"lint:java",
				"lint:webapp",
				"lint:extension",
				"gate:agents-lint",
				"gate:docs-lint",
			]),
			typecheck: group([
				"typecheck:webapp",
				"typecheck:extension",
				"gate:scripts-typecheck",
				"gate:agents-typecheck",
			]),
			"lint:java": run(`${gradlew} :application:pmdMain :application:pmdTest --quiet`),
			"lint:java:report": run(
				`${gradlew} :application:pmdMain :application:pmdTest && echo 'Reports: server/application/build/reports/pmd/main.html and test.html'`,
			),
			"lint:webapp": run("vp -C webapp lint ."),
			"lint:webapp:fix": run("vp -C webapp lint --fix ."),
			"lint:extension": run("vp -C extension lint ."),
			"lint:extension:fix": run("vp -C extension lint --fix ."),
			"lint:agents": group(["gate:agents-lint"]),
			"lint:agents:fix": run(`vp exec oxlint --fix ${oxlintTargets.join(" ")}`),
			// The SPA and the extension have no separate `tsc` leg: the root config turns `typeAware` and
			// `typeCheck` on, so the lint half of each tree's gate is also its type check.
			"typecheck:webapp": group(["gate:webapp"]),
			"typecheck:extension": group(["gate:extension"]),
			"typecheck:scripts": group(["gate:scripts-typecheck"]),
			"typecheck:agents": group(["gate:agents-typecheck"]),
			"check:webapp": run("vp -C webapp check"),
			"fix:webapp": run("vp -C webapp check --fix"),
			"check:extension": group(extensionGates),
			"fix:extension": run("vp -C extension check --fix"),
			"check:agents": group(["gate:agents"]),
			"fix:agents": run(["vp run format:agents", "vp run format:config", "vp run lint:agents:fix"]),

			// Repository policy
			"gate:toolchain": run("node scripts/check-toolchain.ts"),
			"gate:shell": run("node scripts/check-shell.ts"),
			"sync:toolchain-pins": run("node scripts/sync-toolchain-pins.ts"),
			"gate:runner-contract": run("node --test scripts/check-runner-contract.ts"),
			"gate:lint-contract": run("node --test scripts/check-lint-contract.ts"),
			"gate:agent-runtime-pins": cached("node scripts/check-agent-runtime-pins.ts"),
			// Git lists the lockfiles in a child process. On macOS the tracker does not see what it finds.
			"gate:dependency-baseline": run("node scripts/check-dependency-baseline.ts"),
			"gate:env": run(
				"node scripts/check-env-roles.ts && node --test scripts/check-env-roles.test.ts",
			),
			"gate:configuration-reference": run(
				"node scripts/check-configuration-reference.ts && node --test scripts/check-configuration-reference.test.ts",
			),
			"gate:contracts": run(
				"node scripts/validate-source-use-contracts.ts && node scripts/check-source-use-contract-immutability.ts && node --test scripts/check-source-use-contract-immutability.test.ts",
			),
			"gate:prose": run("node --test scripts/check-prose.test.ts && node scripts/check-prose.ts"),
			"gate:quarantine": run(
				"node --test scripts/check-quarantine.test.ts && node scripts/check-quarantine.ts",
			),
			"gate:test-faults": run(
				"node --test scripts/check-test-faults.test.ts && node scripts/check-test-faults.ts",
			),
			"report:test-faults": run("node scripts/check-test-faults.ts --report"),
			"gate:no-legacy": run(
				"node --test scripts/check-no-legacy.test.ts && node scripts/check-no-legacy.ts",
			),
			// Every docs address in the repository against the docs source, without a build; the docs
			// build checks the same addresses against the built site.
			"gate:docs-addresses": run("node scripts/check-docs-addresses.ts --source"),
			"lint:prose": run("node scripts/check-prose.ts"),
			"report:prose": run("node scripts/report-prose.ts"),
			"gate:instructions": run(
				"node scripts/check-agent-instructions.ts && node scripts/check-docs-page-paths.ts && node --test scripts/check-agent-instructions.test.ts scripts/check-docs-page-paths.test.ts",
			),
			"gate:changesets": run(
				`node scripts/verify-changesets.ts --local && node --test --test-concurrency=${nodeTestConcurrency} scripts/verify-changesets.test.ts scripts/sync-release-version.test.ts`,
			),

			// Gradle owns Java task inputs and cached outputs; Vite starts it once per quality run.
			"gate:java-nullness": run(
				"node scripts/check-java-nullness.ts && node --test scripts/check-java-nullness.test.ts",
			),
			"gate:server": run(
				`${gradlew} :spotlessCheck :application:spotlessCheck :application:pmdMain :application:pmdTest --quiet --continue${serverGateWorkers}`,
			),
			// After `gate:server`: one Gradle build per checkout. `pmdTest` compiled the tests there, so
			// this reports what that compile found.
			"gate:server-test-analysis": run(`${gradlew} :application:compileTestJava --quiet`, {
				dependsOn: ["gate:server"],
			}),
			"gate:pmd-canary": run("node scripts/check-pmd-canary.ts"),
			"gate:api-compatibility": run("node scripts/check-api-compatibility.ts"),
			"gate:openapi-lint": run(
				"node --test scripts/check-openapi-lint.test.ts && node scripts/check-openapi-lint.ts",
			),
			// Docker and a JDK, then two generators and two compilers: CI runs it when its inputs change.
			"gate:client-generators": run(
				"node --test scripts/check-client-generators.test.ts && node scripts/check-client-generators.ts",
			),
			"gate:public-contract": run(
				"node --test scripts/check-public-contract.test.ts && node scripts/check-public-contract.ts",
			),
			"gate:api-pagination": run(
				"node --test scripts/check-api-pagination.test.ts && node scripts/check-api-pagination.ts",
			),
			"gate:promise-inputs": run(
				"node --test scripts/check-promise-inputs.test.ts && node scripts/check-promise-inputs.ts",
			),
			"gate:api-operation-classification": run(
				"node --test scripts/check-api-operation-classification.test.ts && node scripts/check-api-operation-classification.ts",
			),
			"gate:architecture-debt": run(
				"node --test scripts/check-architecture-debt.test.ts && node scripts/check-architecture-debt.ts && node --test scripts/check-module-borders.test.ts && node scripts/check-module-borders.ts && node --test scripts/check-moved-literals.test.ts && node scripts/check-moved-literals.ts",
			),
			"test:server:selection": run("node scripts/verify-server-test-selection.ts"),
			"test:server:unit": run(
				`${gradlew} :application:test :application:jacocoTestCoverageVerification`,
			),
			"test:server:architecture": run(`${gradlew} :application:architectureTest`),
			"test:server:verification": run(`${gradlew} :application:verification`),
			// Gradle reads the CI shard from the environment; locally the whole tier runs.
			"test:server:integration": run("node scripts/test-server-integration.ts"),
			"test:server:mutation": run("node scripts/run-security-mutations.ts"),
			"test:postgres-restore": run("node scripts/postgres-backup-restore-test.ts"),
			"test:postgres-pitr": run("node scripts/postgres-pitr-test.ts"),
			"test:postgres-init": run("node scripts/postgres-init-test.ts"),

			// Webapp
			// `vp check` is format plus lint; the format half is `gate:webapp-format`, so one failure
			// stays one verdict.
			"gate:webapp": cached("vp -C webapp check --no-fmt"),
			"gate:webapp-api-typecheck": tsc("webapp/tsconfig.api.json"),
			"gate:webapp-format": cached(`vp fmt --check ${webappSources}`),
			"gate:components": run([
				"node scripts/check-presentational-components.ts",
				"node --test scripts/check-presentational-components.test.ts",
				"node scripts/check-webapp-areas.ts",
				"node --test scripts/check-webapp-areas.test.ts",
				"node scripts/check-theme-tokens.ts",
				"node --test scripts/check-theme-tokens.test.ts",
				"node scripts/owned-interaction-ledger.ts --check",
				"node --test scripts/owned-interaction-ledger.test.ts",
			]),
			"gate:stories": cached(
				"node scripts/check-story-prose.ts && node scripts/check-story-states.ts && node scripts/check-primitive-stories.ts",
			),
			"verification:webapp-tests": group(["test:webapp"]),
			"test:webapp": run("vp run --filter webapp test"),
			"test:webapp:stories": run([
				`vp run --filter webapp test:storybook --shard=${webappTestShard}`,
				...(shardIndex === shardTotal
					? ["vp -C webapp exec node check-code-editor-runtime.ts"]
					: []),
			]),
			"build:webapp": run("vp -C webapp build"),
			// Vite reads its port and the server's from `server/.env`, which `dev:env` gives this worktree.
			"dev:webapp": run("vp -C webapp dev", { dependsOn: ["dev:env"] }),

			// Chrome extension
			"gate:extension": cached("vp -C extension check --no-fmt"),
			"gate:extension-api-typecheck": tsc("extension/tsconfig.api.json"),
			"gate:extension-format": cached(`vp fmt --check ${extensionSources}`),
			"verification:extension-tests": run([
				"vp run test:extension",
				"vp run test:extension:stories",
			]),
			"test:extension": run("vp run --filter extension test"),
			"test:extension:stories": run("vp run --filter extension test:storybook"),
			// The `e2e` build, never the production zip, against a server on the `e2e` profile, which
			// `dev:server:e2e` starts.
			"test:extension:e2e": run([
				"vp run --filter extension build:e2e",
				"vp run --filter extension test:e2e",
			]),
			// The zip the Chrome Web Store takes, from the production build.
			"build:extension": run("vp run --filter extension zip"),
			"build:figma-plugin": run("vp run --filter figma-plugin build"),
			"build:figma-plugin:staging": run("vp run --filter figma-plugin build:staging"),
			"build:figma-plugin:local": run("vp run --filter figma-plugin build:local"),
			"dev:extension": run("vp run --filter extension dev"),

			"gate:agents-format": cached(`vp fmt --check ${agentSources}`),
			"gate:config-format": cached(configFormatCommand("--check")),
			"gate:agents-lint": run(`vp exec oxlint ${oxlintFormat}${oxlintTargets.join(" ")}`),
			"gate:agents-typecheck": tsc("tsconfig.node.json"),
			"gate:scripts-typecheck": tsc("scripts/tsconfig.json"),
			"gate:figma-plugin-typecheck": tsc("figma-plugin/tsconfig.json"),
			// Figma's own rules for the plugin (`figma-plugin/eslint.config.ts`). ESLint is the plugin's dependency, so it runs there.
			"gate:figma-plugin-lint": run("vp run --filter figma-plugin lint"),
			"gate:owned-code": run("node scripts/owned-source-sbom.ts"),
			"gate:release-image-inventory": run("node scripts/check-release-image-inventory.ts"),
			"gate:tooling-tests": group(["test:tooling"]),
			// Not a gate: CI runs a folder owner's code only for a pull request and a merge group, in a job
			// of its own (docs/contributor/ci-cd.mdx § Merge policy).
			"test:evals": run("vp run --filter @hephaestus/evals test"),
			"gate:agents": group([
				...agentStaticGates,
				"gate:release-image-inventory",
				"gate:tooling-tests",
			]),
			"gate:agent-tests": group(["test:agents"]),
			"test:agents": run(
				`node --test ${nodeTestFiles} server/application/src/test/resources/agent/*.spec.ts docker/agents/practice-scripts/*.test.ts docker/agents/practice-scripts/lib/core/**/*.test.ts docker/agents/practice-scripts/kits/**/*.test.ts`,
			),
			// The chart suites alone, for a chart change. test:tooling already runs both in the normal
			// graph; the render suite needs the Helm CLI that .github/actions/setup-helm pins.
			"test:kubernetes:chart": run(
				"node --test scripts/kubernetes-chart.test.ts scripts/kubernetes-chart-render*.test.ts",
			),
			"test:tooling": run(
				`node --import ./scripts/fixtures/tooling-docker-tripwire.ts --test ${nodeTestFiles} scripts/*.test.ts scripts/lib/*.test.ts scripts/api-generator/*.test.ts docs/src/lib/*.test.ts server/application/src/test/resources/integration/scm/sarif/*.test.ts figma-plugin/src/*.test.ts`,
			),

			// The Prometheus alert rules that operators load: promtool's checks and unit tests, in Docker.
			"gate:alerts": group(["test:alerts"]),
			"test:alerts": run("node scripts/check-alert-rules.ts"),

			// Load tests
			"gate:load-format": cached(`vp fmt --check ${loadSources}`),
			"gate:load-syntax": group(["test:load:syntax"]),
			"test:load:webhook-burst": run("node scripts/load-test.ts webhook-burst"),
			"test:load:detection-conversation": run("node scripts/load-test.ts detection-conversation"),
			"test:load:conversation": run("node scripts/load-test.ts conversation"),
			"report:load:baseline": run("node scripts/load-test.ts report"),
			"test:load:syntax": run("node scripts/load-test.ts syntax"),

			// Docs
			"gate:adr-confirmation": run(
				"node --test scripts/check-adr-confirmation.test.ts scripts/lib/debt-ratchet.test.ts && node scripts/check-adr-confirmation.ts",
			),
			"gate:docs-format": cached(`vp fmt --check ${docsSources}`),
			"gate:docs-lint": cachedOn(
				// `astro check` type-checks the `.astro` files and writes the content types that the lint's type check reads.
				"node scripts/docs-astro.ts check && vp -C docs lint --type-aware --type-check . && vp -C docs exec markdownlint-cli2",
				docsLintInputs,
			),
			"gate:diagrams": cached("node scripts/check-mermaid-diagrams.ts"),
			// The HyLiMo CLI runs in a child process, so the inputs are named.
			"gate:system-diagrams": cachedOn("node scripts/render-diagrams.ts --check", [
				"docs/diagrams/**",
				"docs/public/img/diagrams/**",
				"docs/public/fonts/**",
				"scripts/render-diagrams.ts",
				"pnpm-lock.yaml",
			]),
			"generate:diagrams": run("node scripts/render-diagrams.ts"),
			"gate:docs-pages": cached(
				"node scripts/check-docs-pages.ts && node --test scripts/check-docs-pages.test.ts",
			),
			"gate:docs": group(docsStaticGates),
			"docs:lint": group(["gate:docs-lint"]),
			"docs:dev": run("vp run --filter docs dev"),
			"docs:build": run("vp run --filter docs build"),
			"docs:serve": run("vp run --filter docs serve"),
			// The user-guide screenshots, from the built app and the synthetic workspace in `webapp/e2e/screenshots/`.
			"generate:docs-screenshots": run(
				"vp -C webapp exec playwright test --config playwright.screenshots.config.ts",
			),

			// What each CI job runs.
			// The package job compiles the tests without the analysis; this leg runs it.
			// Build → Generated API lints and classifies the spec that it generates from the packaged server.
			"ci:server": group([
				...serverGates.filter(
					(gate) => gate !== "gate:openapi-lint" && gate !== "gate:api-operation-classification",
				),
				...repositoryGates,
				"gate:api-pagination",
				"gate:promise-inputs",
				"gate:architecture-debt",
				"gate:test-faults",
				"gate:owned-code",
				"gate:server-test-analysis",
				"gate:contracts",
				"gate:env",
			]),
			// Render docs after the checks: lint cannot detect broken theme contexts during static rendering.
			// The two native suites run in `ci:tooling-tests`, in a job of their own.
			"ci:tooling": run("vp run verification:docs-build", {
				dependsOn: [
					// Excluded here because another job or workflow runs them; the Windows leg re-runs what it can.
					...policyGates.filter(
						(gate) => !["gate:contracts", "gate:env", "gate:changesets"].includes(gate),
					),
					...agentStaticGates,
					"gate:release-image-inventory",
					...docsGates,
					...loadGates,
					"gate:load-syntax",
				],
			}),
			// The alert rule cases need Docker and the Prometheus image, so a change runs them only when it reaches them.
			"ci:tooling-and-alerts": group(["ci:tooling", "gate:alerts"]),
			"ci:tooling-tests": group(["gate:tooling-tests", "gate:agent-tests"]),
			"ci:webapp:static": group([
				...webappGates,
				...repositoryGates,
				"gate:prose",
				"gate:owned-code",
				"gate:test-faults",
			]),
			"ci:webapp-tests": run(
				`vp -C webapp test --run --project app --coverage ${noCoverageFloors} --maxWorkers=4 --shard=${webappTestShard} --reporter=default --reporter=blob --outputFile.blob=./test-results/blobs/blob-${webappTestShard.replace("/", "-of-")}.json`,
			),
			// The merged report keeps the configured reporters and coverage floors, so the junit file and
			// the floors cover every shard.
			"ci:webapp-test-report": run([
				"vp -C webapp test --run --merge-reports=./test-results/blobs --coverage",
				"vp run --filter webapp test:lint-rules",
			]),
			// The build regenerates the route tree, so it never runs beside a gate that reads it. A
			// second name after `vp run` is an argument, not a second task, so the two are separate.
			"ci:webapp": run(["vp run ci:webapp:static", "vp run verification:webapp-build"]),
			"ci:extension:static": group([
				...extensionGates,
				...repositoryGates,
				"gate:owned-code",
				"verification:extension-tests",
			]),
			"ci:extension": run(["vp run ci:extension:static", "vp run verification:extension-build"]),
			// The built Storybook's stories in a plain frame (ci-cd.mdx § Story plays in a plain frame).
			"ci:webapp-story-plays": run("node scripts/check-story-plays.ts webapp/storybook-static"),
			"ci:windows": group(checkTasks.filter((gate) => !linuxOnly.has(gate))),

			// Scoped selections for check:affected
			"affected:agents": group([
				...agentGates,
				"test:evals",
				"gate:adr-confirmation",
				"gate:no-legacy",
				"gate:docs-addresses",
			]),
			"affected:changesets": group(changesetGates),
			"affected:apps": group(appStaticGates),
			"affected:docs": group([
				...docsGates,
				"gate:instructions",
				"gate:prose",
				"gate:no-legacy",
				"gate:docs-addresses",
			]),
			// The pagination policy and the promise inputs read only server/openapi.yaml, which selects this scope.
			"affected:server": group([
				...serverGates,
				"gate:adr-confirmation",
				"gate:api-pagination",
				"gate:promise-inputs",
				"gate:architecture-debt",
				"gate:test-faults",
				"gate:no-legacy",
				"gate:docs-addresses",
			]),
			"affected:webapp": group([
				...webappGates,
				"gate:prose",
				"gate:test-faults",
				"gate:adr-confirmation",
				"gate:no-legacy",
				"gate:docs-addresses",
			]),
			"affected:extension": group([
				...extensionGates,
				"gate:adr-confirmation",
				"gate:no-legacy",
				"gate:docs-addresses",
			]),

			// The credential-free builds and suites that verification adds to quality
			"verification:storybook-tests": group(["test:webapp:stories"]),
			"verification:webapp-build": run("node scripts/verify-webapp-build.ts"),
			"verification:storybook-build": run("vp run --filter webapp build-storybook"),
			"verification:docs-build": group(["docs:build"]),
			// The browser suites run development and e2e builds; this judges the production zip itself.
			"verification:extension-build": run([
				"vp run build:extension",
				"vp run check:extension-package",
			]),
			"check:extension-package": run("node scripts/check-extension-package.ts"),
			"verification:server-tests": run([
				"vp run test:server:selection",
				"vp run test:server:verification",
			]),

			// Generated artefacts, schema and integration schemas
			"generate:api": run(["vp run generate:api:specs", "vp run generate:api:client"]),
			"generate:api:specs": run("node scripts/generate-openapi-spec.ts"),
			"generate:configuration-reference": run("node scripts/generate-configuration-reference.ts"),
			"generate:api:client": run(
				"node scripts/rm.ts webapp/src/api extension/src/api figma-plugin/src/api && vp run --filter webapp generate:api && vp run --filter extension generate:api && vp run --filter figma-plugin generate:api",
			),
			"db:draft-changelog": run("node scripts/db-utils.ts draft-changelog"),
			"db:check-drift": run("node scripts/db-utils.ts check-drift"),
			"db:reorder": run("node scripts/reorder-migrations.ts"),
			"db:generate-erd-docs": run("node scripts/db-utils.ts generate-erd"),
			"schema:github": run("node scripts/update-github-schema.ts"),
			"schema:gitlab": run("node scripts/update-gitlab-schema.ts"),
			"schema:outline": run("node scripts/update-outline-spec.ts"),
			"report:ci-latency": run("node scripts/report-ci-latency.ts"),
			"report:delivery": run("node scripts/report-delivery-metrics.ts"),
			"report:ci-timings": run("node scripts/report-ci-timings.ts"),
			"report:flakes": run("node scripts/report-flakes.ts"),
			"report:test-results": run("node scripts/summarize-test-results.ts"),
			"report:test-churn": run("node scripts/report-test-churn.ts"),
			"report:duplication": run("node scripts/report-duplication.ts"),
			"pr:wait": run("node scripts/pr-wait.ts"),
			// A long command that must outlive the caller: docs/contributor/ai-agent-workflow.mdx § Long commands.
			"job:start": run("node scripts/job.ts start"),
			"job:wait": run("node scripts/job.ts wait"),
			"pr:rebase-generated": run("node scripts/rebase-generated.ts"),
			"move:vertical": run("node scripts/move-vertical.ts apply"),
			"move:plan": run("node scripts/move-vertical.ts plan"),
			"move:proof": run("node scripts/move-vertical.ts proof"),
			"move:rebase": run("node scripts/rebase-over-move.ts"),
			"report:decisions": run("node scripts/decisions-index.ts"),
			"release:version": run("changeset version && node scripts/sync-release-version.ts"),

			// Local development
			// `dev:env` completes `server/.env` once, before the two panes read it at the same time.
			dev: run("mprocs", { dependsOn: ["dev:env"] }),
			// `dev-env.ts` is the one writer of `server/.env`: it creates the file and adds its generated values before
			// Compose or Spring Boot read it.
			"dev:env": run("node scripts/dev-env.ts"),
			"dev:compose": run(
				"node ../scripts/dev-env.ts && docker compose up -d --wait postgres mailpit && docker compose run --rm -T postgres-roles",
				{
					cwd: "server",
				},
			),
			"dev:compose:e2e": run(
				"node ../scripts/dev-env.ts && docker compose up -d --wait postgres && docker compose run --rm -T postgres-roles",
				{
					cwd: "server",
				},
			),
			"dev:compose:down": run("node ../scripts/dev-env.ts && docker compose down", {
				cwd: "server",
			}),
			"dev:reset": run(
				"node ../scripts/dev-env.ts reset && docker compose up -d --wait postgres mailpit && docker compose run --rm -T postgres-roles",
				{
					cwd: "server",
				},
			),
			"dev:server": run("node scripts/dev-kubernetes.ts run", {
				dependsOn: ["dev:compose"],
			}),
			"dev:server:e2e": run("node scripts/dev-kubernetes.ts run e2e", {
				dependsOn: ["dev:compose:e2e"],
			}),
			// The chart on a local k3d cluster with this checkout's images: docs/contributor/local-development.mdx.
			"dev:kubernetes": run("node scripts/kubernetes-cluster.ts dev"),
			"dev:kubernetes:down": run("node scripts/kubernetes-cluster.ts down"),
			"dev:kubernetes:worktree:reset": run("node scripts/dev-kubernetes.ts reset"),
			"dev:kubernetes:reset": run("node scripts/kubernetes-cluster.ts reset"),
			"check:ports": run("node scripts/check-ports.ts"),
			"dev:e2e:setup": run("node scripts/e2e-setup.ts"),
		},
	},
});
