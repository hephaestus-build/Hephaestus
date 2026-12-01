import path from "node:path";

/**
 * Lazy chunks that most visits never open, by their source module: the command palette, which loads
 * on the first ⌘K, and the browser's page tools, which load only for a person who granted them.
 * Their importers, the entry and the signed-in layout, do not list their scripts for preload; Vite
 * keeps their stylesheets in the list. Thus, every page load does not pay for the scripts' list.
 * The browser then fetches those scripts when the chunk loads: the first open of each chunk waits
 * one more round trip. Route chunks keep their lists.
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
