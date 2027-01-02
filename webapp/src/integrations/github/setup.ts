import type { Setup } from "@/domain/integrations/setup";
import { TOKEN, selectForReview } from "@/domain/integrations/setup-words";
import { ITEM_KIND } from "@/domain/items/item-kinds";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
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
	otherWork: ["Discussions", "Projects"],
	scope: repository,
	teams: capitalise(team.many),
	organization: "Organization",
	admins: "Owners of the GitHub organization",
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
	sharedConversation:
		"Hephaestus comments and answers in the repositories of this connection. Everybody who can read the work can read that.",
	connectionFailures: [
		[
			"owner_approval_needed",
			"An owner of the GitHub account must approve the installation request. When the owner approves it, connect GitHub again.",
		],
		[
			"authorization_missing",
			"GitHub did not confirm who installed the app. Ask your instance operator to let the GitHub App request user authorization during installation.",
		],
		["no_access", "Your GitHub account cannot access this installation of the app."],
		["not_owner", "Only an owner of the GitHub account can connect its installation."],
		[
			"not_confirmed",
			"GitHub could not confirm your access to this installation. Connect GitHub again.",
		],
		[
			"other_account",
			"Hephaestus could not confirm that the app is installed on the GitHub organization or account that this workspace used before. Install it on that one.",
		],
		[
			"installation_unusable",
			"Hephaestus cannot use this installation. On GitHub, check that the app is still installed, that it is not suspended, and that it belongs to a user or an organization.",
		],
	],
	reviewChange: scm.change.one,

	scm,
	scope: scm.scope,
	syncProgress: true,
	select: selectForReview,
	add: { label: "Add organization", rest: `to ${tool.name}` },
	offers: "Reviews of pull requests, issues, and code in the repositories you choose.",
	/** An installation ID alone cannot establish the administration URL. */
	installationUrl: (entry) =>
		entry.managedAtProvider && isAvailableReference(entry.reference)
			? address(entry.reference.url)?.href
			: undefined,
	credentials: { ...TOKEN, replace: "Enter a new token under Personal access token." },
	deletion: {
		keeps: "GitHub access tokens",
	},
	disconnect: ({ managedAtProvider }) =>
		managedAtProvider === true
			? {
					...common,
					alternative:
						"To change which repositories Hephaestus can read, change the app installation on GitHub instead.",
					stops: "Hephaestus stops syncing this account. The app stays installed on GitHub.",
					again:
						"Hephaestus syncs the work again. Erased Checks, Findings and feedback do not come back.",
				}
			: {
					...common,
					alternative: "To use a new token instead, replace the token above.",
					stops: "Hephaestus stops syncing this GitHub account.",
					again:
						"Enter a new token and add each repository again. Hephaestus then syncs the work again. Erased Checks, Findings and feedback do not come back.",
				},
} satisfies Setup;
