import { replay } from "./move-vertical.ts";
import { applyTree, clean, git, movedTree, revision, snapshot } from "./vertical-trees.ts";
import { plan } from "./verticals/plan.ts";

function commitTree(tree: string, ...message: string[]) {
	applyTree(tree, true);
	git("commit", "-S", "--allow-empty", ...message);
	if (git("rev-parse", "HEAD^{tree}") !== tree) {
		throw new Error("Committed tree differs from the proven replay");
	}
}

export async function rebase(branch: string, ontoRef: string) {
	const head = revision("HEAD");
	clean(head);
	git("check-ref-format", "--branch", branch);
	const tip = revision(`refs/heads/${branch}`);
	const onto = revision(ontoRef);
	const base = git("merge-base", tip, onto);
	if (base === tip || git("rev-list", "--merges", `${base}..${tip}`)) {
		throw new Error("Expected a non-empty linear feature branch");
	}
	const destination = snapshot(onto);
	const owner = plan("all", destination).paths.size === 0 ? "all" : "pilot";
	if (plan(owner, destination).paths.size > 0 || plan(owner, snapshot(base)).paths.size === 0) {
		throw new Error("No complete pilot or full move between the fork and the target");
	}

	// Prove the fork and every feature revision before touching any branch.
	const commits = git("rev-list", "--reverse", `${base}..${tip}`).split("\n");
	async function transform(ref: string) {
		const { result, external } = await replay(owner, ref, "rebase");
		return movedTree(ref, result, external);
	}
	const fork = await transform(base);
	const stack = new Map<string, string>();
	for (const ref of commits) {
		stack.set(ref, await transform(ref));
	}
	clean(head);
	if (revision(`refs/heads/${branch}`) !== tip || revision(ontoRef) !== onto) {
		throw new Error("Branch changed during replay");
	}
	git("switch", "-c", `${branch}-over-move`, base);
	commitTree(fork, "-m", "refactor(server): replay the package move on the feature base");
	const movedBase = revision("HEAD");
	for (const [ref, tree] of stack) {
		commitTree(tree, "-C", ref);
	}

	// The temporary move commit drops out. Never let updateRefs rewrite the
	// original branch. Stop a content conflict before the user edits imports.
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
		if (git("diff", "--name-only", "--diff-filter=U")) {
			git("rebase", "--abort");
		}
		throw error;
	}
}

async function main() {
	const [branch, ontoRef = "origin/main", ...rest] = process.argv.slice(2);
	if (branch === undefined || rest.length > 0) {
		throw new Error("Expected <feature-branch> [moved-main]");
	}
	await rebase(branch, ontoRef);
}

if (import.meta.main) {
	await main().catch((error: unknown) => {
		console.error(error instanceof Error ? error.message : String(error));
		process.exitCode = 1;
	});
}
