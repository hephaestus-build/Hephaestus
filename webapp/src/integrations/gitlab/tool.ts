import type { Tool } from "@/domain/integrations/contract/define-integration";
import { Mark } from "@/integrations/gitlab/components/Mark";
import { ITEM_KIND } from "@/domain/items/item-kinds";
import { group, mergeRequest, project } from "./vocabulary";

export const tool = {
	provider: "GITLAB",
	name: "GitLab",
	mark: Mark,
	order: 1,
	publicHost: "gitlab.com",
	evidenceKinds: { change: ITEM_KIND.mergeRequest, issue: ITEM_KIND.workItem },
	nouns: new Map([
		["scm.team", group],
		["gitlab.merge_request", mergeRequest],
		["gitlab.project", project],
	]),
} satisfies Tool;
