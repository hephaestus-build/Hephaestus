import type { Guidance } from "@/integrations/guidance";
import { adapter } from "./integration";
import { repository, pullRequest } from "./vocabulary";

export const guidance = {
	order: adapter.order,
	connectedWork: `${adapter.name} ${repository.many}`,
	reviewComment: `a ${adapter.name} ${pullRequest.one}`,
	reviewScope: "For GitHub, include the repository under Repositories.",
} satisfies Guidance;
