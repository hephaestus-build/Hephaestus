import type { Guidance } from "@/integrations/guidance";
import { adapter } from "./integration";

export const guidance = {
	order: adapter.order,
	connectedWork: `${adapter.name} collections`,
	reviewScope: "Outline documents must be in selected collections.",
	answerContext: "It can also use documents from selected Outline collections.",
} satisfies Guidance;
