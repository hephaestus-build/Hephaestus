import type { ModelContextTool } from "@/lib/page-tools/model-context";

export interface RegisteredTool extends ModelContextTool {
	signal: AbortSignal;
}

/**
 * Installs a stand-in for WebMCP's `document.modelContext` and returns what registers with it. A
 * tool whose signal aborted is unregistered. Tests only.
 */
export function installModelContext(): RegisteredTool[] {
	const registered: RegisteredTool[] = [];
	document.modelContext = {
		registerTool: async (tool, { signal }) => {
			registered.push({ ...tool, signal });
		},
	};
	return registered;
}

/** The tools that are still registered. */
export function liveTools(registered: readonly RegisteredTool[]): RegisteredTool[] {
	return registered.filter((tool) => !tool.signal.aborted);
}

/** What an assistant gets from a registered tool, as the text that reaches it. */
export async function callTool(
	registered: readonly RegisteredTool[],
	name: string,
	input: unknown,
): Promise<string> {
	const tool = liveTools(registered).find((each) => each.name === name);
	if (tool === undefined) {
		throw new Error(`${name} is not registered`);
	}
	return JSON.stringify(await tool.execute(input));
}
