// Runs the review runner in a workspace that the server's own components staged, against that server.
// Usage: node review-workspace.ts <folder> <gateway URL> <run id>. Standard input: what the session of each practice does, by its
// slug (`SessionScript`). Only the model's sessions are scripted. It exits as the runner does.
import { readFileSync, writeFileSync } from "node:fs";
import path from "node:path";

import { z } from "../../../main/resources/agent/work/practice-scripts/lib/core/practice-script.ts";
import { GOLDEN_RECORD } from "./golden-review-workspace.ts";
import {
	linkToolkit,
	practiceIndexOf,
	readJsonFile,
	runRunner,
	scriptSessions,
	sessionScriptSchema,
} from "./program-host-runner.ts";

const [cwd, gatewayUrl, runId] = process.argv.slice(2);
if (cwd === undefined || gatewayUrl === undefined || runId === undefined) {
	throw new Error("Expected the folder, the gateway URL and the run id");
}
linkToolkit(cwd);
const write = (file: string, text: string) => {
	writeFileSync(path.join(cwd, file), text);
};
write(
	"AGENTS.md",
	readFileSync(
		new URL("../../../main/resources/agent/pi-orchestrator.md", import.meta.url),
		"utf8",
	),
);
write(
	"pi-provider.json",
	JSON.stringify({ apiProtocol: "openai-completions", modelId: "test-model" }),
);
const slugs = practiceIndexOf(cwd);
for (const slug of slugs) {
	// The capture of a server test has no record of the provider, and the toolkit checks the shape of one.
	const file = `work/practice-scripts/practices/${slug}.inputs.json`;
	const inputs = z.looseObject({}).parse(readJsonFile(cwd, file));
	write(file, JSON.stringify({ ...inputs, item: GOLDEN_RECORD }));
}
scriptSessions(
	cwd,
	z.record(z.string(), sessionScriptSchema).parse(JSON.parse(readFileSync(0, "utf8"))),
);
const { status, stderr } = await runRunner(
	cwd,
	Object.fromEntries(slugs.map((slug) => [slug, "submit"])),
	{
		PI_HOST_REAL_SERVER: "true",
		LLM_PROXY_URL: `${gatewayUrl}/internal/llm`,
		SANDBOX_STEPS_URL: `${gatewayUrl}/internal/agent/runs/${runId}/steps`,
	},
);
process.stderr.write(stderr);
process.exitCode = status ?? 1;
