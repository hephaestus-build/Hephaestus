import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import type { OwnItemFeedback } from "@/api/types.gen";
import { WORK_READERS_SEE_REASON } from "@/domain/reviews/dispute-readers";
import { server } from "@/mocks/server";
import { detailFeedback, reviewedPullRequest } from "@/stories/own-feedback-examples";
import { daysBefore } from "@/stories/story-clock";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/w/acme/feedback/1902"), ROUTE_RENDER_WAIT.timeout);

const FEEDBACK_PATH = "*/workspaces/:workspaceSlug/practices/items/:itemId/feedback";
const RESPONSE_PATH = "*/workspaces/:workspaceSlug/practices/feedback/:feedbackId/response";

const REVIEW = "00000000-0000-4000-8000-000000000101";

const rated: OwnItemFeedback = {
	reviewId: REVIEW,
	feedback: {
		...detailFeedback,
		response: { usefulness: "HELPFUL", adminsMayRead: true, createdAt: daysBefore(1) },
	},
};

let reads: { workspaceSlug: string; itemId: string }[] = [];

beforeEach(() => {
	reads = [];
	server.use(
		http.get("*/workspaces/acme/work/items/1902", () =>
			HttpResponse.json({
				history: [],
				item: { ...reviewedPullRequest, id: "1902" },
				asOf: daysBefore(1),
				relations: [],
			}),
		),
		http.get(FEEDBACK_PATH, ({ params }) => {
			reads.push({ workspaceSlug: String(params.workspaceSlug), itemId: String(params.itemId) });
			return HttpResponse.json([rated]);
		}),
	);
});

describe("the page a comment on the work links to", () => {
	it.each(["github.pull_request/902", "github.issue/902", "github.repository/902"])(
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

	it("shows the reader's feedback on exactly the linked item, with the way to its review", async () => {
		renderRouteAt("/w/acme/feedback/1902");

		const review = await screen.findByRole("link", { name: "Open the review" }, ROUTE_RENDER_WAIT);
		expect(review.getAttribute("href")).toBe(`/w/acme/reviews/${REVIEW}`);
		screen.getByRole("heading", { level: 1, name: /Move the practice loader/u });
		screen.getByRole("group", { name: /^Your response to the feedback/u });
		expect(reads[0]).toStrictEqual({ workspaceSlug: "acme", itemId: "1902" });
	});

	it("says that a reader has no feedback on the work, without the guide to an answer", async () => {
		server.use(http.get(FEEDBACK_PATH, () => HttpResponse.json([])));
		renderRouteAt("/w/acme/feedback/1902");
		await screen.findByText("You have no feedback on this work", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: "What happens if I disagree?" })).toBeNull();
	});

	it("writes a disagreement with its reason, keeps the rating, and reads the feedback again", async () => {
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
		const field = screen.getByRole("textbox", { name: "Why do you disagree?" });
		expect(field.hasAttribute("required")).toBe(false);
		expect(field.getAttribute("aria-required")).not.toBe("true");
		screen.getByRole("textbox", { description: WORK_READERS_SEE_REASON });
		await userEvent.type(field, "The loader never ran on this path.");
		await userEvent.click(screen.getByRole("button", { name: "Save disagreement" }));

		await waitFor(() => {
			expect(written).toHaveLength(1);
		});
		expect(written[0]).toStrictEqual({
			usefulness: "HELPFUL",
			resolution: "DISAGREE",
			comment: "The loader never ran on this path.",
			adminsMayRead: true,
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
		await userEvent.click(screen.getByRole("button", { name: "Save disagreement" }));

		await waitFor(() => {
			expect(written).toHaveLength(1);
		});
		expect(written[0]).toStrictEqual({
			usefulness: "HELPFUL",
			resolution: "DISAGREE",
			adminsMayRead: true,
		});
	});

	it("keeps the note that did not save, and sends it on the next try", async () => {
		const written: unknown[] = [];
		server.use(
			http.put(
				RESPONSE_PATH,
				async ({ request }) => {
					written.push(await request.json());
					return HttpResponse.json(
						{ status: 500, detail: "The server is restarting." },
						{ status: 500 },
					);
				},
				{ once: true },
			),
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
		const note = "The loader never ran on this path.";
		await userEvent.type(screen.getByRole("textbox", { name: "Why do you disagree?" }), note);

		await userEvent.click(screen.getByRole("button", { name: "Save disagreement" }));
		await screen.findByText("The server is restarting.");
		expect(
			screen.getByRole<HTMLInputElement>("textbox", { name: "Why do you disagree?" }).value,
		).toBe(note);

		await userEvent.click(await screen.findByRole("button", { name: "Save disagreement" }));
		await waitFor(() => expect(screen.queryByRole("textbox")).toBeNull());
		expect(written).toStrictEqual([
			{ usefulness: "HELPFUL", resolution: "DISAGREE", comment: note, adminsMayRead: true },
			{ usefulness: "HELPFUL", resolution: "DISAGREE", comment: note, adminsMayRead: true },
		]);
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

	it("does not ask for anything when the address names no item", async () => {
		renderRouteAt("/w/acme/feedback/not-a-number");

		await screen.findByRole("heading", { name: "We could not find this page" }, ROUTE_RENDER_WAIT);
		expect(reads).toHaveLength(0);
	});
});
