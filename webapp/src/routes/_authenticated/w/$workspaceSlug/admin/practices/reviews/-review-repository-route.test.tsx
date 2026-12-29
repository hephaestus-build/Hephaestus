import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

import type { ItemRef } from "@/api/types.gen";
import { repositoryReview } from "@/areas/reviews/admin/practice-reviews/report/fixtures";
import { server } from "@/mocks/server";
import { reviewHandlers } from "@/routes/_authenticated/w/$workspaceSlug/admin/practices/reviews/-reviews-server";
import { ObserverStub } from "@/test/observers";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

const REVIEWS = "/w/acme/admin/practices/reviews";
const STARTED = repositoryReview({ status: "QUEUED" });

const REPOSITORY: ItemRef = {
	id: "300",
	kind: "scm.repository",
	label: "acme/parser",
	provider: "GITHUB",
	url: "https://github.com/acme/parser",
};

interface SentRequest {
	key: string | null;
	body: unknown;
}

beforeAll(async () => loadRouteCode(REVIEWS), ROUTE_RENDER_WAIT.timeout);

beforeEach(() => {
	vi.stubGlobal("IntersectionObserver", ObserverStub);
});

/** Serves the page with one monitored repository; `answers` settle the requests for a review in turn. */
function serve(...answers: [Response, ...Response[]]) {
	const sent: SentRequest[] = [];
	server.use(
		http.get("*/workspaces/:workspaceSlug/practices/items", () =>
			HttpResponse.json({
				content: [REPOSITORY],
				page: 0,
				size: 100,
				totalElements: 1,
				totalPages: 1,
			}),
		),
		http.post("*/workspaces/:workspaceSlug/practices/reviews", async ({ request }) => {
			sent.push({ key: request.headers.get("Idempotency-Key"), body: await request.json() });
			return (
				answers.shift() ?? HttpResponse.json({ detail: "Unexpected request" }, { status: 500 })
			);
		}),
		...reviewHandlers(),
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () => HttpResponse.json([])),
	);
	return sent;
}

const accepted = () => HttpResponse.json({ reviewId: STARTED.id }, { status: 202 });

async function openDialog(user: ReturnType<typeof userEvent.setup>) {
	await user.click(
		await screen.findByRole("button", { name: "Start a review" }, ROUTE_RENDER_WAIT),
	);
	await user.click(await screen.findByRole("menuitem", { name: /^Scan a repository/u }));
	const dialog = within(await screen.findByRole("dialog", { name: "Scan a repository" }));
	await waitFor(() =>
		expect(dialog.getByRole("combobox").getAttribute("aria-disabled")).not.toBe("true"),
	);
	return dialog;
}

describe("review a repository", () => {
	it("sends nothing before it has a budget, then starts one review with that limit", async () => {
		const sent = serve(accepted());
		const user = userEvent.setup();
		renderRouteAtWithRouter(REVIEWS);

		const dialog = await openDialog(user);
		await user.click(dialog.getByRole("combobox"));
		await user.click(await screen.findByRole("option", { name: "acme/parser" }));
		await user.click(dialog.getByRole("button", { name: "Start scan" }));
		await dialog.findByText(/^Enter an amount in US dollars/u);
		expect(sent).toStrictEqual([]);

		await user.type(dialog.getByRole("textbox", { name: "Budget (USD)" }), "12.50");
		await user.click(dialog.getByRole("button", { name: "Start scan" }));

		const link = await screen.findByRole("link", { name: "View requested review" });
		expect(link.getAttribute("href")).toContain(STARTED.id);
		expect(screen.queryByRole("dialog")).toBeNull();
		expect(sent).toHaveLength(1);
		expect(sent[0]?.key).toMatch(/^[\da-f-]{36}$/u);
		expect(sent[0]?.body).toStrictEqual({ repositoryItemId: "300", budgetUsd: "12.50" });
	});

	it("keeps a refusal in the dialog, and repeats the same request under the same key", async () => {
		const refusal = "A repository review is already active in this workspace.";
		const sent = serve(HttpResponse.json({ detail: refusal }, { status: 409 }), accepted());
		const user = userEvent.setup();
		renderRouteAtWithRouter(REVIEWS);

		const dialog = await openDialog(user);
		await user.click(dialog.getByRole("combobox"));
		await user.click(await screen.findByRole("option", { name: "acme/parser" }));
		await user.type(dialog.getByRole("textbox", { name: "Budget (USD)" }), "5");
		await user.click(dialog.getByRole("button", { name: "Start scan" }));
		await dialog.findByText(refusal);

		await user.click(dialog.getByRole("button", { name: "Start scan" }));
		await screen.findByRole("link", { name: "View requested review" });
		expect(sent).toHaveLength(2);
		expect(sent[1]).toStrictEqual(sent[0]);
	});
});

it("requests a review of one available document from a connected provider", async () => {
	const user = userEvent.setup();
	const sent: unknown[] = [];
	const document = {
		id: "812",
		provider: "OUTLINE",
		kind: "docs.document",
		label: "Operations",
		title: "Retry policy",
	};
	server.use(
		http.get("*/workspaces/:workspaceSlug/overview", () =>
			HttpResponse.json({ integrations: { connected: ["OUTLINE"] } }),
		),
		http.get("*/workspaces/:workspaceSlug/work-options", () =>
			HttpResponse.json({
				kinds: [
					{
						provider: "OUTLINE",
						kind: document.kind,
						name: { one: "document", many: "documents" },
						roles: ["author"],
						events: [],
						onWork: [],
						part: { one: "page", many: "pages" },
					},
				],
			}),
		),
		http.get("*/workspaces/:workspaceSlug/practices/items", ({ request }) => {
			expect(new URL(request.url).searchParams.get("itemKind")).toBe(document.kind);
			return HttpResponse.json({
				content: [
					document,
					{ ...document, id: "813", removedAt: new Date() },
					{ ...document, id: "814", provider: "OTHER" },
				],
				page: 0,
				size: 10,
				totalPages: 1,
				totalElements: 3,
			});
		}),
		http.post("*/workspaces/:workspaceSlug/practices/review-requests", async ({ request }) => {
			sent.push(await request.json());
			return HttpResponse.json({ status: "SUBMITTED", reviewId: STARTED.id });
		}),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter(REVIEWS);
	await user.click(
		await screen.findByRole("button", { name: "Start a review" }, ROUTE_RENDER_WAIT),
	);
	const choose = await screen.findByRole("menuitem", { name: /^Choose a work item/u });
	expect(screen.queryByRole("menuitem", { name: /^Scan a repository/u })).toBeNull();
	await user.click(choose);
	const dialog = within(await screen.findByRole("dialog", { name: "Choose a work item" }));
	await user.click(await dialog.findByRole("radio", { name: /Retry policy/u }));
	expect(dialog.getAllByRole("radio")).toHaveLength(1);
	expect(sent).toHaveLength(0);
	await user.click(dialog.getByRole("button", { name: "Request review" }));
	await waitFor(() => expect(sent).toStrictEqual([{ itemId: "812" }]));
});
