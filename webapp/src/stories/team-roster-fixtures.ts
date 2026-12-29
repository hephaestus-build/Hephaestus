import type { MemberReviewActivity, MemberWork } from "@/api/types.gen";
import { PEOPLE, peopleOf } from "@/stories/activity-story-data";
import { orbitPeople, orbitTeams } from "@/stories/work-and-people-story-data";

export const rosterWork = orbitPeople.flatMap((person) =>
	person.work && person.workAuthorId !== undefined
		? [{ accountId: person.id, name: person.name, userId: person.workAuthorId, work: person.work }]
		: [],
) satisfies MemberWork[];
const titles = [
	"Show the review decision on open pull requests",
	"Remove a deprecated dashboard query",
	"Notify subscribers after a restart",
	"Rebuild the search index in batches",
	"Export queue depth as a metric",
];
export const rosterActivity = peopleOf(
	orbitTeams.flatMap((team, teamIndex) =>
		team.members.flatMap((person, index) => {
			const row = PEOPLE[(index + teamIndex) % PEOPLE.length];
			const title = titles[teamIndex];
			if (!row || title === undefined) {
				return [];
			}
			const lastWork = row.lastWork?.work
				? { ...row.lastWork, work: { ...row.lastWork.work, title } }
				: row.lastWork;
			return [{ ...row, person, lastWork }];
		}),
	),
);
export const reviewActivity = orbitPeople.map((person, index) => ({
	account: { id: person.id, displayName: person.name, identities: [], status: "ACTIVE" as const },
	reviews:
		index === 1
			? []
			: [
					{
						reviewId: `10000000-0000-4000-8000-${String(index + 1).padStart(12, "0")}`,
						createdAt: new Date("2026-10-12T10:00:00Z"),
						status: "COMPLETE" as const,
						item: {
							id: String(index + 1),
							kind: "docs.document",
							label: titles[index % titles.length] ?? "Research plan",
						},
					},
				],
})) satisfies MemberReviewActivity[];
