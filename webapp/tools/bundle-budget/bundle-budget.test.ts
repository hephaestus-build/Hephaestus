import { describe, expect, it } from "vitest";

import {
	type Acceptance,
	acceptGrowth,
	type BuiltChunk,
	type BundleSizes,
	entryViolations,
	followRenames,
	growthViolations,
	lazyKey,
	measure,
	TOLERANCE_BYTES,
} from "./bundle-budget";

const chunk = (overrides: Partial<BuiltChunk> & Pick<BuiltChunk, "fileName">): BuiltChunk => ({
	isEntry: false,
	isDynamicEntry: false,
	facadeModule: null,
	imports: [],
	dynamicImports: [],
	gzipBytes: 100,
	packages: [],
	...overrides,
});

const PROFILE =
	"src/routes/_authenticated/w/$workspaceSlug/practice-profile.tsx?tsr-split=component";

const build = [
	chunk({ fileName: "index.js", isEntry: true, imports: ["shell.js"], gzipBytes: 300 }),
	chunk({ fileName: "shell.js", imports: ["index.js"], packages: ["react"] }),
	// The profile's chunk shares the shell with the entry, and adds a chart library of its own.
	chunk({
		fileName: "profile.js",
		isDynamicEntry: true,
		facadeModule: PROFILE,
		imports: ["shell.js", "charts.js"],
		gzipBytes: 50,
	}),
	chunk({ fileName: "charts.js", packages: ["recharts"], gzipBytes: 400 }),
];

// A review sheet's chunk that loads a files tree through `import()`. The tree shares a focus helper
// with the sheet, so Rolldown places the helper in the sheet's chunk.
const sheetAndTree = (tree: Partial<BuiltChunk>) => [
	chunk({ fileName: "index.js", isEntry: true, gzipBytes: 300 }),
	chunk({
		fileName: "sheet.js",
		isDynamicEntry: true,
		facadeModule: "src/Sheet.tsx",
		dynamicImports: ["tree.js"],
		gzipBytes: 80_000,
	}),
	chunk({
		fileName: "tree.js",
		isDynamicEntry: true,
		facadeModule: "src/Tree.tsx",
		imports: ["sheet.js"],
		gzipBytes: 15_000,
		...tree,
	}),
	chunk({ fileName: "vendor.js", packages: ["heavy-tree"], gzipBytes: 200_000 }),
];

describe("lazyKey", () => {
	it("keeps an application module and cuts a dependency's versioned install path", () => {
		expect(lazyKey(PROFILE)).toBe(PROFILE);
		expect(lazyKey("../node_modules/.pnpm/recharts@3.0.0/node_modules/recharts/es6/index.js")).toBe(
			"recharts/es6/index.js",
		);
	});
});

describe("measure", () => {
	it("counts the entry's static closure and what each lazy chunk adds past it", () => {
		expect(measure(build)).toStrictEqual({
			sizes: { entry: 400, lazy: { [PROFILE]: 450 } },
			entryPackages: ["react"],
			lazyPackages: { [PROFILE]: ["recharts"] },
		});
	});

	it("counts what a lazy load fetches: not the chunks that its importer already loaded", () => {
		expect(measure(sheetAndTree({})).sizes.lazy["src/Tree.tsx"]).toBe(15_000);
	});

	it("counts a new dependency of a lazy load in full, so the budget still breaks on it", () => {
		const head = measure(sheetAndTree({ imports: ["sheet.js", "vendor.js"] }));
		expect(head.sizes.lazy["src/Tree.tsx"]).toBe(215_000);
		const base = measure(sheetAndTree({}));
		expect(growthViolations(head.sizes, base.sizes, [])).toStrictEqual([
			"src/Tree.tsx grew from 15000 to 215000 gzip bytes.",
		]);
	});

	it("counts a chunk that only one of a lazy load's importers loads", () => {
		const twoImporters = [
			...sheetAndTree({}),
			chunk({
				fileName: "page.js",
				isDynamicEntry: true,
				facadeModule: "src/Page.tsx",
				dynamicImports: ["tree.js"],
				gzipBytes: 500,
			}),
		];
		expect(measure(twoImporters).sizes.lazy["src/Tree.tsx"]).toBe(95_000);
	});

	it("refuses a build without exactly one entry", () => {
		expect(() => measure([chunk({ fileName: "a.js" })])).toThrow("one entry chunk");
	});
});

describe("entryViolations", () => {
	it("breaks on a route-only package in the entry closure", () => {
		expect(entryViolations(measure(build), ["react"])).toStrictEqual([
			"react is in the entry closure; only the routes that use it may load it.",
		]);
		expect(entryViolations(measure(build), ["recharts"])).toStrictEqual([]);
	});
});

const accept = (load: string, growthBytes: number): Acceptance => ({
	load,
	growthBytes,
	acceptedBy: "https://github.com/hephaestus-build/Hephaestus/pull/1",
	reason: "a shared chunk",
});

describe("growthViolations", () => {
	const base: BundleSizes = { entry: 5000, lazy: { [PROFILE]: 5000 } };

	it("passes growth within the tolerance of the base build, however far the base drifted", () => {
		// Main measured this: earlier changes each grew the profile by less than the tolerance.
		const drifted: BundleSizes = { entry: 5000, lazy: { [PROFILE]: 5000 + 950 } };
		const head: BundleSizes = { entry: 5000, lazy: { [PROFILE]: 5000 + 950 + 300 } };
		expect(growthViolations(head, drifted, [])).toStrictEqual([]);
		expect(
			growthViolations({ entry: 5000 + TOLERANCE_BYTES, lazy: base.lazy }, base, []),
		).toStrictEqual([]);
	});

	it("breaks on growth past the tolerance, unless this change accepts it", () => {
		const head: BundleSizes = { entry: 5001 + TOLERANCE_BYTES, lazy: base.lazy };
		expect(growthViolations(head, base, [])).toStrictEqual([
			expect.stringContaining(`The entry closure grew from 5000 to ${5001 + TOLERANCE_BYTES}`),
		]);
		const accepted = accept("entry", 1 + TOLERANCE_BYTES);
		expect(growthViolations(head, base, [accepted])).toStrictEqual([]);
		// An acceptance covers the growth it records, not any growth of its load.
		expect(
			growthViolations({ ...head, entry: head.entry + TOLERANCE_BYTES + 1 }, base, [accepted]),
		).toHaveLength(1);
	});

	it("keeps an acceptance whole when a change that merged first grew the same load", () => {
		const merged: BundleSizes = { entry: 5000, lazy: { [PROFILE]: 5000 + 9000 } };
		const head: BundleSizes = { entry: 5000, lazy: { [PROFILE]: 5000 + 9000 + 2000 } };
		expect(growthViolations(head, merged, [accept(PROFILE, 2000)])).toStrictEqual([]);
	});

	it("grants only the accepted growth after the load shrank on main", () => {
		const shrunk: BundleSizes = { entry: 5000, lazy: { [PROFILE]: 1000 } };
		const head: BundleSizes = { entry: 5000, lazy: { [PROFILE]: 5000 + 2000 } };
		expect(growthViolations(head, shrunk, [accept(PROFILE, 2000)])).toHaveLength(1);
	});

	it("counts only what a moved file gained", () => {
		const now = "src/new.route.tsx?tsr-split=component";
		const old: BundleSizes = { entry: 5000, lazy: { "src/old.tsx?tsr-split=component": 9000 } };
		const moved = followRenames(old, [["src/old.tsx", "src/new.route.tsx"]]);
		const ofSize = (size: number): BundleSizes => ({
			entry: 5000,
			lazy: { [now]: size },
		});
		expect(growthViolations(ofSize(9000 + TOLERANCE_BYTES), moved, [])).toStrictEqual([]);
		expect(growthViolations(ofSize(12_000), moved, [])).toStrictEqual([
			`${now} grew from 9000 to 12000 gzip bytes.`,
		]);
		// Without the rename it is a new chunk.
		expect(growthViolations(ofSize(9000), followRenames(old, []), [])).toHaveLength(1);
	});

	it("counts a new lazy chunk as growth from nothing", () => {
		const head: BundleSizes = {
			entry: 5000,
			lazy: { ...base.lazy, "new.tsx": TOLERANCE_BYTES + 1 },
		};
		expect(growthViolations(head, base, [])).toStrictEqual([
			`new.tsx, a new lazy chunk, grew from 0 to ${TOLERANCE_BYTES + 1} gzip bytes.`,
		]);
		expect(growthViolations(head, base, [accept("new.tsx", TOLERANCE_BYTES + 1)])).toStrictEqual(
			[],
		);
		expect(growthViolations({ entry: 5000, lazy: { "new.tsx": 10 } }, base, [])).toStrictEqual([]);
	});

	it("breaks when a lazy chunk is gone and the entry grew, and passes a removed one", () => {
		const gone = { entry: 5000, lazy: { ...base.lazy, "old.tsx": 10 } };
		expect(
			growthViolations({ entry: 5001 + TOLERANCE_BYTES, lazy: base.lazy }, gone, []),
		).toStrictEqual([
			expect.stringContaining("The entry closure grew from"),
			"old.tsx is no longer a lazy chunk, and the entry grew: it may load with every page now.",
		]);
		expect(growthViolations(base, gone, [])).toStrictEqual([]);
	});
});

describe("acceptGrowth", () => {
	const base: BundleSizes = { entry: 5000, lazy: { "a.tsx": 5000, "b.tsx": 5000 } };

	it("accepts each load that this change grew past the tolerance, by who accepts it, and then checks clean", () => {
		const head: BundleSizes = {
			entry: 5000 + TOLERANCE_BYTES,
			lazy: { "a.tsx": 5001 + TOLERANCE_BYTES, "b.tsx": 5003, "new.tsx": 2 * TOLERANCE_BYTES },
		};
		const accepted = acceptGrowth(head, base, "#3", "a shared chunk");
		expect(accepted).toStrictEqual([
			{
				load: "a.tsx",
				growthBytes: 1 + TOLERANCE_BYTES,
				acceptedBy: "#3",
				reason: "a shared chunk",
			},
			{
				load: "new.tsx",
				growthBytes: 2 * TOLERANCE_BYTES,
				acceptedBy: "#3",
				reason: "a shared chunk",
			},
		]);
		expect(growthViolations(head, base, accepted)).toStrictEqual([]);
	});

	it("accepts nothing when no load grew past the tolerance", () => {
		expect(acceptGrowth(base, base, "#3", "a shared chunk")).toStrictEqual([]);
	});
});
