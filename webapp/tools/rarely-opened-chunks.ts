import path from "node:path";

/**
 * Lazy chunks that most visits never open, by their source module: the command palette, which loads
 * on the first ⌘K, and the browser's page tools, which load only for a person who granted them.
 * Their importers, the entry and the signed-in layout, do not list their scripts for preload; Vite
 * keeps their stylesheets in the list. Thus, no page load pays for the scripts' list. The browser
 * then finds those scripts as it parses each chunk: one more round trip for each level of imports
 * that the page has not loaded. The first ⌘K can wait up to two more. The page tools import only
 * what the entry loads, so they wait none. Route chunks keep their lists.
 * The bundle budget fails the build when an importer lists them again (`tools/bundle-budget/`).
 */
export const RARELY_OPENED_CHUNKS = [
	"src/routes/-CommandPaletteContainer.tsx",
	"src/lib/page-tools/browser-tools.ts",
];

/** The output file name of a lazy chunk starts with its source module's name, then its hash. */
const chunkNames = RARELY_OPENED_CHUNKS.map((module) => `${path.parse(module).name}-`);

/** Vite's `build.modulePreload.resolveDependencies`: no preload list for a rarely opened chunk. */
export function preloadDependencies(fileName: string, dependencies: string[]): string[] {
	const name = path.posix.basename(fileName);
	return chunkNames.some((prefix) => name.startsWith(prefix)) ? [] : dependencies;
}
