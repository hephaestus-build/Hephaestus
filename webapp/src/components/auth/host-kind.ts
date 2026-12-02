/** The editor that asks to act for a team project (ADR 0166). */
export type HostKind = "FIGJAM" | "FIGMA_DESIGN" | "APOLLON";

/** How a member recognizes the editor that asked, on the approval page and in Settings. */
export const HOST_KIND_LABELS = {
	FIGJAM: "Figma plugin in FigJam",
	FIGMA_DESIGN: "Figma plugin in Figma Design",
	APOLLON: "Apollon editor",
} satisfies Record<HostKind, string>;
