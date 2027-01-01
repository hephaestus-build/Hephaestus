import type { Tool } from "./contract/define-integration";

/** The tools for the first load. A page that shows the work of a tool reads `registry.ts`. */
export const tools = Object.values(
	import.meta.glob<Tool>("../../integrations/*/tool.ts", { eager: true, import: "tool" }),
).sort((a, b) => (a.order ?? Infinity) - (b.order ?? Infinity));

export const toolByProvider = new Map(tools.map((tool) => [tool.provider, tool]));

/** Setup and instance records can identify a tool without identifying a connection. */
export function toolSource(provider: string) {
	const tool = toolByProvider.get(provider);
	return { provider, name: tool?.name ?? "Source unknown", mark: tool?.mark };
}

export function displayHost(provider: string | undefined, host: string | undefined) {
	return provider !== undefined && toolByProvider.get(provider)?.publicHost === host?.toLowerCase()
		? undefined
		: host;
}
