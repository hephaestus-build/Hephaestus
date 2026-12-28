import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it, onTestFinished, vi } from "vitest";

import type {
	FeedbackResponse,
	HomeFeedback,
	PracticePageCopyOnly,
	PracticePageFeedback,
	ProfileReview,
} from "@/api/types.gen";
import { server } from "@/mocks/server";
import { detailFeedback, detailReview } from "@/stories/practice-detail-story-mock-data";
import { daysBefore } from "@/stories/story-clock";
import { ObserverStub } from "@/test/observers";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

beforeAll(
	async () => loadRouteCode("/w/acme/feedback/1902", "/home/feedback"),
	ROUTE_RENDER_WAIT.timeout,
);

const REVIEWS_PATH = "*/workspaces/:workspaceSlug/practices/items/:itemId/reviews";
const ANSWER_PATH = "*/workspaces/:workspaceSlug/practices/feedback/:feedbackId/answer";
const RATING_PATH = "*/workspaces/:workspaceSlug/practices/feedback/:feedbackId/rating";
const READ_PATH = "*/workspaces/:workspaceSlug/practices/feedback/practice-page/:feedbackId/read";
const FEEDBACK_ID = "00000000-0000-4000-8000-000000000103";

const ratedReview: ProfileReview = {
	...detailReview,
	feedback: [
		{
			...detailFeedback,
			id: FEEDBACK_ID,
			response: {
				usefulness: "HELPFUL",
				createdAt: daysBefore(1),
			},
		},
	],
};

const row: HomeFeedback = {
	workspace: { slug: "acme", name: "Acme" },
	feedback: {
		id: FEEDBACK_ID,
		headline: "Check the empty page",
		practice: "Test boundaries",
		practiceSlug: "test-boundaries",
		preparedAt: daysBefore(1),
		open: true,
		isNew: false,
		workItemId: "1902",
	},
};

function serveCard(
	response: () => FeedbackResponse | null,
	evidence: PracticePageFeedback["evidence"] = [],
	preview = row,
) {
	const card: Omit<PracticePageFeedback, "response"> = {
		id: preview.feedback.id,
		kind: "FEEDBACK",
		headline: preview.feedback.headline,
		practiceName: preview.feedback.practice,
		practiceSlug: preview.feedback.practiceSlug,
		body: "Test the empty page.",
		nextStep: null,
		groupName: null,
		groupSlug: null,
		whyItMatters: null,
		whatGoodLooksLike: null,
		evidence,
		cleanNeeded: 3,
		cleanWork: [],
		preparedAt: daysBefore(1),
		readAt: daysBefore(1),
		closedAt: null,
		closedBy: null,
		copy: null,
		withdrawn: false,
		unverifiedHistory: false,
	};
	server.use(
		http.get("*/user/home/feedback", () =>
			HttpResponse.json({ scopes: [], page: { content: [preview] }, unavailable: [] }),
		),
		http.post(READ_PATH, () => HttpResponse.json({ ...card, response: response() })),
	);
}

function archivePage(query: URLSearchParams, other: HomeFeedback, newer: HomeFeedback[]) {
	const filtered = query.get("workspace") === other.workspace.slug;
	const page =
		filtered || query.has("cursor") ? { content: [other] } : { content: newer, nextCursor: "more" };
	return { page, selected: query.has("selected") ? other.feedback : undefined };
}

function archiveView(
	request: Request,
	resolved: HomeFeedback["feedback"],
	...others: HomeFeedback["feedback"][]
) {
	return (
		new URL(request.url).searchParams.get("view") === "CLOSED" ? [resolved] : [resolved, ...others]
	).map((feedback) => ({ workspace: row.workspace, feedback }));
}

let reads: { workspaceSlug: string; itemId: string }[] = [];

beforeEach(() => {
	reads = [];
	server.use(
		http.get("*/user/home/feedback", () =>
			HttpResponse.json({ scopes: [], page: { content: [] }, unavailable: [] }),
		),
		http.get("*/user/home/activity", () => HttpResponse.json({ hasNew: false })),
		http.get(REVIEWS_PATH, ({ params }) => {
			reads.push({ workspaceSlug: String(params.workspaceSlug), itemId: String(params.itemId) });
			return HttpResponse.json({
				content: [ratedReview],
				page: 0,
				size: 10,
				totalElements: 1,
				totalPages: 1,
			});
		}),
	);
});

/** The reader's reviews of the work over two flat pages, one each. Returns the pages asked for. */
function serveTwoReviewPages(): string[] {
	const earlier: ProfileReview = {
		...ratedReview,
		review: { ...ratedReview.review, id: "00000000-0000-4000-8000-0000000009a1" },
	};
	const reviews = [ratedReview, earlier];
	const pages: string[] = [];
	server.use(
		http.get(REVIEWS_PATH, ({ request }) => {
			const number = Number(new URL(request.url).searchParams.get("page"));
			pages.push(String(number));
			return HttpResponse.json({
				content: reviews.slice(number, number + 1),
				page: number,
				size: 1,
				totalElements: 2,
				totalPages: 2,
			});
		}),
	);
	return pages;
}

describe("the page a comment on the work links to", () => {
	it.each(["scm.pull_request/902", "scm.issue/902", "scm.repository/902"])(
		"shows no page for an address that names no item ID: %s",
		async (tail) => {
			renderRouteAt(`/w/acme/feedback/${tail}`);
			await screen.findByRole(
				"heading",
				{ name: "We could not find this page" },
				ROUTE_RENDER_WAIT,
			);
			expect(screen.getByRole("link", { name: "Go to the home page" }).getAttribute("href")).toBe(
				"/",
			);
			expect(reads).toHaveLength(0);
		},
	);

	it("reads the reader's reviews of exactly the linked item", async () => {
		renderRouteAt("/w/acme/feedback/1902");

		await screen.findByRole("list", { name: "Reviews" }, ROUTE_RENDER_WAIT);
		screen.getByRole("heading", { name: "Your feedback on pull request #902" });
		// The page takes its reviews and the feedback under them from the route, with the controls.
		screen.getByRole("button", { name: "What happens if I disagree?" });
		expect(reads[0]).toStrictEqual({ workspaceSlug: "acme", itemId: "1902" });
	});

	it.each([
		{ state: "no reviews", content: [], heading: "You have no feedback on this work" },
		{
			state: "a review without feedback",
			content: [{ ...ratedReview, feedback: [] }],
			heading: "Your feedback on pull request #902",
		},
	])("offers no response guide for $state", async ({ content, heading }) => {
		server.use(
			http.get(REVIEWS_PATH, () =>
				HttpResponse.json({
					content,
					page: 0,
					size: 10,
					totalElements: content.length,
					totalPages: content.length,
				}),
			),
		);
		renderRouteAt("/w/acme/feedback/1902");
		await screen.findByText(heading, undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: "What happens if I disagree?" })).toBeNull();
	});

	/** The endpoint answers with a flat Spring page; reading it as anything else ends the feed at one page. */
	it("loads the earlier reviews of the work on request", async () => {
		// The observer never fires, so the press is what asks for the next page.
		vi.stubGlobal("IntersectionObserver", ObserverStub);
		onTestFinished(() => {
			vi.unstubAllGlobals();
		});
		const pages = serveTwoReviewPages();
		renderRouteAt("/w/acme/feedback/1902");

		const more = await screen.findByRole(
			"button",
			{ name: "Show earlier reviews" },
			ROUTE_RENDER_WAIT,
		);
		await userEvent.click(more);

		await waitFor(() => expect(pages).toStrictEqual(["0", "1"]));
		await waitFor(() =>
			expect(screen.queryByRole("button", { name: "Show earlier reviews" })).toBeNull(),
		);
	});

	it("saves a disagreement independently of the rating and keeps the note after a failed write", async () => {
		const written: unknown[] = [];
		let response: FeedbackResponse = { usefulness: "HELPFUL" };
		serveCard(() => response);
		server.use(
			http.put(
				ANSWER_PATH,
				async ({ request }) => {
					written.push(await request.json());
					return HttpResponse.json(
						{ status: 500, detail: "The server is restarting." },
						{ status: 500 },
					);
				},
				{ once: true },
			),
			http.put(ANSWER_PATH, async ({ request }) => {
				written.push(await request.json());
				response = { usefulness: "HELPFUL", resolution: "DISAGREE", answerId: "first-answer" };
				return HttpResponse.json(response);
			}),
		);
		renderRouteAt("/w/acme/feedback/1902");
		await userEvent.click(
			await screen.findByRole("button", { name: /Check the empty page/u }, ROUTE_RENDER_WAIT),
		);
		await userEvent.click(await screen.findByRole("button", { name: "Disagree" }));
		const note = "The loader never ran on this path.";
		await userEvent.type(screen.getByRole("textbox", { name: "Why do you disagree?" }), note);
		await userEvent.click(screen.getByRole("button", { name: "Save disagreement" }));
		await screen.findByText("The server is restarting.");
		expect(
			screen.getByRole<HTMLTextAreaElement>("textbox", { name: "Why do you disagree?" }).value,
		).toBe(note);
		await userEvent.click(screen.getByRole("button", { name: "Save disagreement" }));
		await screen.findByRole("button", { name: "Undo disagreement" });
		expect(screen.getByRole("button", { name: "Helpful" }).getAttribute("aria-pressed")).toBe(
			"true",
		);
		expect(written).toStrictEqual([
			{ resolution: "DISAGREE", note },
			{ resolution: "DISAGREE", note },
		]);
	});

	it("clears the rating on Home and keeps the answer", async () => {
		const answer = {
			resolution: "ADDRESSED",
			answerId: "first-answer",
			comment: "I added the test.",
		};
		let response: FeedbackResponse = { ...answer, usefulness: "HELPFUL" };
		serveCard(() => response);
		server.use(
			http.delete(RATING_PATH, () => {
				response = answer;
				return HttpResponse.json(response);
			}),
		);
		renderRouteAt("/home/feedback");
		await userEvent.click(
			await screen.findByRole("button", { name: /Check the empty page/u }, ROUTE_RENDER_WAIT),
		);
		const helpful = await screen.findByRole("button", { name: "Helpful" });
		expect(helpful.getAttribute("aria-pressed")).toBe("true");
		await userEvent.click(helpful);
		await waitFor(() => {
			expect(screen.getByRole("button", { name: "Helpful" }).getAttribute("aria-pressed")).toBe(
				"false",
			);
		});
		expect(screen.getByText(answer.comment).textContent).toBe(answer.comment);
		expect(screen.queryByText("Your rating")).toBeNull();
	});

	it.each([
		{ button: "I fixed this", resolution: "ADDRESSED", label: "What did you change?" },
		{
			button: "Does not fit my work",
			resolution: "NOT_APPLICABLE",
			label: "Why does this not fit your work?",
		},
	])(
		"accepts a private note with $button and keeps the rating",
		async ({ button, resolution, label }) => {
			const written: unknown[] = [];
			const note = "The change does not add a new empty state.";
			let response: FeedbackResponse = { usefulness: "HELPFUL" };
			serveCard(() => response);
			server.use(
				http.put(ANSWER_PATH, async ({ request }) => {
					written.push(await request.json());
					response = { ...response, resolution, answerId: "first-answer", comment: note };
					return HttpResponse.json(response);
				}),
			);
			renderRouteAt(`/home/feedback?view=all&feedback=${FEEDBACK_ID}`);
			await userEvent.click(await screen.findByRole("button", { name: button }, ROUTE_RENDER_WAIT));
			const field = await screen.findByRole("textbox", { name: label });
			expect(written).toStrictEqual([]);
			await userEvent.type(field, note);
			await userEvent.click(screen.getByRole("button", { name: "Save answer" }));
			await screen.findByText(note);
			expect(written).toStrictEqual([{ resolution, note }]);
			expect(screen.getByRole("button", { name: "Helpful" }).getAttribute("aria-pressed")).toBe(
				"true",
			);
		},
	);

	it("opens a linked card beyond the first 25 and keeps identical practice names scoped to their workspaces", async () => {
		vi.stubGlobal("ResizeObserver", ObserverStub);
		onTestFinished(() => {
			vi.unstubAllGlobals();
		});
		const other = {
			workspace: { slug: "harbour", name: "Harbour Course" },
			feedback: {
				...row.feedback,
				headline: "A Harbour boundary case",
				preparedAt: daysBefore(30),
			},
		};
		const newer = Array.from({ length: 25 }, (_, position) => ({
			workspace: row.workspace,
			feedback: {
				...row.feedback,
				id: `00000000-0000-4000-8000-${String(position + 200).padStart(12, "0")}`,
				headline: `Acme boundary case ${position + 1}`,
				preparedAt: daysBefore(position + 1),
			},
		}));
		serveCard(() => null, [], other);
		server.use(
			http.get("*/user/home/feedback", ({ request }) => {
				const query = new URL(request.url).searchParams;
				const { page, selected } = archivePage(query, other, newer);
				const summary = {
					practices: [{ name: row.feedback.practice, slug: row.feedback.practiceSlug }],
					work: [],
					closed: 0,
				};
				return HttpResponse.json({
					page,
					unavailable: [],
					scopes: [
						{ workspace: row.workspace, summary: { ...summary, open: 25, total: 25 } },
						{
							workspace: other.workspace,
							summary: {
								...summary,
								open: 1,
								total: 1,
								selected,
							},
						},
					],
				});
			}),
		);
		renderRouteAt(`/home/feedback?feedback=${FEEDBACK_ID}`);
		const direct = await screen.findByRole(
			"button",
			{ name: /^A Harbour boundary case/u },
			ROUTE_RENDER_WAIT,
		);
		expect(direct.getAttribute("aria-expanded")).toBe("true");
		await screen.findByRole("button", { name: "I fixed this" });
		await userEvent.click(screen.getByRole("button", { name: "Show more" }));
		await waitFor(() => expect(screen.queryByRole("button", { name: "Show more" })).toBeNull());
		expect(screen.getAllByRole("button", { name: /^A Harbour boundary case/u })).toHaveLength(1);
		const practice = screen.getByRole("combobox", { name: "Practice" });
		await userEvent.click(practice);
		await screen.findByRole("option", { name: "Test boundaries · Acme" });
		await userEvent.click(screen.getByRole("option", { name: "Test boundaries · Harbour Course" }));
		await screen.findByRole("radio", { name: "Open 1" });
		expect(screen.queryByText("Acme boundary case 1")).toBeNull();
		expect(screen.getByText("A Harbour boundary case").textContent).toBe(other.feedback.headline);
	});

	it("sends the archive filters together and resets them without changing the view", async () => {
		let latest = new URLSearchParams();
		server.use(
			http.get("*/user/home/feedback", ({ request }) => {
				latest = new URL(request.url).searchParams;
				return HttpResponse.json({
					page: { content: [] },
					unavailable: [],
					scopes: [
						{
							workspace: row.workspace,
							summary: {
								open: 0,
								closed: 0,
								total: 0,
								practices: [],
								work: [{ id: "1902", kind: "scm.pull_request", label: "#81" }],
							},
						},
					],
				});
			}),
		);
		renderRouteAt(
			"/home/feedback?view=all&work=1902&response=HELPFUL&destination=ON_WORK&period=90&responded=30",
		);
		await screen.findByText("No feedback matches this view", undefined, ROUTE_RENDER_WAIT);
		const first = Object.fromEntries(latest);
		expect(first.view).toBe("ALL");
		expect(first.work).toBe("1902");
		expect(first.response).toBe("HELPFUL");
		expect(first.destination).toBe("ON_WORK");
		const prepared = Date.parse(String(first.preparedSince));
		const responded = Date.parse(String(first.respondedSince));
		expect(responded - prepared).toBe(60 * 86_400_000);
		await userEvent.click(screen.getByRole("button", { name: "Clear filters" }));
		await waitFor(() =>
			expect(Object.fromEntries(latest)).toStrictEqual({ size: "25", view: "ALL" }),
		);
	});

	it("keeps copies and withdrawn feedback out of the resolved count", async () => {
		const resolved = {
			...row.feedback,
			headline: "The tests now cover the empty list",
			open: false,
			closedState: "RESOLVED",
		} as const;
		const withdrawn = {
			...resolved,
			id: "00000000-0000-4000-8000-000000000104",
			headline: "Tests for a condition that does not apply",
			closedState: "WITHDRAWN",
		} as const;
		const copy = {
			...resolved,
			id: "00000000-0000-4000-8000-000000000105",
			headline: "This page no longer shows this feedback",
			practiceSlug: "",
			closedState: "COPY_ONLY",
		} as const;
		server.use(
			http.get("*/user/home/feedback", ({ request }) =>
				HttpResponse.json({
					scopes: [
						{
							workspace: row.workspace,
							summary: { practices: [], work: [], closed: 1, total: 3, open: 0 },
						},
					],
					page: {
						content: archiveView(request, resolved, withdrawn, copy),
					},
					unavailable: [],
				}),
			),
		);
		renderRouteAt("/home/feedback?view=closed");
		await screen.findByRole("radio", { name: "Resolved and closed 1" }, ROUTE_RENDER_WAIT);
		await screen.findByRole("button", { name: /The tests now cover the empty list.*Resolved/u });
		expect(screen.queryByText(withdrawn.headline)).toBeNull();
		expect(screen.queryByText(copy.headline)).toBeNull();
		await userEvent.click(screen.getByRole("radio", { name: "All 3" }));
		await screen.findByRole("button", {
			name: /Tests for a condition that does not apply.*Withdrawn/u,
		});
		const remainingCopy = screen.getByRole("button", {
			name: /This page no longer shows this feedback/u,
		});
		expect(remainingCopy.textContent).not.toContain("Closed");
	});

	it("requests a review of the chosen work even when two repositories use the same number", async () => {
		vi.stubGlobal("ResizeObserver", ObserverStub);
		onTestFinished(() => {
			vi.unstubAllGlobals();
		});
		const submissions: unknown[] = [];
		const evidence = ["alpha", "beta"].map((container, index) => ({
			item: {
				...ratedReview.review.item,
				kind: "scm.pull_request",
				provider: "GITHUB" as const,
				id: String(100 + index),
				label: "#81",
				container,
				title: "Handle retries",
			},
			reviewId: ratedReview.review.id,
			resultId: `00000000-0000-4000-8000-00000000010${index}`,
			recordedAt: daysBefore(index + 1),
			summary: "The retry needs a test.",
		}));
		serveCard(() => ({ resolution: "ADDRESSED", createdAt: daysBefore(1) }), evidence);
		server.use(
			http.get("*/workspaces/acme/work-options", () =>
				HttpResponse.json({
					kinds: [
						{
							kind: "scm.pull_request",
							provider: "GITHUB",
							roles: ["AUTHOR"],
							events: [],
							name: { one: "pull request", many: "pull requests" },
						},
					],
				}),
			),
			http.post("*/workspaces/acme/practices/review-requests", async ({ request }) => {
				submissions.push(await request.json());
				return HttpResponse.json({ status: "SUBMITTED", reviewId: ratedReview.review.id });
			}),
		);
		renderRouteAt(`/home/feedback?feedback=${FEEDBACK_ID}`);
		await userEvent.click(
			await screen.findByRole("combobox", { name: "Work to review again" }, ROUTE_RENDER_WAIT),
		);
		await userEvent.click(await screen.findByRole("option", { name: /beta/u }));
		await userEvent.click(screen.getByRole("button", { name: "Review again" }));
		await screen.findByRole("link", { name: "Review requested" });
		expect(submissions).toStrictEqual([{ itemId: "101" }]);
	});

	it("links Why to the exact observation on the most recent cited work", async () => {
		vi.stubGlobal("ResizeObserver", ObserverStub);
		onTestFinished(() => {
			vi.unstubAllGlobals();
		});
		const { item } = ratedReview.review;
		const latest = {
			item,
			reviewId: ratedReview.review.id,
			resultId: "00000000-0000-4000-8000-000000000107",
			recordedAt: daysBefore(1),
			summary: "The result names the missing test.",
		};
		serveCard(
			() => null,
			[
				{ ...latest, resultId: "00000000-0000-4000-8000-000000000106", recordedAt: daysBefore(3) },
				latest,
			],
		);
		renderRouteAt(`/home/feedback?feedback=${FEEDBACK_ID}`);
		const why = await screen.findByRole<HTMLAnchorElement>(
			"link",
			{ name: "Why?" },
			ROUTE_RENDER_WAIT,
		);
		const address = new URL(why.href);
		expect(address.searchParams.get("observation")).toBe(latest.resultId);
		expect(address.searchParams.get("practiceTab")).toBe("results");
	});

	it.each([
		{
			name: "saves a disagreement before removing a copy",
			response: null,
			answers: [[FEEDBACK_ID, { resolution: "DISAGREE" }]],
		},
		{
			name: "keeps a saved disagreement and private note when retrying removal",
			response: {
				resolution: "DISAGREE" as const,
				comment: "This work already covers the edge case.",
			},
			answers: [],
		},
	])("$name", async ({ response, answers }) => {
		const copyId = "00000000-0000-4000-8000-000000000404";
		const headline = "This page no longer shows this feedback";
		const calls: unknown[] = [];
		const copy: PracticePageCopyOnly = {
			kind: "COPY_ONLY",
			id: copyId,
			item: ratedReview.review.item,
			preparedAt: row.feedback.preparedAt,
			copy: { state: "POSTED", deadline: null, removable: true },
			disagreeWith: row.feedback.id,
		};
		server.use(
			http.get(`*/workspaces/acme/practices/feedback/${row.feedback.id}/response`, () =>
				HttpResponse.json(response ?? {}),
			),
			http.post(
				READ_PATH.replace(":feedbackId", row.feedback.id),
				() => new HttpResponse(null, { status: 404 }),
			),
			http.get("*/user/home/feedback", () =>
				HttpResponse.json({
					scopes: [],
					page: {
						content: [{ ...row, feedback: { ...row.feedback, id: copyId, headline, open: false } }],
					},
					unavailable: [],
				}),
			),
			http.post(READ_PATH.replace(":feedbackId", copyId), () => HttpResponse.json(copy)),
			http.get("*/workspaces/:workspaceSlug/practices/feedback/:feedbackId/card", () =>
				HttpResponse.json({
					copyState: "POSTED",
					item: copy.item,
					copies: [],
					problems: [],
					postedAt: copy.preparedAt,
				}),
			),
			http.put(ANSWER_PATH, async ({ request, params }) => {
				calls.push([params.feedbackId, await request.json()]);
				return HttpResponse.json({ resolution: "DISAGREE" } satisfies FeedbackResponse);
			}),
			http.post(
				"*/workspaces/:workspaceSlug/practices/feedback/:feedbackId/comment-removal",
				({ params }) => {
					calls.push([params.feedbackId, "remove"]);
					return new HttpResponse(null, { status: 204 });
				},
			),
		);
		renderRouteAt("/w/acme/feedback/1902");
		await userEvent.click(
			await screen.findByRole("button", { name: new RegExp(`^${headline}`, "u") }),
		);
		await userEvent.click(await screen.findByRole("button", { name: "Disagree" }));
		await screen.findByRole("alertdialog", { name: "Disagree and remove the comments?" });
		expect(calls).toStrictEqual([]);
		await userEvent.click(screen.getByRole("button", { name: "Disagree and remove" }));
		await waitFor(() => expect(calls).toStrictEqual([...answers, [row.feedback.id, "remove"]]));
	});

	it("does not ask for anything when the address names no item", async () => {
		renderRouteAt("/w/acme/feedback/not-a-number");

		await screen.findByRole("heading", { name: "We could not find this page" }, ROUTE_RENDER_WAIT);
		expect(reads).toHaveLength(0);
	});
});
