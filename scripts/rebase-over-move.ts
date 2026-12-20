import { replay } from "./move-vertical.ts";
import { applyTree, clean, git, revision, snapshot } from "./vertical-trees.ts";
import { plan } from "./verticals/plan.ts";

function commitTree(tree: string, ...message: string[]) {
	applyTree(tree, true);
	git("commit", "-S", "--allow-empty", ...message);
	if (git("rev-parse", "HEAD^{tree}") !== tree) {
		throw new Error("Committed tree differs from the proven replay");
	}
}

/**
 * Rebases a branch from the fork, a commit before the move, onto a target that has the move. The fork is the merge base
 * unless the caller names it. A squash merge hides the commits before the move, so the merge base can be too old.
 */
export function rebase(branch: string, ontoRef: string, forkRef?: string) {
	const head = revision("HEAD");
	clean(head);
	git("check-ref-format", "--branch", branch);
	const tip = revision(`refs/heads/${branch}`);
	const onto = revision(ontoRef);
	const base = git("merge-base", tip, forkRef === undefined ? onto : revision(forkRef));
	if (forkRef !== undefined && base !== revision(forkRef)) {
		throw new Error(`Rebase the branch onto ${forkRef} first`);
	}
	if (base === tip || git("rev-list", "--merges", `${base}..${tip}`)) {
		throw new Error("Expected a non-empty linear feature branch");
	}
	if (plan(snapshot(onto)).paths.size > 0) {
		throw new Error("The target does not have the complete move");
	}

	// Prove the fork and every feature revision before touching any branch.
	const commits = git("rev-list", "--reverse", `${base}..${tip}`).split("\n");
	const fork = replay(base, "rebase");
	if (fork.moved === 0) {
		throw new Error("The fork already has the move. Use git rebase");
	}
	const stack = new Map(commits.map((ref) => [ref, replay(ref, "rebase")]));
	const open = new Set([...stack.values()].flatMap(({ blocked }) => blocked));
	clean(head);
	if (revision(`refs/heads/${branch}`) !== tip || revision(ontoRef) !== onto) {
		throw new Error("Branch changed during replay");
	}
	git("switch", "-c", `${branch}-over-move`, base);
	commitTree(fork.tree, "-m", "refactor(server): replay the package move on the feature base");
	const movedBase = revision("HEAD");
	for (const [ref, { tree }] of stack) {
		commitTree(tree, "-C", ref);
	}

	// The move commit settled the names that the fork leaves open. Only the author can settle a name that the feature adds.
	for (const name of open.difference(new Set(fork.blocked))) {
		console.log(`REVIEW ${name}`);
	}

	// The temporary move commit drops out. Never let updateRefs rewrite the original branch.
	try {
		git(
			"-c",
			"rerere.enabled=false",
			"rebase",
			"--no-autostash",
			"--no-update-refs",
			"--gpg-sign",
			"--onto",
			onto,
			movedBase,
		);
	} catch (error) {
		const conflicts = git("diff", "--name-only", "--diff-filter=U");
		if (!conflicts) {
			throw error;
		}
		git("rebase", "--abort");
		throw new Error(
			[
				"The branch and the target changed the same lines after the move:",
				conflicts,
				`${branch}-over-move has the moved commits. Resolve the conflicts there, with the new names:`,
				`git rebase --no-update-refs --onto ${onto} ${movedBase}`,
			].join("\n"),
			{ cause: error },
		);
	}
}

function main() {
	const [branch, ontoRef = "origin/main", forkRef, ...rest] = process.argv.slice(2);
	if (branch === undefined || rest.length > 0) {
		throw new Error("Expected <feature-branch> [moved-main] [last-commit-before-the-move]");
	}
	rebase(branch, ontoRef, forkRef);
}

if (import.meta.main) {
	try {
		main();
	} catch (error) {
		console.error(error instanceof Error ? error.message : String(error));
		process.exitCode = 1;
	}
}
