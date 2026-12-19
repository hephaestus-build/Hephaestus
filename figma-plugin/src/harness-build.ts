import { execFileSync } from "node:child_process";
import { existsSync } from "node:fs";
import path from "node:path";

const ROOT = path.join(import.meta.dirname, "..");

/**
 * The build folder that the harness runs. HARNESS_BUILD names one, such as the folder handed to a person for a test.
 * Without it, the harness builds the local target of this checkout.
 */
export function buildFolder(): string {
	const named = process.env.HARNESS_BUILD;
	if (named !== undefined && named !== "") {
		return path.resolve(named);
	}
	execFileSync(process.execPath, ["build.ts", "local"], { cwd: ROOT, stdio: "ignore" });
	return path.join(ROOT, "build", "local");
}

/**
 * Whether the build must hold a widget. This checkout's build must when the checkout has the widget's source, so a
 * build that drops the widget fails. A named build comes from another checkout: it must when it holds one.
 */
export function widgetExpected(folder: string): boolean {
	const named = process.env.HARNESS_BUILD;
	return named !== undefined && named !== ""
		? existsSync(path.join(folder, "widget", "code.js"))
		: existsSync(path.join(ROOT, "src", "widget.ts"));
}
