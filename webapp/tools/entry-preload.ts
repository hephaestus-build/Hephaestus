import type { Plugin } from "vite";

/** What this module reads of a chunk of the build. */
interface BuiltFile {
	type: string;
	isEntry?: boolean;
	imports?: readonly string[];
}

/** The entry chunks of a build and every chunk that they import statically, by file name. */
export function entryClosure(bundle: Readonly<Record<string, BuiltFile>>): Set<string> {
	const loaded = new Set<string>();
	const pending = Object.keys(bundle).filter((name) => bundle[name]?.isEntry === true);
	for (let name = pending.pop(); name !== undefined; name = pending.pop()) {
		if (!loaded.has(name)) {
			loaded.add(name);
			pending.push(...(bundle[name]?.imports ?? []));
		}
	}
	return loaded;
}

/**
 * Keeps the chunks of the entry out of the preload list of each lazy import.
 *
 * A chunk with a lazy import carries the names of all chunks that the import needs, so that the
 * browser fetches them together. The entry and its static imports run before any lazy import, so
 * their names in such a list fetch nothing. They are most of each list, in every chunk that has one.
 * Give `plugin` to `plugins` and `resolveDependencies` to `build.modulePreload`.
 */
export function entryPreload(): {
	plugin: Plugin;
	resolveDependencies: (
		file: string,
		dependencies: string[],
		context: { hostType: "html" | "js" },
	) => string[];
} {
	let loaded = new Set<string>();
	return {
		plugin: {
			name: "entry-preload",
			apply: "build",
			generateBundle: {
				// Vite writes the lists in its own `generateBundle`, which must find the set.
				order: "pre",
				handler(_options, bundle) {
					loaded = entryClosure(bundle);
				},
			},
		},
		// The page itself still preloads the chunks of its entry.
		resolveDependencies: (_file, dependencies, { hostType }) =>
			hostType === "js" ? dependencies.filter((name) => !loaded.has(name)) : dependencies,
	};
}
