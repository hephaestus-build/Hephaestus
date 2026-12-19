// Prints the owned-interaction baseline (`hephaestus/owned-interaction`) as a Markdown table per
// directory, so a pull request can show its counts fall. `webapp/DESIGN.md` § Layers has the rule.
import { fileURLToPath } from "node:url";

import { asRecord, readJsonFileSync } from "./lib/json.ts";

const KINDS = ["keydown", "focus", "aria", "role", "part"] as const;
type Row = Record<(typeof KINDS)[number] | "files", number>;

const BASELINE = fileURLToPath(
	new URL("../webapp/tools/owned-interaction-baseline.json", import.meta.url),
);

/** `components/<area>` for a component, else the first directory under `src/`. */
export function groupOf(file: string): string {
	const [root, top, area, ...rest] = file.split("/");
	if (root !== "src" || top === undefined || area === undefined) {
		return "src";
	}
	return top === "components" && rest.length > 0 ? `components/${area}` : top;
}

export function ledger(baseline: Record<string, unknown>): string {
	const rows = new Map<string, Row>();
	const total: Row = { keydown: 0, focus: 0, aria: 0, role: 0, part: 0, files: 0 };
	for (const [file, value] of Object.entries(baseline)) {
		const counts = asRecord(value, file);
		const group = groupOf(file);
		const row = rows.get(group) ?? { keydown: 0, focus: 0, aria: 0, role: 0, part: 0, files: 0 };
		for (const kind of KINDS) {
			const count = counts[kind] ?? 0;
			if (typeof count !== "number") {
				throw new TypeError(`${file}.${kind} must be a number`);
			}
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

if (import.meta.main) {
	console.log(ledger(asRecord(readJsonFileSync(BASELINE), BASELINE)));
}
