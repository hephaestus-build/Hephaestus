/**
 * Fails when `packages/sdk` can reach React or CSS.
 * The package runs in a browser, a worker, the Figma plugin sandbox and Node, so React and CSS
 * belong in `packages/ui`.
 *
 * `publicHoistPattern` in `pnpm-workspace.yaml` makes `react` resolvable from every package, so a
 * missing dependency declaration does not stop `import "react"`. The lint rule in
 * `packages/sdk/.oxlintrc.json` judges the source. This gate judges the manifest and the resolved
 * dependency graph in `pnpm-lock.yaml`.
 */
import { readFile } from "node:fs/promises";
import path from "node:path";

import { parseAllDocuments } from "yaml";

import { isRecord } from "./lib/json.ts";

const ROOT = path.resolve(import.meta.dirname, "..");
const SDK = "packages/sdk";
const LOCKFILE = "pnpm-lock.yaml";

const REACT_PACKAGES = new Set(["react", "react-dom", "@types/react", "@types/react-dom"]);
const REACT_PEERS = new Set(["react", "react-dom"]);
const STYLESHEET = /\.(?:css|scss|sass|less|pcss)(?:\?.*)?$/u;
const DEPENDENCY_FIELDS = [
	"dependencies",
	"devDependencies",
	"optionalDependencies",
	"peerDependencies",
] as const;
// What a linked workspace package brings to the packages that depend on it.
const RUNTIME_FIELDS = ["dependencies", "optionalDependencies", "peerDependencies"] as const;

export interface SdkHeadlessInput {
	/** The parsed `pnpm-lock.yaml`. */
	lockfile: unknown;
	/** The parsed `packages/sdk/package.json`, or `undefined` when the file does not exist. */
	manifest: unknown;
}

function isReactPackage(name: string): boolean {
	return REACT_PACKAGES.has(name) || name.startsWith("@tanstack/react-");
}

function recordOf(value: unknown): Record<string, unknown> {
	return isRecord(value) ? value : {};
}

/** The name of a `name@version` key. A name never holds an `@` after its first character. */
function nameOf(key: string): string {
	const at = key.indexOf("@", 1);
	return at === -1 ? key : key.slice(0, at);
}

/** A snapshot key without its peer suffix is the key of its `packages` entry. */
function withoutPeers(key: string): string {
	const open = key.indexOf("(");
	return open === -1 ? key : key.slice(0, open);
}

/** The snapshot key of a dependency, or `undefined` for a link to a workspace directory. */
function snapshotKey(name: string, version: string): string | undefined {
	if (version.startsWith("link:")) {
		return undefined;
	}
	// An alias or a tarball dependency lists the full `name@version` as its version.
	return withoutPeers(version).includes("@") ? version : `${name}@${version}`;
}

function manifestProblems(manifest: unknown): string[] {
	if (!isRecord(manifest)) {
		return [`${SDK}/package.json is not a JSON object.`];
	}
	const problems: string[] = [];
	if (manifest.style !== undefined) {
		problems.push(`${SDK}/package.json sets "style", which points at a stylesheet.`);
	}
	for (const target of exportEntries(manifest.exports)) {
		if (STYLESHEET.test(target)) {
			problems.push(`${SDK}/package.json exports the stylesheet "${target}".`);
		}
	}
	for (const field of DEPENDENCY_FIELDS) {
		for (const name of Object.keys(recordOf(manifest[field]))) {
			if (isReactPackage(name)) {
				problems.push(`${SDK}/package.json lists ${name} in ${field}.`);
			}
		}
	}
	return problems;
}

/** Every subpath and every target string of an `exports` value. */
function exportEntries(exports: unknown): string[] {
	if (typeof exports === "string") {
		return [exports];
	}
	if (Array.isArray(exports)) {
		return exports.flatMap(exportEntries);
	}
	return Object.entries(recordOf(exports)).flatMap(([key, value]) => [
		key,
		...exportEntries(value),
	]);
}

function reactReason(name: string, peers: string[]): string | undefined {
	if (isReactPackage(name)) {
		return "is a React package";
	}
	const reactPeer = peers.find((peer) => REACT_PEERS.has(peer));
	return reactPeer === undefined ? undefined : `declares ${reactPeer} as a peer`;
}

interface Visit {
	key: string;
	path: string[];
}

function graphProblems(lockfile: unknown): string[] {
	const root = recordOf(lockfile);
	const importers = recordOf(root.importers);
	const packages = recordOf(root.packages);
	const snapshots = recordOf(root.snapshots);
	if (importers[SDK] === undefined) {
		return [`${LOCKFILE} has no importer "${SDK}". Run \`vp install\`.`];
	}

	const problems: string[] = [];
	const seen = new Set<string>();
	const reported = new Set<string>();
	const queue: Visit[] = [];
	const visitedImporters = new Set<string>();

	const enqueue = (key: string | undefined, from: string[]): void => {
		if (key !== undefined && !seen.has(key)) {
			seen.add(key);
			queue.push({ key, path: [...from, key] });
		}
	};
	const readImporter = (importer: string, fields: readonly string[], from: string[]): void => {
		if (visitedImporters.has(importer)) {
			return;
		}
		visitedImporters.add(importer);
		for (const field of fields) {
			for (const [name, entry] of Object.entries(recordOf(recordOf(importers[importer])[field]))) {
				const version = isRecord(entry) ? entry.version : entry;
				if (typeof version !== "string") {
					problems.push(`${LOCKFILE} importer "${importer}" gives ${name} no resolved version.`);
				} else if (version.startsWith("link:")) {
					const linked = path.posix.join(importer, version.slice("link:".length));
					if (importers[linked] === undefined) {
						problems.push(`${LOCKFILE} has no importer "${linked}", which "${importer}" links.`);
					} else {
						readImporter(linked, RUNTIME_FIELDS, [...from, linked]);
					}
				} else {
					enqueue(snapshotKey(name, version), from);
				}
			}
		}
	};
	readImporter(SDK, DEPENDENCY_FIELDS, [SDK]);

	for (let visit = queue.shift(); visit !== undefined; visit = queue.shift()) {
		const { key } = visit;
		const entry = snapshots[key];
		if (!isRecord(entry)) {
			problems.push(`${LOCKFILE} has no snapshot for ${key}.`);
			continue;
		}
		const name = nameOf(key);
		const peers = Object.keys(recordOf(recordOf(packages[withoutPeers(key)]).peerDependencies));
		const reason = reactReason(name, peers);
		if (reason !== undefined) {
			// One line for each package, whichever peer set resolved it. Its dependencies are not walked:
			// removing this package removes them.
			if (!reported.has(withoutPeers(key))) {
				reported.add(withoutPeers(key));
				problems.push(
					`${withoutPeers(key)} ${reason}: ${visit.path.map(withoutPeers).join(" > ")}`,
				);
			}
			continue;
		}
		for (const field of ["dependencies", "optionalDependencies"] as const) {
			for (const [child, version] of Object.entries(recordOf(entry[field]))) {
				if (typeof version === "string") {
					enqueue(snapshotKey(child, version), visit.path);
				}
			}
		}
	}
	return problems;
}

/** Every reason that `packages/sdk` is not headless; empty when it is. */
export function sdkHeadlessProblems({ lockfile, manifest }: SdkHeadlessInput): string[] {
	if (manifest === undefined) {
		return [`${SDK}/package.json does not exist: the headless SDK package is missing.`];
	}
	return [...manifestProblems(manifest), ...graphProblems(lockfile)];
}

async function readIfPresent(file: string): Promise<string | undefined> {
	try {
		return await readFile(path.join(ROOT, file), "utf8");
	} catch (error) {
		if (error instanceof Error && "code" in error && error.code === "ENOENT") {
			return undefined;
		}
		throw error;
	}
}

if (import.meta.main) {
	// pnpm 12 writes an env document first. The project's resolution is the last document.
	const lockfileDocument = parseAllDocuments((await readIfPresent(LOCKFILE)) ?? "").at(-1);
	const lockfile: unknown = lockfileDocument?.toJS();
	const manifestText = await readIfPresent(`${SDK}/package.json`);
	const manifest: unknown = manifestText === undefined ? undefined : JSON.parse(manifestText);
	const problems = sdkHeadlessProblems({ lockfile, manifest });
	for (const problem of problems) {
		process.stderr.write(`${problem}\n`);
	}
	if (problems.length > 0) {
		process.stderr.write(
			"packages/sdk is headless: React and CSS belong in @tumaet/hephaestus-ui. See docs/contributor/local-verification.mdx § SDK package boundary.\n",
		);
		process.exitCode = 1;
	} else {
		process.stdout.write("check-sdk-headless: packages/sdk reaches no React and no CSS.\n");
	}
}
