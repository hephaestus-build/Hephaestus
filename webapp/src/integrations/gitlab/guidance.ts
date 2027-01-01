import type { Guidance } from "@/domain/integrations/guidance";
import { project, mergeRequest } from "./declaration/vocabulary";
import { tool } from "./tool";

export const guidance = {
	order: tool.order,
	connectedWork: `${tool.name} ${project.many}`,
	reviewComment: `a ${tool.name} ${mergeRequest.one}`,
	reviewScope: "For GitLab, include the project under Repositories.",
} satisfies Guidance;
