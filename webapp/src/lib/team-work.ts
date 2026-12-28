import type { DirectoryWork, MemberWork, TeamInfo, UserInfo } from "@/api/types.gen";

type OpenItem = DirectoryWork["open"][number];

export function awaitingReview(item: OpenItem) {
	return (
		item.type === "PULL_REQUEST" &&
		!item.draft &&
		!item.reviewers.some((reviewer) => reviewer.state === "CHANGES_REQUESTED") &&
		item.reviewDecision !== "APPROVED" &&
		item.reviewDecision !== "CHANGES_REQUESTED" &&
		(item.reviewDecision === "REVIEW_REQUIRED" ||
			item.reviewers.some(({ state }) => state === "REQUESTED"))
	);
}

/** Work for a parent includes its subteams. An exclusion anywhere below it wins. */
export function teamScope(team: TeamInfo, teams: readonly TeamInfo[]) {
	const members = new Map<number, UserInfo>();
	const permitted = new Set<string>();
	const excluded = new Set<string>();
	const seen = new Set<number>();
	const pending = [team];
	while (pending.length > 0) {
		const current = pending.pop();
		if (!current || seen.has(current.id)) {
			continue;
		}
		seen.add(current.id);
		for (const member of current.members) {
			members.set(member.id, member);
		}
		for (const repo of current.repositories) {
			if (repo.hiddenFromContributions) {
				excluded.add(repo.nameWithOwner);
			} else {
				permitted.add(repo.nameWithOwner);
			}
		}
		pending.push(...teams.filter((child) => child.parentId === current.id));
	}
	return {
		members: [...members.values()],
		repositories: [...permitted].filter((name) => !excluded.has(name)),
	};
}

export function teamWaits(
	members: readonly UserInfo[] | undefined,
	work: readonly MemberWork[],
	repositories?: readonly string[],
) {
	const ids = members && new Set(members.map((person) => person.id));
	return work
		.filter((row) => !ids || ids.has(row.userId))
		.flatMap(({ userId, name, work: items }) =>
			(items?.open ?? [])
				.filter(
					(item) =>
						awaitingReview(item) &&
						(repositories === undefined || repositories.includes(item.repository)),
				)
				.map((item) => ({ person: { id: userId, name }, item })),
		)
		.sort(
			(a, b) => (a.item.openedAt?.getTime() ?? Infinity) - (b.item.openedAt?.getTime() ?? Infinity),
		);
}
