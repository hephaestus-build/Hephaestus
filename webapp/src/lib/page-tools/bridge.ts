import type { createAgent, registerTools } from "@ui-sdk/react/agent";

import { allowPageStep } from "./allow";

interface PageBridge {
	agent: ReturnType<typeof createAgent>;
	registerTools: typeof registerTools;
}

let bridge: Promise<PageBridge> | undefined;

/**
 * The one bridge on the page, created on first use with the one `allow` (ADR 0170 decision 1). It
 * loads only when a caller needs it. UI SDK's bridge has no `destroy`, so it stays until the page
 * reloads; it acts only when a tool is called.
 */
export async function pageBridge(): Promise<PageBridge> {
	bridge ??= import("@ui-sdk/react/agent").then(({ createAgent, registerTools }) => ({
		agent: createAgent({ allow: allowPageStep }),
		registerTools,
	}));
	return bridge;
}
