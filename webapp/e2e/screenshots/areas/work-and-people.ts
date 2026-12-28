import { HttpResponse, http } from "msw";

import { daysAgo, story, WORKSPACE } from "#screenshot-story";
import type {
	ActivityWork,
	OpenWork,
	TeamInfo,
	WorkspaceMembership,
	WorkspaceProviders,
	WorkspaceSyncProgress,
} from "@/api/types.gen";
import { zVisibilityUpdate } from "@/api/zod.gen";
import type { Wire } from "@/lib/dates";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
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

export const handlers = (role: WorkspaceMembership["role"], instanceAdmin = false) => {
	const mayManage = hasMinimumWorkspaceRole(role, "ADMIN") || instanceAdmin;
	const teams = new Map(orbitTeams.map((team) => [String(team.id), team]));
	const findTeam = (id: string) =>
		teams.get(id) ?? [...teams.values()].find(({ slug }) => slug === id);
	const update = (id: string, patch: (team: TeamInfo) => TeamInfo) => {
		const team = findTeam(id);
		if (!team) {
			return new HttpResponse(null, { status: 404 });
		}
		const next = patch(team);
		teams.set(String(next.id), next);
		return HttpResponse.json(next);
	};
	const workInWorkspace = (request: Request) => {
		const team = findTeam(new URL(request.url).searchParams.get("team") ?? "");
		const rows = filtered(request, orbitWork);
		if (!team) {
			return rows;
		}
		const included = new Set(
			team.repositories.filter((repo) => !repo.hiddenFromContributions).map(({ id }) => id),
		);
		return team.hidden
			? []
			: rows.filter(
					({ work }) => work?.repository !== undefined && included.has(work.repository.id),
				);
	};
	return [
		http.get("*/workspaces/providers", () =>
			HttpResponse.json({
				creationPolicy: "SELF_SERVICE",
				available: [
					{ kind: "GITHUB", setupUrl: "https://github.com/apps/hephaestus/installations/new" },
				],
			} satisfies WorkspaceProviders),
		),
		http.get(`${path}/sync/progress`, () =>
			HttpResponse.json({ syncing: false } satisfies WorkspaceSyncProgress),
		),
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
		http.get(`${path}/teams`, () =>
			HttpResponse.json([...teams.values()].filter((team) => mayManage || !team.hidden)),
		),
		http.get(`${path}/teams/:teamId`, ({ params }) => {
			const team = findTeam(String(params.teamId));
			return team && (mayManage || !team.hidden)
				? HttpResponse.json(team)
				: new HttpResponse(null, { status: 404 });
		}),
		http.patch(`${path}/teams/:teamId/visibility`, async ({ params, request }) => {
			if (!mayManage) {
				return new HttpResponse(null, { status: 403 });
			}
			const { hidden } = zVisibilityUpdate.parse(await request.json());
			return update(String(params.teamId), (team) => ({ ...team, hidden }));
		}),
		http.patch(
			`${path}/teams/:teamId/repositories/:repositoryId/visibility`,
			async ({ params, request }) => {
				if (!mayManage) {
					return new HttpResponse(null, { status: 403 });
				}
				const { hidden } = zVisibilityUpdate.parse(await request.json());
				return update(String(params.teamId), (team) => ({
					...team,
					repositories: team.repositories.map((repo) =>
						String(repo.id) === params.repositoryId
							? { ...repo, hiddenFromContributions: hidden }
							: repo,
					),
				}));
			},
		),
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
			HttpResponse.json({ content: workInWorkspace(request) }),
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
				orbitWork.flatMap(({ work }) =>
					work ? [{ workId: work.id, itemId: String(work.id) }] : [],
				),
			),
		),
	];
};
