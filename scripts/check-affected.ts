import { spawnSync } from "node:child_process";
import { readFileSync } from "node:fs";
import path from "node:path";

import { parse } from "yaml";

import { missingHooksWarning } from "./enable-hooks.ts";
import { isSet } from "./lib/env.ts";
import { environmentWithoutGitRepository } from "./lib/git-environment.ts";
import { isRecord } from "./lib/json.ts";
import { CAPTURE_LIMIT_BYTES, repositoryCli } from "./lib/process.ts";

export type Scope =
	| "agents"
	| "apps"
	| "changesets"
	| "docs"
	| "extension"
	| "full"
	| "server"
	| "webapp";
/** The arguments of one repository CLI call. */
export type Command = readonly [string, ...string[]];

export function parseBase(args: string[]): string {
	if (args.length === 0) {
		return "origin/main";
	}
	const [flag, revision] = args;
	if (args.length === 2 && flag === "--base" && isSet(revision)) {
		return revision;
	}
	throw new Error("Usage: vp run check:affected [--base <revision>]");
}

const fullGateInputs = [
	/^\.github\//u,
	/^\.agents\//u,
	/^\.claude\//u,
	/^\.changeset\//u,
	/^scripts\//u,
	/^package\.json$/u,
	/^pnpm-lock\.yaml$/u,
	/^pnpm-workspace\.yaml$/u,
	/^patches\//u,
	/^webapp\/tools\/oxlint\//u,
	/^tsconfig(?:\.node)?\.json$/u,
	/^\.ox(?:fmt|lint)rc\.json$/u,
	/(?:^|\/)AGENTS\.md$/u,
	/(?:^|\/)CLAUDE\.md$/u,
];

// The palette that the web app, the extension and the docs site import.
const SHARED_THEME_TOKENS = "webapp/src/styles/theme-tokens.css";

// Webapp files the extension imports by path (`@/…`), the files those import, and the stylesheet
// the formatter sorts the extension's Tailwind classes by; `check-affected.test.ts` derives them from
// the extension's imports and holds this list and the `extension` filters in `cicd.yml` to them. The
// webapp lint plugin, which every lint loads, is a full-gate input above.
const webappInputsOfTheExtension = [
	/^webapp\/brand\/hephaestus-mark\.svg$/u,
	/^webapp\/src\/components\/brand\/HephaestusLogo\.tsx$/u,
	/^webapp\/src\/components\/ui\/(?:skeleton|spinner)\.tsx$/u,
	/^webapp\/src\/components\/icons\/brand\.tsx$/u,
	/^webapp\/src\/components\/practice-vocabulary\//u,
	/^webapp\/src\/components\/common\/(?:status-def\.ts|FacetMultiSelect\.tsx)$/u,
	/^webapp\/src\/lib\/(?:dates|item-kinds|sign-in-providers|text)\.ts$/u,
	/^webapp\/src\/styles\.css$/u,
];

// The webapp's panel stories and badge test import these plugin files.
const figmaInputsOfTheWebapp = new Set([
	"figma-plugin/src/review-view.ts",
	"figma-plugin/src/ui.html",
]);

// Server files the webapp's tests and stories read, so they cannot drift from them unseen. Keep in
// step with the `webapp` filter in `cicd.yml`.
const serverInputsOfTheWebapp = [
	/^server\/application\/src\/main\/resources\/practices\/default-catalog\.json$/u,
	/^server\/application\/src\/main\/resources\/practices\/guidance\//u,
	/^server\/application\/src\/main\/resources\/contracts\/source-use\//u,
	/^server\/application\/src\/test\/resources\/agent\/internal-feedback-terms\.json$/u,
	/^server\/application\/src\/main\/java\/de\/tum\/cit\/aet\/hephaestus\/practices\/PracticeGuidanceRules\.java$/u,
];

// The docs page the server packages into its jar (`processResources` in `server/application/build.gradle.kts`):
// the composers and Hephaestus read its feedback writing guide. Keep in step with the server filters in `cicd.yml`.
export const FEEDBACK_WRITING_GUIDE = "docs/contributor/practice-feedback-language.mdx";
const serverDocs = new Set([
	FEEDBACK_WRITING_GUIDE,
	"docs/admin/dsms/personal-data-map.mdx",
	"docs/user/integrations.mdx",
]);

// The agents scope runs the tooling checks and tests, including the chart suites.
const treesCheckedWithTooling = ["docker/agents/", "figma-plugin/", "evals/", "deploy/chart/"];

// Server resources the tooling tests judge (`practice-catalog-schema.test.ts`, `practice-guidance.test.ts`).
// Keep in step with the `tooling` filter in `cicd.yml`.
const serverInputsOfTheTooling = [
	/^server\/application\/src\/main\/resources\/practices\/default-catalog(?:\.schema)?\.json$/u,
	/^server\/application\/src\/main\/resources\/practices\/guidance\//u,
];

// Text outside `docs/` that only the docs scope checks. `CHANGELOG.md` and `MIGRATION.md` are not in it:
// the release and upgrade checks read them.
const textCheckedWithDocs = new Set([
	"CODE_OF_CONDUCT.md",
	"CONTRIBUTING.md",
	"FOUNDATIONS.md",
	"README.md",
	"SECURITY.md",
	"webapp/README.md",
]);

// The UI text lint of the web app and the extension reads it through `webapp/tools/oxlint/`.
const PROSE_WORDS = ".vale/words.json";

export function isReleaseNote(file: string): boolean {
	return /^\.changeset\/(?!README\.md$)[^/]+\.md$/u.test(file);
}

/** A migration-guide fragment: `gate:changesets` checks it with its changeset, and `gate:docs-pages` checks its upgrade page. */
export function isMigrationFragment(file: string): boolean {
	return /^\.migration\/(?!README\.md$)[^/]+\.md$/u.test(file);
}

/** The scopes of documentation text and of the prose lists, or none for any other file. */
function scopesOfText(file: string): Scope[] {
	if (serverDocs.has(file)) {
		return ["docs", "server"];
	}
	if (file.startsWith("docs/images/readme/")) {
		return ["docs", "webapp"];
	}
	if (file.startsWith("docs/") || textCheckedWithDocs.has(file)) {
		return ["docs"];
	}
	if (file === PROSE_WORDS) {
		return ["agents", "docs", "extension", "webapp"];
	}
	// The docs scope runs the prose gate. The agents scope checks the format of these files and tests the tool pin.
	if (file.startsWith(".vale/") || file === ".vale.ini") {
		return ["agents", "docs"];
	}
	return [];
}

export function scopesFor(paths: string[]): Scope[] {
	if (
		paths.some(
			(file) => !isReleaseNote(file) && fullGateInputs.some((pattern) => pattern.test(file)),
		)
	) {
		return ["full"];
	}
	const scopes = new Set<Scope>();
	for (const file of paths) {
		const textScopes = scopesOfText(file);
		if (textScopes.length > 0) {
			for (const scope of textScopes) {
				scopes.add(scope);
			}
		} else if (/^(?:ios|android)\//u.test(file)) {
			scopes.add("apps");
		} else if (isMigrationFragment(file)) {
			scopes.add("changesets");
			scopes.add("docs");
		} else if (isReleaseNote(file)) {
			scopes.add("changesets");
		} else if (file === SHARED_THEME_TOKENS) {
			scopes.add("docs");
			scopes.add("extension");
			scopes.add("webapp");
		} else if (file === "server/openapi.yaml") {
			// The spec and the three clients generated from it; CI's generated-artifact check proves they agree.
			// The Figma plugin's client is checked with the tooling (`agents`).
			scopes.add("agents");
			scopes.add("extension");
			scopes.add("server");
			scopes.add("webapp");
		} else if (webappInputsOfTheExtension.some((pattern) => pattern.test(file))) {
			scopes.add("extension");
			scopes.add("webapp");
		} else if (file.startsWith("webapp/")) {
			scopes.add("webapp");
		} else if (file.startsWith("extension/")) {
			scopes.add("extension");
		} else if (file.startsWith("server/")) {
			if (serverInputsOfTheTooling.some((pattern) => pattern.test(file))) {
				scopes.add("agents");
			}
			if (serverInputsOfTheWebapp.some((pattern) => pattern.test(file))) {
				scopes.add("server");
				scopes.add("webapp");
			} else if (/\/resources\/(?:agent|practices\/scripts)\//u.test(file)) {
				scopes.add("agents");
			} else {
				scopes.add("server");
			}
		} else if (treesCheckedWithTooling.some((tree) => file.startsWith(tree))) {
			scopes.add("agents");
			if (figmaInputsOfTheWebapp.has(file)) {
				scopes.add("webapp");
			}
		} else {
			return ["full"];
		}
	}
	return [...scopes].toSorted();
}

function git(cwd: string, ...args: string[]): string {
	const result = spawnSync("git", args, {
		cwd,
		encoding: "utf8",
		maxBuffer: CAPTURE_LIMIT_BYTES,
		env: environmentWithoutGitRepository(),
	});
	if (result.status !== 0) {
		throw new Error(`git ${args.join(" ")} failed: ${result.stderr.trim() || "unknown error"}`);
	}
	return result.stdout;
}

function gitPaths(cwd: string, command: "diff" | "ls-files", ...args: string[]): string[] {
	return git(cwd, command, "-z", ...args)
		.split("\0")
		.filter(Boolean);
}

/** The commit that HEAD and `requestedBase` share, which every changed path is measured from. */
export function mergeBase(requestedBase: string, cwd = process.cwd()): string {
	const base = git(cwd, "merge-base", "--end-of-options", "HEAD", requestedBase)
		.split("\n")
		.find(Boolean);
	if (base === undefined) {
		throw new Error(`No merge base with ${requestedBase}`);
	}
	return base;
}

export function changedPaths(requestedBase: string, cwd = process.cwd()): string[] {
	const base = mergeBase(requestedBase, cwd);
	return [
		...new Set([
			...gitPaths(cwd, "diff", "--no-renames", "--name-only", `${base}...HEAD`),
			...gitPaths(cwd, "diff", "--no-renames", "--name-only"),
			...gitPaths(cwd, "diff", "--cached", "--no-renames", "--name-only"),
			...gitPaths(cwd, "ls-files", "--others", "--exclude-standard"),
		]),
	].toSorted();
}

export function commandsFor(scopes: Scope[]): Command[] {
	if (scopes.includes("full")) {
		// CI runs the evals tests in a job of their own, so `quality` does not hold them.
		return [
			["run", "quality"],
			["run", "test:evals"],
		];
	}
	const commands: Record<Exclude<Scope, "full">, Command> = {
		agents: ["run", "affected:agents"],
		apps: ["run", "affected:apps"],
		changesets: ["run", "affected:changesets"],
		docs: ["run", "affected:docs"],
		extension: ["run", "affected:extension"],
		server: ["run", "affected:server"],
		webapp: ["run", "affected:webapp"],
	};
	return scopes.map((scope) => {
		if (scope === "full") {
			throw new Error("Full scope must override scoped commands");
		}
		return commands[scope];
	});
}

function run(command: Command): void {
	const result = spawnSync(process.execPath, [repositoryCli(), ...command], { stdio: "inherit" });
	if (result.status !== 0) {
		process.exit(result.status ?? 1);
	}
}

/** The path filters of `cicd.yml`, by name: each selects the CI jobs that a change runs. */
export function pathFilters(workflow: string): Record<string, string[]> {
	const parsed: unknown = parse(workflow);
	const jobs = isRecord(parsed) && isRecord(parsed.jobs) ? Object.values(parsed.jobs) : [];
	for (const job of jobs) {
		const steps = isRecord(job) && Array.isArray(job.steps) ? job.steps : [];
		for (const step of steps) {
			if (isRecord(step) && isRecord(step.with) && typeof step.with.filters === "string") {
				const filters: unknown = parse(step.with.filters);
				if (isRecord(filters)) {
					return Object.fromEntries(
						Object.entries(filters)
							.filter((entry): entry is [string, unknown[]] => Array.isArray(entry[1]))
							.map(([name, globs]) => [name, globs.map(String)]),
					);
				}
			}
		}
	}
	throw new Error("cicd.yml has no path filters");
}

/**
 * The globs of the `kubernetes` path filter in `cicd.yml`: a change to them runs the k3d cluster
 * jobs in CI.
 */
export function clusterGlobs(workflow: string): string[] {
	const globs = pathFilters(workflow).kubernetes;
	if (globs === undefined) {
		throw new Error("cicd.yml has no kubernetes path filter");
	}
	return globs;
}

/**
 * Whether a changed path is one that the CI cluster jobs exercise. Git paths use `/` on every
 * system, so the POSIX matcher reads them. `matchesGlob` skips
 * dotfiles, which CI's filter matches, so a change to only a dotfile gets no reminder.
 */
export function touchesCluster(paths: string[], globs: string[]): boolean {
	return paths.some((file) => globs.some((glob) => path.posix.matchesGlob(file, glob)));
}

/** Whether to remind of the cluster. A hint: a workflow that it cannot read skips it and fails no check. */
function hintsCluster(paths: string[]): boolean {
	try {
		const workflow = readFileSync(
			path.join(import.meta.dirname, "..", ".github", "workflows", "cicd.yml"),
			"utf8",
		);
		return touchesCluster(paths, clusterGlobs(workflow));
	} catch {
		return false;
	}
}

function main(): void {
	const requestedBase = parseBase(process.argv.slice(2));
	const paths = changedPaths(requestedBase);
	const scopes = scopesFor(paths);
	if (scopes.length === 0) {
		console.log("No changes detected; no checks ran.");
		return;
	}
	if (scopes.includes("full")) {
		console.log(
			"Shared, generated, or unknown input changed; expanding to the complete local quality gate.",
		);
	} else {
		console.log(
			`Running affected checks for: ${scopes.join(", ")}. This is not the complete local gate.`,
		);
	}
	const clusterHint = hintsCluster(paths);
	for (const command of commandsFor(scopes)) {
		run(command);
	}
	if (clusterHint) {
		console.log(
			"This change runs the CI cluster jobs. Run `vp run dev:kubernetes` to check it on a local cluster.",
		);
	}
	if (scopes.includes("full")) {
		console.log("Complete local quality gate passed.");
	} else {
		console.log(
			"Affected checks passed. The complete local gate has not run; the pre-push hook and CI check the change next.",
		);
	}
}

if (import.meta.main) {
	// The pre-push hook repeats these checks; say so when Git would skip it.
	const warning = missingHooksWarning();
	if (warning !== undefined) {
		process.stderr.write(warning);
	}
	main();
}
