import type { Guidance } from "@/domain/integrations/guidance";
import { repository, pullRequest } from "./declaration/vocabulary";
import { tool } from "./tool";

export const guidance = {
	order: tool.order,
	connectedWork: `${tool.name} ${repository.many}`,
	reviewComment: `a ${tool.name} ${pullRequest.one}`,
	commentRemoval:
		"On GitHub, Hephaestus replaces submitted review text. The original stays in the edit history.",
	reviewScope: "For GitHub, include the repository under Repositories.",
} satisfies Guidance;
