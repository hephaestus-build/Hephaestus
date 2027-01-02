/**
 * Components under the webapp and extension `src/components/**`, and in the webapp's areas, are
 * presentational: they take data as props and never fetch. In a part of an area, a hook
 * (`use-*.ts`) and a container (`*Container.tsx`) read and write for that part, and a cache module
 * (`*-cache.ts`) holds the options, keys and patches that they share (ADR 0209). A route reads what
 * joins several areas. Their stories carry the second half of the rule: no MSW, and no
 * import of a container or of a hook that reaches the network.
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
const MODULES = "webapp/src/modules";
const COMPONENT_TREES = [
	...SOURCE_TREES.map((tree) => `${tree}/components`),
	AREAS,
	MODULES,
	"webapp/src/domain",
	"webapp/src/site",
	...["sidebar", "layout", "command-palette", "keyboard-shortcuts"].map(
		(folder) => `webapp/src/app/shell/${folder}`,
	),
];
/**
 * The `hooks` and `lib` folders of an area or the public site fetch for their routes. This
 * exception ends when the last file has moved into a part.
 */
const isAreaLogic = (file: string) =>
	/^webapp\/src\/areas\/(?:[^/]+\/){1,2}(?:hooks|lib)\//u.test(file) ||
	/^webapp\/src\/site\/(?:hooks|lib)\//u.test(file);
const isHook = (file: string) => /\/use-[^/]+\.tsx?$/u.test(file);
const isCache = (file: string) => /\/[^/]+-cache\.ts$/u.test(file);
/** The name says which files of a part can reach the network: a hook, a container and a cache module. */
const isPartReader = (file: string) =>
	/^webapp\/src\/(?:areas|modules)\/[^/]+\/[^/]+\/(?:.+\/)?(?:use-[^/]+\.tsx?|[^/]+-cache\.ts|[^/]+Container\.tsx)$/u.test(
		file,
	);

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
/** What a route loader read belongs to the route. A component takes it as props. */
const LOADER_READS = ["useLoaderData", "useLoaderDeps", "getRouteApi"];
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
	if (
		(directory === AREAS || directory === MODULES) &&
		!existsSync(path.join(REPO_ROOT, directory))
	) {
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

const importedNames = (source: string, module: string, names: readonly string[]): string[] =>
	[...source.matchAll(IMPORT)].flatMap(({ groups }) =>
		groups?.module === module &&
		groups.clause !== undefined &&
		!isTypeOnly(groups.typeKeyword, groups.clause)
			? names.filter((name) => new RegExp(`\\b${name}\\b`, "u").test(groups.clause ?? ""))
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

/** Each way in which a file reaches the network or the loader of a route. */
const reaches = (source: string): string[] => [
	...importsAny(source, FETCHING_MODULES).map((module) => `imports ${module}`),
	...calledQueryHooks(source).map((hook) => `calls ${hook}()`),
	...[
		...importedNames(source, "@tanstack/react-query", QUERY_HOOKS),
		...importedNames(source, "@tanstack/react-router", LOADER_READS),
	].map((name) => `imports ${name}`),
];

/** The file that an import of the web app names, when it is one of `files`. */
const importedFile = (from: string, module: string, files: ReadonlySet<string>) => {
	let base: string;
	if (module.startsWith("@/")) {
		base = `webapp/src/${module.slice(2)}`;
	} else if (module.startsWith(".")) {
		base = path.posix.join(path.posix.dirname(from), module);
	} else {
		return;
	}
	return [`${base}.ts`, `${base}.tsx`].find((candidate) => files.has(candidate));
};

/** In formatted code, a type argument follows a name directly. An element does not. */
const ELEMENT = /(?<![\w.)\]])<(?:(?<name>[A-Za-z][\w.]*)(?=[\s/>])|(?=>))/gu;

const fetchingFailures: string[] = [];
const readerFailures: string[] = [];
const docsFailures: string[] = [];

const componentTreeGroups = await Promise.all(
	COMPONENT_TREES.map(async (tree) => listFiles(tree, [".ts", ".tsx"])),
);
const sourceFiles = componentTreeGroups
	.flat()
	.filter((file) => !file.endsWith(".stories.tsx") && !/\.test\.tsx?$/u.test(file));
const logicFiles = sourceFiles.filter((file) => isAreaLogic(file) || isPartReader(file));
const componentFiles = sourceFiles.filter(
	(file) => !logicFiles.includes(file) && !file.endsWith(".route.tsx"),
);
if (componentFiles.length === 0) {
	console.error(
		`No component files found under ${COMPONENT_TREES.join(", ")} — this check would pass unchecked.`,
	);
	process.exit(1);
}

/** R1 — components take data as props. */
for (const file of componentFiles) {
	const reasons = reaches(await readSource(file));
	if (reasons.length > 0) {
		fetchingFailures.push(`${file} — ${reasons.join(", ")}`);
	}
}

/** R2 — a hook renders nothing. A provider is the one element that it can return. */
const logic = new Map<string, string>();
for (const file of logicFiles) {
	const source = await readSource(file);
	logic.set(file, source);
	if (isPartReader(file) && isCache(file) && !isHook(file)) {
		const [called] = calledQueryHooks(source);
		if (called !== undefined) {
			readerFailures.push(`${file} — a cache module calls ${called}(). Put the read in a hook.`);
		}
		continue;
	}
	if (!isHook(file) || !file.endsWith(".tsx")) {
		continue;
	}
	const first = [...source.matchAll(ELEMENT)]
		.map(({ groups }) => groups?.name ?? "")
		.find((name) => !name.endsWith("Provider"));
	if (first !== undefined) {
		readerFailures.push(`${file} — a hook renders <${first}>. Put the element in a component.`);
	}
}

/** The logic files that reach the network, also through another logic file. */
const logicNames = new Set(logic.keys());
const readers = new Set(
	[...logic].filter(([, source]) => reaches(source).length > 0).map(([file]) => file),
);
for (let grown = true; grown;) {
	grown = false;
	for (const [file, source] of logic) {
		if (
			!readers.has(file) &&
			runtimeImports(source).some((module) =>
				readers.has(importedFile(file, module, logicNames) ?? ""),
			)
		) {
			readers.add(file);
			grown = true;
		}
	}
}

/** R3 — a view and a story take what a container or a hook reads. They import neither. */
const storiesInTrees = await Promise.all(
	COMPONENT_TREES.map(async (tree) => listFiles(tree, [".stories.tsx"])),
);
for (const file of [...componentFiles, ...storiesInTrees.flat()]) {
	for (const module of runtimeImports(await readSource(file))) {
		if (module.endsWith("Container")) {
			readerFailures.push(`${file} — imports the container ${module}`);
		} else if (readers.has(importedFile(file, module, logicNames) ?? "")) {
			readerFailures.push(`${file} — imports ${module}, which reaches the network`);
		}
	}
}

/** R4 — a story of a presentational component needs no network, so it needs no mock. */
const componentStories = storiesInTrees.flat();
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
 * R5 — one global MSW worker serves a Docs page, so inlined stories answer each other's requests.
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
		"Components take their data as props; fetching belongs in webapp routes, in a hook (use-*.ts), a container (*Container.tsx) or a cache module (*-cache.ts) of a part, or in extension views/background.",
		fetchingFailures,
	],
	[
		"A view and a story import no container, and no hook or cache module that reaches the network; a route or a container gives the view what it read. A hook renders nothing.",
		readerFailures,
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
if (fetchingFailures.length > 0 || readerFailures.length > 0 || docsFailures.length > 0) {
	process.exit(1);
}

console.log(
	`check-presentational-components: ${componentFiles.length} components, ${allStories.length} story files.`,
);
