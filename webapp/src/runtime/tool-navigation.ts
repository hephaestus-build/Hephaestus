import { reportPrivacy } from "@/integrations/github/navigation";
import { adapters } from "@/integrations/registry";
import { messagePrivacy } from "@/integrations/slack/navigation";

/** These destinations have their own routes or settings fragments in this app. */
export { installations } from "@/integrations/github/navigation";
export { adapter as projectHost } from "@/integrations/github/integration";
export const privacySettings = { ...messagePrivacy, ...reportPrivacy };

export const toolNames = adapters.map(({ name }) => name);
export const connectionKeywords = adapters
	.filter((tool) => !tool.generalSettings)
	.map((tool) => tool.name);
export const generalKeywords = adapters.flatMap(({ name, generalSettings }) =>
	generalSettings ? [name, ...generalSettings] : [],
);
export const reviewKeywords = adapters.flatMap(({ nouns }) => {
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
