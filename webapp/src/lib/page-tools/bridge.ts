import type { createAgent } from "@ui-sdk/react/agent";
import type { createHistory } from "@ui-sdk/react/history";

import { allowPageStep } from "./allow";

interface PageBridge {
	/** It still knows what left the page. An assistant gets its results only through `toolsOnPage`. */
	agent: ReturnType<typeof createAgent>;
	/**
	 * The page's one history of values and open states (ADR 0170 decision 8). It records from the
	 * bridge's start, so **Revert** covers what Hephaestus staged and what a browser assistant set alike.
	 */
	history: ReturnType<typeof createHistory>;
}

/** The state keys that a page tool can change and **Revert** puts back. */
export const PAGE_TOOL_KEYS = ["value", "checked", "pressed", "open"] as const;

let bridge: Promise<PageBridge> | undefined;

/**
 * The one bridge on the page, created on first use with the one `allow` (ADR 0170 decision 1). It
 * loads only when a caller needs it. UI SDK's bridge has no `destroy`, so it stays until the page
 * reloads; it acts only when a tool is called.
 */
export async function pageBridge(): Promise<PageBridge> {
	bridge ??= Promise.all([import("@ui-sdk/react/agent"), import("@ui-sdk/react/history")]).then(
		([{ createAgent }, { createHistory }]) => {
			const agent = createAgent({ allow: allowPageStep });
			return {
				agent,
				history: createHistory(agent, { keys: [...PAGE_TOOL_KEYS] }),
			};
		},
	);
	return bridge;
}
