import { globSync, mkdirSync, rmSync, writeFileSync } from "node:fs";

import { STOP_EVERY_ROLE_HEADING } from "./lib/migration-guide.ts";
import { rewrite } from "./vertical-rewrite.ts";
import {
	applyTree,
	clean,
	git,
	movedTree,
	revision,
	snapshot,
	workingTree,
} from "./vertical-trees.ts";
import { inventory } from "./verticals/persistence.ts";
import {
	application,
	assignment,
	type Move,
	plan,
	recipe,
	type Sources,
	unmatchedRules,
} from "./verticals/plan.ts";
import { prove } from "./verticals/proof.ts";
import { migrationPath } from "./verticals/publication-migration.ts";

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

function inspect(owner: string, files: Sources, base: string, purpose: Purpose) {
	const move = plan(owner, files);
	const report = moveReport(files, move, purpose);
	const dir = `.context/verticals/${owner}`;
	mkdirSync(dir, { recursive: true });
	writeFileSync(`${dir}/rewrite.yml`, recipe(move));
	const { change, changes } = report.registry;
	const preview = `${dir}/publications.xml`;
	if (change) {
		writeFileSync(preview, change.xml);
	} else {
		rmSync(preview, { force: true });
	}
	writeFileSync(`${dir}/publications.tsv`, ["column\told\tnew", ...changes, ""].join("\n"));
	const manifest = ["source\tdestination\towner"];
	for (const file of git("ls-tree", "-rz", "--name-only", base, "--", application)
		.split("\0")
		.filter(Boolean)) {
		const assigned = assignment(file);
		manifest.push([file, move.paths.get(file) ?? file, assigned].join("\t"));
	}
	writeFileSync(`${dir}/paths.tsv`, `${manifest.join("\n")}\n`);
	writeFileSync(`${dir}/blocked.txt`, report.blocked.map((line) => `${line}\n`).join(""));

	const unmatched = unmatchedRules(
		git("ls-tree", "-rz", "--name-only", base, "--", application).split("\0"),
	);
	writeFileSync(`${dir}/inventory.txt`, `${[...report.entries, ...unmatched].join("\n")}\n`);
	console.log(
		`${owner}: ${move.paths.size} Java files, ${move.packages.size} packages, ${move.split.size} individual types. Recipe and inventory in ${dir}.`,
	);
	for (const entry of report.blocked) {
		console.error(`BLOCKED ${entry}`);
	}
	return { move, blocked: report.blocked.length, change };
}

function check(files: Sources, result: Sources, move: Move, other: string[] = []) {
	const proof = prove(files, result, move);
	for (const line of [...proof.excluded, ...proof.remainder, ...other]) {
		console.log(line);
	}
	console.log(`Remainder: ${proof.remainder.length} files, ${other.length} other change sets.`);
	if (!proof.ok || other.length > 0) {
		throw new Error("Changes outside the mechanical move");
	}
}

export async function replay(owner: string, base: string, purpose: Purpose) {
	const files = snapshot(base);
	const { move, blocked, change } = inspect(owner, files, base, purpose);
	if (blocked > 0) {
		throw new Error(`Unresolved persisted or configured names: ${blocked}`);
	}
	if (move.paths.size === 0) {
		return { files, result: files, external: move.external };
	}
	const result = await rewrite(files, move);
	const external = [...move.external];
	if (change) {
		result.set(change.file, change.xml);
		external.push(change.file);
	}
	check(files, result, move);
	return { files, result, external };
}

async function main() {
	const [action, owner, ref, ...rest] = process.argv.slice(2);
	if (
		owner === undefined ||
		rest.length > 0 ||
		(ref !== undefined && action === "apply") ||
		!["plan", "apply", "proof"].includes(action ?? "")
	) {
		throw new Error("Expected plan|apply|proof <owner> [base]");
	}
	const head = revision(ref ?? "HEAD");
	if (action === "apply") {
		clean(head);
		const { files, result, external } = await replay(owner, head, "move");
		if (files !== result) {
			const tree = movedTree(head, result, external);
			clean(head);
			applyTree(tree, false);
		}
	} else {
		const files = snapshot(head);
		const { move, blocked, change } = inspect(owner, files, head, "move");
		if (action === "proof") {
			const external = [...move.external];
			if (change) {
				const candidates = globSync(change.file.replace(/\d{14}/u, "*"));
				external.push(migrationPath(change.file, candidates));
			}
			const { files: after, other } = workingTree(head, files, external);
			check(files, after, move, other);
		}
		if (blocked > 0) {
			throw new Error(`Unresolved persisted or configured names: ${blocked}`);
		}
	}
}

if (import.meta.main) {
	await main().catch((error: unknown) => {
		console.error(error instanceof Error ? error.message : String(error));
		process.exitCode = 1;
	});
}
