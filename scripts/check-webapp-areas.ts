import path from "node:path";
import { ratchetProblems } from "./lib/debt-ratchet.ts";
import { baseline, measure } from "./web-modules.ts";

export { measure } from "./web-modules.ts";
if (import.meta.main) {
	const actual = measure(path.resolve(import.meta.dirname, ".."));
	const errors = ratchetProblems(actual, baseline, undefined);
	if (errors.length > 0) {
		console.error(errors.join("\n"));
		console.error(
			"Compose modules in routes. Remove cycles between features. Keep tool names, marks and presentation rules in the tool’s integration folder.",
		);
		process.exitCode = 1;
	}
}
