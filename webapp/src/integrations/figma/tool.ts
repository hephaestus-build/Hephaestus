import type { Tool } from "@/domain/integrations/contract/define-integration";
import { Mark } from "@/integrations/figma/components/Mark";

export const tool = {
	provider: "FIGMA",
	name: "Figma",
	mark: Mark,
	order: 4,
	connectionKeywords: ["FigJam"],
} satisfies Tool;
