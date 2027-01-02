import type { Tool } from "@/domain/integrations/contract/define-integration";
import { ITEM_KIND } from "@/domain/items/item-kinds";
import { Mark } from "@/integrations/github/components/Mark";
import { pullRequest, repository, team } from "./declaration/vocabulary";

export const tool = {
	provider: "GITHUB",
	name: "GitHub",
	mark: Mark,
	order: 0,
	publicHost: "github.com",
	pictureOfSize: (address, pixels) => {
		if (address.hostname !== "avatars.githubusercontent.com") {
			return;
		}
		const sized = new URL(address);
		sized.searchParams.set("s", String(pixels));
		return sized.href;
	},
	evidenceKinds: { pull_request: ITEM_KIND.pullRequest, issue: ITEM_KIND.issue },
	nouns: new Map([
		["scm.team", team],
		["github.pull_request", pullRequest],
		["github.repository", repository],
	]),
} satisfies Tool;
