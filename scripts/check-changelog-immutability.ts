import { execFileSync } from "node:child_process";
import { XMLParser } from "fast-xml-parser";
import { SyntaxValidator } from "fast-xml-validator";

import nodePath from "node:path";

import {
	type ChangelogElement,
	attribute,
	changelogParser,
	elements,
	text,
} from "./lib/changelog-xml.ts";
import { CHANGELOG_DIRECTORY, NEXT_CHANGELOG_DIRECTORY, migrationTime } from "./lib/changelog.ts";
import { isSet } from "./lib/env.ts";
import { asArray, asRecord, asString, isRecord } from "./lib/json.ts";
import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";

const directory = `${CHANGELOG_DIRECTORY}/`;
export const MASTER_CHANGELOG = "server/application/src/main/resources/db/master.xml";
export const LEGACY_OWNER_POLICIES =
	"server/application/src/test/resources/architecture/legacy-owner-policies.txt";
const master = MASTER_CHANGELOG;
export interface ChangelogSnapshot {
	blobs: ReadonlyMap<string, string>;
	master: string;
	/** The content of a changelog file in this snapshot. */
	read: (path: string) => string;
}

/**
 * The one correction of a released migration. The released statement filled the disk with temporary files on a large
 * installation, and no later file can stop it. The new one adds the same rows, and its validCheckSum accepts a database
 * that ran the released one. Both blobs are exact, so any other edit of the file stays refused.
 */
export const CORRECTED_MIGRATION = {
	path: `${NEXT_CHANGELOG_DIRECTORY}/20261215034024-fix-feedback-copied-identities.xml`,
	released: "67b33514d42bf87efc1063950142a380a57712ab",
	corrected: "b4155e64ff4bdd734d7d288f01ef3fe291aa952a",
};

const isCorrection = (path: string, released: string, blob: string | undefined): boolean =>
	path === CORRECTED_MIGRATION.path &&
	released === CORRECTED_MIGRATION.released &&
	blob === CORRECTED_MIGRATION.corrected;

const parser = new XMLParser({
	ignoreAttributes: false,
	isArray: (name) => name === "include" || name === "includeAll",
});

/** A rollback that does something: reverse changes, statements, or another change set's changes. */
const reverses = (rollback: ChangelogElement): boolean =>
	attribute(rollback, "changeSetId") !== "" ||
	text(rollback).trim() !== "" ||
	Object.keys(rollback).some((key) => !key.startsWith("@_") && key !== "#text");

/**
 * Liquibase derives no reverse for raw SQL or a custom change, so each new one states its rollback: reverse
 * statements, or a `<stop>` whose message names the backup to restore. docs/contributor/database-migration.mdx
 * § Rollback of raw SQL owns the rule.
 */
export function recoveryProblems(file: string, xml: string): string[] {
	SyntaxValidator.validate(xml);
	const document: unknown = changelogParser.parse(xml);
	const root = isRecord(document) ? elements(document, "databaseChangeLog")[0] : undefined;
	return elements(root ?? {}, "changeSet").flatMap((set) => {
		const raw = ["sql", "sqlFile", "customChange"].filter((name) => elements(set, name).length > 0);
		const rollbacks = elements(set, "rollback");
		const silentStop = rollbacks
			.flatMap((rollback) => elements(rollback, "stop"))
			.some((stop) => text(stop).trim() === "" && attribute(stop, "message").trim() === "");
		if (raw.length === 0 || (rollbacks.some(reverses) && !silentStop)) {
			return [];
		}
		return [
			`${file} change set ${attribute(set, "id")}: ${raw.join(" and ")} without a rollback. Write the reverse statements, or <rollback><stop>…</stop></rollback> whose message names the backup to restore.`,
		];
	});
}

const canonical = (value: unknown) =>
	JSON.stringify(
		Object.entries(asRecord(value, "includeAll attributes")).toSorted(([a], [b]) =>
			a.localeCompare(b),
		),
	);

function includes(xml: string, requireAutomatic = false): string[] {
	if (!xml) {
		return [];
	}
	SyntaxValidator.validate(xml);
	const document: unknown = parser.parse(xml);
	const root = asRecord(document, "changelog document").databaseChangeLog;
	if (root === "") {
		return [];
	}
	const changelog = asRecord(root, "databaseChangeLog");
	if (changelog.changeSet !== undefined) {
		throw new Error("Keep change sets in timestamped files, not master.xml");
	}
	const automatic = asArray(changelog.includeAll ?? [], "automatic includes");
	if (automatic.length > 0 || requireAutomatic) {
		const expected = {
			"@_path": "./changelog/next",
			"@_relativeToChangelogFile": "true",
			"@_errorIfMissingOrEmpty": "false",
			"@_endsWithFilter": ".xml",
			"@_maxDepth": "1",
		};

		if (
			automatic.length !== 1 ||
			canonical(automatic[0]) !== canonical(expected) ||
			!/<includeAll\b[^>]*\/>\s*<\/databaseChangeLog>\s*$/u.test(
				xml.replaceAll(/<!--[\s\S]*?-->/gu, ""),
			)
		) {
			throw new Error("End master.xml with the one flat XML includeAll for ./changelog/next");
		}
	}
	return asArray(changelog.include ?? [], "changelog includes").map((value) => {
		const attributes = asRecord(value, "include attributes");
		asString(attributes["@_file"], "include file");
		return JSON.stringify(Object.entries(attributes).toSorted(([a], [b]) => a.localeCompare(b)));
	});
}

const ADDED_RENAME =
	/^[ \t]*ALTER TABLE public\.(?<from>[a-z_0-9]+) RENAME TO (?<to>[a-z_0-9]+);[ \t]*$/gmu;

/** The new name of each table that an added migration renames. A rollback renames nothing on the way forward. */
function renamedTables(before: ChangelogSnapshot, after: ChangelogSnapshot): Map<string, string> {
	const renamed = new Map<string, string>();
	for (const file of after.blobs.keys()) {
		if (!file.startsWith(directory) || before.blobs.has(file)) {
			continue;
		}
		const document: unknown = changelogParser.parse(after.read(file));
		const root = isRecord(document) ? elements(document, "databaseChangeLog")[0] : undefined;
		const statements = elements(root ?? {}, "changeSet")
			.flatMap((set) => elements(set, "sql"))
			.map((sql) => text(sql).replaceAll(/\/\*[\s\S]*?\*\//gu, ""))
			.join("\n");
		for (const { groups } of statements.matchAll(ADDED_RENAME)) {
			if (groups?.from !== undefined && groups.to !== undefined) {
				renamed.set(groups.from, groups.to);
			}
		}
	}
	return renamed;
}

function ownerPolicyProblems(before: ChangelogSnapshot, after: ChangelogSnapshot): string[] {
	if (!before.blobs.has(LEGACY_OWNER_POLICIES)) {
		return [];
	}
	if (!after.blobs.has(LEGACY_OWNER_POLICIES)) {
		return ["Keep the owner policy exception list even when it is empty."];
	}
	const previousTables = new Set(before.read(LEGACY_OWNER_POLICIES).split(/\s+/u));
	const tables = after.read(LEGACY_OWNER_POLICIES).split(/\s+/u);
	/** The exception of a renamed table takes its new name: one old name leaves the list for one new name. */
	const renamed = new Set(
		[...renamedTables(before, after)]
			.filter(([from]) => previousTables.has(from) && !tables.includes(from))
			.map(([, to]) => to),
	);
	return tables
		.filter((table) => table !== "" && !previousTables.has(table) && !renamed.has(table))
		.map(
			(table) =>
				`The first migration of ${table} must include its owner policy. The exception list can only shrink.`,
		);
}

export function violations(before: ChangelogSnapshot, after: ChangelogSnapshot): string[] {
	const errors: string[] = [];
	let oldIncludes: string[];
	let newIncludes: string[];
	try {
		oldIncludes = includes(before.master);
		newIncludes = includes(after.master, true);
	} catch (error) {
		return [`Invalid changelog: ${error instanceof Error ? error.message : String(error)}`];
	}
	for (const [path, blob] of before.blobs) {
		const now = after.blobs.get(path);
		if (path.startsWith(directory) && now !== blob && !isCorrection(path, blob, now)) {
			errors.push(`Released migration changed: ${path}`);
		}
	}
	if (
		newIncludes.length !== oldIncludes.length ||
		oldIncludes.some((include, index) => newIncludes[index] !== include)
	) {
		errors.push(
			"The released explicit include prefix must not change; add migrations through includeAll.",
		);
	}
	errors.push(...ownerPolicyProblems(before, after));
	const previous = [...before.blobs.keys()]
		.filter((file) => file.startsWith(`${NEXT_CHANGELOG_DIRECTORY}/`))
		.toSorted()
		.at(-1);
	for (const file of after.blobs.keys()) {
		if (!file.startsWith(directory) || before.blobs.has(file)) {
			continue;
		}
		try {
			if (nodePath.posix.dirname(file) !== NEXT_CHANGELOG_DIRECTORY) {
				throw new Error(`New migrations belong in ${NEXT_CHANGELOG_DIRECTORY}: ${file}`);
			}
			migrationTime(file);
			if (previous !== undefined && file <= previous) {
				throw new Error(`New migration sorts before existing history: ${file} <= ${previous}`);
			}
			errors.push(...recoveryProblems(file, after.read(file)));
		} catch (error) {
			errors.push(error instanceof Error ? error.message : String(error));
		}
	}

	return errors;
}

function git(...args: string[]): string {
	return execFileSync("git", args, { encoding: "utf8", maxBuffer: CAPTURE_LIMIT_BYTES });
}

/** The changelogs, master.xml and owner policy exceptions of a commit, as git stores them. */
export function snapshot(revision: string): ChangelogSnapshot {
	const commit = git("rev-parse", "--verify", "--end-of-options", `${revision}^{commit}`).trim();
	const entries = git(
		"ls-tree",
		"-r",
		"-z",
		commit,
		"--",
		directory,
		master,
		LEGACY_OWNER_POLICIES,
	);
	const blobs = new Map<string, string>();
	for (const entry of entries.split("\0").filter(Boolean)) {
		const [metadata, path] = entry.split("\t");
		const blob = metadata?.split(" ")[2];
		if (path !== undefined && blob !== undefined) {
			blobs.set(path, blob);
		}
	}
	const read = (path: string) => git("show", `${commit}:${path}`);
	return { blobs, master: blobs.has(master) ? read(master) : "", read };
}

if (import.meta.main) {
	const [base, head = "HEAD"] = process.argv.slice(2);
	if (!isSet(base) || process.argv.length > 4) {
		throw new Error("Usage: node scripts/check-changelog-immutability.ts <base> [head]");
	}
	const errors = violations(snapshot(base), snapshot(head));
	for (const error of errors) {
		console.error(`::error::${error}`);
	}
	if (errors.length > 0) {
		process.exitCode = 1;
	} else {
		console.log(
			"Released migrations are unchanged, and each new raw SQL change set states its rollback.",
		);
	}
}
