/**
 * Components under the webapp and extension `src/components/**`, and in the webapp's areas, are
 * presentational: they take data as props and never fetch. Fetching lives in the route file (or a `src/lib/hooks/use-*.ts` it calls), which passes plain
 * props down. Their stories carry the second half of the rule: no MSW.
 *
 * Vitest cannot carry it: scanning the tree inside a worker starves the route tests sharing it.
 */
import { existsSync } from "node:fs";
import { readdir, readFile } from "node:fs/promises";
import path from "node:path";
import { isSet } from "./lib/env.ts";

/** Resolved from this file, so the script runs identically from the repo root and from `webapp/`. */
const REPO_ROOT = path.resolve(import.meta.dirname, "..");
const SOURCE_TREES = ["webapp/src", "extension/src"];
const AREAS = "webapp/src/areas";
const COMPONENT_TREES = [
	...SOURCE_TREES.map((tree) => `${tree}/components`),
	AREAS,
	"webapp/src/domain",
	"webapp/src/site",
	...["sidebar", "layout", "command-palette", "keyboard-shortcuts"].map(
		(folder) => `webapp/src/app/shell/${folder}`,
	),
];
/** The hooks of an area or the public site fetch for their routes. */
const isAreaLogic = (file: string) =>
	/^webapp\/src\/areas\/(?:[^/]+\/){1,2}(?:hooks|lib)\//u.test(file) ||
	/^webapp\/src\/site\/(?:hooks|lib)\//u.test(file);

/** Modules that reach the network. `@/api/types.gen` is pure types and stays allowed everywhere. */
const FETCHING_MODULES = [
	"@/api/@tanstack/react-query.gen",
	"@/api/sdk.gen",
	"@/api/client",
	"@/api/client.gen",
	"@/runtime/auth/auth-client",
	"@/site/lib/resolve-legal-content",
	"~/api",
	"~/background",
	"~/views",
	"~/ui/rpc-client",
	"~/ui/worker-state",
	"wxt/browser",
	"@wxt-dev/browser",
];
const QUERY_HOOKS = [
	"useQuery",
	"useQueries",
	"useMutation",
	"useInfiniteQuery",
	"useSuspenseQuery",
	"useSuspenseInfiniteQuery",
	"useQueryClient",
];
const MOCK_MODULES = ["msw", "msw-storybook-addon", "story-mock-server", "@/mocks/handlers"];

/**
 * Import statements start a line; a commented-out or quoted one does not. Multi-line specifier lists
 * are the repo's formatting for long imports, hence the newline-tolerant clause.
 */
const IMPORT =
	/^import\s+(?<typeKeyword>type\s+)?(?<clause>[\w*{},\s$]*?)\s*from\s*["'](?<module>[^"']+)["']/gmu;
const BARE_IMPORT = /^import\s+["'](?<module>[^"']+)["']/gmu;
/** Inside a story's own JSX a hook name in prose is documentation, not a call. */
const COMMENT_LINE = /^\s*(?:\/\/|\/\*|\*)/u;

const listFiles = async (directory: string, suffixes: readonly string[]): Promise<string[]> => {
	// The first area creates this tree. Every other tree must exist.
	if (directory === AREAS && !existsSync(path.join(REPO_ROOT, AREAS))) {
		return [];
	}
	const entries = await readdir(path.join(REPO_ROOT, directory), {
		recursive: true,
		withFileTypes: true,
	});
	return (
		entries
			.filter((entry) => entry.isFile() && suffixes.some((suffix) => entry.name.endsWith(suffix)))
			// Repository-relative with `/`, whatever the platform separator is.
			.map((entry) =>
				path.relative(REPO_ROOT, path.join(entry.parentPath, entry.name)).split(path.sep).join("/"),
			)
			.toSorted()
	);
};

const readSource = async (file: string): Promise<string> =>
	readFile(path.join(REPO_ROOT, file), "utf8");

/** A statement is type-only when it says so, or when every specifier it names does. */
const isTypeOnly = (typeKeyword: string | undefined, clause: string): boolean => {
	if (typeKeyword !== undefined) {
		return true;
	}
	const specifiers = /\{(?<specifiers>[\s\S]*)\}/u.exec(clause)?.groups?.specifiers;
	if (!isSet(specifiers) || clause.replace(/\{[\s\S]*\}/u, "").trim().length > 0) {
		return false;
	}
	return specifiers
		.split(",")
		.map((specifier) => specifier.trim())
		.filter(Boolean)
		.every((specifier) => specifier.startsWith("type "));
};

const runtimeImports = (source: string): string[] => {
	const modules: string[] = [];
	for (const { groups } of source.matchAll(IMPORT)) {
		if (
			groups?.clause !== undefined &&
			groups.module !== undefined &&
			!isTypeOnly(groups.typeKeyword, groups.clause)
		) {
			modules.push(groups.module);
		}
	}
	for (const { groups } of source.matchAll(BARE_IMPORT)) {
		if (groups?.module !== undefined) {
			modules.push(groups.module);
		}
	}
	return modules;
};

const importsAny = (source: string, modules: readonly string[]): string[] =>
	runtimeImports(source).filter((module) =>
		modules.some((candidate) => module === candidate || module.startsWith(`${candidate}/`)),
	);

const importedQueryHooks = (source: string): string[] =>
	[...source.matchAll(IMPORT)].flatMap(({ groups }) =>
		groups?.module === "@tanstack/react-query" &&
		groups.clause !== undefined &&
		!isTypeOnly(groups.typeKeyword, groups.clause)
			? QUERY_HOOKS.filter((hook) => new RegExp(`\\b${hook}\\b`, "u").test(groups.clause ?? ""))
			: [],
	);

const calledQueryHooks = (source: string): string[] => {
	const called = new Set<string>();
	for (const line of source.split("\n")) {
		if (COMMENT_LINE.test(line)) {
			continue;
		}
		for (const hook of QUERY_HOOKS) {
			if (new RegExp(`\\b${hook}\\s*\\(`, "u").test(line)) {
				called.add(hook);
			}
		}
	}
	return [...called];
};

const fetchingFailures: string[] = [];
const docsFailures: string[] = [];

/** R1 — components take data as props. */
const componentTreeGroups = await Promise.all(
	COMPONENT_TREES.map(async (tree) => listFiles(tree, [".ts", ".tsx"])),
);
const componentTree = componentTreeGroups.flat().filter((file) => !isAreaLogic(file));
const componentFiles = componentTree.filter(
	(file) => !file.endsWith(".stories.tsx") && !/\.test\.tsx?$/u.test(file),
);
if (componentFiles.length === 0) {
	console.error(
		`No component files found under ${COMPONENT_TREES.join(", ")} — this check would pass unchecked.`,
	);
	process.exit(1);
}
for (const file of componentFiles) {
	const source = await readSource(file);
	const reasons = [
		...importsAny(source, FETCHING_MODULES).map((module) => `imports ${module}`),
		...calledQueryHooks(source).map((hook) => `calls ${hook}()`),
		...importedQueryHooks(source).map((hook) => `imports ${hook}`),
	];
	if (reasons.length > 0) {
		fetchingFailures.push(`${file} — ${reasons.join(", ")}`);
	}
}

/** R2 — a story of a presentational component needs no network, so it needs no mock. */
const componentStoriesGroups = await Promise.all(
	COMPONENT_TREES.map(async (tree) => listFiles(tree, [".stories.tsx"])),
);
const componentStories = componentStoriesGroups.flat();
if (componentStories.length === 0) {
	console.error(
		`No story files found under ${COMPONENT_TREES.join(", ")} — this check would pass unchecked.`,
	);
	process.exit(1);
}
for (const file of componentStories) {
	const source = await readSource(file);
	const mocked =
		importsAny(source, MOCK_MODULES).length > 0 || source.includes("story-mock-server");
	if (mocked) {
		fetchingFailures.push(`${file} — mocks the network in a story`);
	}
}

/**
 * R3 — one global MSW worker serves a Docs page, so inlined stories answer each other's requests.
 * Give each network mock its own document.
 */
const allStoriesGroups = await Promise.all(
	SOURCE_TREES.map(async (tree) => listFiles(tree, [".stories.tsx"])),
);
const allStories = allStoriesGroups.flat();
if (allStories.length === 0) {
	console.error(
		`No story files found under ${SOURCE_TREES.join(", ")} — this check would pass unchecked.`,
	);
	process.exit(1);
}
for (const file of allStories) {
	const source = await readSource(file);
	if (!source.includes("msw")) {
		continue;
	}
	if (!file.startsWith("webapp/") && !source.includes(`tags: ["autodocs"]`)) {
		continue;
	}
	if (source.includes("inline: false")) {
		continue;
	}
	docsFailures.push(file);
}

const reports: readonly (readonly [string, readonly string[]])[] = [
	[
		"Components take their data as props; fetching belongs in webapp routes/hooks or extension views/background.",
		fetchingFailures,
	],
	[
		"A story file that mocks the network must set docs: { story: { inline: false } } on its meta.",
		docsFailures,
	],
];
for (const [message, entries] of reports) {
	if (entries.length === 0) {
		continue;
	}
	console.error(message);
	for (const entry of entries) {
		console.error(`  ${entry}`);
	}
	console.error("");
}
if (fetchingFailures.length > 0 || docsFailures.length > 0) {
	process.exit(1);
}

console.log(
	`check-presentational-components: ${componentFiles.length} components, ${allStories.length} story files.`,
);
