import type { Guidance } from "@/domain/integrations/guidance";
import { tool } from "./tool";

export const guidance = {
	order: tool.order,
	reviewRequest: "For FigJam board reviews, turn on both this switch and Enable board reviews.",
	submittedWork: "For a FigJam review, the plugin sends a copy of what you select on the board.",
} satisfies Guidance;
