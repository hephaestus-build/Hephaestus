/**
 * Stops the pre-push hook when node_modules was not installed from the current `pnpm-lock.yaml`. An
 * outdated install makes the type checks read outdated packages and report thousands of errors that
 * the push did not cause.
 *
 * The hook runs this before `vp`, so it imports only Node built-ins: an outdated install may lack a
 * package that `vp` or the push checks load.
 */
import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import path from "node:path";

const isObject = (value: unknown): value is Record<string, unknown> =>
	typeof value === "object" && value !== null && !Array.isArray(value);

/**
 * The problem when pnpm did not install every project of the workspace from the lockfile at `root`.
 * pnpm 12 records the first 32 hex digits of the lockfile's SHA-256 in its workspace state, and
 * under `lockfiles` each project that a filtered install left on another lockfile. A project that
 * no install covered sets `filteredInstall`. An older pnpm records no digest.
 */
export function staleInstall(root: string): string | undefined {
	const state = path.join(root, "node_modules", ".pnpm-workspace-state-v1.json");
	let recorded: unknown;
	try {
		recorded = JSON.parse(readFileSync(state, "utf8"));
	} catch {
		// No state, or one that an interrupted install left half written: no install to trust.
	}
	const validation = isObject(recorded) ? recorded.validation : undefined;
	const lockfile = createHash("sha256")
		.update(readFileSync(path.join(root, "pnpm-lock.yaml")))
		.digest("hex")
		.slice(0, 32);
	const current =
		isObject(recorded) &&
		recorded.filteredInstall !== true &&
		isObject(validation) &&
		validation.lockfile === lockfile &&
		(validation.lockfiles === undefined ||
			(isObject(validation.lockfiles) && Object.keys(validation.lockfiles).length === 0));
	return current
		? undefined
		: "node_modules is older than pnpm-lock.yaml: run pnpm install --frozen-lockfile";
}

if (import.meta.main) {
	const problem = staleInstall(path.resolve(import.meta.dirname, ".."));
	if (problem !== undefined) {
		console.error(problem);
		process.exit(1);
	}
}
