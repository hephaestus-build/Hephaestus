/** The part of the WebMCP draft that the page tools use: `document.modelContext.registerTool`. */
export interface ModelContextTool {
	name: string;
	description: string;
	inputSchema: object;
	annotations?: {
		readOnlyHint?: boolean;
		untrustedContentHint?: boolean;
		consequentialHint?: boolean;
	};
	execute: (input: unknown, context?: { signal?: AbortSignal }) => unknown;
}

interface ModelContext {
	registerTool: (tool: ModelContextTool, options: { signal: AbortSignal }) => Promise<void>;
}

declare global {
	interface Document {
		/** WebMCP, a Community Group draft. Absent in most browsers. */
		modelContext?: ModelContext;
	}
}

/** Whether this browser provides WebMCP. Without it, nothing registers (ADR 0170 decision 7). */
export function browserHasModelContext(): boolean {
	return typeof document.modelContext?.registerTool === "function";
}
