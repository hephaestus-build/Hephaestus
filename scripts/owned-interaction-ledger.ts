// Prints the owned-interaction baseline (`hephaestus/owned-interaction`) as a Markdown table per
// directory, so a pull request can show its counts fall. With `--check`, it fails when a count grew
// against the debt base. `webapp/DESIGN.md` § Layers has the rule.
import path from "node:path";
import { fileURLToPath } from "node:url";

import { baseSource, debtBase, ratchetProblems } from "./lib/debt-ratchet.ts";
import { asRecord, parseJson, readJsonFileSync } from "./lib/json.ts";
import { inAreaPaths } from "./lib/webapp-area-paths.ts";

const KINDS = ["keydown", "focus", "aria", "role", "part"] as const;
type Row = Record<(typeof KINDS)[number] | "files", number>;

const ROOT = fileURLToPath(new URL("..", import.meta.url));
export const BASELINE = "webapp/tools/owned-interaction-baseline.json";

function countOf(counts: Record<string, unknown>, file: string, kind: string): number {
	const count = counts[kind] ?? 0;
	if (typeof count !== "number") {
		throw new TypeError(`${file}.${kind} must be a number`);
	}
	return count;
}

/** `components/<folder>` for a component and `areas/<area>` for a file of an area, else the first directory under `src/`. */
export function groupOf(file: string): string {
	const [root, top, area, ...rest] = file.split("/");
	if (root !== "src" || top === undefined || area === undefined) {
		return "src";
	}
	return (top === "components" || top === "areas") && rest.length > 0 ? `${top}/${area}` : top;
}

export function ledger(baseline: Record<string, unknown>): string {
	const rows = new Map<string, Row>();
	const total: Row = { keydown: 0, focus: 0, aria: 0, role: 0, part: 0, files: 0 };
	for (const [file, value] of Object.entries(baseline)) {
		const counts = asRecord(value, file);
		const group = groupOf(file);
		const row = rows.get(group) ?? { keydown: 0, focus: 0, aria: 0, role: 0, part: 0, files: 0 };
		for (const kind of KINDS) {
			const count = countOf(counts, file, kind);
			row[kind] += count;
			total[kind] += count;
		}
		row.files += 1;
		total.files += 1;
		rows.set(group, row);
	}
	const line = (name: string, row: Row) =>
		`| ${name} | ${[...KINDS, "files" as const].map((column) => row[column]).join(" | ")} |`;
	return [
		`| Directory | ${KINDS.join(" | ")} | files |`,
		`| --- |${" ---: |".repeat(KINDS.length + 1)}`,
		...[...rows]
			.toSorted(([a], [b]) => (a < b ? -1 : 1))
			.map(([group, row]) => line(`\`${group}\``, row)),
		line("**Total**", total),
	].join("\n");
}

/** One identity per counted occurrence, `src/x.tsx#focus#2`, so a higher count is a new identity. */
export function countIds(baseline: Record<string, unknown>): string[] {
	return Object.entries(baseline).flatMap(([file, value]) => {
		const counts = asRecord(value, file);
		return KINDS.flatMap((kind) =>
			Array.from(
				{ length: countOf(counts, file, kind) },
				(_, index) => `${file}#${kind}#${index + 1}`,
			),
		);
	});
}

/**
 * The counts that grew against the baseline at the debt base, or a file that the base did not list. The lint rule
 * keeps the baseline equal to the code, so a fall is already in the file.
 */
export function growth(baseline: Record<string, unknown>, base: Record<string, unknown>): string[] {
	const ids = countIds(baseline);
	return ratchetProblems(ids, ids, countIds(base));
}

if (import.meta.main) {
	const baseline = asRecord(readJsonFileSync(path.join(ROOT, BASELINE)), BASELINE);
	if (process.argv.includes("--check")) {
		const base = baseSource(BASELINE, ROOT);
		// The baseline is committed, so a base without it is a base that cannot be compared, not a first baseline.
		if (base === undefined) {
			console.error(
				`${BASELINE} is not in the debt base ${debtBase(BASELINE, ROOT)}, so its growth cannot be checked. Run git fetch origin main, or set PR_BASE_SHA to a commit that has it.`,
			);
			process.exit(1);
		}
		const problems = growth(
			baseline,
			asRecord(parseJson(inAreaPaths(base)), `${BASELINE} at the debt base`),
		);
		if (problems.length > 0) {
			console.error(
				`${BASELINE} may only shrink. Remove the new interaction code instead of raising its count (webapp/DESIGN.md § Layers):\n${problems.join("\n")}`,
			);
			process.exit(1);
		}
		console.log(`${BASELINE}: ${countIds(baseline).length} occurrences; no growth.`);
	} else {
		console.log(ledger(baseline));
	}
}
