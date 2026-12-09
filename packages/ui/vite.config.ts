import { defineConfig } from "vite-plus";

import { loadLintConfig } from "../../webapp/tools/oxlint/load-config.ts";

export default defineConfig({
	lint: loadLintConfig(new URL(".oxlintrc.json", import.meta.url)),
	test: { include: ["src/**/*.test.ts"], environment: "node" },
});
