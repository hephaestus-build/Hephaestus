// The Pi client of LlmProxyIntegrationTest. The proxy has two open steps, one for each practice.
import assert from "node:assert/strict";
import path from "node:path";

import { ModelRuntime, SessionManager } from "@earendil-works/pi-coding-agent";

import { waitForGateway } from "../../../main/resources/agent/pi-gateway-wait.ts";
import {
	practiceHeaderExtension,
	registerHephaestusProvider,
} from "../../../main/resources/agent/pi-provider.ts";
import { openRunSession } from "../../../main/resources/agent/pi-session.ts";

const [cwd, url, first, firstStep, second, secondStep] = process.argv.slice(2);
assert.ok(
	cwd !== undefined &&
		url !== undefined &&
		first !== undefined &&
		firstStep !== undefined &&
		second !== undefined &&
		secondStep !== undefined,
);
const modelRuntime = await ModelRuntime.create({
	authPath: path.join(cwd, "auth.json"),
	modelsPath: path.join(cwd, "models.json"),
	allowModelNetwork: false,
});
const config = { apiProtocol: "openai-completions", modelId: "test-model", maxOutputTokens: 4096 };
assert.ok(
	registerHephaestusProvider(
		modelRuntime,
		config,
		{ LLM_PROXY_URL: url, LLM_PROXY_TOKEN: "test-only" },
		"test-only",
	),
);
const model = modelRuntime.getModel("hephaestus", config.modelId);
assert.ok(model);

const call = async (practice: string, step: string, expected?: string) => {
	const { session } = await openRunSession(
		{ cwd, agentDir: cwd },
		{
			modelRuntime,
			model,
			thinkingLevel: "off",
			systemPrompt: "Review the practice.",
			tools: [],
			customTools: [],
			extensions: [practiceHeaderExtension(practice, step)],
			settings: { retry: { enabled: false }, compaction: { enabled: false } },
			sessionManager: SessionManager.inMemory(cwd),
		},
	);
	try {
		const rules: string[] = [];
		session.agent.streamFunction = waitForGateway(
			session.agent.streamFunction,
			Date.now() + 15_000,
			{
				refused: (rule) => {
					rules.push(rule);
					return true;
				},
			},
		);
		await session.prompt("Review the captured evidence.");
		assert.deepEqual(rules, expected === undefined ? [] : [expected]);
		const answer = session.messages.at(-1);
		assert.ok(answer?.role === "assistant");
		assert.equal(answer.stopReason, expected === undefined ? "stop" : "error");
	} finally {
		session.dispose();
	}
};

await call(first, firstStep);
await call(first, secondStep, "STEP_REFUSED");
await call(first, firstStep, "PRACTICE_BUDGET");
await call(second, secondStep);
