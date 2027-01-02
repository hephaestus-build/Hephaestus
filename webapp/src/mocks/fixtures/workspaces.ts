import type { MentoringSettings, WorkspaceListItem, WorkspaceMembership } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { exampleWireReference } from "@/stories/integrations/test-data";

/**
 * One entry of `GET /workspaces`. `createdAt` is a real `Date` — the shape the generated response
 * transformer produces — so the same value can seed the query cache directly and, through
 * `HttpResponse.json`, serialise to the ISO string a response carries.
 */
export function workspaceListItem(
	workspaceSlug: string,
	overrides: Partial<WorkspaceListItem> = {},
): WorkspaceListItem {
	return {
		id: 1,
		workspaceSlug,
		workspaceAddress: `https://hephaestus.build/w/${workspaceSlug}`,
		displayName: workspaceSlug,
		accountLogin: workspaceSlug,
		sites: [],
		workSources: [],
		activitySources: [],
		createdAt: new Date("2026-01-01T00:00:00Z"),
		status: "ACTIVE",
		practicesEnabled: false,
		onlyOwner: false,
		role: "MEMBER",
		// On, as in every workspace that ran practice reviews before the setting existed.
		linkHosts: [],
		...overrides,
	};
}

export function ownMembership(
	role: WorkspaceMembership["role"] = "MEMBER",
	overrides: Partial<Wire<WorkspaceMembership>> = {},
): Wire<WorkspaceMembership> {
	return {
		account: {
			id: "42",
			status: "ACTIVE",
			displayName: "The Octocat",
			identities: [
				{
					reference: exampleWireReference({
						provider: "GITHUB",
						kind: "person",
						id: "octocat",
						nativeLabel: "octocat",
						title: "The Octocat",
					}),
				},
			],
		},
		role,
		joinedAt: "2026-01-01T00:00:00Z",
		leftAt: null,
		hidden: false,
		inReviewScope: true,
		eligibleForPracticeReview: true,
		roleSource: "PROVIDER",
		...overrides,
	};
}

export const mentoringSettings = {
	sharedConversations: true,
	privateConversations: true,
	offForOrganization: false,
} satisfies MentoringSettings;
