import path from "node:path";
import { measure } from "./web-modules.ts";

export { measure } from "./web-modules.ts";
if (import.meta.main) {
	const errors = measure(path.resolve(import.meta.dirname, ".."));
	if (errors.length > 0) {
		console.error(errors.join("\n"));
		console.error(
			"Compose modules in routes. Remove cycles between features. Keep tool names, marks and presentation rules in the tool’s integration folder.",
		);
		process.exitCode = 1;
	}
}
