import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

import {
	listTeamReviewsInfiniteQueryKey,
	listTeamVersionsInfiniteQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type {
	CursorPageDtoReviewSummary,
	CursorPageDtoTeamVersion,
	ReviewSummary,
	TeamProjectView,
	TeamVersion,
} from "@/api/types.gen";
import { ACTIVE_REVIEW_POLL_MS } from "@/areas/reviews/admin/practice-reviews/review-search";
import { formatDateTime, type Wire } from "@/lib/dates";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { BACKGROUND_POLL_MS } from "@/runtime/tanstack-query/query-defaults";
import { deferred } from "@/test/async";
import {
	ROUTE_RENDER_WAIT,
	loadRouteCode,
	renderRouteAtWithRouter,
	testQueryClient,
} from "@/test/router-harness";
import { serve } from "@/test/serve";

const TEAM = "7a000000-0000-4000-8000-000000000001";
const PAGE = `/w/acme/team-projects/${TEAM}`;
const TEAM_PROJECT = `*/workspaces/acme/team-projects/${TEAM}`;
const VERSIONS = "*/workspaces/:workspaceSlug/team-projects/:teamProjectId/versions";
const REVIEWS = "*/workspaces/:workspaceSlug/team-projects/:teamProjectId/reviews";
const NONE = "No review requested";

beforeAll(async () => {
	await loadRouteCode(PAGE);
}, ROUTE_RENDER_WAIT.timeout);

function version(number: number, overrides: Partial<Wire<TeamVersion>> = {}): Wire<TeamVersion> {
	return {
		available: true,
		itemId: 501,
		number,
		submittedAt: `2026-12-0${number}T09:00:00Z`,
		title: "Journey map",
		versionId: `v-${number}`,
		...overrides,
	};
}

function review(
	ofVersion: number,
	status: string,
	overrides: Partial<Wire<ReviewSummary>> = {},
): Wire<ReviewSummary> {
	return {
		activeJobCount: 0,
		audience: { kind: "TEAM", teamProjectId: TEAM },
		batchId: null,
		change: null,
		completedAt: null,
		contentState: "SHOWN",
		coverage: [],
		createdAt: `2026-12-0${ofVersion}T10:00:00Z`,
		feedback: {
			delivered: 0,
			failed: 0,
			ready: 0,
			rejected: 0,
			replaced: 0,
			unconfirmed: 0,
			withheld: 0,
		},
		id: `9e000000-0000-4000-8000-00000000000${ofVersion}`,
		item: { id: "501", kind: "team.work", label: "team.work/501", title: "Journey map" },
		itemVersion: null,
		jobCount: 1,
		kind: "ITEM",
		model: null,
		orderedAt: `2026-12-0${ofVersion}T10:00:00Z`,
		origin: "REQUESTED",
		practices: [],
		feedbackAfterReview: null,
		progress: null,
		results: null,
		reviewedVersion: {
			kind: "SUBMITTED_VERSION",
			number: ofVersion,
			versionId: `v-${ofVersion}`,
		},
		sealedAt: null,
		setup: null,
		startedBy: null,
		status,
		stopReason: null,
		versionKind: "SUBMITTED_VERSION",
		...overrides,
	};
}

/** The name of a row and of its button: the number alone does not say which board the version is of. */
const named = (number: number, work = "\u2068Journey map\u2069, version") =>
	`${work} ${number}, submitted ${formatDateTime(new Date(`2026-12-0${number}T09:00:00Z`))}`;

const untitled = (versionId: string, itemId: number, submittedAt: string) =>
	version(1, { versionId, itemId, submittedAt, title: undefined });

const problem = (status: number) =>
	HttpResponse.json(
		{ type: "about:blank", title: "Problem", status },
		{ status, headers: { "Content-Type": "application/problem+json" } },
	);

const versionsOf = (...content: Wire<TeamVersion>[]) =>
	HttpResponse.json({ content } satisfies Wire<CursorPageDtoTeamVersion>);

const reviewsOf = (content: Wire<ReviewSummary>[], nextCursor?: string) =>
	HttpResponse.json({
		content,
		...(nextCursor !== undefined && { nextCursor }),
	} satisfies Wire<CursorPageDtoReviewSummary>);

const FINISHED = review(1, "COMPLETE", { sealedAt: "2026-12-01T10:30:00Z" });

beforeEach(() => {
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/:workspaceSlug/members/me", () => HttpResponse.json(ownMembership())),
		http.get("*/workspaces/:workspaceSlug", () => HttpResponse.json(workspaceListItem("acme"))),
		http.get("*/workspaces/:workspaceSlug/conversation", () => problem(404)),
		http.get(TEAM_PROJECT, () =>
			HttpResponse.json({
				id: TEAM,
				name: "Wayfinding",
				members: [{ displayName: "Ada Lovelace" }],
			} satisfies TeamProjectView),
		),
		http.get(VERSIONS, () => versionsOf(version(3), version(2), version(1))),
		http.get(REVIEWS, () => reviewsOf([review(2, "RUNNING"), FINISHED])),
	);
});

async function row(name: string) {
	const heading = await screen.findByRole("heading", { level: 3, name }, ROUTE_RENDER_WAIT);
	const item = heading.closest<HTMLElement>("[role=listitem]");
	if (item === null) {
		throw new Error(`${name} is in no row`);
	}
	return item;
}

/** Serves the reviews in two pages. The second one waits for `gate`. */
function mockReviewPages(
	firstPage: Wire<ReviewSummary>[],
	lastPage: Wire<ReviewSummary>[],
	gate: Promise<void>,
) {
	server.use(
		http.get(REVIEWS, async ({ request }) => {
			if (new URL(request.url).searchParams.get("cursor") === "next") {
				await gate;
				return reviewsOf(lastPage);
			}
			return reviewsOf(firstPage, "next");
		}),
	);
}

describe("the team's submitted versions", () => {
	it("opens a version that can still be read, and never one that has ended", async () => {
		server.use(
			http.get(VERSIONS, () =>
				versionsOf(version(2), version(1, { available: false, title: undefined })),
			),
		);
		renderRouteAtWithRouter(PAGE);

		const open = await row(named(2));
		expect(
			within(open)
				.getByRole("link", { name: named(2) })
				.getAttribute("href"),
		).toBe(`${PAGE}/versions/v-2`);
		const ended = await row(named(1, "Version"));
		within(ended).getByText("Evidence no longer available");
		expect(within(ended).queryByRole("link")).toBeNull();
	});

	it("shows where the review of each version stands, and opens a finished one", async () => {
		renderRouteAtWithRouter(PAGE);

		await within(await row(named(3))).findByText(NONE);
		const running = await row(named(2));
		within(running).getByText("Running");
		expect(within(running).queryByRole("link", { name: "Open the review" })).toBeNull();
		const finished = await row(named(1));
		within(finished).getByText("Completed");
		expect(
			within(finished).getByRole("link", { name: "Open the review" }).getAttribute("href"),
		).toBe(`/w/acme/team-projects/${TEAM}/reviews/${FINISHED.id}`);
	});

	it("claims no missing review before every page of the reviews is in, and finds one on the last page", async () => {
		const lastPage = deferred();
		mockReviewPages([review(2, "RUNNING"), FINISHED], [review(3, "FAILED")], lastPage.promise);
		renderRouteAtWithRouter(PAGE);

		const newest = await row(named(3));
		try {
			await within(await row(named(2))).findByText("Running");
			expect(within(newest).queryByText(NONE)).toBeNull();
		} finally {
			lastPage.resolve();
		}
		await within(newest).findByText("Failed");
		expect(screen.queryByText(NONE)).toBeNull();
	});

	it("reads the reviews again when it opens, so an older read of them claims nothing", async () => {
		const path = { workspaceSlug: "acme", teamProjectId: TEAM };
		const queryClient = testQueryClient({ staleTime: 30_000 });
		queryClient.setQueryData(listTeamReviewsInfiniteQueryKey({ path, query: { size: 100 } }), {
			pages: [{ content: [] }],
			pageParams: [{ path, query: {} }],
		});
		const answer = deferred();
		server.use(
			http.get(REVIEWS, async () => {
				await answer.promise;
				return reviewsOf([review(3, "QUEUED")]);
			}),
			http.get(VERSIONS, () => versionsOf(version(3))),
		);
		renderRouteAtWithRouter(PAGE, queryClient);

		const newest = await row(named(3));
		try {
			expect(within(newest).queryByText(NONE)).toBeNull();
		} finally {
			answer.resolve();
		}
		await within(newest).findByText("Waiting");
	});

	it("keeps the versions and their Withdraw when the reviews fail, and claims nothing until Retry", async () => {
		const user = userEvent.setup();
		server.use(http.get(REVIEWS, () => problem(500)));
		renderRouteAtWithRouter(PAGE);

		await screen.findByText("The reviews of these versions could not load", {}, ROUTE_RENDER_WAIT);
		expect(screen.queryByText(NONE)).toBeNull();
		screen.getByRole("button", { name: `Withdraw ${named(3)}` });

		server.use(http.get(REVIEWS, () => reviewsOf([FINISHED])));
		await user.click(screen.getByRole("button", { name: "Retry" }));
		await within(await row(named(3))).findByText(NONE);
	});

	it("claims no missing review while one review names no version", async () => {
		server.use(
			http.get(REVIEWS, () =>
				reviewsOf([review(2, "RUNNING", { reviewedVersion: null }), FINISHED]),
			),
		);
		renderRouteAtWithRouter(PAGE);

		await within(await row(named(1))).findByText("Completed", {}, ROUTE_RENDER_WAIT);
		await within(await row(named(2))).findByText(/could not check/u);
		expect(screen.queryByText(NONE)).toBeNull();
	});

	it("shows the newest review of a version, and opens its finished one", async () => {
		const again = review(1, "FAILED", {
			id: "9e000000-0000-4000-8000-000000000009",
			createdAt: "2026-12-01T12:00:00Z",
		});
		server.use(
			http.get(VERSIONS, () => versionsOf(version(1))),
			http.get(REVIEWS, () => reviewsOf([FINISHED, again])),
		);
		renderRouteAtWithRouter(PAGE);

		const only = await row(named(1));
		await within(only).findByText("Failed");
		expect(
			within(only).getByRole("link", { name: "Open the earlier review" }).getAttribute("href"),
		).toContain(FINISHED.id);
	});

	it("shows the not-found view when the versions answer 404", async () => {
		server.use(http.get(VERSIONS, () => problem(404)));
		renderRouteAtWithRouter(PAGE);

		await screen.findByRole("heading", { name: "We could not find this page" }, ROUTE_RENDER_WAIT);
	});
});

describe("the submitted versions of a page that stays open", () => {
	beforeEach(() => {
		vi.useFakeTimers({ shouldAdvanceTime: true });
	});
	afterEach(() => {
		vi.useRealTimers();
	});

	it("keeps each state and the request with its error while the reviews are read again", async () => {
		const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
		const reviews = serve("get", REVIEWS, () => reviewsOf([review(2, "RUNNING"), FINISHED]));
		server.use(http.post(REVIEWS, () => problem(500)));
		renderRouteAtWithRouter(PAGE);
		const request = await screen.findByRole(
			"button",
			{ name: `Request review of ${named(3)}` },
			ROUTE_RENDER_WAIT,
		);
		await user.click(request);
		const newest = await row(named(3));
		await within(newest).findByRole("alert");
		request.focus();

		const again = deferred();
		reviews.answer = async () => {
			await again.promise;
			return problem(500);
		};
		const before = reviews.requests.length;
		await vi.advanceTimersByTimeAsync(ACTIVE_REVIEW_POLL_MS);
		await waitFor(() => expect(reviews.requests.length).toBeGreaterThan(before));
		const expectKept = async () => {
			within(newest).getByText(NONE);
			within(newest).getByRole("alert");
			expect(document.activeElement).toBe(request);
			within(await row(named(2))).getByText("Running");
			within(await row(named(1))).getByText("Completed");
		};
		await expectKept();

		again.resolve();
		await screen.findByText(/Reviews are not updating/u);
		await expectKept();

		reviews.answer = () => reviewsOf([review(2, "COMPLETE"), FINISHED]);
		await vi.advanceTimersByTimeAsync(ACTIVE_REVIEW_POLL_MS);
		await waitFor(() => expect(screen.queryByText("Running")).toBeNull());
		expect(screen.queryByText(/Reviews are not updating/u)).toBeNull();
	});

	it("claims nothing of a new version until the reviews are read after it", async () => {
		const reviews = serve("get", REVIEWS, () => reviewsOf([review(2, "COMPLETE"), FINISHED]));
		const versions = serve("get", VERSIONS, () => versionsOf(version(3), version(2), version(1)));
		const { queryClient } = renderRouteAtWithRouter(PAGE);
		await within(await row(named(3))).findByText(NONE);

		const again = deferred();
		const before = reviews.requests.length;
		versions.answer = () => versionsOf(version(4), version(3), version(2), version(1));
		reviews.answer = async () => {
			await again.promise;
			return problem(500);
		};
		void queryClient.invalidateQueries({
			queryKey: listTeamVersionsInfiniteQueryKey({
				path: { workspaceSlug: "acme", teamProjectId: TEAM },
			}),
		});
		const newest = await row(named(4));
		// The page reads the reviews again at once, not at the next minute.
		await waitFor(() => expect(reviews.requests).toHaveLength(before + 1));
		const expectNoClaim = async () => {
			expect(within(newest).queryByText(NONE)).toBeNull();
			expect(screen.queryByRole("button", { name: /^Request review/u })).toBeNull();
			within(await row(named(3))).getByText(NONE);
		};
		await expectNoClaim();

		again.resolve();
		await within(newest).findByText(/could not check/u);
		await expectNoClaim();

		reviews.answer = () => reviewsOf([review(4, "QUEUED"), review(2, "COMPLETE"), FINISHED]);
		await vi.advanceTimersByTimeAsync(BACKGROUND_POLL_MS);
		await within(newest).findByText("Waiting");
	});

	it("does not offer a request again that the server accepted when the reviews then fail", async () => {
		const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
		const reviews = serve("get", REVIEWS, () => reviewsOf([review(3, "FAILED"), FINISHED]));
		server.use(http.post(REVIEWS, () => HttpResponse.json({ reviewId: review(3, "QUEUED").id })));
		renderRouteAtWithRouter(PAGE);
		const name = `Request review of ${named(3)}`;
		const request = await screen.findByRole("button", { name }, ROUTE_RENDER_WAIT);

		reviews.answer = () => problem(500);
		await user.click(request);
		await within(await row(named(3))).findByText(/could not check/u);
		expect(screen.queryByRole("button", { name })).toBeNull();
	});

	it.each([403, 404])("hides the versions for good when the reviews answer %i", async (status) => {
		const reviews = serve("get", REVIEWS, () => reviewsOf([FINISHED]));
		renderRouteAtWithRouter(PAGE);
		await within(await row(named(3))).findByText(NONE);

		reviews.answer = () => problem(status);
		await vi.advanceTimersByTimeAsync(BACKGROUND_POLL_MS);
		const name = "We could not find this page";
		await screen.findByRole("heading", { name });
		const refused = reviews.requests.length;
		await vi.advanceTimersByTimeAsync(2 * BACKGROUND_POLL_MS);
		screen.getByRole("heading", { name });
		expect(reviews.requests).toHaveLength(refused);
	});
});

async function withdraw(user: ReturnType<typeof userEvent.setup>, name: string) {
	await user.click(
		await screen.findByRole("button", { name: `Withdraw ${name}` }, ROUTE_RENDER_WAIT),
	);
	const dialog = await screen.findByRole("alertdialog", { name: `Withdraw ${name}?` });
	await user.click(within(dialog).getByRole("button", { name: "Withdraw version" }));
}

describe("withdrawing a version from the list", () => {
	it("withdraws a version whose review still runs, and shows it as ended at once", async () => {
		const user = userEvent.setup();
		const sent: string[] = [];
		server.use(
			http.delete(`${VERSIONS}/:versionId`, ({ params }) => {
				sent.push(String(params.versionId));
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAtWithRouter(PAGE);

		await withdraw(user, named(2));

		const ended = await row(named(2, "Version"));
		within(ended).getByText("Evidence no longer available");
		expect(within(ended).queryByText("Running")).toBeNull();
		expect(within(ended).queryByRole("button", { name: /Withdraw/u })).toBeNull();
		await waitFor(() =>
			expect(document.activeElement).toBe(within(ended).getByRole("heading", { level: 3 })),
		);
		expect(sent).toStrictEqual(["v-2"]);
	});

	it("names each of two first versions without a title by its time, and withdraws the one that was chosen", async () => {
		const user = userEvent.setup();
		const sent: string[] = [];
		const times = { board: "2026-12-04T09:00:00Z", poster: "2026-12-04T09:20:00Z" };
		server.use(
			http.get(VERSIONS, () =>
				versionsOf(untitled("v-poster", 502, times.poster), untitled("v-board", 501, times.board)),
			),
			http.get(REVIEWS, () => reviewsOf([])),
			http.delete(`${VERSIONS}/:versionId`, ({ params }) => {
				sent.push(String(params.versionId));
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAtWithRouter(PAGE);

		await withdraw(
			user,
			`Submitted work, version 1, submitted ${formatDateTime(new Date(times.board))}`,
		);

		await row(`Version 1, submitted ${formatDateTime(new Date(times.board))}`);
		await row(`Submitted work, version 1, submitted ${formatDateTime(new Date(times.poster))}`);
		expect(sent).toStrictEqual(["v-board"]);
	});

	it("says why on the row whose withdrawal was refused, and only there", async () => {
		const user = userEvent.setup();
		server.use(http.delete(`${VERSIONS}/:versionId`, () => problem(409)));
		renderRouteAtWithRouter(PAGE);

		await withdraw(user, named(3));

		await within(await row(named(3))).findByText(/was not withdrawn\. Try again\./u);
		expect(screen.getAllByText(/was not withdrawn/u)).toHaveLength(1);
	});

	it("shows the not-found view when the member lost the team", async () => {
		const user = userEvent.setup();
		server.use(
			http.delete(`${VERSIONS}/:versionId`, () => {
				server.use(http.get(VERSIONS, () => problem(404)));
				return problem(404);
			}),
		);
		renderRouteAtWithRouter(PAGE);

		await withdraw(user, named(3));

		await screen.findByRole("heading", { name: "We could not find this page" }, ROUTE_RENDER_WAIT);
	});
});

describe("requesting the review of the newest version", () => {
	const REQUEST = `Request review of ${named(3)}`;

	it("asks without a setup, and the version then shows its review", async () => {
		const user = userEvent.setup();
		const sent: unknown[] = [];
		server.use(
			http.post(REVIEWS, async ({ request }) => {
				sent.push(await request.json());
				server.use(http.get(REVIEWS, () => reviewsOf([review(3, "QUEUED"), FINISHED])));
				return HttpResponse.json({ reviewId: review(3, "QUEUED").id });
			}),
		);
		renderRouteAtWithRouter(PAGE);

		await user.click(await screen.findByRole("button", { name: REQUEST }, ROUTE_RENDER_WAIT));

		const newest = await row(named(3));
		await within(newest).findByText("Waiting");
		expect(screen.queryByRole("button", { name: /^Request review/u })).toBeNull();
		expect(sent).toStrictEqual([{ versionId: "v-3" }]);
		await waitFor(() =>
			expect(document.activeElement).toBe(within(newest).getByRole("heading", { level: 3 })),
		);
	});

	it("shows why the server refused, and the member can ask again", async () => {
		const user = userEvent.setup();
		const detail = "Your team has no review setup now. Ask a workspace admin to offer one.";
		server.use(
			http.post(REVIEWS, () =>
				HttpResponse.json(
					{ type: "about:blank", title: "Not Found", status: 404, detail },
					{ status: 404, headers: { "Content-Type": "application/problem+json" } },
				),
			),
		);
		renderRouteAtWithRouter(PAGE);

		await user.click(await screen.findByRole("button", { name: REQUEST }, ROUTE_RENDER_WAIT));

		await within(await row(named(3))).findByText(detail);
		screen.getByRole("button", { name: REQUEST });
	});
});
