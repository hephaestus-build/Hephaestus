import { execFileSync } from "node:child_process";

import type { Plugin } from "vite-plus";

/** One line of `git` in this checkout, or nothing where git has no answer. */
function git(...args: string[]) {
	try {
		return execFileSync("git", args, { cwd: import.meta.dirname, encoding: "utf8" }).trim();
	} catch {
		return "";
	}
}

/**
 * The development server writes its branch and commit into the page, so a developer with several
 * worktrees sees which one runs. It reads them for each page load, because a checkout changes them.
 */
export function checkoutMeta(): Plugin {
	return {
		name: "hephaestus:checkout-meta",
		apply: "serve",
		transformIndexHtml: () => [
			{
				tag: "meta",
				attrs: { name: "hephaestus-branch", content: git("branch", "--show-current") },
				injectTo: "head",
			},
			{
				tag: "meta",
				attrs: { name: "hephaestus-commit", content: git("rev-parse", "HEAD") },
				injectTo: "head",
			},
		],
	};
}
