import type { BrowserToolsOptions } from "./browser-tools";

/**
 * Registers the browser's page tools from their own chunk. They load only for a person who granted
 * them, in a browser that can use them, so nothing of them reaches the layout that every page loads.
 */
export async function loadBrowserTools(options: BrowserToolsOptions): Promise<void> {
	const { registerBrowserTools } = await import("./browser-tools");
	await registerBrowserTools(options);
}
