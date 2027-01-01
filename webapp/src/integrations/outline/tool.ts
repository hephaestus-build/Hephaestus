import type { Tool } from "@/domain/integrations/contract/define-integration";
import { Mark } from "@/integrations/outline/components/Mark";

export const tool = {
	provider: "OUTLINE",
	name: "Outline",
	mark: Mark,
	order: 3,
	hideState: (kind, code) => kind === "outline.document" && code === "ACTIVE",
} satisfies Tool;
