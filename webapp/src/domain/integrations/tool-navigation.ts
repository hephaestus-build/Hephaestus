import { tools } from "@/domain/integrations/tools";
import { REPOSITORY_URL } from "@/domain/items/source-links";

const repositoryHost = new URL(REPOSITORY_URL).host;
const host = tools.find(({ publicHost }) => publicHost === repositoryHost);
if (host === undefined) {
	throw new Error(`No tool declares ${repositoryHost}, the host of this project's repository.`);
}

/** The tool whose public site holds the repository of this project. */
export const projectHost = host;

/** These destinations have their own settings fragments in this app. */
export { messagePrivacy as privacySettings } from "@/integrations/slack/navigation";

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
