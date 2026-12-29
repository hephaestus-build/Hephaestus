import { defineConfig, devices } from "@playwright/test";

import { E2E_BASE_URL } from "./e2e/urls.ts";

const onCI = process.env.CI !== undefined;

export default defineConfig({
	testDir: "./e2e",
	testMatch: "**/*.spec.ts",
	// Files run side by side, on one server and database. The tests of one file run in order, unless the file says
	// otherwise, so tests that change what another test reads belong in its file.
	fullyParallel: false,
	forbidOnly: onCI,
	workers: onCI ? 4 : undefined,
	timeout: 60_000,
	reporter: [
		...(onCI ? [["github"] as const] : [["list"] as const]),
		["./e2e/coverage-reporter.ts"],
	],
	use: {
		baseURL: E2E_BASE_URL,
		trace: "retain-on-failure",
		screenshot: "only-on-failure",
	},
	projects: [{ name: "chromium", use: { ...devices["Desktop Chrome"] } }],
});
