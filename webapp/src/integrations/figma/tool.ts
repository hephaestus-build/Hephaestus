import type { Tool } from "@/integrations/define-integration";
import { Mark } from "@/integrations/figma/components/Mark";

export const tool = {
	provider: "FIGMA",
	name: "Figma",
	mark: Mark,
	order: 4,
	generalSettings: ["FigJam", "board reviews"],
} satisfies Tool;
