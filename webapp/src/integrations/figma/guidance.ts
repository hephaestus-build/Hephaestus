import type { Guidance } from "@/integrations/guidance";
import { adapter } from "./integration";

export const guidance = {
	order: adapter.order,
	reviewRequest: "For FigJam board reviews, turn on both this switch and Enable board reviews.",
	submittedWork: "For a FigJam review, the plugin sends a copy of what you select on the board.",
} satisfies Guidance;
