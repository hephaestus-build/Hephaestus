import type { AccountRef, GitHubTeam, WorkspaceMembership } from "@/api/types.gen";
import { exampleReference } from "@/stories/integrations/test-data";

function team(id: number, name: string): GitHubTeam {
	return { id: String(id), name, server: "github.com", membersVisible: true };
}

export function memberAccount(id: string, overrides: Partial<AccountRef> = {}): AccountRef {
	return {
		id,
		status: "ACTIVE",
		identities: [],
		...overrides,
	};
}

export function membership(
	account: AccountRef,
	overrides: Partial<Omit<WorkspaceMembership, "account">> = {},
): WorkspaceMembership {
	return {
		account,
		role: "MEMBER",
		joinedAt: new Date("2026-03-02T09:00:00Z"),
		leftAt: null,
		hidden: false,
		eligibleForPracticeReview: true,
		inReviewScope: true,
		roleSource: "PROVIDER",
		...overrides,
	};
}

export const multiProviderMember = membership(
	memberAccount("11", {
		displayName: "Alice Johnson",
		identities: [
			{
				reference: exampleReference({
					provider: "GITHUB",
					kind: "account",
					id: "alice",
					nativeLabel: "alice",
					title: "Alice Johnson",
				}),
			},
			{
				reference: exampleReference({
					provider: "GITLAB",
					kind: "account",
					id: "ajohnson",
					nativeLabel: "ajohnson",
					title: "Alice J.",
				}),
			},
		],
	}),
	{ role: "ADMIN", roleSource: "PERSON" },
);

export const unclaimedMember = membership(
	memberAccount("12", {
		status: "UNCLAIMED",
		identities: [
			{
				reference: exampleReference({
					provider: "GITHUB",
					kind: "account",
					id: "bob",
					nativeLabel: "bob",
					title: "Bob Smith",
				}),
			},
		],
	}),
);

export const ownerMember = membership(
	memberAccount("13", {
		displayName: "Charlie Brown",
		identities: [
			{
				reference: exampleReference({
					provider: "GITHUB",
					kind: "account",
					id: "charlie",
					nativeLabel: "charlie",
					title: "Charlie Brown",
				}),
			},
		],
	}),
	{ role: "OWNER", roleSource: "PERSON", joinedAt: new Date("2025-11-20T09:00:00Z") },
);

export const hiddenMember = membership(
	memberAccount("14", {
		displayName: "Diana Prince",
		identities: [
			{
				reference: exampleReference({
					provider: "GITHUB",
					kind: "account",
					id: "diana",
					nativeLabel: "diana",
				}),
			},
		],
	}),
	{ hidden: true, eligibleForPracticeReview: false, inReviewScope: false },
);

export const mockMemberships: WorkspaceMembership[] = [
	multiProviderMember,
	unclaimedMember,
	ownerMember,
	hiddenMember,
];

export const mockTeams: GitHubTeam[] = [
	team(1, "Frontend Team"),
	team(2, "Backend Team"),
	team(3, "DevOps Team"),
];
