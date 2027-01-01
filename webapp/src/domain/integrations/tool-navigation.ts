import { tools } from "@/domain/integrations/tools";
import { reportPrivacy } from "@/integrations/github/navigation";
import { messagePrivacy } from "@/integrations/slack/navigation";

/** These destinations have their own routes or settings fragments in this app. */
export { tool as projectHost } from "@/integrations/github/tool";
export const privacySettings = { ...messagePrivacy, ...reportPrivacy };

export const toolNames = tools.map(({ name }) => name);
export const connectionKeywords = tools.flatMap(({ name, connectionKeywords: aliases = [] }) => [
	name,
	...aliases,
]);
export const reviewKeywords = tools.flatMap(({ nouns, evidenceKinds }) => {
	const request = evidenceKinds && nouns?.get(evidenceKinds.change);
	return request ? [request.one, request.many] : [];
});

export const memberships = new Intl.ListFormat("en-GB", { type: "disjunction" }).format(
	Object.values(
		import.meta.glob<string>("../../integrations/*/membership.ts", {
			eager: true,
			import: "membership",
		}),
	),
);
export { teamNames } from "@/domain/items/team-noun";
