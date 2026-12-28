import assert from "node:assert/strict";
import { existsSync } from "node:fs";
import { test } from "node:test";

import { asArray, asRecord, isRecord } from "./lib/json.ts";

void test("the story tests take their page setup from the preview, which a plain frame runs too", async () => {
	// Page setup in a Vitest setup file runs only in the story tests, so a play could pass there and
	// fail in the Storybook interface (#5911). The Vitest plugin applies the preview's annotations
	// itself, so the story project needs no setup file at all.
	// The resolved config, as Vitest sees it, in and out of CI: a setup file cannot hide in any shape.
	for (const ci of [undefined, "1"]) {
		const story = await storyProject(ci);
		assert.equal(
			story.setupFiles,
			undefined,
			`the story project has no setup file (CI=${ci ?? "unset"})`,
		);
	}
	assert.equal(existsSync("webapp/.storybook/vitest.setup.ts"), false);
});

/** The `test` options of the project named "storybook" in webapp/vite.config.ts, loaded with `CI` set as given. */
async function storyProject(ci: string | undefined): Promise<Record<string, unknown>> {
	const previous = process.env.CI;
	if (ci === undefined) {
		delete process.env.CI;
	} else {
		process.env.CI = ci;
	}
	try {
		const url = new URL("../webapp/vite.config.ts", import.meta.url);
		// A fresh module per environment: the config reads it when the module loads.
		url.search = `ci=${ci ?? ""}`;
		const loaded: unknown = await import(url.href);
		const configExport = asRecord(loaded, "webapp/vite.config.ts").default;
		const evaluated: unknown =
			typeof configExport === "function"
				? await Reflect.apply(configExport, undefined, [{ command: "serve", mode: "test" }])
				: configExport;
		const config = asRecord(evaluated, "the config");
		const projects = asArray(asRecord(config.test, "config.test").projects, "test.projects");
		const stories = projects
			.map((project) => (isRecord(project) && isRecord(project.test) ? project.test : undefined))
			.filter((options) => options?.name === "storybook");
		assert.equal(stories.length, 1, 'one project named "storybook" in webapp/vite.config.ts');
		return asRecord(stories[0], "the story project's test options");
	} finally {
		if (previous === undefined) {
			delete process.env.CI;
		} else {
			process.env.CI = previous;
		}
	}
}
