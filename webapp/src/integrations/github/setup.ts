import type { Setup } from "@/domain/integrations/setup";
import { TOKEN, selectForReview } from "@/domain/integrations/setup-words";
import { ITEM_KIND } from "@/domain/items/item-kinds";
import { isAvailableReference } from "@/domain/items/item-reference";
import { address } from "@/lib/external-address";
import { capitalise } from "@/lib/text";
import { repository, pullRequest, team } from "./declaration/vocabulary";
import { tool } from "./tool";

const scm = {
	changeKind: ITEM_KIND.pullRequest,
	scopeKind: ITEM_KIND.repository,
	kind: "GITHUB",
	name: tool.name,
	setup: "Choose which repositories the Hephaestus GitHub App can read.",
	tokenName: "personal access token",
	requestNumber: (number: number) => `#${number}`,
	pathExample: "owner/name",
	change: pullRequest,
	scope: repository,
	teams: capitalise(team.many),
	organization: "Organization",
	accountName: "account",
	afterReconnect: "Then add each repository to monitor again, and Hephaestus syncs its work again.",
	checksExpiry: false,
} as const;
const common = {
	name: tool.name,
	scm,
	answerSource: "this feedback",
	content: "repositories in GitHub with the feedback posted there",
	results: "this work",
};

export const setup = {
	source: tool,
	scm,
	scope: scm.scope,
	syncProgress: true,
	select: selectForReview,
	add: { label: "Add organization", rest: `to ${tool.name}` },
	offers: "Reviews of pull requests, issues, and code in the repositories you choose.",
	scmDisconnect: (entry) => (entry.managedAtProvider ? "GITHUB_APP" : "GITHUB_TOKEN"),
	/** An installation ID alone cannot establish the administration URL. */
	installationUrl: (entry) =>
		entry.managedAtProvider && isAvailableReference(entry.reference)
			? address(entry.reference.url)?.href
			: undefined,
	credentials: { ...TOKEN, replace: "Enter a new token under Personal access token." },
	disconnect: {
		GITHUB_APP: {
			...common,
			alternative:
				"To change which repositories Hephaestus can read, change the app installation on GitHub instead.",
			stops: "Hephaestus stops syncing this account. The app stays installed on GitHub.",
			again:
				"Hephaestus syncs the work again. Erased Checks, Findings and feedback do not come back.",
		},
		GITHUB_TOKEN: {
			...common,
			alternative: "To use a new token instead, replace the token above.",
			stops: "Hephaestus stops syncing this GitHub account.",
			again:
				"Enter a new token and add each repository again. Hephaestus then syncs the work again. Erased Checks, Findings and feedback do not come back.",
		},
	},
} satisfies Setup;
