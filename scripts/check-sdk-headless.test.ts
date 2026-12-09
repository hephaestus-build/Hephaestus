import assert from "node:assert/strict";
import { test } from "node:test";

import { sdkHeadlessProblems } from "./check-sdk-headless.ts";

interface Fixture {
	/** Importer entries of `packages/sdk`, as `name: version`. */
	direct: Record<string, string>;
	/** Snapshots by key, each with its `dependencies`. */
	snapshots: Record<string, Record<string, string>>;
	/** Peer dependencies by `packages` key. */
	peers?: Record<string, Record<string, string>>;
	/** Importers besides the root and `packages/sdk`. */
	importers?: Record<string, unknown>;
}

const lockfile = ({ direct, snapshots, peers = {}, importers = {} }: Fixture) => ({
	lockfileVersion: "9.0",
	importers: {
		...importers,
		".": {},
		"packages/sdk": {
			dependencies: Object.fromEntries(
				Object.entries(direct).map(([name, version]) => [name, { specifier: version, version }]),
			),
		},
	},
	packages: Object.fromEntries(
		Object.keys(snapshots).map((key) => {
			const bare = key.split("(")[0] ?? key;
			return [bare, { resolution: { integrity: "sha512-x" }, peerDependencies: peers[bare] }];
		}),
	),
	snapshots: Object.fromEntries(
		Object.entries(snapshots).map(([key, dependencies]) => [key, { dependencies }]),
	),
});

const MANIFEST = { name: "@tumaet/hephaestus-sdk", dependencies: { zod: "4.6.7" } };

const CLEAN: Fixture = {
	direct: { "@tanstack/query-core": "5.102.8", zod: "4.6.7" },
	snapshots: {
		"@tanstack/query-core@5.102.8": {},
		"zod@4.6.7": {},
	},
};

void test("a graph without React or CSS passes", () => {
	assert.deepEqual(sdkHeadlessProblems({ lockfile: lockfile(CLEAN), manifest: MANIFEST }), []);
});

void test("a direct React dependency fails, in the lockfile and in the manifest", () => {
	const problems = sdkHeadlessProblems({
		lockfile: lockfile({
			direct: { react: "19.2.8" },
			snapshots: { "react@19.2.8": {} },
		}),
		manifest: { ...MANIFEST, dependencies: { react: "catalog:" } },
	});
	assert.deepEqual(problems, [
		"packages/sdk/package.json lists react in dependencies.",
		"react@19.2.8 is a React package: packages/sdk > react@19.2.8",
	]);
});

void test("the manifest rejects React types, react-dom and a TanStack React adapter in every dependency field", () => {
	const problems = sdkHeadlessProblems({
		lockfile: lockfile(CLEAN),
		manifest: {
			devDependencies: { "@types/react": "19.2.18" },
			optionalDependencies: { "react-dom": "19.2.8" },
			peerDependencies: { "@tanstack/react-query": "5.102.8" },
		},
	});
	assert.deepEqual(problems, [
		"packages/sdk/package.json lists @types/react in devDependencies.",
		"packages/sdk/package.json lists react-dom in optionalDependencies.",
		"packages/sdk/package.json lists @tanstack/react-query in peerDependencies.",
	]);
});

void test("React reached through a transitive dependency fails with its path", () => {
	const problems = sdkHeadlessProblems({
		lockfile: lockfile({
			direct: { first: "1.0.0" },
			snapshots: {
				"first@1.0.0": { second: "2.0.0" },
				"second@2.0.0": { react: "19.2.8" },
				"react@19.2.8": {},
			},
		}),
		manifest: MANIFEST,
	});
	assert.deepEqual(problems, [
		"react@19.2.8 is a React package: packages/sdk > first@1.0.0 > second@2.0.0 > react@19.2.8",
	]);
});

void test("a package that declares React as a peer fails, whichever peers resolved it", () => {
	const problems = sdkHeadlessProblems({
		lockfile: lockfile({
			direct: { widget: "1.0.0(react@19.2.8)" },
			snapshots: {
				"widget@1.0.0(react@19.2.8)": { react: "19.2.8" },
				"react@19.2.8": {},
			},
			peers: { "widget@1.0.0": { react: "^19" } },
		}),
		manifest: MANIFEST,
	});
	assert.deepEqual(problems, [
		"widget@1.0.0 declares react as a peer: packages/sdk > widget@1.0.0",
	]);
});

void test("@tanstack/react-query fails and @tanstack/query-core passes", () => {
	const failing = sdkHeadlessProblems({
		lockfile: lockfile({
			direct: { "@tanstack/react-query": "5.102.8(react@19.2.8)" },
			snapshots: {
				"@tanstack/react-query@5.102.8(react@19.2.8)": {
					"@tanstack/query-core": "5.102.8",
					react: "19.2.8",
				},
				"@tanstack/query-core@5.102.8": {},
				"react@19.2.8": {},
			},
		}),
		manifest: MANIFEST,
	});
	assert.deepEqual(failing, [
		"@tanstack/react-query@5.102.8 is a React package: packages/sdk > @tanstack/react-query@5.102.8",
	]);
	assert.deepEqual(sdkHeadlessProblems({ lockfile: lockfile(CLEAN), manifest: MANIFEST }), []);
});

void test("a stylesheet in the manifest fails: a style field and an export", () => {
	const problems = sdkHeadlessProblems({
		lockfile: lockfile(CLEAN),
		manifest: {
			...MANIFEST,
			style: "./dist/styles.css",
			exports: {
				".": { types: "./dist/index.d.ts", import: "./dist/index.js" },
				"./styles.css": "./dist/styles.css",
				"./theme": { default: "./src/theme.scss" },
			},
		},
	});
	assert.deepEqual(problems, [
		'packages/sdk/package.json sets "style", which points at a stylesheet.',
		'packages/sdk/package.json exports the stylesheet "./styles.css".',
		'packages/sdk/package.json exports the stylesheet "./dist/styles.css".',
		'packages/sdk/package.json exports the stylesheet "./src/theme.scss".',
	]);
});

void test("a dependency that links another workspace package brings that package's dependencies", () => {
	const linked = lockfile({
		direct: { "@hephaestus/other": "link:../other" },
		snapshots: { "react@19.2.8": {} },
		importers: {
			"packages/other": { dependencies: { react: { specifier: "19.2.8", version: "19.2.8" } } },
		},
	});
	assert.deepEqual(sdkHeadlessProblems({ lockfile: linked, manifest: MANIFEST }), [
		"react@19.2.8 is a React package: packages/sdk > packages/other > react@19.2.8",
	]);
});

void test("a missing packages/sdk fails", () => {
	assert.deepEqual(sdkHeadlessProblems({ lockfile: lockfile(CLEAN), manifest: undefined }), [
		"packages/sdk/package.json does not exist: the headless SDK package is missing.",
	]);
	assert.deepEqual(
		sdkHeadlessProblems({
			lockfile: { importers: { ".": {} }, packages: {}, snapshots: {} },
			manifest: MANIFEST,
		}),
		['pnpm-lock.yaml has no importer "packages/sdk". Run `vp install`.'],
	);
});
