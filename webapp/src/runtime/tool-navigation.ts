import { reportPrivacy } from "@/integrations/github/navigation";
import { messagePrivacy } from "@/integrations/slack/navigation";
import { tools } from "@/integrations/tools";

/** These destinations have their own routes or settings fragments in this app. */
export { installations } from "@/integrations/github/navigation";
export { tool as projectHost } from "@/integrations/github/tool";
export const privacySettings = { ...messagePrivacy, ...reportPrivacy };

export const toolNames = tools.map(({ name }) => name);
export const connectionKeywords = tools
	.filter((tool) => !tool.generalSettings)
	.map((tool) => tool.name);
export const generalKeywords = tools.flatMap(({ name, generalSettings }) =>
	generalSettings ? [name, ...generalSettings] : [],
);
export const reviewKeywords = tools.flatMap(({ nouns }) => {
	const request = nouns?.get("scm.pull_request");
	return request ? [request.one, request.many] : [];
});

export const memberships = new Intl.ListFormat("en-GB", { type: "disjunction" }).format(
	Object.values(
		import.meta.glob<string>("/src/integrations/*/membership.ts", {
			eager: true,
			import: "membership",
		}),
	),
);
export { teamNames, teamSetupLabel } from "@/integrations/items/team-noun";
