/**
 * Compares a build's bundle with the build of the commit it merges onto:
 * `node tools/bundle-budget/compare.ts <metadata> <base metadata> <base name> <renames> <base accepted-growth directory> [<accepted-growth directory>]`.
 * `<renames>` is a JSON file with the old and the new path of each file that the change moved.
 * `scripts/verify-webapp-build.ts` makes both builds with one install. With `BUNDLE_BUDGET=update`,
 * it writes this change's acceptances, by `BUNDLE_ACCEPTED_BY`, to its own file in `accepted-growth/`.
 * Without it, a failed check writes the file that would accept the growth to the directory `BUNDLE_PROPOSAL`.
 */
import { existsSync, mkdirSync, readdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

import { z } from "zod";

import {
	type Acceptance,
	acceptedGrowth,
	acceptGrowth,
	type BundleSizes,
	bundleMetadata,
	followRenames,
	growthViolations,
	measure,
	TOLERANCE_BYTES,
} from "./bundle-budget.ts";

const UPDATE_COMMAND =
	'BUNDLE_BUDGET=update BUNDLE_ACCEPTED_REASON="<why the growth is worth it>" vp run verification:webapp-build';

/** The acceptances in one change's file. */
function acceptancesOf(file: string): Acceptance[] {
	const parsed = acceptedGrowth.safeParse(JSON.parse(readFileSync(file, "utf8")));
	if (!parsed.success) {
		throw new Error(
			`${file} is not an accepted-growth file: ${parsed.error.message}\nDelete it, then run \`${UPDATE_COMMAND}\`.`,
		);
	}
	return parsed.data.accepted;
}

/** The `.json` files of `directory`, one per change; a base from before the directory has none. */
function changeFiles(directory: string): string[] {
	return existsSync(directory)
		? readdirSync(directory)
				.filter((name) => name.endsWith(".json"))
				.sort()
		: [];
}

/** The acceptances that `base` holds. It can have a file in an older form, which then grants nothing. */
function spentIn(base: string): Acceptance[] {
	return changeFiles(base).flatMap((name) => {
		const source: unknown = JSON.parse(readFileSync(path.join(base, name), "utf8"));
		return acceptedGrowth.safeParse(source).data?.accepted ?? [];
	});
}

const sameAcceptance = (a: Acceptance, b: Acceptance) =>
	a.load === b.load && a.growthBytes === b.growthBytes && a.acceptedBy === b.acceptedBy;

/**
 * The acceptances in one file that this change adds. One that the base holds is spent, also in an edited or
 * renamed file: the change that added it has merged, so its growth is in the base build. A file that the base
 * holds unchanged is not parsed.
 */
function ownIn(directory: string, base: string, name: string): Acceptance[] {
	const [file, merged] = [path.join(directory, name), path.join(base, name)];
	if (existsSync(merged) && readFileSync(merged, "utf8") === readFileSync(file, "utf8")) {
		return [];
	}
	const spent = spentIn(base);
	return acceptancesOf(file).filter(
		(entry) => !spent.some((other) => sameAcceptance(entry, other)),
	);
}

/** The acceptances that this change adds to those of `base`. */
export function ownAcceptances(directory: string, base: string): Acceptance[] {
	return changeFiles(directory).flatMap((name) => ownIn(directory, base, name));
}

/** The file of the change that `acceptedBy` names: `pr-<number>.json`, or the branch's name. */
export function acceptanceFile(acceptedBy: string): string {
	const pullRequest = /\/pull\/(?<number>\d+)$/u.exec(acceptedBy)?.groups?.number;
	if (pullRequest !== undefined) {
		return `pr-${pullRequest}.json`;
	}
	const slug = acceptedBy
		.replace(/^branch /u, "")
		.toLowerCase()
		.replaceAll(/[^a-z0-9]+/gu, "-")
		.replaceAll(/^-|-$/gu, "");
	if (slug === "") {
		throw new Error(`Cannot name an accepted-growth file after '${acceptedBy}'`);
	}
	return `${slug}.json`;
}

/**
 * Writes this change's acceptances to its own file, and removes the spent files of earlier changes.
 * A removed file is in the base, so a parallel change never adds or edits it. Git history keeps it.
 */
export function recordAcceptances(
	directory: string,
	acceptedBy: string,
	accepted: readonly Acceptance[],
	base: string,
): { file: string; removed: string[] } {
	mkdirSync(directory, { recursive: true });
	const own = acceptanceFile(acceptedBy);
	const removed = changeFiles(directory).filter(
		(name) => name !== own && ownIn(directory, base, name).length === 0,
	);
	for (const name of removed) {
		rmSync(path.join(directory, name));
	}
	const file = path.join(directory, own);
	if (accepted.length === 0) {
		rmSync(file, { force: true });
	} else {
		writeFileSync(file, `${JSON.stringify({ accepted }, null, "\t")}\n`);
	}
	return { file, removed };
}

/**
 * Writes the acceptances that would cover this change to `directory`, for the owner to commit. A load without
 * a reason from `own` gets an empty one, which the check refuses: only the owner can say why it is worth it.
 */
export function proposeAcceptances(
	directory: string,
	acceptedBy: string,
	grown: readonly Acceptance[],
	own: readonly Acceptance[],
): string {
	mkdirSync(directory, { recursive: true });
	const accepted = grown.map((entry) => ({
		...entry,
		reason: own.find(({ load }) => load === entry.load)?.reason ?? "",
	}));
	const file = path.join(directory, acceptanceFile(acceptedBy));
	writeFileSync(file, `${JSON.stringify({ accepted }, null, "\t")}\n`);
	return file;
}

function sizesOf(file: string): BundleSizes {
	return measure(bundleMetadata.parse(JSON.parse(readFileSync(file, "utf8"))).chunks).sizes;
}

const signed = (bytes: number) => (bytes > 0 ? `+${bytes}` : String(bytes));

/** What the change does to each load, largest growth first. */
export function summary(head: BundleSizes, base: BundleSizes, baseName: string): string[] {
	const changed = Object.entries(head.lazy)
		.map(([facade, now]) => [facade, now - (base.lazy[facade] ?? 0)] as const)
		.filter(([, delta]) => delta !== 0)
		.sort(([, a], [, b]) => b - a)
		.slice(0, 5);
	return [
		`Bundle against ${baseName}; a change may grow each load by ${TOLERANCE_BYTES} gzip bytes:`,
		`  entry ${head.entry} (${signed(head.entry - base.entry)})`,
		...changed.map(([facade, delta]) => `  ${facade} ${head.lazy[facade] ?? 0} (${signed(delta)})`),
	];
}

if (import.meta.main) {
	// One file per change, so parallel changes that each accept growth never edit the same file. The
	// check reads the files that this change adds or edits.
	const ACCEPTED = fileURLToPath(new URL("accepted-growth/", import.meta.url));
	// The head's acceptances are this checkout's, unless a merge group judges an entry ahead in its own tree.
	const [headFile, baseFile, baseName, renamesFile, baseAccepted, headAccepted = ACCEPTED] =
		process.argv.slice(2);
	if (
		headFile === undefined ||
		baseFile === undefined ||
		baseName === undefined ||
		renamesFile === undefined ||
		baseAccepted === undefined
	) {
		throw new Error(
			"Usage: node tools/bundle-budget/compare.ts <metadata> <base metadata> <base name> <renames> <base accepted-growth directory> [<accepted-growth directory>]",
		);
	}
	const head = sizesOf(headFile);
	const renames = z
		.array(z.tuple([z.string(), z.string()]))
		.parse(JSON.parse(readFileSync(renamesFile, "utf8")));
	const base = followRenames(sizesOf(baseFile), renames);
	process.stdout.write(`${summary(head, base, baseName).join("\n")}\n`);
	const acceptedBy = process.env.BUNDLE_ACCEPTED_BY;
	if (process.env.BUNDLE_BUDGET === "update" && acceptedBy !== undefined && acceptedBy !== "") {
		const reason = process.env.BUNDLE_ACCEPTED_REASON?.trim() ?? "";
		if (reason === "") {
			throw new Error(`Say why the growth is worth it: ${UPDATE_COMMAND}`);
		}
		const accepted = acceptGrowth(head, base, acceptedBy, reason);
		const { file, removed } = recordAcceptances(ACCEPTED, acceptedBy, accepted, baseAccepted);
		process.stdout.write(
			`Recorded ${accepted.length} accepted growth for ${acceptedBy} in ${file}${removed.length > 0 ? `; removed the spent ${removed.join(", ")}` : ""}\n`,
		);
	} else {
		const own = ownAcceptances(headAccepted, baseAccepted);
		const violations = growthViolations(head, base, own);
		if (violations.length > 0) {
			process.stderr.write(
				`${[
					...violations,
					`When the growth is intended, run \`${UPDATE_COMMAND}\` and commit what it changes in webapp/tools/bundle-budget/accepted-growth/.`,
				].join("\n")}\n`,
			);
			const proposal = process.env.BUNDLE_PROPOSAL ?? "";
			if (proposal !== "" && acceptedBy !== undefined && acceptedBy !== "") {
				const file = proposeAcceptances(
					proposal,
					acceptedBy,
					acceptGrowth(head, base, acceptedBy, ""),
					own,
				);
				process.stderr.write(
					`Or take ${path.basename(file)} from this run's bundle-record artifact, write each empty reason, and commit it there.\n`,
				);
			}
			process.exitCode = 1;
		}
	}
}
