import type { Tool } from "@/integrations/define-integration";
import { Mark } from "@/integrations/outline/components/Mark";

export const tool = {
	provider: "OUTLINE",
	name: "Outline",
	mark: Mark,
	order: 3,
} satisfies Tool;
