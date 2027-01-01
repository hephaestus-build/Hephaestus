import type { Tool } from "@/integrations/define-integration";
import { Mark } from "@/integrations/github/components/Mark";
import { pullRequest, repository, team } from "./vocabulary";

export const tool = {
	provider: "GITHUB",
	name: "GitHub",
	mark: Mark,
	order: 0,
	publicHost: "github.com",
	nouns: new Map([
		["scm.team", team],
		["github.pull_request", pullRequest],
		["github.repository", repository],
	]),
} satisfies Tool;
