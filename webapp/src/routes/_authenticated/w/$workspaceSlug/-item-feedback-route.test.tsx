import { act, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it, onTestFinished, vi } from "vitest";

import type { ProfileReview } from "@/api/types.gen";
import { queryOperationId } from "@/lib/query-operation-id";
import { server } from "@/mocks/server";
import { detailFeedback, detailReview } from "@/stories/practice-detail-story-mock-data";
import { daysBefore } from "@/stories/story-clock";
import { ObserverStub } from "@/test/observers";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/w/acme/feedback/1902"), ROUTE_RENDER_WAIT.timeout);

const REVIEWS_PATH = "*/workspaces/:workspaceSlug/practices/items/:itemId/reviews";
const RESPONSE_PATH = "*/workspaces/:workspaceSlug/practices/feedback/:feedbackId/response";
const FLAG_PATH = "*/workspaces/:workspaceSlug/practices/feedback/:feedbackId/flag";
const ALEX_FLAG = { flaggedAt: daysBefore(1), readers: ["Alex Reader"] };

const ratedReview: ProfileReview = {
	...detailReview,
	feedback: [
		{
			...detailFeedback,
			response: {
				usefulness: "HELPFUL",
				createdAt: daysBefore(1),
			},
		},
	],
};

let reads: { workspaceSlug: string; itemId: string }[] = [];

beforeEach(() => {
	reads = [];
	server.use(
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

function serveFlagWithAStalePreview() {
	const readerA = { id: "14", name: "Alex Reader", self: false };
	const readerB = { id: "25", name: "Morgan Reader", self: false };
	const writes: unknown[] = [];
	const previews: string[] = [];
	const withdrawals: string[] = [];
	server.use(
		http.get(`${FLAG_PATH}/readers`, ({ params }) => {
			previews.push(String(params.feedbackId));
			return HttpResponse.json([writes.length === 0 ? readerA : readerB]);
		}),
		http.put(FLAG_PATH, async ({ request }) => {
			writes.push(await request.json());
			if (writes.length === 1) {
				return HttpResponse.json(
					{ status: 409, detail: "The readers changed. Check them again." },
					{ status: 409 },
				);
			}
			return HttpResponse.json({ flaggedAt: daysBefore(1), readers: [readerB.name] });
		}),
		http.delete(FLAG_PATH, ({ params }) => {
			withdrawals.push(String(params.feedbackId));
			return new HttpResponse(null, { status: 204 });
		}),
	);
	return { previews, writes, withdrawals };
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
		expect(reads[0]).toStrictEqual({ workspaceSlug: "acme", itemId: "1902" });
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
			{ name: "View earlier reviews" },
			ROUTE_RENDER_WAIT,
		);
		await userEvent.click(more);

		await waitFor(() => expect(pages).toStrictEqual(["0", "1"]));
		await waitFor(() =>
			expect(screen.queryByRole("button", { name: "View earlier reviews" })).toBeNull(),
		);
	});

	it("writes a disagreement with its reason, keeps the rating, and reads the reviews again", async () => {
		const written: unknown[] = [];
		server.use(
			http.put(RESPONSE_PATH, async ({ request }) => {
				const body = await request.json();
				written.push(body);
				return HttpResponse.json(body);
			}),
		);
		renderRouteAt("/w/acme/feedback/1902");

		await userEvent.click(
			await screen.findByRole("button", { name: "Disagree" }, ROUTE_RENDER_WAIT),
		);
		await userEvent.type(
			screen.getByRole("textbox", { name: "Why do you disagree?" }),
			"The loader never ran on this path.",
		);
		await userEvent.click(screen.getByRole("button", { name: "Send" }));

		await waitFor(() => {
			expect(written).toHaveLength(1);
		});
		expect(written[0]).toStrictEqual({
			usefulness: "HELPFUL",
			resolution: "DISAGREE",
			comment: "The loader never ran on this path.",
		});
		await waitFor(() => {
			expect(reads.length).toBeGreaterThan(1);
		});
	});

	it("writes a disagreement with no reason when the reader sends an empty note", async () => {
		const written: unknown[] = [];
		server.use(
			http.put(RESPONSE_PATH, async ({ request }) => {
				const body = await request.json();
				written.push(body);
				return HttpResponse.json(body);
			}),
		);
		renderRouteAt("/w/acme/feedback/1902");

		await userEvent.click(
			await screen.findByRole("button", { name: "Disagree" }, ROUTE_RENDER_WAIT),
		);
		await userEvent.click(screen.getByRole("button", { name: "Send" }));

		await waitFor(() => {
			expect(written).toHaveLength(1);
		});
		expect(written[0]).toStrictEqual({ usefulness: "HELPFUL", resolution: "DISAGREE" });
	});

	it("clears the response through the endpoint's delete", async () => {
		const cleared: string[] = [];
		server.use(
			http.delete(RESPONSE_PATH, ({ params }) => {
				cleared.push(String(params.feedbackId));
				return HttpResponse.json({});
			}),
		);
		renderRouteAt("/w/acme/feedback/1902");

		await userEvent.click(
			await screen.findByRole("button", { name: "Clear response" }, ROUTE_RENDER_WAIT),
		);

		await waitFor(() => {
			expect(cleared).toStrictEqual([detailFeedback.id]);
		});
	});

	it("shows the named readers, submits their IDs, refreshes a stale preview, and withdraws", async () => {
		const { previews, writes, withdrawals } = serveFlagWithAStalePreview();
		renderRouteAt("/w/acme/feedback/1902");
		await userEvent.click(
			await screen.findByRole("button", { name: "Something’s wrong" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByText("Alex Reader");
		await userEvent.type(
			screen.getByRole("textbox", { name: "Note (optional)" }),
			"Check the file.",
		);
		await userEvent.click(screen.getByRole("button", { name: "Send" }));
		await screen.findByText("The readers changed. Check them again.");
		await screen.findByText("Morgan Reader");
		expect(
			screen.getByRole<HTMLTextAreaElement>("textbox", { name: "Note (optional)" }).value,
		).toBe("Check the file.");
		await userEvent.click(screen.getByRole("button", { name: "Send" }));
		const sent = await screen.findByText("Sent to Morgan Reader");
		await waitFor(() => expect(document.activeElement).toBe(sent));
		expect(previews).toStrictEqual([detailFeedback.id, detailFeedback.id]);
		expect(writes).toStrictEqual([
			{ note: "Check the file.", readerIds: ["14"] },
			{ note: "Check the file.", readerIds: ["25"] },
		]);
		await userEvent.click(screen.getByRole("button", { name: "Withdraw flag" }));
		const action = await screen.findByRole("button", { name: "Something’s wrong" });
		await waitFor(() => expect(document.activeElement).toBe(action));
		expect(withdrawals).toStrictEqual([detailFeedback.id]);
	});

	it("removes the edited receipt after withdrawal and returns focus to the page heading", async () => {
		const withdrawals: string[] = [];
		let feedback: ProfileReview["feedback"] = [
			{ ...detailFeedback, state: "REPLACED", copies: [], flag: ALEX_FLAG },
		];
		server.use(
			http.get(REVIEWS_PATH, () =>
				HttpResponse.json({
					content: [
						{
							...detailReview,
							feedback,
						},
					],
					page: 0,
					size: 10,
					totalElements: 1,
					totalPages: 1,
				}),
			),
			http.delete(FLAG_PATH, ({ params }) => {
				withdrawals.push(String(params.feedbackId));
				feedback = [];
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAt("/w/acme/feedback/1902");
		await screen.findByText("This feedback was edited.");
		await userEvent.click(await screen.findByRole("button", { name: "Withdraw flag" }));
		await waitFor(() => {
			expect(screen.queryByText("This feedback was edited.")).toBeNull();
			expect(screen.queryByRole("list", { name: "Your feedback" })).toBeNull();
			expect(document.activeElement).toBe(
				screen.getByRole("heading", { level: 1, name: "Your feedback on pull request #902" }),
			);
		});
		expect(screen.queryByRole("button", { name: "Something’s wrong" })).toBeNull();
		expect(withdrawals).toStrictEqual([detailFeedback.id]);
	});

	it("returns focus to the heading when an edit races withdrawal", async () => {
		let feedback: ProfileReview["feedback"] = [{ ...detailFeedback, flag: ALEX_FLAG }];
		server.use(
			http.get(REVIEWS_PATH, () =>
				HttpResponse.json({
					content: [{ ...detailReview, feedback }],
					page: 0,
					size: 10,
					totalElements: 1,
					totalPages: 1,
				}),
			),
			http.delete(FLAG_PATH, () => {
				feedback = [{ ...detailFeedback, state: "REPLACED", copies: [] }];
				return new HttpResponse(null, { status: 204 });
			}),
		);
		const client = renderRouteAt("/w/acme/feedback/1902");
		const withdraw = await screen.findByRole("button", { name: "Withdraw flag" });
		expect(screen.queryByText("This feedback was edited.")).toBeNull();
		await userEvent.click(withdraw);
		await screen.findByText("This feedback was edited.");

		feedback = [];
		await act(async () =>
			client.refetchQueries({
				predicate: ({ queryKey }) => queryOperationId(queryKey) === "listOwnItemReviews",
			}),
		);
		await waitFor(() => {
			expect(screen.queryByRole("list", { name: "Your feedback" })).toBeNull();
			expect(document.activeElement).toBe(
				screen.getByRole("heading", { level: 1, name: "Your feedback on pull request #902" }),
			);
		});
	});

	it("shows each piece's flag from the reviews it already reads, with no read per piece", async () => {
		const flagReads: string[] = [];
		server.use(
			http.get(REVIEWS_PATH, () =>
				HttpResponse.json({
					content: [{ ...detailReview, feedback: [{ ...detailFeedback, flag: ALEX_FLAG }] }],
					page: 0,
					size: 10,
					totalElements: 1,
					totalPages: 1,
				}),
			),
			http.get(FLAG_PATH, ({ params }) => {
				flagReads.push(String(params.feedbackId));
				return HttpResponse.json({});
			}),
		);
		renderRouteAt("/w/acme/feedback/1902");
		await screen.findByText("Sent to Alex Reader");
		expect(flagReads).toStrictEqual([]);
	});

	it("explains why a flag cannot be sent when the preview has no readers", async () => {
		server.use(http.get(`${FLAG_PATH}/readers`, () => HttpResponse.json([])));
		renderRouteAt("/w/acme/feedback/1902");
		await userEvent.click(
			await screen.findByRole("button", { name: "Something’s wrong" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByText("No workspace admins can read this flag.");
		expect(screen.getByRole("button", { name: "Send" }).getAttribute("aria-disabled")).toBe("true");
		await userEvent.click(screen.getByRole("button", { name: "Skip" }));
		expect(screen.queryByRole("textbox", { name: "Note (optional)" })).toBeNull();
	});

	it("does not ask for anything when the address names no item", async () => {
		renderRouteAt("/w/acme/feedback/not-a-number");

		await screen.findByRole("heading", { name: "We could not find this page" }, ROUTE_RENDER_WAIT);
		expect(reads).toHaveLength(0);
	});
});
