import type {
	ActivityFacets,
	ActivityPeople,
	ActivityPersonDetail,
	ActivityWork,
	RepositoryInfo,
	TeamInfo,
	WorkspacePerson,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";

import { daysAgo, story } from "#screenshot-story";

const { alex: alexStory, theo, mina, jonas, priya, sam, lea } = story.people;
const members = { alex: alexStory, theo, mina, jonas, priya, sam, lea };

export const orbitPeople = Object.entries(members).map(([key, person]): WorkspacePerson => ({
	id: String(person.id),
	name: person.name,
	login: person.login,
	profileUrl: `https://github.com/${person.login}`,
	workAuthorId: person.id,
	formerMember: false,
	teams: story.teams
		.filter((team) => team.people.some((member) => member === key))
		.map(({ id, name }) => ({ id, name })),
}));

const repositories = story.repositories.map((nameWithOwner, index): RepositoryInfo => ({
	id: index + 1,
	name: nameWithOwner.slice(nameWithOwner.indexOf("/") + 1),
	nameWithOwner,
	htmlUrl: `https://github.com/${nameWithOwner}`,
	hiddenFromContributions: false,
}));

export const orbitTeams = story.teams.map((team, index): TeamInfo => ({
	id: team.id,
	name: team.name,
	slug: team.name.toLowerCase(),
	hidden: false,
	privacy: "VISIBLE",
	organization: "orbit-labs",
	labels: [],
	members: team.people.map((key) => ({
		...members[key],
		avatarUrl: "",
		htmlUrl: `https://github.com/${members[key].login}`,
	})),
	membershipCount: team.people.length,
	repoPermissionCount: 1,
	repositories: repositories.slice(index, index + 1),
}));

export const orbitWork = Object.values(story.work)
	.map((item, index): Wire<ActivityWork> => {
		const number = Number(item.label.slice(1));
		return {
			id: `work:${number}`,
			work: {
				id: number,
				number,
				title: item.title ?? item.label,
				htmlUrl: item.url,
				type: "PULL_REQUEST",
				state: index < 2 ? "CLOSED" : "OPEN",
				isDraft: false,
				repository: repositories[index === 1 ? 1 : 0],
				createdAt: daysAgo(5 - index),
				updatedAt: daysAgo(4 - index),
			},
			lastOccurredAt: daysAgo(4 - index),
			people: [{ ...members.alex, avatarUrl: "", htmlUrl: "https://github.com/alex-rivera" }],
			actions: [{ count: 1, kind: "PULL_REQUEST_OPENED" }],
		};
	})
	.reverse();

export const noWork = { content: [], hasMore: false };
const from = daysAgo(30);
const to = daysAgo(0);
export const alex = { ...members.alex, avatarUrl: "", htmlUrl: "https://github.com/alex-rivera" };
const counts = {
	contributions: orbitWork.length,
	pullRequestsOpened: orbitWork.length,
	pullRequestsMerged: 0,
	pullRequestsReviewed: 0,
	issuesOpened: 0,
	peopleHelped: 0,
	comments: 0,
	activeWeeks: 1,
};
const breakdown = {
	approvals: 0,
	changeRequests: 0,
	codeComments: 0,
	commentReviews: 0,
	discussionComments: 0,
	issuesClosed: 0,
	pullRequestsClosed: 2,
};
export const facets: Wire<ActivityFacets> = {
	repositories: repositories.map((repo) => ({
		id: repo.id,
		key: repo.nameWithOwner,
		name: repo.name,
	})),
	teams: orbitTeams.map(({ id, slug, name }) => ({ id, key: slug, name })),
};
export const activity: Wire<ActivityPeople> = {
	...facets,
	from,
	to,
	people: [{ person: alex, kind: "PERSON", counts, weeks: [] }],
	automation: [],
	coverage: { totalRepositories: 2, completeRepositories: 2 },
	highlights: { firstContributors: [] },
};
export const ownActivity: Wire<ActivityPersonDetail> = {
	from,
	to,
	person: alex,
	kind: "PERSON",
	counts,
	breakdown,
	weeks: [],
	repositories: [],
};
