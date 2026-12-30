import type { Guidance } from "@/integrations/guidance";
import { adapter } from "./integration";
import { project, mergeRequest } from "./vocabulary";

export const guidance = {
	order: adapter.order,
	connectedWork: `${adapter.name} ${project.many}`,
	reviewComment: `a ${adapter.name} ${mergeRequest.one}`,
	reviewScope: "For GitLab, include the project under Repositories.",
} satisfies Guidance;
