import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, afterEach, assert, beforeEach, describe, expect, it, vi } from "vitest";
import { refText } from "@/domain/items/ladder";
import { isVisibleReference } from "@/domain/navigation/reference-visibility";
import { toast } from "@/lib/toast";
import { exampleReference } from "@/stories/integrations/test-data";

import type {
	ReviewAnswers,
	ReviewDetail,
	ReviewRequestOutcome,
	WorkAction,
} from "@/api/types.gen";
import { stackInSearch } from "@/components/patterns/details/drawer/detail-stack";
import { itemTrace } from "@/mocks/fixtures/review-items";
import { practiceCounts } from "@/mocks/fixtures/review-overview";
import {
	personalReview,
	reviewDetail,
	reviewDetailCompleted,
	workspacePractices,
} from "@/mocks/fixtures/review-records";
import { server } from "@/mocks/server";
import {
	agentCall,
	failedCall,
	workflowCall,
	threadCall,
	answeredCall,
	callJournal,
	reviewCalls,
} from "@/modules/evaluation/traces/review-call-fixtures";
import { reviewHandlers } from "@/routes/_authenticated/w/$workspaceSlug/admin/practices/reviews/-reviews-server";
import { ACTIVE_POLL_MS } from "@/runtime/tanstack-query/query-defaults";
import { apiPathOf } from "@/test/api-path";
import { deferred, pending } from "@/test/async";
import { cachedReadKey } from "@/test/cached-read-key";
import { ObserverStub } from "@/test/observers";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

beforeAll(async () => {
	await loadRouteCode(
		"/w/acme/admin/practices/reviews",
		"/w/acme/admin/practices/reviews/overview",
	);
	// The list of calls loads this when a reader opens a call, outside the route chunks.
	await import("@/modules/evaluation/traces/ReviewCallDetail");
}, ROUTE_RENDER_WAIT.timeout);

const REVIEWS = "/w/acme/admin/practices/reviews";
const OVERVIEW = `${REVIEWS}/overview`;

const requested: URL[] = [];
const record = ({ request }: { request: Request }) => {
	requested.push(new URL(request.url));
};

/** Every request to one endpoint so far, oldest first. */
function requestsTo(pathname: string): URL[] {
	return requested.filter((url) => apiPathOf(url) === `/workspaces/acme${pathname}`);
}

/** A repeatable param's values, whether the client repeated it or joined it with commas. */
function values(url: URL | undefined, name: string): string[] {
	return (url?.searchParams.getAll(name) ?? []).flatMap((value) => value.split(","));
}

/** The overview's own range: the read for the period before it names where it ends, this one does not. */
function currentOverview(): URL | undefined {
	return requestsTo("/practices/reviews/overview").find((url) => !url.searchParams.has("to"));
}

function instant(url: URL | undefined, name: string): number | undefined {
	const value = url?.searchParams.get(name);
	return value == null ? undefined : new Date(value).getTime();
}

beforeEach(() => {
	// jsdom needs an IntersectionObserver stub for paged lists.
	vi.stubGlobal("IntersectionObserver", ObserverStub);
	requested.length = 0;
	server.events.on("request:start", record);
	server.use(...reviewHandlers());
});

afterEach(() => {
	server.events.removeListener("request:start", record);
});

interface Located {
	state: { location: { search: { detail?: unknown } } };
}
const front = (router: Located) => stackInSearch(router.state.location.search.detail);
/** Waits for `level` to stand alone in the address. */
const opens = async (router: Located, level: string) =>
	waitFor(() => expect(front(router)).toStrictEqual([level]), ROUTE_RENDER_WAIT);

/** The practices of the workspace, with Thin controllers archived. */
const withThinControllersArchived = workspacePractices.map((practice) =>
	practice.key === "thin-controllers" ? { ...practice, state: "ARCHIVED" as const } : practice,
);
const archiveThinControllers = () =>
	server.use(
		http.get("*/workspaces/:workspaceSlug/learning/entries", () =>
			HttpResponse.json(withThinControllersArchived),
		),
	);

describe("the overview", () => {
	/**
	 * The overview asks for its range from a UTC midnight, since the server counts whole UTC days, and
	 * sets its totals against the period of the same length before.
	 */
	it("counts its range from a UTC midnight, and a practice links to Learning", async () => {
		const [practice] = practiceCounts;
		assert(practice);
		renderRouteAtWithRouter(`${OVERVIEW}?range=7d`);
		await screen.findByRole("heading", { name: "What the reviews did" }, ROUTE_RENDER_WAIT);
		await waitFor(() => {
			expect(requestsTo("/practices/reviews/overview")).toHaveLength(2);
			expect(requestsTo("/practices/reviews/timing")).toHaveLength(1);
		});
		const from = instant(currentOverview(), "from");
		assert(from !== undefined);
		expect(new Date(from).toISOString()).toMatch(/T00:00:00\.000Z$/u);
		const previous = requestsTo("/practices/reviews/overview").find((url) =>
			url.searchParams.has("to"),
		);
		expect(instant(previous, "to")).toBe(from);
		const previousFrom = instant(previous, "from");
		assert(previousFrom !== undefined);
		// Seven UTC days before.
		expect((from - previousFrom) / 3_600_000 / 24).toBe(7);
		const timing = requestsTo("/practices/reviews/timing").at(0);
		expect(instant(timing, "from")).toBe(from);
		expect(timing?.searchParams.has("to")).toBe(false);

		const row = await screen.findByRole(
			"link",
			{ name: `Open practice ${practice.practiceName}` },
			ROUTE_RENDER_WAIT,
		);
		await screen.findByRole("heading", { name: "Queue" }, ROUTE_RENDER_WAIT);
		// Approve first has ended, so the overview owes no decision and asks for none.
		expect(screen.queryByRole("heading", { name: "Needs your attention" })).toBeNull();
		expect(
			requestsTo("/practices/reviews/feedback").filter((url) =>
				values(url, "state").includes("AWAITING_APPROVAL"),
			),
		).toHaveLength(0);
		// Learning holds the practice, so the row leaves the overview.
		expect(row.getAttribute("href")).toBe(`/w/acme/learning/resources/${practice.practiceSlug}`);
	});

	/** The address holds what the reader asked of the table, so a reload or Back keeps it. */
	it("keeps the Practices table's sort and archived practices in the address, without the defaults", async () => {
		archiveThinControllers();
		const archived = { name: "Open practice Thin controllers" };
		const { router } = renderRouteAtWithRouter(
			`${OVERVIEW}?practicesSort=BUSIEST&showArchived=true`,
		);
		await screen.findByRole("table", { name: "Practices, busiest first" }, ROUTE_RENDER_WAIT);
		await screen.findByRole("link", archived, ROUTE_RENDER_WAIT);

		await userEvent.click(screen.getByRole("switch", { name: /^Show archived practices/u }));
		await waitFor(() => expect(router.state.location.search).not.toHaveProperty("showArchived"));
		await waitFor(() => expect(screen.queryByRole("link", archived)).toBeNull());
		await userEvent.click(screen.getByRole("switch", { name: /^Show archived practices/u }));
		await waitFor(() => expect(router.state.location.search).toHaveProperty("showArchived", true));

		await userEvent.click(screen.getByRole("combobox", { name: "Sort" }));
		await userEvent.click(await screen.findByRole("option", { name: "Needs attention first" }));
		await waitFor(() => expect(router.state.location.search).not.toHaveProperty("practicesSort"));
		await screen.findByRole("table", { name: "Practices by priority" });
		await userEvent.click(screen.getByRole("combobox", { name: "Sort" }));
		await userEvent.click(await screen.findByRole("option", { name: "Busiest first" }));
		await waitFor(() =>
			expect(router.state.location.search).toHaveProperty("practicesSort", "BUSIEST"),
		);
	});
});

const unavailable = (detail: string) => HttpResponse.json({ status: 503, detail }, { status: 503 });

const requestButton = () => screen.getByRole("button", { name: "Request another review" });

describe("another review of the work from a review's sheet", () => {
	const OWN_ID = "7a3c5d2e-1b4f-4e6a-8c9d-0e1f2a3b4c5d";
	const SIBLING_ID = "8b4d6e3f-2c5a-4f7b-9d0e-1f2a3b4c5d6e";
	const base = reviewDetail();

	function reviewAs(id: string, status: ReviewDetail["status"]): ReviewDetail {
		const active = status === "QUEUED" || status === "RUNNING";
		return {
			...base,
			id,
			status,
			completedAt: active ? null : base.createdAt,
			activeJobCount: active ? 1 : 0,
		};
	}

	/** Serves the sheet's review and the reviews of its work that are still queued or running. */
	function serveSheet(review: () => ReviewDetail, active: () => ReviewDetail[]) {
		server.use(
			http.get(`*/workspaces/:workspaceSlug/practices/reviews/${OWN_ID}`, () =>
				HttpResponse.json(review()),
			),
			http.get("*/workspaces/:workspaceSlug/practices/reviews", ({ request }) => {
				if (new URL(request.url).searchParams.get("itemId") !== base.item.id) {
					return;
				}
				const content = active().slice(0, 1);
				return HttpResponse.json({
					content,
					page: 0,
					size: 1,
					totalElements: active().length,
					totalPages: active().length,
				});
			}),
		);
	}

	/** Every read of whether a review of the sheet's work is queued or running. */
	const activeReads = () =>
		requestsTo("/practices/reviews").filter(
			(url) =>
				url.searchParams.get("itemId") === base.item.id &&
				values(url, "status").includes("RUNNING"),
		);

	it("stays blocked while any review of the work runs, then asks once at one press", async () => {
		vi.useFakeTimers({ toFake: ["setInterval", "clearInterval"] });
		try {
			let review = reviewAs(OWN_ID, "RUNNING");
			const sibling = reviewAs(SIBLING_ID, "QUEUED");
			let active = [review, sibling];
			serveSheet(
				() => review,
				() => active,
			);
			// The answer is held, since only the ask is under test.
			server.use(
				http.post("*/workspaces/:workspaceSlug/practices/review-requests", async () => pending()),
			);
			const { queryClient } = renderRouteAtWithRouter(`${REVIEWS}?detail=review:${OWN_ID}`);
			await screen.findByRole("button", { name: "Cancel review" }, ROUTE_RENDER_WAIT);
			await vi.waitFor(() => expect(activeReads().length).toBeGreaterThan(0));

			review = reviewAs(OWN_ID, "COMPLETE");
			active = [sibling];
			const reads = activeReads().length;
			await vi.advanceTimersByTimeAsync(ACTIVE_POLL_MS);
			await screen.findByRole("button", { name: "Request another review" }, ROUTE_RENDER_WAIT);
			await vi.advanceTimersByTimeAsync(2 * ACTIVE_POLL_MS);
			// The work was asked about again, and the queued review still blocks another.
			expect(requestButton().getAttribute("aria-disabled")).toBe("true");
			expect(activeReads().length).toBeGreaterThan(reads);
			await userEvent.click(requestButton());
			expect(requestsTo("/practices/review-requests")).toHaveLength(0);

			active = [];
			await vi.advanceTimersByTimeAsync(ACTIVE_POLL_MS);
			await vi.waitFor(() => expect(requestButton().getAttribute("aria-disabled")).toBeNull());
			await vi.waitFor(() => expect(queryClient.isFetching()).toBe(0));
			// Nothing is active any more, so the read of it is not repeated.
			const settled = activeReads().length;
			await vi.advanceTimersByTimeAsync(2 * ACTIVE_POLL_MS);
			expect(activeReads()).toHaveLength(settled);

			await userEvent.click(requestButton());
			await vi.waitFor(() => expect(requestsTo("/practices/review-requests")).toHaveLength(1));
		} finally {
			vi.useRealTimers();
		}
	});
});

function pageOf(content: readonly unknown[]) {
	return {
		content,
		page: 0,
		size: 25,
		totalElements: content.length,
		totalPages: 1,
	};
}

/** Serves each review by id, and no review of the work queued or running. */
function serveReviews(byId: Record<string, () => Response>, list?: readonly ReviewDetail[]) {
	server.use(
		...Object.entries(byId).flatMap(([id, reply]) => [
			http.get(`*/workspaces/:workspaceSlug/practices/reviews/${id}`, () => reply()),
		]),
		http.get("*/workspaces/:workspaceSlug/practices/reviews", ({ request }) => {
			if (!new URL(request.url).searchParams.has("itemId")) {
				return list === undefined ? undefined : HttpResponse.json(pageOf(list));
			}
			return HttpResponse.json(pageOf([]));
		}),
	);
}

async function askFrom(level: HTMLElement, label: string) {
	const button = await within(level).findByRole("button", { name: label }, ROUTE_RENDER_WAIT);
	await userEvent.click(button);
}

/** The menu of the first row of Reviews that names the work. */
async function rowMenuOf(work: string) {
	const [menu] = await screen.findAllByRole(
		"button",
		{ name: (name) => name.startsWith(`Actions for review of ${work}`) },
		ROUTE_RENDER_WAIT,
	);
	assert(menu !== undefined);
	return menu;
}

const requestItem = async () => screen.findByRole("menuitem", { name: /^Request(?:ing)? review/u });

async function askFromRow(work: string) {
	await userEvent.click(await rowMenuOf(work));
	await userEvent.click(await requestItem());
}

/** Every read of one review, in any workspace. */
const readsOf = (reviewId: string) =>
	requested.filter((url) => url.pathname.endsWith(`/practices/reviews/${reviewId}`));

const listReads = () =>
	requestsTo("/practices/reviews").filter((url) => url.searchParams.get("size") !== "1");

it("shows the answer of this practice test only while the trial read allows it", async () => {
	const { id } = reviewDetailCompleted;
	const path = { workspaceSlug: "acme", testId: id };
	const trial = {
		id,
		status: "COMPLETED",
		createdAt: reviewDetailCompleted.createdAt,
		outcomeRemoved: false,
		outcome: {
			outcome: "NOT_MET",
			summary: "The timeout has no unit.",
			explanation: "The change adds a timeout.",
			problems: [
				{ summary: "Missing unit", explanation: "Use seconds.", severity: "MINOR", citations: [] },
			],
			citations: [],
		},
	};
	server.use(
		http.get(`*/workspaces/acme/practices/reviews/${id}`, () =>
			HttpResponse.json({
				...reviewDetailCompleted,
				origin: "TRIAL",
				practices: reviewDetailCompleted.practices.slice(0, 1),
			}),
		),
		http.get(`*/workspaces/acme/calibration/tests/${id}`, () => HttpResponse.json(trial)),
	);
	const { queryClient } = renderRouteAtWithRouter(`${REVIEWS}?detail=review:${id}`);
	await screen.findByText("This was a test of a practice.", {}, ROUTE_RENDER_WAIT);
	await screen.findByText("The timeout has no unit.");
	screen.getByText("Not met · 1 problem");
	expect(screen.queryByText("No check")).toBeNull();
	server.use(
		http.get(`*/workspaces/acme/calibration/tests/${id}`, () =>
			HttpResponse.json({ status: 404, detail: "Private trial" }, { status: 404 }),
		),
	);
	await act(async () => {
		await queryClient.invalidateQueries({ queryKey: cachedReadKey("getWorkflowTest", path) });
	});
	await waitFor(() => expect(screen.queryByText("The timeout has no unit.")).toBeNull());
	screen.getByText("This was a test of a practice.");
	expect(screen.queryByText("Not met · 1 problem")).toBeNull();
	expect(screen.queryByText(/Private trial/u)).toBeNull();
	expect(requestsTo(`/calibration/tests/${id}`)).toHaveLength(2);
});

it("shows the answers of a personal review to an admin, and none once the work is closed to them", async () => {
	const { id } = reviewDetailCompleted;
	const path = { workspaceSlug: "acme", reviewId: id };
	const question = "Does the change say why?";
	const answers = {
		criteria: [
			{
				key: "reason",
				question,
				subjectType: "pull_request",
				form: "RUBRIC",
				options: [],
				complete: true,
				checks: [],
				notChecked: [],
			},
		],
		findings: [],
	} satisfies ReviewAnswers;
	server.use(
		http.get(`*/workspaces/acme/practices/reviews/${id}`, () =>
			HttpResponse.json(personalReview(reviewDetailCompleted)),
		),
		http.get(`*/workspaces/acme/practices/reviews/${id}/answers`, () => HttpResponse.json(answers)),
	);
	const { queryClient } = renderRouteAtWithRouter(`${REVIEWS}?detail=review:${id}`);
	await screen.findByText(question, {}, ROUTE_RENDER_WAIT);

	server.use(
		http.get(`*/workspaces/acme/practices/reviews/${id}/answers`, () =>
			HttpResponse.json({ status: 404 }, { status: 404 }),
		),
	);
	await act(async () => {
		await queryClient.invalidateQueries({ queryKey: cachedReadKey("getReviewAnswers", path) });
	});
	await screen.findByText("Only people who can open this work can read the answers.");
	expect(screen.queryByText(question)).toBeNull();
});

async function openCall(detail: typeof agentCall) {
	const reviewId = reviewDetailCompleted.id;
	const base = `*/workspaces/acme/evaluation/traces/reviews/${reviewId}/calls`;
	const call = { ...detail, id: "inspection", parentId: null, label: "Inspect the work" };
	server.use(
		http.get(base, () => HttpResponse.json(callJournal(reviewId, [call]))),
		http.get(`${base}/${call.id}`, () => HttpResponse.json(call)),
	);
	renderRouteAtWithRouter(`${REVIEWS}?detail=review:${reviewId}`);
	await userEvent.click(
		await screen.findByRole(
			"button",
			{ name: "Call details for Inspect the work" },
			ROUTE_RENDER_WAIT,
		),
	);
}

describe("the calls of a review", () => {
	it("distinguishes a refused answer from the answer and its quoted work", async () => {
		await openCall(agentCall);
		await screen.findByText("What happens after a timeout?", {}, ROUTE_RENDER_WAIT);
		screen.getByText(/The answer has no quote./u);
		screen.getByText("It waits.");
		screen.getByText(/The next attempt waits/u);
		expect(screen.queryByText("return retryAfter;")).not.toBeNull();
	});

	it("shows a failed call’s location without inventing an answer", async () => {
		await openCall(failedCall);
		await screen.findByText(/The queue did not respond.*workflow.ts:18:4/u, {}, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("Answer")).toBeNull();
	});

	it("lists unread files separately from failed agents and uncaptured work", async () => {
		await openCall(workflowCall);
		await userEvent.click(await screen.findByText("Read 38 of 40 files", {}, ROUTE_RENDER_WAIT));
		await screen.findByText("src/queue.ts");
		screen.getByText("src/clock.ts");
		screen.getByText("1 of 25 agents failed");
		expect(screen.queryByText("12 pictures were not captured")).not.toBeNull();
	});

	it("keeps each person's answer and the quoted message when opening the raw record", async () => {
		await openCall(threadCall);
		await screen.findByText("The decision is clear.", {}, ROUTE_RENDER_WAIT);
		screen.getByText("The reply confirms the decision.");
		screen.getByText("We will retry once.");
		expect(screen.queryByText(/"person":/u)).toBeNull();
		await userEvent.click(screen.getByText("Raw JSON"));
		const raw = await screen.findByText(/"person":/u);
		expect(raw.textContent).toContain("bee-5");
	});

	it("hides the internal step address when the linked answer has expired", async () => {
		const run = "9449e7ad-c954-4f34-8397-0ec7575a92bd";
		const detailId = "a".repeat(64);
		server.use(
			http.get(`*/workspaces/acme/runs/${run}/steps/${detailId}`, () =>
				HttpResponse.json({ state: "expired" }),
			),
		);
		await openCall({ ...answeredCall, answer: { run, detailId } });
		await screen.findByText("Step details", {}, ROUTE_RENDER_WAIT);
		screen.getByText("These details are unavailable.");
		expect(screen.queryByText(new RegExp(detailId, "u"))).toBeNull();
	});
	it("reads the nested journal and opens call details only while they are available", async () => {
		const reviewId = reviewDetailCompleted.id;
		const path = { workspaceSlug: "acme", reviewId, callId: answeredCall.id };

		const detailPath = `*/workspaces/acme/evaluation/traces/reviews/${reviewId}/calls/${path.callId}`;
		server.use(
			http.get(`*/workspaces/acme/evaluation/traces/reviews/${reviewId}/calls`, () =>
				HttpResponse.json(callJournal(reviewId, reviewCalls)),
			),
			http.get(detailPath, () => HttpResponse.json(answeredCall)),
		);
		const { queryClient } = renderRouteAtWithRouter(`${REVIEWS}?detail=review:${reviewId}`);
		const calls = await screen.findByRole(
			"list",
			{ name: "Calls inside Check the change" },
			ROUTE_RENDER_WAIT,
		);
		const rows = within(calls).getAllByRole("listitem");
		expect(rows).toHaveLength(2);
		expect(rows[0]?.textContent).toMatch(/^Check issue link.*Done/u);
		expect(rows[1]?.textContent).toMatch(/^Check verification.*Done/u);
		await userEvent
			.setup()
			.click(within(calls).getByRole("button", { name: "Call details for Check issue link" }));
		await screen.findByText(/The change links issue 42/u, undefined, ROUTE_RENDER_WAIT);
		server.use(
			http.get(detailPath, () =>
				HttpResponse.json({ ...answeredCall, contentState: "DELETED", answer: null }),
			),
		);
		await act(async () => {
			await queryClient.invalidateQueries({
				queryKey: cachedReadKey("getEvaluationTraceCall", path),
			});
		});
		await screen.findByText("The details of this call are no longer available.");
		expect(screen.queryByText(/The change links issue 42/u)).toBeNull();
	});
});

/**
 * An accepted ask names the review it created. The reader reaches that review from a note that
 * outlives the toast, and only when they follow it: the record they asked from stays as it was, and
 * the new review's own read says how far it got.
 */
describe("the way to a review an accepted ask created", () => {
	const REQUESTS = "*/workspaces/:workspaceSlug/practices/review-requests";
	const OLD_ID = "5d1e2f3a-4b5c-4d6e-8f70-819a2b3c4d5e";
	const NEW_ID = "0f2b7c1e-9a3d-4c5b-8e1f-2d6a7b8c9d01";
	const OLD_SHEET = `${REVIEWS}?detail=review:${OLD_ID}`;
	const base = reviewDetail();
	const { reference } = base.item;
	assert(isVisibleReference(reference));
	const { title } = reference;
	assert(title !== undefined);
	const sheetName = (name: string) => name.includes(title);
	const accepted = {
		status: "SUBMITTED",
		reviewId: NEW_ID,
	} satisfies ReviewRequestOutcome;

	function reviewAs(id: string, status: ReviewDetail["status"]): ReviewDetail {
		const active = status === "QUEUED" || status === "RUNNING";
		return {
			...base,
			id,
			status,
			completedAt: active ? null : base.createdAt,
			activeJobCount: active ? 1 : 0,
		};
	}

	/** Answers each ask in turn with the next reply; returns the bodies asked with. */
	function answerAsks(...replies: (() => Response | Promise<Response>)[]): unknown[] {
		const bodies: unknown[] = [];
		server.use(
			http.post(REQUESTS, async ({ request }) => {
				bodies.push(await request.json());
				const reply = replies[bodies.length - 1];
				assert(reply, "an ask nobody expected");
				return reply();
			}),
		);
		return bodies;
	}

	/** The one sheet of the work in front once it reads `text`, past any level still leaving. */
	const sheetReading = async (text: string) =>
		waitFor(() => {
			const [only, ...leaving] = screen.getAllByRole("dialog", { name: sheetName });
			expect(leaving).toHaveLength(0);
			assert(only);
			within(only).getAllByText(text);
			return only;
		}, ROUTE_RENDER_WAIT);

	it("asks from a row of the filtered table on one key press, and says why an ask over the budget started nothing", async () => {
		const budgetSpent =
			"This workspace’s monthly AI budget does not allow another review now. A workspace admin can see why, and how to resume, under AI models → Usage and budget.";
		const answer = deferred();
		// Read again after the ask, the filtered list still holds only the old review.
		serveReviews({ [NEW_ID]: () => HttpResponse.json(reviewAs(NEW_ID, "COMPLETE")) }, [
			reviewAs(OLD_ID, "PARTIAL"),
		]);
		const bodies = answerAsks(
			() =>
				HttpResponse.json(
					{ status: 429, title: "Too Many Requests", detail: budgetSpent },
					{ status: 429 },
				),
			async () => {
				await answer.promise;
				return HttpResponse.json(accepted);
			},
		);
		const { router } = renderRouteAtWithRouter(`${REVIEWS}?status=["PARTIAL"]`);
		const work = refText(base.item.reference, "short");
		await askFromRow(work);
		await screen.findByText(budgetSpent, undefined, ROUTE_RENDER_WAIT);
		screen.getByText("We could not request the review");
		expect(screen.queryByRole("note")).toBeNull();

		// The refused ask is over, so the action asks again. From the keyboard it is the second of the menu.
		const menu = await rowMenuOf(work);
		await userEvent.click(menu);
		await waitFor(async () => {
			const item = await requestItem();
			expect(item.getAttribute("aria-disabled")).toBeNull();
		});
		await userEvent.keyboard("{Escape}");
		const before = listReads().length;
		menu.focus();
		await userEvent.keyboard("{Enter}{ArrowDown}{Enter}");
		await waitFor(() => expect(bodies).toHaveLength(2), ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("alertdialog")).toBeNull();
		// While the answer is out, the menu that asked keeps the focus, and its action says it is asking.
		expect(document.activeElement).toBe(menu);
		await userEvent.keyboard("{Enter}{ArrowDown}");
		const asking = await requestItem();
		expect(asking.textContent).toContain("Requesting review…");
		expect(asking.getAttribute("aria-disabled")).toBe("true");
		// A second press while it waits asks nothing.
		await userEvent.keyboard("{Enter}{Escape}");

		answer.resolve();
		const note = await screen.findByRole("note", undefined, ROUTE_RENDER_WAIT);
		expect(bodies).toStrictEqual([{ itemId: base.item.id }, { itemId: base.item.id }]);
		await waitFor(() => expect(listReads().length).toBeGreaterThan(before), ROUTE_RENDER_WAIT);
		expect(router.state.location.search).not.toHaveProperty("detail");

		// The list does not show the new review, and it has already finished.
		await userEvent.click(within(note).getByRole("link", { name: "View requested review" }));
		await waitFor(
			() => expect(router.history.location.pathname).toBe(`/w/acme/reviews/${NEW_ID}`),
			ROUTE_RENDER_WAIT,
		);
		expect(new URLSearchParams(router.history.location.search).get("view")).toBe("workspace");
		await screen.findAllByText("Complete", undefined, ROUTE_RENDER_WAIT);
		await act(async () => router.history.back());
		await waitFor(() => expect(router.history.location.pathname).toBe(REVIEWS));
		expect(new URLSearchParams(router.state.location.searchStr).getAll("status")).toStrictEqual([
			"PARTIAL",
		]);
		expect(bodies).toHaveLength(2);
	});

	it("keeps the Partial review open as it was, opens the new one only from the note, and drops the note at a later ask", async () => {
		const refusing = deferred();
		serveReviews({
			[OLD_ID]: () => HttpResponse.json(reviewAs(OLD_ID, "PARTIAL")),
			[NEW_ID]: () => HttpResponse.json(reviewAs(NEW_ID, "RUNNING")),
		});
		server.use(
			http.get("*/workspaces/:workspaceSlug/runs/:run/events", () =>
				HttpResponse.json({ content: [] }),
			),
		);
		const bodies = answerAsks(
			() => HttpResponse.json(accepted),
			() => HttpResponse.json(accepted),
			async () => {
				await refusing.promise;
				return HttpResponse.json({
					status: "REFUSED",
					reason: "REQUEST_COOLDOWN_ACTIVE",
				} satisfies ReviewRequestOutcome);
			},
			() => unavailable("Requests are temporarily unavailable"),
		);
		const { router, queryClient } = renderRouteAtWithRouter(OLD_SHEET);
		const sheet = await screen.findByRole("dialog", { name: sheetName }, ROUTE_RENDER_WAIT);
		await askFrom(sheet, "Request another review");
		const note = await within(sheet).findByRole("note", undefined, ROUTE_RENDER_WAIT);
		expect(bodies).toStrictEqual([{ itemId: base.item.id }]);
		// Nothing opened for the reader: the record they asked from is in front, still Partial.
		expect(front(router)).toStrictEqual([`review:${OLD_ID}`]);
		expect(within(sheet).getAllByText("Partial").length).toBeGreaterThan(0);
		expect(within(sheet).queryByText("Running")).toBeNull();
		expect(readsOf(NEW_ID)).toHaveLength(0);

		// The toast goes; the way to the new review stays.
		await waitFor(
			() => expect(screen.getAllByText("Review requested")).toHaveLength(2),
			ROUTE_RENDER_WAIT,
		);
		act(() => {
			toast.dismiss();
		});
		await waitFor(
			() => expect(screen.getAllByText("Review requested")).toHaveLength(1),
			ROUTE_RENDER_WAIT,
		);
		await userEvent.click(within(note).getByRole("link", { name: "View requested review" }));

		// In the old review's place, read by its own id; nothing is asked for again.
		await waitFor(
			() => expect(router.history.location.pathname).toBe(`/w/acme/reviews/${NEW_ID}`),
			ROUTE_RENDER_WAIT,
		);
		expect(new URLSearchParams(router.history.location.search).get("view")).toBe("workspace");
		// A review with workflow runs opens as the live page of the review.
		await screen.findByRole("region", { name: "Summary" }, ROUTE_RENDER_WAIT);
		expect(readsOf(NEW_ID).length).toBeGreaterThan(0);
		expect(bodies).toHaveLength(1);
		expect(
			queryClient
				.getQueriesData<ReviewDetail>({
					queryKey: cachedReadKey("getReview", { workspaceSlug: "acme", reviewId: OLD_ID }),
				})
				.map(([, review]) => review?.status),
		).toStrictEqual(["PARTIAL"]);

		// Back returns to the record asked from, as it was.
		await act(async () => router.history.back());
		await opens(router, `review:${OLD_ID}`);
		const back = await sheetReading("Partial");
		expect(within(back).queryByText("Running")).toBeNull();

		const region = within(back).getByRole("status");
		expect(region.textContent).toBe("");
		await askFrom(back, "Request another review");
		await within(back).findByRole("note", undefined, ROUTE_RENDER_WAIT);
		// While the next ask waits for its answer, the last one's acceptance is not its answer.
		await askFrom(back, "Request another review");
		await waitFor(() => expect(bodies).toHaveLength(3), ROUTE_RENDER_WAIT);
		expect(within(back).queryByRole("note")).toBeNull();
		refusing.resolve();
		await within(region).findByText("No review was started", undefined, ROUTE_RENDER_WAIT);
		within(region).getByText("A review was requested recently, so another request waits.");
		expect(within(back).queryByRole("note")).toBeNull();

		await askFrom(back, "Request another review");
		await waitFor(() => expect(bodies).toHaveLength(4), ROUTE_RENDER_WAIT);
		await screen.findByText("We could not request the review", undefined, ROUTE_RENDER_WAIT);
		expect(within(back).queryByRole("note")).toBeNull();
		expect(region.textContent).toBe("");
	});

	it("keeps the way to the new review while the work's sheet and the first read of that review fail", async () => {
		// A queued review has no workflow run yet.
		serveReviews({
			[NEW_ID]: () => HttpResponse.json({ ...reviewAs(NEW_ID, "QUEUED"), runs: [] }),
		});
		const trace = `*/workspaces/:workspaceSlug/evaluation/traces/items/${base.item.id}`;
		server.use(
			http.get(
				`*/workspaces/:workspaceSlug/practices/reviews/${NEW_ID}`,
				() => unavailable("Review temporarily unavailable"),
				{ once: true },
			),
			http.get(trace, () => HttpResponse.json({ ...itemTrace, item: base.item, reviews: [] }), {
				once: true,
			}),
			// The ask invalidates the work's trace; that read fails.
			http.get(trace, () => unavailable("Trace temporarily unavailable")),
		);
		const bodies = answerAsks(() => HttpResponse.json(accepted));
		const { router } = renderRouteAtWithRouter(`${REVIEWS}?detail=item:${base.item.id}`);
		const sheet = await screen.findByRole("main", {}, ROUTE_RENDER_WAIT);
		await askFrom(sheet, "Request review");

		await screen.findByText("We could not load this work", undefined, ROUTE_RENDER_WAIT);
		expect(router.state.location.pathname).toBe(`/w/acme/work/items/${base.item.id}`);
		await userEvent.click(
			within(screen.getByRole("note")).getByRole("link", { name: "View requested review" }),
		);
		await waitFor(
			() => expect(router.history.location.pathname).toBe(`/w/acme/reviews/${NEW_ID}`),
			ROUTE_RENDER_WAIT,
		);
		expect(new URLSearchParams(router.history.location.search).get("view")).toBe("workspace");
		// The failed read is tried again; the review is not asked for again.
		await screen.findAllByText("Queued", undefined, ROUTE_RENDER_WAIT);
		expect(readsOf(NEW_ID).length).toBeGreaterThan(1);
		expect(bodies).toHaveLength(1);
	});

	/** The page of the work with this answer about what the reader can ask for, and its list of reviews read. */
	async function workWith(actions?: WorkAction[]) {
		serveReviews({});
		server.use(
			http.get(`*/workspaces/:workspaceSlug/work/items/${base.item.id}`, () =>
				HttpResponse.json({
					item: base.item,
					asOf: base.createdAt,
					history: [],
					relations: [],
					actions,
				}),
			),
		);
		renderRouteAtWithRouter(`${REVIEWS}?detail=item:${base.item.id}`);
		const sheet = await screen.findByRole("main", {}, ROUTE_RENDER_WAIT);
		await within(sheet).findByText("Work ID", undefined, ROUTE_RENDER_WAIT);
		return sheet;
	}

	it("offers no review of work whose answer does not say what the reader can ask for", async () => {
		const sheet = await workWith();
		expect(within(sheet).queryByRole("button", { name: /^Request review/u })).toBeNull();
	});

	it("says in the server's sentence why the reader cannot request a review of the work", async () => {
		const reason = "You asked for a review of this work a moment ago. Try again later.";
		const bodies = answerAsks();
		const sheet = await workWith([{ kind: "REQUEST_REVIEW", allowed: false, reason }]);
		const button = await within(sheet).findByRole(
			"button",
			{ name: "Request review" },
			ROUTE_RENDER_WAIT,
		);
		expect(button.getAttribute("aria-disabled")).toBe("true");
		await userEvent.hover(button);
		await screen.findByText(reason, undefined, ROUTE_RENDER_WAIT);
		await userEvent.click(button);
		expect(bodies).toHaveLength(0);
	});

	it("keeps the latest accepted request when an earlier row request is refused later", async () => {
		const answer = deferred();
		const first = reviewAs(OLD_ID, "COMPLETE");
		const second = {
			...first,
			id: "6f2b6c1e-8a4d-4f0b-9c7e-2d5a1b0c9e84",
			item: {
				...first.item,
				id: "98765",
				reference: exampleReference({
					provider: "GITHUB",
					kind: first.item.kind,
					id: "98765",
					nativeLabel: "#200",
					title: "Another piece of work",
				}),
			},
		};
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/reviews", () =>
				HttpResponse.json(pageOf([first, second])),
			),
		);
		const bodies = answerAsks(
			async () => {
				await answer.promise;
				return HttpResponse.json({
					status: "REFUSED",
					reason: "REQUEST_COOLDOWN_ACTIVE",
				} satisfies ReviewRequestOutcome);
			},
			() => HttpResponse.json(accepted),
		);
		const { queryClient } = renderRouteAtWithRouter(REVIEWS);
		for (const [index, review] of [first, second].entries()) {
			await askFromRow(refText(review.item.reference, "short"));
			await waitFor(() => expect(bodies).toHaveLength(index + 1));
		}
		await screen.findByRole("note", undefined, ROUTE_RENDER_WAIT);
		answer.resolve();
		await waitFor(() => expect(queryClient.isMutating()).toBe(0), ROUTE_RENDER_WAIT);
		await act(async () => {
			await Promise.resolve();
		});

		const note = screen.getByRole("note");
		within(note).getByRole("link", { name: "View requested review" });
		expect(within(screen.getByRole("main")).queryByRole("alert")).toBeNull();
		await screen.findByText("Review request declined", undefined, ROUTE_RENDER_WAIT);
		await screen.findByText(
			"A review was requested recently, so another request waits.",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		expect(bodies).toStrictEqual([{ itemId: first.item.id }, { itemId: second.item.id }]);
	});

	/** The one sheet in front, found anew: what a stale sheet shows proves nothing. */
	const sheetInFront = () => within(screen.getByRole("dialog", { name: sheetName }));

	/** The same review id open in another workspace is not the record the ask came from. */
	it("answers an ask from the workspace that the reader left as a toast, never on the other workspace's sheet", async () => {
		const answers = [deferred(), deferred()] as const;
		serveReviews({
			[OLD_ID]: () => HttpResponse.json(reviewAs(OLD_ID, "COMPLETE")),
			[NEW_ID]: () => HttpResponse.json(reviewAs(NEW_ID, "RUNNING")),
		});
		answerAsks(
			async () => {
				await answers[0].promise;
				return HttpResponse.json(accepted);
			},
			async () => {
				await answers[1].promise;
				return HttpResponse.json({
					status: "REFUSED",
					reason: "GATE_WITHHELD",
				} satisfies ReviewRequestOutcome);
			},
		);
		const elsewhere = "/w/other/admin/practices/reviews";
		const { router, queryClient } = renderRouteAtWithRouter(OLD_SHEET);
		const askAndLeave = async (asks: number) => {
			await waitFor(() => expect(router.state.location.pathname).toBe(REVIEWS));
			await askFrom(
				await screen.findByRole("dialog", { name: sheetName }, ROUTE_RENDER_WAIT),
				"Request another review",
			);
			await waitFor(
				() => expect(requestsTo("/practices/review-requests")).toHaveLength(asks),
				ROUTE_RENDER_WAIT,
			);
			await act(async () => router.history.push(`${elsewhere}?detail=review:${OLD_ID}`));
			// The ask in flight is acme's: this workspace's sheet does not wait on it.
			await waitFor(() => {
				expect(router.state.location.pathname).toBe(elsewhere);
				const ask = sheetInFront().getByRole("button", { name: "Request another review" });
				expect(ask.getAttribute("aria-disabled")).toBeNull();
			}, ROUTE_RENDER_WAIT);
		};

		await askAndLeave(1);
		answers[0].resolve();
		await waitFor(() => expect(queryClient.isMutating()).toBe(0), ROUTE_RENDER_WAIT);
		await screen.findByText("Review requested", undefined, ROUTE_RENDER_WAIT);
		expect(front(router)).toStrictEqual([`review:${OLD_ID}`]);
		expect(screen.queryByRole("note")).toBeNull();
		expect(readsOf(NEW_ID)).toHaveLength(0);

		await act(async () => router.history.push(OLD_SHEET));
		await askAndLeave(2);
		answers[1].resolve();
		// Still heard, but acme's settings are not this workspace's to link to.
		await screen.findByText(
			"The workspace’s settings did not allow a review to start.",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		expect(sheetInFront().queryByRole("alert")).toBeNull();
		expect(sheetInFront().queryByRole("link", { name: /^Open Review: /u })).toBeNull();
		expect(
			readsOf(NEW_ID).filter((url) => apiPathOf(url).startsWith("/workspaces/other/")),
		).toHaveLength(0);
	});
});
