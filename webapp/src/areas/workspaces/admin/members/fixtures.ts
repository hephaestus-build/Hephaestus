import type { AccountRef, TeamInfo, WorkspaceMembership } from "@/api/types.gen";
import { exampleReference, exampleTeam } from "@/stories/integrations/test-data";

function team(id: number, name: string, logins: string[]): TeamInfo {
	return exampleTeam({
		id,
		reference: exampleReference({ kind: "team", provider: "GITHUB", id: String(id), title: name }),
		slug: `team-${id}`,
		hidden: false,
		membershipCount: logins.length,
		repoPermissionCount: 0,
		repositories: [],
		labels: [],
		members: logins.map((login, index) => ({
			id: id * 100 + index,
			login,
			reference: exampleReference({
				kind: "person",
				provider: "GITHUB",
				id: String(id * 100 + index),
				nativeLabel: login,
			}),
		})),
	});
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
		publicActivity: null,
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

export const mockTeams: TeamInfo[] = [
	team(1, "Frontend Team", ["alice", "diana"]),
	team(2, "Backend Team", ["bob", "charlie"]),
	team(3, "DevOps Team", ["ajohnson"]),
];
