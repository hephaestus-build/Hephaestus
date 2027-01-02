import type { Setup } from "@/domain/integrations/setup";
import { selectForReview } from "@/domain/integrations/setup-words";
import { ITEM_KIND } from "@/domain/items/item-kinds";
import { capitalise } from "@/lib/text";
import { project, mergeRequest, group } from "./declaration/vocabulary";
import { tool } from "./tool";

const scm = {
	changeKind: ITEM_KIND.mergeRequest,
	scopeKind: ITEM_KIND.project,
	kind: "GITLAB",
	name: tool.name,
	setup: "Choose a GitLab group and the projects to monitor.",
	tokenName: "access token",
	requestNumber: (number: number) => `!${number}`,
	pathExample: "group/subgroup/project",
	change: mergeRequest,
	scope: project,
	teams: capitalise(group.many),
	organization: "Group",
	admins: "Maintainers and owners of the GitLab group",
	accountName: "group",
	afterReconnect:
		"Hephaestus syncs the work again. If you used selected projects, select them again after reconnecting.",
	checksExpiry: true,
} as const;

const REVOKE_IN_GITLAB =
	"First check that no workspace uses this token. Then open the group or project of the token in GitLab, go to Settings → Access tokens and revoke it there.";

export const setup = {
	source: tool,
	sharedConversation:
		"Hephaestus comments and answers in the projects of this connection. Everybody who can read the work can read that.",
	reviewChange: scm.change.one,

	scm,
	scope: scm.scope,
	syncProgress: true,
	select: selectForReview,
	add: { label: "Add group", rest: `to ${tool.name}` },
	offers: "Reviews of merge requests, issues, and code in the projects you choose.",
	manualTokenRevocation: {
		resourceType: "BOT_TOKEN",
		states: {
			PENDING:
				"This token still works. Hephaestus revokes it once no webhook removal needs it, and not during recovery.",
			CHECKING: "Hephaestus is asking GitLab whether this token still works.",
			DISPATCHING: "Hephaestus asked GitLab to revoke this token and waits for the answer.",
			AWAITING_CONFIRMATION: `GitLab has not confirmed that this token is revoked, so it can still work. ${REVOKE_IN_GITLAB}`,
			CONFIRMATION_REQUIRED: `GitLab has not confirmed that this token is revoked, so it can still work. ${REVOKE_IN_GITLAB}`,
			NEEDS_AUTHORIZATION: `Hephaestus could not revoke this token, so it can still work. ${REVOKE_IN_GITLAB}`,
		},
	},
	credentials: {
		projectWebhooks: true,
		credential: "token",
		replace: "Enter a new token under Access token.",
		webhookAccess:
			"Give the token the Owner role on the group, or the Maintainer role on its projects. If the token already has one of these roles, ask your instance operator to check the server log.",
	},
	deletion: {
		keeps: "each GitLab access token that Hephaestus does not revoke",
		revokes:
			"Hephaestus revokes the GitLab access token only if it is a group or project access token that no other workspace uses.",
	},
	disconnect: () => ({
		name: tool.name,
		scm,
		alternative: "To use a new token instead, replace the token above.",
		stops: "Hephaestus stops syncing this GitLab group.",
		stopsWithToken:
			"Hephaestus stops syncing this GitLab group. It also revokes its access token in GitLab, but not during recovery. Everything else that uses a revoked token loses access.",
		again:
			"Hephaestus syncs the work again. If you used selected projects, select them again. Erased Checks, Findings and feedback do not come back.",
		answerSource: "this feedback",
		content: "projects in GitLab with the feedback posted there",
		results: "this work",
	}),
} satisfies Setup;
