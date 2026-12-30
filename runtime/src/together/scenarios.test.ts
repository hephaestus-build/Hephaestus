import test from "node:test";

import { overTools } from "./scenario-runner.ts";
import { play, scenarios } from "./scenarios.ts";

for (const scenario of scenarios) {
	await test(`together: ${scenario.name}`, async () => {
		await play(scenario, overTools());
	});
}
