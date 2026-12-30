import type { Setup } from "@/integrations/setup";
import { selectForReview } from "@/integrations/setup-words";
import { capitalise } from "@/lib/text";
import { adapter } from "./integration";
import { project, mergeRequest, group } from "./vocabulary";

const scm = {
	kind: "GITLAB",
	name: adapter.name,
	setup: "Choose a GitLab group and the projects to monitor.",
	tokenName: "access token",
	requestNumber: (number: number) => `!${number}`,
	pathExample: "group/subgroup/project",
	change: mergeRequest,
	scope: project,
	teams: capitalise(group.many),
	organization: "Group",
	accountName: "group",
	afterReconnect:
		"Hephaestus syncs the work again. If you used selected projects, select them again after reconnecting.",
	keepsStoppedWork: true,
	checksExpiry: true,
} as const;

export const setup = {
	source: adapter,
	scm,
	scope: scm.scope,
	syncProgress: true,
	select: selectForReview,
	creation: {
		description: "Connect with an access token and select a group to monitor.",
		to: "/workspaces/new/gitlab",
	},
	scmDisconnect: () => "GITLAB",
	manualTokenRevocation: "BOT_TOKEN",
	credentials: {
		projectWebhooks: true,
		credential: "token",
		replace: "Enter a new token under Access token.",
		webhookAccess:
			"Give the token the Owner role on the group, or the Maintainer role on its projects. If the token already has one of these roles, ask your instance operator to check the server log.",
	},
	disconnect: {
		GITLAB: {
			name: adapter.name,
			scm,
			alternative: "To use a new token instead, replace the token above.",
			stops: "Hephaestus stops syncing this GitLab group.",
			stopsWithToken:
				"Hephaestus stops syncing this GitLab group. It also revokes its access token in GitLab, but not while silent mode is on. Everything else that uses a revoked token loses access.",
			again:
				"Hephaestus syncs the work again. If you used selected projects, select them again. Erased results and feedback do not come back.",
			answerSource: "this feedback",
			content: "projects in GitLab with the feedback posted there",
			results: "this work",
		},
	},
} satisfies Setup;
