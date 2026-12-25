import { globSync, mkdirSync, rmSync, writeFileSync } from "node:fs";

import { STOP_EVERY_ROLE_HEADING } from "./lib/migration-guide.ts";
import { applyTree, clean, movedTree, revision, snapshot, workingTree } from "./vertical-trees.ts";
import { inventory } from "./verticals/persistence.ts";
import { type Move, plan, type Sources, unmatchedHomes } from "./verticals/plan.ts";
import { prove } from "./verticals/proof.ts";
import { migrationPath } from "./verticals/publication-migration.ts";
import { rewrite } from "./verticals/rewrite.ts";

import settled from "./verticals/settled-by-hand.json" with { type: "json" };

const reports = ".context/verticals";

type Purpose = "move" | "rebase";

function hasPublicationStop(files: Sources) {
	for (const [file, text] of files) {
		if (!/^\.migration\/[^/]+\.md$/u.test(file) || file === ".migration/README.md") {
			continue;
		}
		const [heading = "", ...body] = text.split(/\r?\n/u);
		if (
			heading.startsWith(STOP_EVERY_ROLE_HEADING) &&
			body.some((line) => /\bevent_publication\b/u.test(line))
		) {
			return true;
		}
	}
	return false;
}

/** Takes out the open names that a person settles in the commit after the move. An entry that no name needs stays open. */
export function settleByHand(
	blocked: readonly string[],
	decisions: Readonly<Record<string, string>>,
) {
	const open = new Set(blocked);
	return {
		blocked: [
			...blocked.filter((name) => !Object.hasOwn(decisions, name)),
			...Object.keys(decisions)
				.filter((name) => !open.has(name))
				.map((name) => `settled by hand, but not open: ${name}`),
		],
		entries: Object.entries(decisions)
			.filter(([name]) => open.has(name))
			.map(([name, decision]) => `settle by hand ${name}: ${decision}`),
	};
}

export function moveReport(files: Sources, move: Move, purpose: Purpose) {
	const report = inventory(files, move);
	// A rebase drops the temporary move commit. Its historical inputs predate the release notice.
	if (purpose === "move" && report.registry.changes.length > 0 && !hasPublicationStop(files)) {
		report.blocked.push(
			`Commit a .migration/<slug>.md fragment with a "${STOP_EVERY_ROLE_HEADING}" heading and event_publication in the body before renaming publication types or listener IDs.`,
		);
	}
	return report;
}

function inspect(files: Sources, purpose: Purpose) {
	const move = plan(files);
	const report = moveReport(files, move, purpose);
	if (purpose === "move") {
		const { blocked, entries } = settleByHand(report.blocked, settled);
		report.blocked = blocked;
		report.entries.push(...entries);
	}
	mkdirSync(reports, { recursive: true });
	const { change, changes } = report.registry;
	const preview = `${reports}/publications.xml`;
	if (change) {
		writeFileSync(preview, change.xml);
	} else {
		rmSync(preview, { force: true });
	}
	const write = (name: string, lines: readonly string[]) =>
		writeFileSync(`${reports}/${name}`, lines.map((line) => `${line}\n`).join(""));
	write("publications.tsv", ["column\told\tnew", ...changes]);
	write("paths.tsv", [
		"source\tdestination",
		...[...move.paths, ...move.dropped].map((pair) => pair.join("\t")).toSorted(),
	]);
	write("blocked.txt", report.blocked);
	write("inventory.txt", [...report.entries, ...unmatchedHomes(files.keys())]);
	console.log(`${String(move.paths.size)} Java files move. Reports in ${reports}.`);
	return { move, blocked: report.blocked, change };
}

function refuse(blocked: readonly string[]) {
	for (const entry of blocked) {
		console.error(`BLOCKED ${entry}`);
	}
	if (blocked.length > 0) {
		throw new Error(`Unresolved persisted or configured names: ${String(blocked.length)}`);
	}
}

function check(files: Sources, result: Sources, move: Move, other: string[] = []) {
	const proof = prove(files, result, move);
	const lines = [...proof.excluded, ...proof.remainder, ...other];
	writeFileSync(`${reports}/proof.txt`, lines.map((line) => `${line}\n`).join(""));
	console.log(
		`The proof read every file. ${String(lines.length)} changes to review in ${reports}/proof.txt.`,
	);
	if (!proof.ok || other.length > 0) {
		for (const line of [
			...lines.filter((entry) => /^(?:unexpected|missing)/u.test(entry)),
			...other,
		]) {
			console.error(line);
		}
		throw new Error("Changes outside the mechanical move");
	}
}

/**
 * Moves the tree of a revision and proves the result. A rebase drops the moved fork, so the names that the fork leaves
 * open are no obstacle. The caller compares them with the open names of each feature revision.
 */
export function replay(base: string, purpose: Purpose) {
	const files = snapshot(base);
	const { move, blocked, change } = inspect(files, purpose);
	if (purpose === "move") {
		refuse(blocked);
	}
	if (move.paths.size === 0) {
		return { tree: revision(base, "tree"), moved: 0, blocked };
	}
	const result = rewrite(files, move);
	const external = [...move.external];
	if (change) {
		result.set(change.file, change.xml);
		external.push(change.file);
	}
	check(files, result, move);
	return { tree: movedTree(base, result, external), moved: move.paths.size, blocked };
}

function main() {
	const [action, ref, ...rest] = process.argv.slice(2);
	if (
		rest.length > 0 ||
		(ref !== undefined && action === "apply") ||
		!["plan", "apply", "proof"].includes(action ?? "")
	) {
		throw new Error("Expected plan|apply|proof [base]");
	}
	const head = revision(ref ?? "HEAD");
	if (action === "apply") {
		clean(head);
		const { tree } = replay(head, "move");
		clean(head);
		applyTree(tree, false);
		return;
	}
	const files = snapshot(head);
	const { move, blocked, change } = inspect(files, "move");
	if (action === "proof") {
		const external = [...move.external];
		if (change) {
			const candidates = globSync(change.file.replace(/\d{14}/u, "*"));
			external.push(migrationPath(change.file, candidates));
		}
		const { files: after, other } = workingTree(head, files, external);
		check(files, after, move, other);
	}
	refuse(blocked);
}

if (import.meta.main) {
	try {
		main();
	} catch (error) {
		console.error(error instanceof Error ? error.message : String(error));
		process.exitCode = 1;
	}
}
