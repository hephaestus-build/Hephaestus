import type { Tool } from "@/integrations/define-integration";
import { Mark } from "@/integrations/gitlab/components/Mark";
import { group, mergeRequest, project } from "./vocabulary";

export const tool = {
	provider: "GITLAB",
	name: "GitLab",
	mark: Mark,
	order: 1,
	publicHost: "gitlab.com",
	nouns: new Map([
		["scm.team", group],
		["scm.pull_request", mergeRequest],
		["scm.repository", project],
	]),
} satisfies Tool;
