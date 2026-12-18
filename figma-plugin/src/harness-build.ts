import { execFileSync } from "node:child_process";
import path from "node:path";

/**
 * The build folder that the harness runs. HARNESS_BUILD names one, such as the folder handed to a person for a test.
 * Without it, the harness builds the local target of this checkout.
 */
export function buildFolder(): string {
	const named = process.env.HARNESS_BUILD;
	if (named !== undefined && named !== "") {
		return path.resolve(named);
	}
	const root = path.join(import.meta.dirname, "..");
	execFileSync(process.execPath, ["build.ts", "local"], { cwd: root, stdio: "ignore" });
	return path.join(root, "build", "local");
}
