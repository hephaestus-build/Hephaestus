import { HttpResponse, http } from "msw";

import {
	daysAgo,
	NOW,
	orbitCourse,
	seminarCourse,
	story,
	studioCourse,
	WORKSPACE,
} from "#screenshot-story";
import type {
	ActivityWork,
	ActivityWorkList,
	ReviewedWork,
	MemberReviewActivity,
	FollowedItemTrace,
	MyReview,
	OpenWork,
	ProfileReview,
	TeamInfo,
	UserInfo,
	WorkspacePerson,
	WorkspaceMembership,
	WorkspaceProviders,
	WorkspaceSyncProgress,
} from "@/api/types.gen";
import { zVisibilityUpdate } from "@/api/zod.gen";
import type { Wire } from "@/lib/dates";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import {
	alex,
	facets,
	noWork,
	orbitPeople,
	orbitTeams,
	orbitWork,
	ownActivity,
	personById,
	personForWork,
	personWork,
	workspaceActivity,
	workspaceEvents,
	workspaceSummary,
	workspaceWork,
} from "@/stories/work-and-people-story-data";

const path = `*/workspaces/${WORKSPACE}`;
const teams = new Map(orbitTeams.map((team) => [String(team.id), team]));
const hiddenPeople = new Set<string>();
const RANGE_DAYS = new Map([
	["30d", 30],
	["1y", 365],
	["all", 3650],
]);
function periodOf(request: Request) {
	const params = new URL(request.url).searchParams;
	const days = RANGE_DAYS.get(params.get("range") ?? "") ?? 90;
	return {
		from: params.get("from") ?? daysAgo(days),
		to: params.get("to") ?? NOW.toISOString(),
	};
}
function wholeWork(request: Request, content: Wire<ActivityWork>[]): Wire<ActivityWorkList> {
	return {
		...periodOf(request),
		content,
		coverage: { totalRepositories: 2, completeRepositories: 2, since: daysAgo(180) },
		tooLong: false,
	};
}
function feedbackFor(itemId: string): Wire<ProfileReview>[] {
	const entry = orbitWork.find(({ work }) => String(work?.id) === itemId)?.work;
	if (entry === undefined) {
		return [];
	}
	const feedback =
		entry.number === 219 || entry.number === 223 ? story.feedback.verify : story.feedback.tests;
	const createdAt = daysAgo(1);
	const item = {
		id: itemId,
		label: `#${entry.number}`,
		title: entry.title,
		url: entry.htmlUrl,
		container: entry.repository?.nameWithOwner,
		provider: "GITHUB",
		kind: "scm.pull_request",
	};
	const reviewId = `11111111-1111-4111-8111-${itemId.padStart(12, "0")}`;
	return [
		{
			review: {
				id: reviewId,
				item,
				kind: "ITEM",
				origin: "EVENT",
				status: "COMPLETE",
				createdAt,
				completedAt: createdAt,
			},
			positionOnWork: 1,
			totalOnWork: 1,
			results: [
				{
					id: reviewId,
					reviewId,
					item,
					practiceName: feedback.practice.name,
					practiceSlug: feedback.practice.slug,
					outcome: "NOT_MET",
					summary: feedback.headline,
					severity: "MINOR",
					origin: "EVENT",
					recordedAt: createdAt,
					currentness: "CURRENT",
					problems: [{ id: reviewId, severity: "MINOR", summary: feedback.headline }],
				},
			],
			feedback: [
				{
					id: feedback.id,
					destination: "PRACTICE_PAGE",
					state: "DELIVERED",
					deliveredAt: createdAt,
					copies: [],
				},
			],
		},
	];
}

const filtered = (request: Request, rows: Wire<ActivityWork>[], usePeriod = true) => {
	const params = new URL(request.url).searchParams;
	const repo = params.getAll("repo");
	const kinds = params.getAll("kinds");
	const span = periodOf(request);
	return rows.filter(
		({ work, actions, lastOccurredAt }) =>
			(!usePeriod || (lastOccurredAt >= span.from && lastOccurredAt < span.to)) &&
			(repo.length === 0 || repo.includes(work?.repository?.nameWithOwner ?? "")) &&
			(kinds.length === 0 || actions.some(({ kind }) => kinds.includes(kind))),
	);
};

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
const teamScope = (request: Request) => {
	const params = new URL(request.url).searchParams;
	const team = findTeam(params.get("team") ?? "");
	const repos = params.getAll("repo");
	const span = periodOf(request);
	const members = new Set(team?.members.map(({ id }) => id));
	const included = new Set(
		team?.repositories.filter((repo) => !repo.hiddenFromContributions).map(({ id }) => id),
	);
	return ({ work, lastOccurredAt }: Wire<ActivityWork>, person: UserInfo) =>
		lastOccurredAt >= span.from &&
		lastOccurredAt < span.to &&
		!hiddenPeople.has(String(person.id)) &&
		work?.repository !== undefined &&
		(repos.length === 0 || repos.includes(work.repository.nameWithOwner)) &&
		(team === undefined ||
			(!team.hidden && members.has(person.id) && included.has(work.repository.id)));
};
const reader = (cookies: Readonly<Record<string, string>>) => {
	const identity = Object.entries(cookies).find(([name]) => /^as\d+$/u.test(name))?.[1];
	if (identity === "lea") {
		return personForWork("lea");
	}
	return identity === "theo" ? personForWork("theo") : alex;
};

function courseDirectoryHandlers() {
	return [orbitCourse, studioCourse, seminarCourse].flatMap((course) => {
		const url = `*/workspaces/${course.slug}`;
		const people: WorkspacePerson[] = course.people.map(({ id, name, login }) => ({
			id: String(id),
			name,
			login,
			formerMember: false,
			teams: [],
		}));
		const items = new Map(
			course.work.map(({ item }, index) => [item.id, { ...item, id: String(4000 + index) }]),
		);
		const ownedReviews = (cookies: Readonly<Record<string, string>>, account?: string | null) => {
			const personId = account == null ? reader(cookies).id : Number(account);
			return course.reviews.flatMap((source): Wire<ProfileReview>[] => {
				const item = items.get(source.item.id);
				if (item === undefined || source.person.id !== personId) {
					return [];
				}
				return [
					{
						positionOnWork: 1,
						totalOnWork: 1,
						feedback: [],
						review: {
							item,
							id: source.id,
							status: source.status,
							kind: course.slug === WORKSPACE ? "ITEM" : "PRACTICE",
							origin: source.origin,
							createdAt: source.createdAt,
							completedAt: source.completedAt ?? undefined,
						},
						results: course.observations
							.filter((result) => result.reviewId === source.id)
							.map((result) => ({
								item,
								currentness: "CURRENT",
								id: result.id,
								origin: source.origin,
								outcome: result.outcome,
								practiceName: result.practice.name,
								practiceSlug: result.practice.slug,
								problems: [],
								reviewId: source.id,
								recordedAt: result.recordedAt,
							})),
					},
				];
			});
		};
		const reviewHandlers = [
			http.get(`${url}/reviewed-work`, ({ cookies, request }) => {
				const params = new URL(request.url).searchParams;
				const size = Number(params.get("size") ?? 20);
				const offset = Number(params.get("cursor") ?? 0);
				const groups = Map.groupBy(
					ownedReviews(cookies, params.get("personId")),
					(row) => row.review.item.id,
				);
				const rows = [...groups.values()].flatMap((attempts): Wire<ReviewedWork>[] => {
					const itemId = params.get("itemId");
					const listed =
						itemId === null
							? attempts.slice(0, 1)
							: attempts.filter((row) => row.review.item.id === itemId);
					return listed.map(({ review, results }) => ({
						itemId: review.item.id,
						item: review.item,
						reviewId: review.id,
						attempts: attempts.length,
						createdAt: review.createdAt,
						status: review.status,
						results: results.map(({ id, practiceName, outcome }) => ({
							id,
							practice: practiceName,
							outcome,
						})),
						feedback: course.feedback.flatMap((note) =>
							note.reviewId === review.id && note.state === "DELIVERED" && note.deliveredAt != null
								? [{ id: note.id, destination: note.destination, deliveredAt: note.deliveredAt }]
								: [],
						),
					}));
				});
				return HttpResponse.json({
					content: rows.slice(offset, offset + size),
					nextCursor: offset + size < rows.length ? String(offset + size) : undefined,
				});
			}),
			http.get(`${url}/reviewed-work/members`, ({ request }) => {
				const { from, to } = periodOf(request);
				return HttpResponse.json(
					people
						.filter((person) => rowOf(person).account.status === "ACTIVE")
						.map((person): Wire<MemberReviewActivity> => ({
							account: rowOf(person).account,
							reviews: course.reviews
								.filter(
									(row) =>
										String(row.person.id) === person.id &&
										row.createdAt >= from &&
										row.createdAt < to,
								)
								.map((row) => ({
									reviewId: row.id,
									createdAt: row.createdAt,
									status: row.status,
									item: items.get(row.item.id),
								})),
						})),
				);
			}),

			http.get(`${url}/my-reviews`, ({ cookies, request }) => {
				const size = Number(new URL(request.url).searchParams.get("size") ?? 20);
				const content: Wire<MyReview>[] = ownedReviews(cookies).map(({ review }) => ({
					itemId: review.item.id,
					label: review.item.label,
					createdAt: review.createdAt,
					reviewId: review.id,
					status: review.status,
				}));
				return HttpResponse.json({ content: content.slice(0, size) });
			}),
			http.get(`${url}/practices/items/:itemId/own-trace`, ({ cookies, params, request }) => {
				const reviewId = new URL(request.url).searchParams.get("reviewId");
				const entry = ownedReviews(cookies).find(
					({ review }) => review.id === reviewId && review.item.id === params.itemId,
				);
				if (entry === undefined) {
					return new HttpResponse(null, { status: 404 });
				}
				const { review, results } = entry;
				return HttpResponse.json({
					events: [],
					item: review.item,
					live: { status: review.status, stopping: false, practices: [] },
					review,
					results,
				} satisfies Wire<FollowedItemTrace>);
			}),
			http.get(`${url}/my-reviews/:reviewId/steps`, ({ cookies, params }) => {
				const review = course.reviews.find(
					(candidate) =>
						candidate.id === params.reviewId && candidate.person.id === reader(cookies).id,
				);
				return review === undefined
					? new HttpResponse(null, { status: 404 })
					: HttpResponse.json({ reviewId: review.id, contentState: "SHOWN", steps: [] });
			}),
		];
		if (course.slug === WORKSPACE) {
			return reviewHandlers;
		}
		return [
			http.get(`${url}/members`, ({ request }) => memberPage(people, request)),
			http.get(`${url}/practice-profile/reviews`, ({ cookies, request }) => {
				const size = Number(new URL(request.url).searchParams.get("size") ?? 20);
				const rows = ownedReviews(cookies).filter(({ results }) => results.length > 0);
				return HttpResponse.json({
					content: rows.slice(0, size),
					page: 0,
					size,
					totalElements: rows.length,
					totalPages: Math.ceil(rows.length / size),
				});
			}),
			...reviewHandlers,
			http.get(`${url}/teams`, () => HttpResponse.json([])),
			http.get(`${url}/people`, ({ request }) => {
				const params = new URL(request.url).searchParams;
				const q = (params.get("q") ?? "").toLowerCase();
				return pageOf(
					people.filter((person) => person.name.toLowerCase().includes(q)),
					params,
				);
			}),
			http.get(`${url}/people/:personId`, ({ params }) => {
				const person = people.find(({ id }) => id === params.personId);
				return person ? HttpResponse.json(person) : new HttpResponse(null, { status: 404 });
			}),
		];
	});
}

function pageOf(rows: object[], params: URLSearchParams) {
	const page = Number(params.get("page") ?? 0);
	const size = Number(params.get("size") ?? 10);
	return HttpResponse.json({
		content: rows.slice(page * size, (page + 1) * size),
		page,
		size,
		totalElements: rows.length,
		totalPages: Math.ceil(rows.length / size),
	});
}
function memberPage(people: WorkspacePerson[], request: Request) {
	const params = new URL(request.url).searchParams;
	const q = (params.get("q") ?? "").toLowerCase();
	const team = params.get("team");
	const filter = params.get("filter");
	const rows = (params.get("former") === "true" ? [] : people)
		.filter((person) => !params.has("accountId") || params.get("accountId") === person.id)
		.filter((person) => params.get("hidden") !== "true" || hiddenPeople.has(person.id))
		.filter((person) => params.get("withoutTeam") !== "true" || person.teams.length === 0)
		.filter((person) => person.name.toLowerCase().includes(q) || person.login?.includes(q) === true)
		.filter((person) => team === null || person.teams.some(({ id }) => String(id) === team))
		.sort((a, b) => a.name.localeCompare(b.name))
		.map(rowOf)
		.filter((member) => params.get("active") !== "true" || member.account.status === "ACTIVE")
		.filter((member) => {
			switch (filter) {
				case null: {
					return true;
				}
				case "NOT_SIGNED_IN": {
					return member.account.status === "UNCLAIMED";
				}
				case "OUTSIDE_REVIEW_SCOPE": {
					return !member.inReviewScope;
				}
				case "UNANSWERED": {
					return member.aiChoice != null && member.aiChoice.choice == null;
				}
				default: {
					return member.aiChoice?.choice === filter;
				}
			}
		});
	return pageOf(rows, params);
}
function choiceOf(person: WorkspacePerson): Wire<WorkspaceMembership>["aiChoice"] {
	if (person.name === "Hugo Laurent") {
		return null;
	}
	if (person.name === "Sam Lindqvist") {
		return { choice: "NO_AI", chosenAt: daysAgo(6) };
	}
	if (person.id === String(story.people.theo.id)) {
		return { choice: null, chosenAt: null };
	}
	return { choice: "IN_HOUSE_ONLY", chosenAt: daysAgo(7) };
}
const rowOf = (person: WorkspacePerson): Wire<WorkspaceMembership> => ({
	account: {
		id: person.id,
		displayName: person.name,
		status: person.name === "Hugo Laurent" ? "UNCLAIMED" : "ACTIVE",
		identities:
			person.workAuthorId === undefined ? [] : [{ provider: "GITHUB", login: person.login }],
	},
	role: person.id === String(story.people.theo.id) ? "OWNER" : "MEMBER",
	roleSource: person.id === String(story.people.theo.id) ? "PERSON" : "PROVIDER",
	joinedAt: daysAgo(18),
	leftAt: null,
	hidden: hiddenPeople.has(person.id),
	publicActivityAnswered: null,
	eligibleForPracticeReview: true,
	inReviewScope: !hiddenPeople.has(person.id) && person.name !== "Hugo Laurent",
	aiChoice: choiceOf(person),
});

export const handlers = (role: WorkspaceMembership["role"], instanceAdmin = false) => {
	const mayManage = hasMinimumWorkspaceRole(role, "ADMIN") || instanceAdmin;
	const teamForReader = (team: TeamInfo): TeamInfo => {
		if (mayManage) {
			return team;
		}
		const members = team.members.filter(({ id }) => !hiddenPeople.has(String(id)));
		return { ...team, members, membershipCount: members.length };
	};
	return [
		...courseDirectoryHandlers(),
		http.get("*/workspaces/:workspaceSlug/team-projects/mine", () => HttpResponse.json([])),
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
				.filter((person) => mayManage || !hiddenPeople.has(person.id))
				.map((person) =>
					mayManage
						? person
						: {
								...person,
								teams: person.teams.filter(({ id }) => findTeam(String(id))?.hidden !== true),
							},
				)
				.filter((person) => params.get("withoutTeam") !== "true" || person.teams.length === 0)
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
		http.get(`${path}/people/open-work`, () =>
			HttpResponse.json(
				orbitPeople.flatMap((person) =>
					person.workAuthorId != null &&
					!hiddenPeople.has(person.id) &&
					rowOf(person).account.status === "ACTIVE"
						? [
								{
									userId: person.workAuthorId,
									name: person.name,
									accountId: person.id,
									work: person.work,
								},
							]
						: [],
				),
			),
		),
		http.get(`${path}/people/:personId`, ({ params }) => {
			const person = orbitPeople.find(
				({ id }) => id === String(params.personId).replace(/^scm-/u, ""),
			);
			return person && (mayManage || !hiddenPeople.has(person.id))
				? HttpResponse.json(
						mayManage
							? person
							: {
									...person,
									teams: person.teams.filter(({ id }) => findTeam(String(id))?.hidden !== true),
								},
					)
				: new HttpResponse(null, { status: 404 });
		}),
		http.get(`${path}/teams`, () =>
			HttpResponse.json(
				[...teams.values()].filter((team) => mayManage || !team.hidden).map(teamForReader),
			),
		),
		http.get(`${path}/teams/:teamId`, ({ params }) => {
			const team = findTeam(String(params.teamId));
			return team && (mayManage || !team.hidden)
				? HttpResponse.json(teamForReader(team))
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
		http.patch(`${path}/members/:accountId/hidden`, async ({ params, request }) => {
			if (!mayManage) {
				return new HttpResponse(null, { status: 403 });
			}
			const person = orbitPeople.find(({ id }) => id === params.accountId);
			if (person === undefined) {
				return new HttpResponse(null, { status: 404 });
			}
			const { hidden } = zVisibilityUpdate.parse(await request.json());
			if (hidden) {
				hiddenPeople.add(person.id);
			} else {
				hiddenPeople.delete(person.id);
			}
			return HttpResponse.json(rowOf(person));
		}),
		http.get(`${path}/members`, ({ request }) => memberPage(orbitPeople, request)),
		http.get(`${path}/activity/hidden-contributors`, () => HttpResponse.json([])),
		http.get(`${path}/activity/facets`, () => HttpResponse.json(facets)),
		http.get(`${path}/activity/people`, ({ request }) =>
			HttpResponse.json(workspaceActivity(teamScope(request), periodOf(request))),
		),
		http.get(`${path}/activity/summary`, ({ request }) =>
			HttpResponse.json(workspaceSummary(teamScope(request), periodOf(request))),
		),
		http.get(`${path}/activity/work/:workId/events`, ({ request, params }) =>
			HttpResponse.json(
				workspaceEvents(
					Number(params.workId),
					teamScope(request),
					Number(new URL(request.url).searchParams.get("cursor") ?? 0),
					Number(new URL(request.url).searchParams.get("size") ?? 50),
				),
			),
		),
		http.get(`${path}/activity/work`, ({ request }) => {
			const content = filtered(request, workspaceWork(teamScope(request)));
			const params = new URL(request.url).searchParams;
			const size = Number(params.get("size") ?? 20);
			const from = Number(params.get("cursor") ?? 0);
			return HttpResponse.json({
				content: content.slice(from, from + size),
				nextCursor: from + size < content.length ? String(from + size) : undefined,
			});
		}),
		http.get(`${path}/activity/work/list`, ({ request }) => {
			const content = filtered(request, workspaceWork(teamScope(request)));
			return HttpResponse.json(wholeWork(request, content));
		}),
		http.get(`${path}/activity/people/:userId/work`, ({ params, request }) => {
			const person = personById(Number(params.userId));
			if (person === undefined) {
				return new HttpResponse(null, { status: 404 });
			}
			const withinTeam = teamScope(request);
			const content = filtered(request, personWork(person.id)).filter((row) =>
				withinTeam(row, person),
			);
			return HttpResponse.json({ content });
		}),
		http.get(`${path}/activity/people/:userId`, ({ params, request, cookies }) => {
			const person = personById(Number(params.userId));
			if (person === undefined) {
				return new HttpResponse(null, { status: 404 });
			}
			const withinTeam = teamScope(request);
			const content = personWork(person.id).filter((row) => withinTeam(row, person));
			return HttpResponse.json(
				ownActivity(person, content, periodOf(request), reader(cookies).id === person.id),
			);
		}),
		http.get(`${path}/activity/people/:userId/work/list`, ({ params, request }) => {
			const person = personById(Number(params.userId));
			if (person === undefined) {
				return new HttpResponse(null, { status: 404 });
			}
			const withinTeam = teamScope(request);
			const content = filtered(request, personWork(person.id)).filter((row) =>
				withinTeam(row, person),
			);
			return HttpResponse.json(wholeWork(request, content));
		}),
		http.get(`${path}/activity/me`, ({ request, cookies }) => {
			const person = reader(cookies);
			return HttpResponse.json(
				ownActivity(person, filtered(request, personWork(person.id)), periodOf(request)),
			);
		}),
		http.get(`${path}/activity/me/work`, ({ request, cookies }) =>
			HttpResponse.json({ content: filtered(request, personWork(reader(cookies).id)) }),
		),
		http.get(`${path}/activity/me/work/list`, ({ request, cookies }) =>
			HttpResponse.json(wholeWork(request, filtered(request, personWork(reader(cookies).id)))),
		),
		http.get(`${path}/activity/me/open-work`, ({ request, cookies }) => {
			const person = reader(cookies);
			const rows = filtered(request, personWork(person.id), false).flatMap(({ work }) =>
				work?.state === "OPEN" && work.author?.id === person.id ? [work] : [],
			);
			return HttpResponse.json({
				pullRequests: {
					content: rows
						.filter(({ type }) => type === "PULL_REQUEST")
						.map((work) => {
							if (work.number === 223) {
								return {
									...work,
									reviewDecision: "APPROVED",
									reviewers: [{ user: personForWork("jonas"), state: "APPROVED" }],
								};
							}
							if (work.number === 226) {
								return {
									...work,
									reviewDecision: "CHANGES_REQUESTED",
									reviewers: [{ user: personForWork("mina"), state: "CHANGES_REQUESTED" }],
								};
							}
							return work;
						}),
					hasMore: false,
				},
				reviewRequests:
					person.id === alex.id
						? {
								content: filtered(request, workspaceWork(), false).flatMap(({ work }) =>
									work?.number === 243
										? [
												{
													...work,
													reviewDecision: "REVIEW_REQUIRED",
													reviewers: [{ user: alex, state: "REQUESTED" }],
												},
											]
										: [],
								),
								hasMore: false,
							}
						: noWork,
				teamReviewRequests: noWork,
				issues: { content: rows.filter(({ type }) => type === "ISSUE"), hasMore: false },
			} satisfies Wire<OpenWork>);
		}),
		http.get(`${path}/practices/items/own-feedback-links`, ({ cookies }) =>
			HttpResponse.json(
				reader(cookies).id === alex.id
					? orbitWork.flatMap(({ work }) =>
							work ? [{ workId: work.id, itemId: String(work.id) }] : [],
						)
					: [],
			),
		),
		http.get(`${path}/practices/items/:itemId/reviews`, ({ params, cookies }) => {
			const content = reader(cookies).id === alex.id ? feedbackFor(String(params.itemId)) : [];
			return HttpResponse.json({
				content,
				page: 0,
				size: 10,
				totalElements: content.length,
				totalPages: content.length,
			});
		}),
	];
};
