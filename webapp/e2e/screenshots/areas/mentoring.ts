import { http, HttpResponse } from "msw";
import {
	NOW,
	story,
	WORKSPACE,
	daysAgo,
	orbitCourse,
	harbourCourse,
	studioCourse,
	seminarCourse,
} from "#screenshot-story";
import type {
	MentoringComment,
	MentoringDeliverySummary,
	MentoringPlan,
	MentoringPlanSummary,
	MentoringRun,
	MentoringUsage,
	OwnMentoringPlan,
	PracticeFeedbackActivity,
	ReviewFeedback,
	ReviewFeedbackDetail,
	ReviewResult,
	WorkspaceMembership,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";

const DAY_MS = 86_400_000;
function monday(time: string) {
	const date = new Date(time);
	date.setUTCHours(0, 0, 0, 0);
	date.setUTCDate(date.getUTCDate() - ((date.getUTCDay() + 6) % 7));
	return date;
}
function commentPage<T>(rows: T[], query: URLSearchParams) {
	const page = Number(query.get("page") ?? 0);
	const size = Number(query.get("size") ?? 25);
	return {
		page,
		size,
		totalElements: rows.length,
		totalPages: Math.ceil(rows.length / size),
		content: rows.slice(page * size, (page + 1) * size),
	};
}

type Piece = Wire<ReviewFeedback>;
export function courseMentoring(
	slug: string,
	results: Wire<ReviewResult>[],
	pieces: { resultId: string; row: Piece }[],
	people: Map<string, number>,
) {
	const feedback = new Map(
		pieces.map(({ resultId, row }) => [
			row.id,
			{ result: results.find((result) => result.id === resultId), row },
		]),
	);
	const answers = new Map<string, Wire<NonNullable<ReviewFeedbackDetail["response"]>>>();
	for (const [index, { row }] of pieces.entries()) {
		if (row.state === "DELIVERED" && row.deliveredAt !== null && index % 4 !== 0) {
			answers.set(row.id, {
				adminsMayRead: true,
				createdAt: new Date(
					Math.min(Date.parse(row.deliveredAt) + 60_000, NOW.getTime()),
				).toISOString(),
				resolution: index % 3 === 0 ? "DISAGREE" : "ADDRESSED",
			});
		}
	}
	const next = new Map(
		pieces.map(({ row }) => {
			const initial = feedback.get(row.id)?.result;
			const after = row.deliveredAt;
			const later =
				initial && after !== null
					? results
							.filter(
								(result) =>
									result.practiceSlug === initial.practiceSlug &&
									result.recordedAt > after &&
									result.reviewId !== row.reviewId &&
									people.get(result.reviewId) === people.get(row.reviewId) &&
									result.markedIncorrectAt === null &&
									result.origin === "EVENT" &&
									["MET", "NOT_MET"].includes(result.outcome),
							)
							.toSorted((a, b) => a.recordedAt.localeCompare(b.recordedAt))[0]
					: undefined;
			return [row.id, later];
		}),
	);
	const onWork = pieces.map((p) => p.row).filter((row) => row.destination === "ON_WORK");
	const comments: Wire<MentoringComment>[] = onWork.flatMap((row): Wire<MentoringComment>[] => {
		if (row.state !== "DELIVERED" && row.state !== "UNCONFIRMED" && row.state !== "FAILED") {
			return [];
		}
		return [
			{
				id: row.id.replace(/^4/u, "6"),
				feedbackId: row.id,
				reviewId: row.reviewId,
				item: row.item ?? undefined,
				state: row.state === "DELIVERED" ? "POSTED" : row.state,
				attemptedAt: row.createdAt,
				postedAt: row.deliveredAt ?? undefined,
			},
		];
	});
	const reason = (comment: Wire<MentoringComment>) =>
		`${feedback.get(comment.feedbackId)?.row.location ?? "OTHER_WORK"}/${comment.state}`;
	function report(): Wire<MentoringDeliverySummary> {
		const to = monday(NOW.toISOString()).toISOString();
		const from = new Date(Date.parse(to) - 7 * DAY_MS).toISOString();
		const start = new Date(Date.parse(to) - 14 * DAY_MS).toISOString();
		const failures = comments.filter((c) => c.state !== "POSTED");
		const posted = comments.flatMap(({ postedAt }) =>
			postedAt !== undefined && postedAt >= start && postedAt < to ? [postedAt.slice(0, 10)] : [],
		);
		return {
			from,
			to,
			openFailures: Array.from(Map.groupBy(failures, reason), ([key, rows]) => ({
				reason: key,
				count: rows.length,
				description: key.endsWith("/FAILED")
					? "Comment delivery failed"
					: "Delivery is unconfirmed",
				oldestFailure: rows.map((r) => r.attemptedAt).sort((a, b) => a.localeCompare(b))[0] ?? to,
			})),
			postedByDay: Array.from(
				Map.groupBy(posted, (d) => d),
				([day, rows]) => ({ day, count: rows.length }),
			),
			publicOutcomes: Array.from(
				Map.groupBy(
					onWork.filter((row) => row.createdAt >= start && row.createdAt < to),
					(row) => row.state,
				),
				([state, rows]) => ({
					state,
					currentCount: rows.filter((r) => r.createdAt >= from).length,
					previousCount: rows.filter((r) => r.createdAt < from).length,
				}),
			),
		};
	}
	const base = `*/workspaces/${slug}/practices/reviews/feedback`;
	return {
		matches(id: string, query: URLSearchParams) {
			const assessment = query.get("assessment");
			const answer = query.get("answer");
			if (
				answer !== null &&
				(answer === "ANSWERED" ? !answers.has(id) : answers.get(id)?.resolution !== answer)
			) {
				return false;
			}
			return (
				assessment === null ||
				(feedback.get(id)?.row.state === "DELIVERED" &&
					(next.get(id)?.outcome ?? "NONE") === assessment)
			);
		},
		reads(list: (query: URLSearchParams) => Piece[]) {
			return [
				http.get(`${base}/practices`, ({ request }) => {
					const weeks = new Map<string, PracticeFeedbackActivity>();
					for (const row of list(new URL(request.url).searchParams)) {
						const result = feedback.get(row.id)?.result;
						if (!result) {
							continue;
						}
						const { practiceName, practiceSlug } = result;
						const week = monday(row.createdAt).toISOString().slice(0, 10);
						const key = week + practiceSlug;
						const counts = weeks.get(key) ?? {
							practiceName,
							practiceSlug,
							week,
							pieces: 0,
							met: 0,
							notMet: 0,
							answered: 0,
							addressed: 0,
							disagree: 0,
							delivered: 0,
							withheld: 0,
						};
						counts.pieces += 1;
						if (row.state === "WITHHELD" || row.state === "REJECTED") {
							counts.withheld += 1;
						}
						if (row.state === "DELIVERED") {
							counts.delivered += 1;
							const response = answers.get(row.id);
							if (response) {
								counts.answered += 1;
								if (response.resolution === "DISAGREE") {
									counts.disagree += 1;
								} else if (response.resolution === "ADDRESSED") {
									counts.addressed += 1;
								}
							}
							if (next.get(row.id)?.outcome === "MET") {
								counts.met += 1;
							}
							if (next.get(row.id)?.outcome === "NOT_MET") {
								counts.notMet += 1;
							}
						}
						weeks.set(key, counts);
					}
					return HttpResponse.json(
						[...weeks.values()].toSorted((a, b) => a.week.localeCompare(b.week)),
					);
				}),
				http.get(`${base}/comments`, ({ request }) => {
					const query = new URL(request.url).searchParams;
					const from = query.get("postedFrom")?.slice(0, 10);
					const to = query.get("postedTo")?.slice(0, 10);
					return HttpResponse.json(
						commentPage(
							comments.filter(
								(c) =>
									(query.get("failed") !== "true" || c.state !== "POSTED") &&
									(!query.has("reason") || query.get("reason") === reason(c)) &&
									(from === undefined ||
										(c.postedAt !== undefined && c.postedAt.slice(0, 10) >= from)) &&
									(to === undefined || (c.postedAt !== undefined && c.postedAt.slice(0, 10) <= to)),
							),
							query,
						),
					);
				}),
				http.get(`${base}/delivery-summary`, () => HttpResponse.json(report())),
				http.get(`${base}/:id`, ({ params }) => {
					const selected = feedback.get(String(params.id));
					if (!selected?.result) {
						return new HttpResponse(null, { status: 404 });
					}
					const { row, result } = selected;
					return HttpResponse.json({
						...row,
						body: row.bodyPreview,
						response: answers.get(row.id) ?? null,
						checks: [],
						copies: [],
						sends: [],
						decisions: [],
						markedComment: null,
						basis: [
							{
								resultId: result.id,
								problemId: result.problems[0]?.id ?? null,
								ordinal: 0,
								result,
								later: next.get(row.id) ?? null,
							},
						],
					} satisfies Wire<ReviewFeedbackDetail>);
				}),
				http.get(`${base}/:id/decisions`, () => HttpResponse.json([])),
			];
		},
	};
}

const { alex, theo, mina, jonas, priya, sam, lea } = story.people;
const contact = { accountId: String(theo.id), name: theo.name };
const people = [alex, mina, jonas].map(({ id, name }) => ({ accountId: String(id), name }));
const id = "6da3a501-5e1e-473f-8948-f795fe907758";
const milestones = [
	{ key: "choose", name: "Choose a change to release", date: "2026-10-16" },
	{ key: "plan", name: story.plan.nextStep, date: story.plan.due },
	{ key: "publish", name: "Publish the release notes", date: "2026-10-30" },
];
const draft = {
	name: story.plan.name,
	goal: "Explain my changes so that a reviewer can check them alone",
	startsOn: "2026-10-12",
	endsOn: "2026-10-30",
	timeZone: "Europe/Berlin",
	milestones,
	moments: [],
};
const plan = {
	id,
	revision: 2,
	status: "PUBLISHED",
	draft,
	people,
	contact,
	audience: "NAMED_PEOPLE",
	publishedAt: daysAgo(10),
	publishedBy: contact,
	publishedVersion: 1,
	unpublishedChanges: false,
	problems: [],
} satisfies Wire<MentoringPlan>;
const summary = {
	id,
	name: draft.name,
	status: plan.status,
	audience: plan.audience,
	people,
	draftProblems: 0,
	published: {
		name: draft.name,
		milestones: milestones.length,
		startsOn: draft.startsOn,
		endsOn: draft.endsOn,
	},
	draftMilestones: milestones.length,
	draftStartsOn: draft.startsOn,
	draftEndsOn: draft.endsOn,
	updatedAt: plan.publishedAt,
} satisfies Wire<MentoringPlanSummary>;
const own = {
	id,
	plan: draft,
	contactName: contact.name,
	youAreContact: false,
	ownMilestones: milestones.map(({ key, date }, index) => ({
		milestone: key,
		date,
		planDate: date,
		daysLater: 0,
		status: index === 0 ? "DONE" : "OPEN",
		doneAt: index === 0 ? daysAgo(4) : undefined,
	})),
} satisfies Wire<OwnMentoringPlan>;

export function handlers(role: WorkspaceMembership["role"], instanceAdmin = false) {
	const admin = instanceAdmin || role === "ADMIN" || role === "OWNER";
	return [orbitCourse, studioCourse, seminarCourse, harbourCourse].flatMap(({ slug }) => {
		const ws = `*/workspaces/${slug}`;
		const plans = `${ws}/admin/mentoring-plans`;
		const personal = http.get(`${ws}/mentoring-plans`, () =>
			HttpResponse.json(slug === WORKSPACE && role === "MEMBER" ? [own] : []),
		);
		if (!admin) {
			return [personal];
		}
		const runs: Wire<MentoringRun>[] =
			slug === harbourCourse.slug
				? []
				: [alex, mina, jonas, priya, sam, lea]
						.flatMap((person, index) =>
							[0, 1].map((turn) => {
								const start = Date.parse(daysAgo(1)) + (index * 2 + turn) * 60_000;
								return {
									id: `9339a78f-12b4-484c-9a61-${String(index * 2 + turn).padStart(12, "0")}`,
									createdAt: new Date(start).toISOString(),
									startedAt: new Date(start + 2000).toISOString(),
									endedAt: new Date(start + 15_000).toISOString(),
									participant: person.name,
									source: "MESSAGE" as const,
									status: "COMPLETED" as const,
									models: orbitCourse.models.chat,
								};
							}),
						)
						.reverse();
		return [
			personal,
			http.get(`${ws}/llm/usage/mentoring`, ({ request }) => {
				const query = new URL(request.url).searchParams;
				const selected = runs.filter(
					(row) =>
						row.createdAt >= (query.get("from") ?? "") &&
						row.createdAt < (query.get("to") ?? "9999"),
				);
				const rows = Array.from(
					Map.groupBy(selected, (row) => row.participant),
					([person, turns]) => ({
						person,
						afterReview: false,
						runs: turns.length,
						tokens: 0,
						confirmedUsd: 0,
						unmeasured: turns.length,
						lastRun: turns[0]?.createdAt ?? NOW.toISOString(),
					}),
				).sort((a, b) => (a.person ?? "").localeCompare(b.person ?? ""));
				return HttpResponse.json({
					rows,
					partialHistory: query.has("allTime"),
					total: { runs: selected.length, tokens: 0, confirmedUsd: 0, unmeasured: selected.length },
				} satisfies Wire<MentoringUsage>);
			}),
			http.get(`${ws}/overview/mentoring/runs`, ({ request }) => {
				const q = new URL(request.url).searchParams;
				return HttpResponse.json(
					commentPage(
						runs.filter(
							(r) =>
								(!q.has("source") || r.source === q.get("source")) &&
								(!q.has("status") || r.status === q.get("status")) &&
								r.createdAt >= (q.get("from") ?? "") &&
								r.createdAt < (q.get("to") ?? "9999"),
						),
						q,
					),
				);
			}),
			http.get(plans, () => HttpResponse.json(slug === WORKSPACE ? [summary] : [])),
			...(slug === WORKSPACE
				? [
						http.get(`${plans}/${id}`, () => HttpResponse.json(plan)),
						http.get(`${plans}/${id}/preview`, () =>
							HttpResponse.json({
								revision: 2,
								problems: [],
								timelines: ["ON_TIME", "DONE_EARLY", "NEEDS_MORE_TIME", "ONLY_WHEN_ASKED"].map(
									(person) => ({ person, steps: [] }),
								),
							}),
						),
						http.get(`${plans}/${id}/versions`, () =>
							HttpResponse.json([{ number: 1, publishedAt: plan.publishedAt }]),
						),
						http.get(`${plans}/${id}/versions/1`, () =>
							HttpResponse.json({ number: 1, publishedAt: plan.publishedAt, document: draft }),
						),
					]
				: []),
		];
	});
}
