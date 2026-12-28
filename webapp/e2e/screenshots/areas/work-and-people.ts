import { HttpResponse, http } from "msw";

import { daysAgo, story, WORKSPACE } from "#screenshot-story";
import type { ActivityWork, OpenWork, WorkspaceMembership } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import {
	activity,
	alex,
	facets,
	noWork,
	orbitPeople,
	orbitTeams,
	orbitWork,
	ownActivity,
} from "@/stories/work-and-people-story-data";

const path = `*/workspaces/${WORKSPACE}`;
const filtered = (request: Request, rows: Wire<ActivityWork>[]) => {
	const repo = new URL(request.url).searchParams.getAll("repo");
	return repo.length === 0
		? rows
		: rows.filter(({ work }) => repo.includes(work?.repository?.nameWithOwner ?? ""));
};

export const handlers = (_role: WorkspaceMembership["role"], _instanceAdmin = false) => [
	http.get(`${path}/people`, ({ request }) => {
		const params = new URL(request.url).searchParams;
		const q = (params.get("q") ?? "").toLowerCase();
		const team = params.get("team");
		const page = Number(params.get("page") ?? 0);
		const size = Number(params.get("size") ?? 10);
		const rows = orbitPeople
			.filter(
				(person) => person.name.toLowerCase().includes(q) || person.login?.includes(q) === true,
			)
			.filter((person) => team === null || person.teams.some(({ id }) => String(id) === team))
			.toSorted((a, b) => a.name.localeCompare(b.name));
		return HttpResponse.json({
			content: rows.slice(page * size, (page + 1) * size),
			page,
			size,
			totalElements: rows.length,
			totalPages: Math.ceil(rows.length / size),
		});
	}),
	http.get(`${path}/people/:personId`, ({ params }) => {
		const person = orbitPeople.find(
			({ id }) => id === String(params.personId).replace(/^scm-/u, ""),
		);
		return person ? HttpResponse.json(person) : new HttpResponse(null, { status: 404 });
	}),
	http.get(`${path}/teams`, () => HttpResponse.json(orbitTeams)),
	http.get(`${path}/teams/:teamId`, ({ params }) => {
		const team = orbitTeams.find(({ id }) => String(id) === params.teamId);
		return team ? HttpResponse.json(team) : new HttpResponse(null, { status: 404 });
	}),
	http.get(`${path}/members`, ({ request }) => {
		const params = new URL(request.url).searchParams;
		const q = (params.get("q") ?? "").toLowerCase();
		const team = params.get("team");
		const page = Number(params.get("page") ?? 0);
		const size = Number(params.get("size") ?? 10);
		const rows = (
			params.get("hidden") === "true" || params.get("former") === "true" ? [] : orbitPeople
		)
			.filter(
				(person) => person.name.toLowerCase().includes(q) || person.login?.includes(q) === true,
			)
			.filter((person) => team === null || person.teams.some(({ id }) => String(id) === team))
			.toSorted((a, b) => a.name.localeCompare(b.name));
		const content = rows
			.slice(page * size, (page + 1) * size)
			.map((person): Wire<WorkspaceMembership> => ({
				account: {
					id: person.id,
					displayName: person.name,
					status: "ACTIVE",
					identities: [{ provider: "GITHUB", login: person.login }],
				},
				role: person.id === String(story.people.theo.id) ? "OWNER" : "MEMBER",
				roleSource: person.id === String(story.people.theo.id) ? "PERSON" : "PROVIDER",
				joinedAt: daysAgo(18),
				leftAt: null,
				hidden: false,
				publicActivityAnswered: null,
				eligibleForPracticeReview: true,
				inReviewScope: true,
			}));
		return HttpResponse.json({
			content,
			page,
			size,
			totalElements: rows.length,
			totalPages: Math.ceil(rows.length / size),
		});
	}),
	http.get(`${path}/activity/hidden-contributors`, () => HttpResponse.json([])),
	http.get(`${path}/activity/facets`, () => HttpResponse.json(facets)),
	http.get(`${path}/activity/people`, () => HttpResponse.json(activity)),
	http.get(`${path}/activity/work`, ({ request }) =>
		HttpResponse.json({ content: filtered(request, orbitWork) }),
	),
	http.get(`${path}/activity/people/:userId/work`, ({ params, request }) =>
		HttpResponse.json({
			content: Number(params.userId) === alex.id ? filtered(request, orbitWork) : [],
		}),
	),
	http.get(`${path}/activity/me`, () => HttpResponse.json(ownActivity)),
	http.get(`${path}/activity/me/work`, ({ request }) =>
		HttpResponse.json({ content: filtered(request, orbitWork) }),
	),
	http.get(`${path}/activity/me/open-work`, ({ request }) =>
		HttpResponse.json({
			pullRequests: {
				content: filtered(request, orbitWork).flatMap(({ work }) =>
					work?.state === "OPEN" ? [work] : [],
				),
				hasMore: false,
			},
			reviewRequests: noWork,
			teamReviewRequests: noWork,
			issues: noWork,
		} satisfies Wire<OpenWork>),
	),
	http.get(`${path}/practices/items/own-feedback-links`, () =>
		HttpResponse.json(
			orbitWork.flatMap(({ work }) => (work ? [{ workId: work.id, itemId: String(work.id) }] : [])),
		),
	),
];
