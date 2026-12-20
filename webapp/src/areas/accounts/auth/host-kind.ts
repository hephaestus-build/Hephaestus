import type { InstalledClientKind } from "@/api/types.gen";

/** How a member recognizes the product that asked to connect, on the approval page. */
export const CLIENT_KIND_PRODUCTS = {
	FIGMA_PLUGIN: "Figma plugin",
	BROWSER_EXTENSION: "Browser extension",
	MCP_CLIENT: "MCP client",
} satisfies Record<InstalledClientKind, string>;
