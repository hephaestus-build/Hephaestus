import { mkdirSync, writeFileSync } from "node:fs";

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
} from "./verticals/plan.ts";
import { prove } from "./verticals/proof.ts";

function inspect(owner: string, files: Sources, base: string) {
	const move = plan(owner, files);
	const report = inventory(files, move);
	const dir = `.context/verticals/${owner}`;
	mkdirSync(dir, { recursive: true });
	writeFileSync(`${dir}/rewrite.yml`, recipe(move));
	const manifest = ["source\tdestination\towner"];
	for (const file of git("ls-tree", "-rz", "--name-only", base, "--", application)
		.split("\0")
		.filter(Boolean)) {
		const assigned = assignment(file);
		manifest.push([file, move.paths.get(file) ?? file, assigned].join("\t"));
	}
	writeFileSync(`${dir}/paths.tsv`, `${manifest.join("\n")}\n`);
	writeFileSync(`${dir}/blocked.txt`, report.blocked.map((line) => `${line}\n`).join(""));

	writeFileSync(`${dir}/inventory.txt`, `${report.entries.join("\n")}\n`);
	console.log(
		`${owner}: ${move.paths.size} Java files, ${move.packages.size} packages, ${move.split.size} individual types. Recipe and inventory in ${dir}.`,
	);
	for (const entry of report.blocked) {
		console.error(`BLOCKED ${entry}`);
	}
	return { move, blocked: report.blocked.length };
}

function check(files: Sources, result: Sources, move: Move, other: string[] = []) {
	const proof = prove(files, result, move);
	for (const line of [...proof.remainder, ...other]) {
		console.log(line);
	}
	console.log(`Remainder: ${proof.remainder.length} files, ${other.length} other change sets.`);
	if (!proof.ok || other.length > 0) {
		throw new Error("Changes outside the mechanical move");
	}
}

export async function replay(owner: string, base: string) {
	const files = snapshot(base);
	const { move, blocked } = inspect(owner, files, base);
	if (blocked > 0) {
		throw new Error(`Unresolved persisted or configured names: ${blocked}`);
	}
	if (move.paths.size === 0) {
		return { files, result: files, external: move.external };
	}
	const result = await rewrite(files, move);
	check(files, result, move);
	return { files, result, external: move.external };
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
		const { files, result, external } = await replay(owner, head);
		if (files !== result) {
			const tree = movedTree(head, result, external);
			clean(head);
			applyTree(tree, false);
		}
	} else {
		const files = snapshot(head);
		const { move, blocked } = inspect(owner, files, head);
		if (action === "proof") {
			const { files: after, other } = workingTree(head, files, move.external);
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
