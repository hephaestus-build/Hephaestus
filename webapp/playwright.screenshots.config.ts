import { defineConfig, devices } from "@playwright/test";

import { BASE_URL, PORT } from "./e2e/screenshots/server.ts";

// The user-guide screenshots: `docs/contributor/add-a-user-guide-screenshot.mdx`.
export default defineConfig({
	testDir: "./e2e/screenshots",
	testMatch: "**/*.shot.ts",
	fullyParallel: true,
	// The first screens load the fresh build at the same time.
	workers: 2,
	expect: { timeout: 15_000 },
	timeout: 60_000,
	reporter: [["list"]],
	use: { baseURL: BASE_URL },
	projects: [{ name: "chromium", use: { ...devices["Desktop Chrome"] } }],
	webServer: {
		command: `vp build && vp preview --host 127.0.0.1 --port ${PORT} --strictPort`,
		url: BASE_URL,
		reuseExistingServer: false,
		timeout: 120_000,
	},
});
