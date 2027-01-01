import type { Tool } from "@/integrations/define-integration";
import { Mark } from "@/integrations/github/components/Mark";
import { ITEM_KIND } from "@/lib/item-kinds";
import { pullRequest, repository, team } from "./vocabulary";

export const tool = {
	provider: "GITHUB",
	name: "GitHub",
	mark: Mark,
	order: 0,
	publicHost: "github.com",
	evidenceKinds: { change: ITEM_KIND.pullRequest, issue: ITEM_KIND.issue },
	nouns: new Map([
		["scm.team", team],
		["github.pull_request", pullRequest],
		["github.repository", repository],
	]),
} satisfies Tool;
