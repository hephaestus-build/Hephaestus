import type { Guidance } from "@/domain/integrations/guidance";
import { tool } from "./tool";

export const guidance = {
	order: tool.order,
	connectedWork: `${tool.name} collections`,
	reviewScope: "Outline documents must be in selected collections.",
	answerContext: "It can also use documents from selected Outline collections.",
} satisfies Guidance;
