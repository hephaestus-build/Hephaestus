import type { Guidance } from "@/domain/integrations/guidance";
import { tool } from "./tool";
import { repository, pullRequest } from "./vocabulary";

export const guidance = {
	order: tool.order,
	connectedWork: `${tool.name} ${repository.many}`,
	reviewComment: `a ${tool.name} ${pullRequest.one}`,
	commentRemoval:
		"On GitHub, Hephaestus replaces submitted review text. The original stays in the edit history.",
	reviewScope: "For GitHub, include the repository under Repositories.",
} satisfies Guidance;
