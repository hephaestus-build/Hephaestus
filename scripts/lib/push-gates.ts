export const PUSH_CHECK_ENV = "HEPHAESTUS_PUSH_CHECK";

export const agentStaticGates = [
	"gate:agents-format",
	"gate:config-format",
	"gate:agents-lint",
	"gate:agents-typecheck",
	"gate:scripts-typecheck",
	"gate:figma-plugin-typecheck",
	"gate:figma-plugin-lint",
];
export const docsStaticGates = ["gate:docs-format", "gate:docs-lint"];
// Native builds need the Android SDK or Xcode. CI runs them on the platform runners.
export const appStaticGates = ["gate:toolchain", "gate:instructions"];
export const webappGates = [
	"gate:webapp",
	"gate:webapp-api-typecheck",
	"gate:webapp-format",
	"gate:components",
	"gate:stories",
];
export const extensionGates = [
	"gate:extension",
	"gate:extension-api-typecheck",
	"gate:extension-format",
	"gate:components",
	"gate:stories",
];
export const serverStaticGates = [
	"gate:java-nullness",
	"gate:openapi-lint",
	"gate:api-operation-classification",
];
export const changesetGates = [
	"gate:changesets",
	"gate:docs-lint",
	"gate:prose",
	"gate:docs-addresses",
];

const componentChecks = [
	"scripts/check-presentational-components.ts",
	"scripts/check-webapp-areas.ts",
	"scripts/check-theme-tokens.ts",
	"scripts/owned-interaction-ledger.ts --check",
	"scripts/check-story-prose.ts",
	"scripts/check-story-states.ts",
	"scripts/check-primitive-stories.ts",
];
const repositoryChecks = [
	"scripts/check-adr-confirmation.ts",
	"scripts/check-no-legacy.ts",
	"scripts/check-docs-addresses.ts --source",
];
const instructionChecks = [
	"scripts/check-agent-instructions.ts",
	"scripts/check-docs-page-paths.ts",
];

/**
 * The scripts that a push runs for each scope, as the arguments of `node`. Each one reads text and ends in
 * seconds: no build, no compiler and no test. A CI job runs each of them again, with the tests of the script
 * (`scripts/check-push.test.ts` holds the list to that).
 */
export const pushChecks = {
	apps: ["scripts/check-toolchain.ts", ...instructionChecks],
	agents: ["scripts/check-release-image-inventory.ts", ...repositoryChecks],
	changesets: [
		"scripts/verify-changesets.ts --local",
		"scripts/check-prose.ts",
		"scripts/check-docs-addresses.ts --source",
	],
	docs: [
		"scripts/check-prose.ts",
		"scripts/check-mermaid-diagrams.ts",
		"scripts/check-docs-pages.ts",
		...instructionChecks,
		...repositoryChecks,
	],
	extension: [...componentChecks, ...repositoryChecks],
	server: [
		"scripts/check-java-nullness.ts",
		"scripts/check-openapi-lint.ts",
		"scripts/check-api-operation-classification.ts",
		"scripts/check-api-pagination.ts",
		"scripts/check-promise-inputs.ts",
		"scripts/check-architecture-debt.ts",
		"scripts/check-module-borders.ts",
		"scripts/check-test-faults.ts",
		"scripts/check-moved-literals.ts",
		...repositoryChecks,
	],
	webapp: [
		"scripts/check-prose.ts",
		"scripts/check-test-faults.ts",
		...componentChecks,
		...repositoryChecks,
	],
};

/** The files that each format gate checks. */
export const formatGlobs = {
	webapp: ["webapp/**/*.{js,jsx,ts,tsx,json,jsonc,css}"],
	extension: ["extension/**/*.{js,jsx,ts,tsx,json,jsonc,css}"],
	agents: [
		"server/application/src/{main,test}/resources/agent/**/*.ts",
		"server/application/src/main/resources/practices/scripts/**/*.ts",
		"docker/agents/{practice-scripts,pi}/**/*.ts",
		"scripts/**/*.ts",
		"figma-plugin/**/*.{ts,json}",
	],
	load: ["load-tests/**/*.js"],
	docs: ["docs/**/*.{js,jsx,ts,tsx,json,jsonc,css,astro}"],
	rootConfig: ["*.{json,jsonc,ts,code-workspace}"],
	nestedConfig: ["{.changeset,.vscode,scripts,.vale}/*.{cjs,json}"],
	// The chart's plain JSON and YAML, and the platform files beside it. `.oxfmtrc.json` ignores the
	// chart's templates: they are Go templates, not YAML, and Helm rendering judges them.
	chartConfig: ["deploy/{chart,platform}/**/*.{json,yaml}"],
	alertRules: ["deploy/chart/hephaestus/files/*.yml"],
};

// Every tree the root lint config governs: `webapp/` and `docs/` carry their own configs and gates, and
// `security/semgrep/` holds fixtures that are wrong on purpose.
export const oxlintTargets = [
	"server",
	"docker",
	"scripts",
	"figma-plugin",
	"load-tests",
	".changeset",
	".github",
	"commitlint.config.ts",
	"vite.config.ts",
];
