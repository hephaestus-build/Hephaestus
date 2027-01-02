/** Stop only synthetic turns in the isolated release, through the normal owner endpoint. */
import { readFile } from "node:fs/promises";

import { stopSyntheticTurns } from "./lib/capacity-stop.ts";
import { asStringArray, parseJson } from "./lib/json.ts";

const base = "http://127.0.0.1:8080/api/workspaces/capacity-bench-course/mentoring";
const tokens = asStringArray(
	parseJson(await readFile("/bench/auth-tokens.json", "utf8")),
	"sessions",
);
const result = await stopSyntheticTurns(base, tokens);
if (process.argv.includes("--reset") && result.failures === 0 && result.remaining === 0) {
	for (const token of tokens) {
		const response = await fetch(`${base}/conversations/main`, {
			method: "DELETE",
			headers: { authorization: `Bearer ${token}` },
			redirect: "error",
			signal: AbortSignal.timeout(30_000),
		});
		await response.arrayBuffer();
		if (!response.ok) {
			throw new Error(`Synthetic owner reset failed: HTTP ${response.status}`);
		}
	}
}
process.stdout.write(`${JSON.stringify(result)}\n`);
process.exitCode = result.failures === 0 && result.remaining === 0 ? 0 : 1;
