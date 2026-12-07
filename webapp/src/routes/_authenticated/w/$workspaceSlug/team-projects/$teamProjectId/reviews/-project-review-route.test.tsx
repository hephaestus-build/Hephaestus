import { screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import type { ReviewDetail, ReviewResult, ReviewSummary, Workspace } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { ROUTE_RENDER_WAIT, loadRouteCode, renderRouteAtWithRouter } from "@/test/router-harness";

const TEAM = "7a000000-0000-4000-8000-000000000001";
const OTHER_TEAM = "7a000000-0000-4000-8000-000000000002";
const FIRST = "9e000000-0000-4000-8000-000000000001";
const SECOND = "9e000000-0000-4000-8000-000000000002";
const OPEN = "9e000000-0000-4000-8000-000000000003";
const PAGE = `/w/acme/team-projects/${TEAM}/reviews`;

beforeAll(async () => loadRouteCode(PAGE, `${PAGE}/${SECOND}`), ROUTE_RENDER_WAIT.timeout);

const NO_COUNTS = {
	awaitingApproval: 0,
	delivered: 0,
	failed: 0,
	ready: 0,
	rejected: 0,
	replaced: 0,
	unconfirmed: 0,
	withheld: 0,
};

function summary(
	id: string,
	version: number,
	sealedAt: string | null,
	overrides: Partial<Wire<ReviewSummary>> = {},
): Wire<ReviewSummary> {
	return {
		activeJobCount: 0,
		audience: { kind: "TEAM", teamProjectId: TEAM },
		batchId: null,
		change: null,
		completedAt: sealedAt,
		contentState: "SHOWN",
		coverage: [],
		createdAt: "2026-11-30T09:00:00Z",
		feedback: NO_COUNTS,
		id,
		item: { id: "501", kind: "team.work", label: "team.work/501", title: "Journey map" },
		itemVersion: null,
		jobCount: 1,
		kind: "ITEM",
		model: null,
		orderedAt: "2026-11-30T09:00:00Z",
		origin: "REQUESTED",
		practices: [],
		progress: null,
		results: null,
		reviewedVersion: { kind: "SUBMITTED_VERSION", number: version, versionId: `v-${version}` },
		sealedAt,
		setup: null,
		startedBy: null,
		status: sealedAt === null ? "RUNNING" : "COMPLETED",
		stopReason: null,
		versionKind: "SUBMITTED_VERSION",
		...overrides,
	};
}

function detail(review: Wire<ReviewSummary>): Wire<ReviewDetail> {
	return {
		...review,
		evidence: [],
		generatedPaths: null,
		runtime: null,
		usage: {
			attempts: [],
			calls: 0,
			costUsd: null,
			includesUpperBound: false,
			inputTokens: 0,
			outputTokens: 0,
			priced: false,
		},
	};
}

const first = summary(FIRST, 1, "2026-11-30T10:00:00Z");
const second = summary(SECOND, 2, "2026-12-02T10:00:00Z");
const open = summary(OPEN, 3, null);

const observation = {
	acceptedAt: null,
	anchors: [],
	capturedAt: "2026-12-02T09:59:00Z",
	currentness: "CURRENT",
	feedback: NO_COUNTS,
	id: "0b000000-0000-4000-8000-000000000001",
	item: first.item,
	markedIncorrectAt: null,
	origin: "REQUESTED",
	outcome: "NOT_MET",
	practiceName: "Name the people the journey serves",
	practiceSlug: "name-people",
	problemCount: 1,
	problems: [
		{
			id: "0c000000-0000-4000-8000-000000000001",
			severity: "MAJOR",
			summary: "The caregiver has no lane.",
		},
	],
	recordedAt: "2026-12-02T10:00:00Z",
	reviewId: SECOND,
	severity: "MAJOR",
	summary: "The map names one persona of two.",
	unverifiableReason: null,
} satisfies Wire<ReviewResult>;

const workspace = (teamMentorEnabled: boolean) =>
	({
		id: 1,
		workspaceSlug: "acme",
		workspaceAddress: "https://hephaestus.build/w/acme",
		displayName: "acme",
		accountLogin: "acme",
		providerType: "GITHUB",
		createdAt: "2026-01-01T00:00:00Z",
		updatedAt: "2026-01-01T00:00:00Z",
		status: "ACTIVE",
		practicesEnabled: true,
		practiceReviewEventEnabled: false,
		practiceReviewRequestEnabled: false,
		publicActivityEnabled: false,
		teamMentorEnabled,
		gitlabWebhookRegistered: false,
		hasPersonalAccessToken: false,
		hasSlackToken: false,
	}) satisfies Wire<Workspace>;

const notFound = () =>
	HttpResponse.json(
		{ type: "about:blank", title: "Not Found", status: 404 },
		{ status: 404, headers: { "Content-Type": "application/problem+json" } },
	);

const REVIEWS = "*/workspaces/:workspaceSlug/team-projects/:teamProjectId/reviews";
const REVIEW = "*/workspaces/:workspaceSlug/reviews/:reviewId";

let reads: string[] = [];

beforeEach(() => {
	reads = [];
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/:workspaceSlug/members/me", () => HttpResponse.json(ownMembership())),
		http.get("*/workspaces/:workspaceSlug", () => HttpResponse.json(workspace(true))),
		// No conversation yet: the header's conversation entry reads it on a workspace page.
		http.get("*/workspaces/:workspaceSlug/conversation", notFound),
		http.get(REVIEWS, ({ request }) => {
			reads.push(new URL(request.url).pathname);
			return HttpResponse.json({ content: [open, second, first] });
		}),
		http.get(REVIEW, ({ params }) => {
			reads.push(`review ${String(params.reviewId)}`);
			const review = [first, second, open].find(({ id }) => id === params.reviewId);
			return review === undefined ? notFound() : HttpResponse.json(detail(review));
		}),
		http.get(`${REVIEW}/results`, ({ params }) => {
			reads.push(`results ${String(params.reviewId)}`);
			return HttpResponse.json({ content: [observation] });
		}),
	);
});

function mockHistoryPages(
	firstPage: Wire<ReviewSummary>[],
	nextPage: Promise<Wire<ReviewSummary>[]>,
) {
	server.use(
		http.get(REVIEWS, async ({ request }) => {
			if (new URL(request.url).searchParams.get("cursor") === "next") {
				reads.push("next page");
				return HttpResponse.json({ content: await nextPage });
			}
			return HttpResponse.json({ content: firstPage, nextCursor: "next" });
		}),
	);
}

describe("the project review page", () => {
	it("opens the newest sealed review and drops the open one", async () => {
		const { router } = renderRouteAtWithRouter(PAGE);

		await screen.findByRole(
			"heading",
			{ level: 1, name: "Journey map, version 2" },
			ROUTE_RENDER_WAIT,
		);
		expect(router.state.location.pathname).toBe(`${PAGE}/${SECOND}`);
		const list = screen.getByRole("list", { name: "Reviews" });
		expect(
			within(list)
				.getAllByRole("link")
				.map((link) => link.textContent),
		).toStrictEqual(["Journey map, version 2", "Journey map, version 1"]);
	});

	it("opens a sealed review on the next page when the first page holds only open reviews", async () => {
		mockHistoryPages([open], Promise.resolve([second]));
		const { router } = renderRouteAtWithRouter(PAGE);

		await screen.findByRole(
			"heading",
			{ level: 1, name: "Journey map, version 2" },
			ROUTE_RENDER_WAIT,
		);
		expect(router.state.location.pathname).toBe(`${PAGE}/${SECOND}`);
	});

	it("waits for the next page before listing the team's sealed reviews", async () => {
		const nextPage = deferred<Wire<ReviewSummary>[]>();
		mockHistoryPages([open, second], nextPage.promise);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		try {
			await waitFor(() => expect(reads).toContain("next page"), ROUTE_RENDER_WAIT);
			expect(screen.queryByRole("list", { name: "Reviews" })).toBeNull();
		} finally {
			nextPage.resolve([first]);
		}
		const sidebar = screen.getByRole("navigation", { name: "Project reviews" });
		await within(sidebar).findByRole("link", { name: "Journey map, version 1" }, ROUTE_RENDER_WAIT);
	});

	it("shows the observations as text in main", async () => {
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const main = await screen.findByRole("main", {}, ROUTE_RENDER_WAIT);
		await within(main).findByText("The caregiver has no lane.", {}, ROUTE_RENDER_WAIT);
		within(main).getByText("The map names one persona of two.");
		expect(
			within(main).queryByRole("heading", { name: "What changed since the last review" }),
		).toBeNull();
	});

	it("reads every state other than SHOWN as unavailable, with no observations read", async () => {
		const hidden = summary(SECOND, 2, "2026-12-02T10:00:00Z", { contentState: "SOMETHING_NEW" });
		server.use(http.get(REVIEW, () => HttpResponse.json(detail(hidden))));
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		await screen.findByRole("heading", { level: 1, name: "Version 2" }, ROUTE_RENDER_WAIT);
		screen.getByText(/Evidence no longer available\. The observations/u);
		expect(screen.queryByRole("heading", { name: "Observations" })).toBeNull();
	});

	it("says the evidence is gone when the observations answer 410", async () => {
		server.use(
			http.get(`${REVIEW}/results`, () =>
				HttpResponse.json(
					{ type: "about:blank", title: "Gone", status: 410 },
					{ status: 410, headers: { "Content-Type": "application/problem+json" } },
				),
			),
		);
		renderRouteAtWithRouter(`${PAGE}/${SECOND}`);

		const observations = await screen.findByRole(
			"region",
			{ name: "Observations" },
			ROUTE_RENDER_WAIT,
		);
		await within(observations).findByText("Evidence no longer available");
	});

	it("shows an empty list when the team has no sealed review", async () => {
		server.use(http.get(REVIEWS, () => HttpResponse.json({ content: [open] })));
		renderRouteAtWithRouter(PAGE);

		await screen.findByRole("heading", { name: "No reviews yet" }, ROUTE_RENDER_WAIT);
	});
});

const elsewhere = summary(SECOND, 2, "2026-12-02T10:00:00Z", {
	audience: { kind: "TEAM", teamProjectId: OTHER_TEAM },
});
const mentoringOff = () =>
	server.use(http.get("*/workspaces/:workspaceSlug", () => HttpResponse.json(workspace(false))));

/** Each cause shows the same view. */
interface NotFoundCase {
	cause: string;
	path: string;
	setup: () => void;
}

/** Causes that the page settles before it sends any team read. */
const BEFORE_ANY_READ: NotFoundCase[] = [
	{ cause: "team mentoring is off, on a review", path: `${PAGE}/${SECOND}`, setup: mentoringOff },
	{ cause: "team mentoring is off, on the list", path: PAGE, setup: mentoringOff },
	{ cause: "the id is not a review id", path: `${PAGE}/not-a-review`, setup: () => undefined },
	{
		cause: "the team project id is not an id",
		path: "/w/acme/team-projects/not-a-team/reviews",
		setup: () => undefined,
	},
];

/** Causes that a read answers. */
const AFTER_A_READ: NotFoundCase[] = [
	{
		cause: "the reader may not read the team project",
		path: PAGE,
		setup: () => server.use(http.get(REVIEWS, notFound)),
	},
	{
		cause: "the reader may not read the review, or it is unknown",
		path: `${PAGE}/${SECOND}`,
		setup: () => server.use(http.get(REVIEW, notFound)),
	},
	{
		cause: "the review is of another team project",
		path: `${PAGE}/${SECOND}`,
		setup: () => server.use(http.get(REVIEW, () => HttpResponse.json(detail(elsewhere)))),
	},
	{ cause: "the review is open", path: `${PAGE}/${OPEN}`, setup: () => undefined },
];

async function openNotFound({ path, setup }: NotFoundCase) {
	setup();
	renderRouteAtWithRouter(path);
	await screen.findByRole("heading", { name: "We could not find this page" }, ROUTE_RENDER_WAIT);
	return { text: document.body.textContent };
}

describe("the one not-found view", () => {
	it.each(BEFORE_ANY_READ)("answers when $cause, with no team read", async (notFoundCase) => {
		const { text } = await openNotFound(notFoundCase);

		expect(text).not.toMatch(/Journey map|caregiver/u);
		expect(reads).toStrictEqual([]);
	});

	it.each(AFTER_A_READ)("answers when $cause", async (notFoundCase) => {
		const { text } = await openNotFound(notFoundCase);

		expect(text).not.toMatch(/Journey map|caregiver/u);
	});
});
