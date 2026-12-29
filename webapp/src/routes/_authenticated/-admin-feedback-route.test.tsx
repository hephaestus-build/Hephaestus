import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

import type {
	FeedbackItem,
	LlmModel,
	ProductFeedbackDestinations,
	ProductFeedbackNeedsActionList,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { problemType } from "@/lib/problem-detail";
import { server } from "@/mocks/server";
import { QUERY_STALE_TIME_MS } from "@/runtime/tanstack-query/query-defaults";
import { deferred } from "@/test/async";
import {
	ROUTE_RENDER_WAIT,
	loadRouteCode,
	renderRouteAt,
	testQueryClient,
} from "@/test/router-harness";

// Mounting the real route pulls in the whole admin layout and its lazy modules.
beforeAll(
	async () => loadRouteCode("/admin/feedback", "/admin/feedback/destinations"),
	ROUTE_RENDER_WAIT.timeout,
);

const bugReport = {
	id: "f1f1f1f1-0000-0000-0000-000000000001",
	kind: "BUG",
	message: "The practice page jumps to the top every time I change the filter.",
	account: { id: 2, displayName: "Grace Hopper", email: "grace@example.org" },
	workspace: { id: 7, slug: "acme", displayName: "Acme" },
	pagePath: "/w/acme/practices/code-review",
	appVersion: "0.71.0",
	createdAt: "2026-09-11T09:00:00.000Z",
	canTriage: true,
	state: "SAVED_FOR_ADMINS",
	route: "ADMINS",
	visibility: "PRIVATE",
	canFile: false,
	savedBeforeDisclosure: false,
	waitingForModel: false,
	heldBySilentMode: false,
	allowPublic: false,
} satisfies Wire<FeedbackItem>;

const report = (id: string, message: string) => ({ ...bugReport, id, message });

const resolvedNote = {
	id: "f1f1f1f1-0000-0000-0000-000000000004",
	kind: "FEEDBACK",
	message: "A weekly digest would be even better.",
	appVersion: "0.69.0",
	createdAt: "2026-08-30T09:00:00.000Z",
	resolvedAt: "2026-09-01T09:00:00.000Z",
	resolvedBy: { id: 1, displayName: "Ada Lovelace" },
	canTriage: true,
	state: "SAVED_FOR_ADMINS",
	route: "ADMINS",
	visibility: "PRIVATE",
	canFile: false,
	savedBeforeDisclosure: false,
	waitingForModel: false,
	heldBySilentMode: false,
	allowPublic: false,
} satisfies Wire<FeedbackItem>;

/** What each status filter lists; a request without one, or with any other, sees the open items. */
const INBOX_BY_STATUS: Record<string, Wire<FeedbackItem>[]> = {
	RESOLVED: [resolvedNote],
	ALL: [bugReport, resolvedNote],
};

/** Answers by status and records which status each request asked for. */
function mockReports(closedResponse?: Promise<void>) {
	const requested: (string | null)[] = [];
	server.use(
		http.get("*/admin/settings/silent-mode", () =>
			HttpResponse.json({ engaged: false, etag: '"0"' }),
		),
		http.get("*/admin/product-feedback", async ({ request }) => {
			const status = new URL(request.url).searchParams.get("status");
			requested.push(status);
			if (status === "RESOLVED" && closedResponse) {
				await closedResponse;
			}
			const content = INBOX_BY_STATUS[status ?? ""] ?? [bugReport];
			return HttpResponse.json({
				content,
				page: 0,
				size: 50,
				totalElements: content.length,
				totalPages: 1,
			});
		}),
	);
	return requested;
}

const destinations = {
	publicRepository: "hephaestus-build/Hephaestus",
	dailyDraftLimit: 50,
	paused: false,
	noticeVersion: 3,
	publicCheck: "INSTALLED",
	privateCheck: "UNSET",
	draftsToday: 4,
	reportsToMove: 0,
	reportIdsToMove: [],
	needsAction: 1,
} satisfies Wire<ProductFeedbackDestinations>;

const draftingModel = {
	id: 7,
	slug: "drafting",
	displayName: "Drafting model",
	connectionDisplayName: "University cluster",
	connectionId: 1,
	createdAt: "2026-09-01T09:00:00.000Z",
	dataHandlingTier: "IN_HOUSE",
	limits: { contextWindow: 128_000, maxOutputTokens: 16_384, bounded: true },
	enabled: true,
	readiness: "PRICE_MISSING",
	grantedWorkspaceIds: [],
	upstreamModelId: "drafting-1",
	visibility: "PUBLIC",
} satisfies Wire<LlmModel>;

const stopped = {
	items: [
		{
			id: "c1c1c1c1-0000-0000-0000-000000000001",
			kind: "BUG",
			createdAt: "2026-09-11T08:00:00.000Z",
			stoppedAt: "2026-09-11T08:10:00.000Z",
			reason: "GitHub refused it",
			route: "PUBLIC",
			repository: "hephaestus-build/Hephaestus",
		},
	],
	cleanups: [],
} satisfies Wire<ProductFeedbackNeedsActionList>;

const scrubbed = {
	items: [],
	cleanups: [
		{
			id: "e1e1e1e1-0000-0000-0000-000000000001",
			step: "EDIT_HISTORY",
			repository: "hephaestus-build/product-feedback",
			issueNumber: 12,
			issueUrl: "https://github.com/hephaestus-build/product-feedback/issues/12",
			marker: "hephaestus-product-feedback:5d1c0a52-0000-0000-0000-000000000001",
			erasedAt: "2026-09-11T08:00:00.000Z",
			since: "2026-09-11T08:05:00.000Z",
		},
	],
} satisfies Wire<ProductFeedbackNeedsActionList>;

function mockTriage() {
	mockReports();
	const triaged: unknown[] = [];
	const closed = {
		...bugReport,
		resolvedAt: resolvedNote.resolvedAt,
		resolvedBy: resolvedNote.resolvedBy,
	};
	let resolved = false;
	server.use(
		http.get("*/admin/product-feedback/destinations", () =>
			HttpResponse.json({
				...destinations,
				privateRepository: "hephaestus-build/product-feedback",
				privateCheck: "INSTALLED",
				reportsToMove: resolved ? 0 : 1,
				reportIdsToMove: resolved ? [] : [bugReport.id],
			}),
		),
		http.get("*/admin/product-feedback", ({ request }) => {
			const status = new URL(request.url).searchParams.get("status");
			const content =
				status === (resolved ? "RESOLVED" : "OPEN")
					? [resolved ? closed : { ...bugReport, canFile: true }]
					: [];
			return HttpResponse.json({
				content,
				page: 0,
				size: 20,
				totalElements: content.length,
				totalPages: content.length,
			});
		}),
		http.patch(`*/admin/product-feedback/${bugReport.id}`, async ({ request }) => {
			triaged.push(await request.json());
			resolved = !resolved;
			return HttpResponse.json(resolved ? closed : bugReport);
		}),
	);
	return triaged;
}

beforeEach(() => {
	server.use(
		http.get("*/admin/product-feedback/destinations", () => HttpResponse.json(destinations)),
		http.get("*/admin/product-feedback/needs-action", () =>
			HttpResponse.json({ items: [], cleanups: [] }),
		),
		http.get("*/admin/llm/models", () => HttpResponse.json([draftingModel])),
	);
});

describe("instance product feedback destinations", () => {
	it("moves the reports that the dialog counts", async () => {
		const sent: unknown[] = [];
		const first = Array.from(
			{ length: 500 },
			(_, index) => `f1f1f1f1-0000-0000-0001-${String(index).padStart(12, "0")}`,
		);
		let reportIdsToMove = first;
		let reportsToMove = 501;
		mockReports();
		server.use(
			http.get("*/admin/product-feedback/destinations", () =>
				HttpResponse.json({
					...destinations,
					reportIdsToMove,
					reportsToMove,
				}),
			),
			http.post("*/admin/product-feedback/file-saved", async ({ request }) => {
				sent.push(await request.json());
				reportIdsToMove = [bugReport.id];
				reportsToMove = 1;
				return HttpResponse.json({ moved: 499 });
			}),
		);
		const client = testQueryClient({ staleTime: QUERY_STALE_TIME_MS });
		renderRouteAt("/admin/feedback", client);
		const user = userEvent.setup();
		await screen.findByText(
			"501 reports can move to the private repository.",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		await user.click(screen.getByRole("button", { name: "Move to GitHub" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		reportIdsToMove = [bugReport.id, ...first.slice(1)];
		reportsToMove = 500;
		await client.refetchQueries({ type: "active" });
		await screen.findByText("500 reports can move to the private repository.");
		dialog.getByText("Move 500 reports to GitHub?");
		await user.click(dialog.getByRole("button", { name: "Move to GitHub" }));
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
		await screen.findByText("1 report can move to the private repository.");
		expect(sent).toStrictEqual([{ reportIds: first }]);
	});

	it("files a saved report on GitHub and says when this instance cannot send email", async () => {
		const filed: string[] = [];
		mockReports();
		server.use(
			http.get("*/admin/product-feedback", () =>
				HttpResponse.json({
					content: [{ ...bugReport, canFile: true }],
					page: 0,
					size: 50,
					totalElements: 1,
					totalPages: 1,
				}),
			),
			http.get("*/admin/email/status", () =>
				HttpResponse.json({ configured: false, waitingForRetry: 0 }),
			),
			http.post(`*/admin/product-feedback/${bugReport.id}/file`, () => {
				filed.push(bugReport.id);
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAt("/admin/feedback");
		const user = userEvent.setup();

		await screen.findByText(/Email is unavailable/u, undefined, ROUTE_RENDER_WAIT);
		await user.click(await screen.findByRole("button", { name: /^(?:Bug|Idea|General) from /u }));
		await user.click(await screen.findByRole("button", { name: "File on GitHub" }));
		const confirm = await screen.findByRole("alertdialog");
		expect(filed).toStrictEqual([]);
		await user.click(within(confirm).getByRole("button", { name: "File on GitHub" }));

		await waitFor(() => expect(filed).toStrictEqual([bugReport.id]));
		await screen.findByText("Report queued for GitHub");
	});

	it("saves the destinations as the server's update", async () => {
		const puts: unknown[] = [];
		mockReports();
		server.use(
			http.put("*/admin/product-feedback/destinations", async ({ request }) => {
				const body = await request.json();
				puts.push(body);
				return HttpResponse.json({
					...destinations,
					privateRepository: "hephaestus-build/product-feedback",
					dailyDraftLimit: 20,
					noticeVersion: 4,
				});
			}),
		);
		renderRouteAt("/admin/feedback/destinations");
		const user = userEvent.setup();

		const privateRepository = await screen.findByRole(
			"textbox",
			{ name: "Private repository" },
			ROUTE_RENDER_WAIT,
		);
		await user.type(privateRepository, "hephaestus-build/product-feedback");
		const limit = screen.getByRole("textbox", { name: "Daily draft limit" });
		await user.clear(limit);
		await user.type(limit, "20");
		await user.click(screen.getByRole("checkbox", { name: "Ask everyone to choose again" }));
		await user.click(screen.getByRole("button", { name: "Save destinations" }));

		await waitFor(() => expect(puts).toHaveLength(1));
		expect(puts[0]).toStrictEqual({
			publicRepository: "hephaestus-build/Hephaestus",
			privateRepository: "hephaestus-build/product-feedback",
			dailyDraftLimit: 20,
			paused: false,
			newNoticeVersion: true,
			acceptAnotherRepository: false,
		});
		// The saved answer reseeds the form: the box is clear again for the next notice.
		await waitFor(() =>
			expect(
				screen
					.getByRole("checkbox", { name: "Ask everyone to choose again" })
					.getAttribute("aria-checked"),
			).toBe("false"),
		);
	});

	it("asks for a fresh sign-in when the save needs one", async () => {
		mockReports();
		server.use(
			http.put("*/admin/product-feedback/destinations", () =>
				HttpResponse.json(
					{ status: 403, type: problemType("step-up-required"), maxAgeSeconds: 300 },
					{ status: 403 },
				),
			),
		);
		renderRouteAt("/admin/feedback/destinations");
		const user = userEvent.setup();

		await user.click(await screen.findByRole("switch", { name: "Pause" }, ROUTE_RENDER_WAIT));
		await user.click(screen.getByRole("button", { name: "Save destinations" }));

		await screen.findByRole("dialog", { name: "Confirm access" });
	});

	it("retries a stopped report", async () => {
		mockReports();
		const retried: string[] = [];
		server.use(
			http.get("*/admin/product-feedback/needs-action", () => HttpResponse.json(stopped)),
			http.post("*/admin/product-feedback/:feedbackId/retry", ({ params }) => {
				retried.push(String(params.feedbackId));
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAt("/admin/feedback");
		const user = userEvent.setup();

		await user.click(await screen.findByRole("button", { name: "Retry" }, ROUTE_RENDER_WAIT));

		await waitFor(() => expect(retried).toStrictEqual([stopped.items[0]?.id]));
	});

	it("confirms an erased report's GitHub step only after the admin agrees", async () => {
		mockReports();
		const confirmed: string[] = [];
		server.use(
			http.get("*/admin/product-feedback/needs-action", () => HttpResponse.json(scrubbed)),
			http.post("*/admin/product-feedback/cleanups/:cleanupId/confirm", ({ params }) => {
				confirmed.push(String(params.cleanupId));
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAt("/admin/feedback");
		const user = userEvent.setup();

		await user.click(
			await screen.findByRole("button", { name: "Confirm done" }, ROUTE_RENDER_WAIT),
		);
		const dialog = await screen.findByRole("alertdialog", {
			name: "Is the erased text gone from GitHub?",
		});
		expect(confirmed).toStrictEqual([]);
		await user.click(within(dialog).getByRole("button", { name: "Confirm done" }));

		await waitFor(() => expect(confirmed).toStrictEqual([scrubbed.cleanups[0]?.id]));
	});
});

describe("instance product feedback route", () => {
	it.each(["DRAFTING", "HELD", "FILING"] as const)(
		"refreshes %s reports until they leave the in-flight list",
		async (state) => {
			let content: Wire<FeedbackItem>[] = [{ ...bugReport, state, canTriage: false }];
			let reads = 0;
			server.use(
				http.get("*/admin/product-feedback", () => {
					reads += 1;
					return HttpResponse.json({
						content,
						page: 0,
						size: 20,
						totalElements: content.length,
						totalPages: content.length,
					});
				}),
			);
			vi.useFakeTimers({ toFake: ["setInterval", "clearInterval"] });
			const queryClient = renderRouteAt("/admin/feedback?status=IN_FLIGHT");
			try {
				await screen.findByText(bugReport.message, undefined, ROUTE_RENDER_WAIT);
				await waitFor(() => expect(queryClient.isFetching()).toBe(0));
				const initialReads = reads;
				content = [];
				await act(async () => vi.advanceTimersByTimeAsync(10_000));
				await screen.findByText("No reports in progress");
				expect(screen.queryByText(bugReport.message)).toBeNull();
				expect(reads).toBe(initialReads + 1);

				await act(async () => vi.advanceTimersByTimeAsync(30_000));
				expect(reads).toBe(initialReads + 1);
			} finally {
				queryClient.clear();
				vi.useRealTimers();
			}
		},
	);

	it("shows open feedback by default and asks for the status the filter selects", async () => {
		const closed = deferred();
		const requested = mockReports(closed.promise);
		const client = renderRouteAt("/admin/feedback");
		const user = userEvent.setup();

		await screen.findByText(bugReport.message, undefined, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(client.isFetching()).toBe(0));
		expect(screen.queryByRole("heading", { name: "Needs action" })).toBeNull();
		expect(screen.getByText("1 report waiting.")).not.toBeNull();
		expect(requested).toContain("OPEN");
		const open = within(screen.getByRole("article", { name: /Bug.*Grace Hopper/u }));
		await user.click(open.getByRole("button", { name: /^(?:Bug|Idea|General) from /u }));
		expect(screen.getByRole("link", { name: "grace@example.org" }).getAttribute("href")).toBe(
			"mailto:grace@example.org",
		);

		expect(open.getByText(bugReport.pagePath)).not.toBeNull();
		expect(screen.queryByText(resolvedNote.message)).toBeNull();

		await user.click(screen.getByRole("radio", { name: "Closed" }));
		try {
			await waitFor(() => expect(requested.at(-1)).toBe("RESOLVED"));
			expect(screen.queryByText(bugReport.message)).toBeNull();
			expect(screen.queryByText("1 report waiting.")).toBeNull();
			expect(screen.getByRole("list", { name: "Loading reports" })).not.toBeNull();
		} finally {
			closed.resolve();
		}
		await screen.findByText(resolvedNote.message);
		await user.click(screen.getByRole("button", { name: /^(?:Bug|Idea|General) from /u }));
		expect(screen.getByText(/Resolved by Ada Lovelace/u)).not.toBeNull();

		await user.click(screen.getByRole("radio", { name: "All" }));
		await screen.findByText(bugReport.message);
		expect(requested.at(-1)).toBe("ALL");
		expect(screen.getByText("2 pieces of feedback.")).not.toBeNull();
	});

	it("opens page 2 again when it exists again after its last report was resolved", async () => {
		const first = report("f1f1f1f1-0000-0000-0000-000000000011", "On page 1");
		let pages = [[first], [report("f1f1f1f1-0000-0000-0000-000000000012", "Last on page 2")]];
		server.use(
			http.get("*/admin/product-feedback", ({ request }) => {
				const index = Number(new URL(request.url).searchParams.get("page"));
				return HttpResponse.json({
					content: pages.slice(index, index + 1).flat(),
					page: index,
					size: 1,
					totalElements: pages.length,
					totalPages: pages.length,
				});
			}),
			http.patch("*/admin/product-feedback/:feedbackId", () => {
				pages = [[first]];
				return HttpResponse.json({ ...bugReport, resolvedAt: "2026-09-11T10:00:00.000Z" });
			}),
		);
		const client = testQueryClient({ staleTime: QUERY_STALE_TIME_MS });
		renderRouteAt("/admin/feedback", client);
		const user = userEvent.setup();
		await screen.findByText("On page 1", undefined, ROUTE_RENDER_WAIT);
		await user.click(screen.getByRole("button", { name: "Go to next page" }));
		await screen.findByText("Last on page 2");
		await user.click(await screen.findByRole("button", { name: /^(?:Bug|Idea|General) from /u }));
		await user.click(screen.getByRole("button", { name: "Mark resolved" }));
		await screen.findByText("On page 1");

		pages = [[first], [report("f1f1f1f1-0000-0000-0000-000000000013", "New on page 2")]];
		await client.refetchQueries({ type: "active" });
		await user.click(await screen.findByRole("button", { name: "Go to next page" }));

		await screen.findByText("New on page 2");
	});

	it("shows when a held report becomes public and what the model drafted", async () => {
		const held = {
			...bugReport,
			state: "HELD",
			route: "PUBLIC",
			visibility: "CAN_BECOME_PUBLIC",
			canTriage: false,
			allowPublic: true,
			// oxlint-disable-next-line no-restricted-properties -- the page counts the hold down against the wall clock.
			filedAfter: new Date(Date.now() + 5 * 60_000).toISOString(),
			draftTitle: "Practice page scrolls to the top when the filter changes",
			draftDescription: "Changing the team filter resets the scroll position.",
		} satisfies Wire<FeedbackItem>;
		server.use(
			http.get("*/admin/product-feedback", () =>
				HttpResponse.json({ content: [held], page: 0, size: 20, totalElements: 1, totalPages: 1 }),
			),
		);
		const queryClient = renderRouteAt("/admin/feedback?status=IN_FLIGHT");
		try {
			await userEvent
				.setup()
				.click(
					await screen.findByRole(
						"button",
						{ name: /^(?:Bug|Idea|General) from /u },
						ROUTE_RENDER_WAIT,
					),
				);
			await screen.findByText(held.draftTitle, undefined, ROUTE_RENDER_WAIT);
			expect(screen.getByText("Private for now")).not.toBeNull();
			expect(
				screen.getByText(/unless the reporter keeps it private or edits it\./u).textContent,
			).toMatch(
				/^It becomes a public issue at about \d{1,2}:\d{2} [ap]m \(in about [45] minutes\)/u,
			);
		} finally {
			queryClient.clear();
		}
	});

	it("updates both the inbox and the batch to file after resolving and reopening a report", async () => {
		const triaged = mockTriage();
		renderRouteAt("/admin/feedback");
		const user = userEvent.setup();

		const move = "1 report can move to the private repository.";
		await screen.findByText(move, undefined, ROUTE_RENDER_WAIT);
		await user.click(await screen.findByRole("button", { name: /^(?:Bug|Idea|General) from /u }));
		await user.click(await screen.findByRole("button", { name: "Mark resolved" }));
		await screen.findByText("No reports need your attention");
		await waitFor(() => expect(screen.queryByText(move)).toBeNull());
		await user.click(screen.getByRole("radio", { name: "Closed" }));
		await user.click(await screen.findByRole("button", { name: /^(?:Bug|Idea|General) from /u }));
		await user.click(await screen.findByRole("button", { name: "Reopen" }));
		await screen.findByText("No closed reports yet");
		await screen.findByText(move);
		expect(triaged).toStrictEqual([{ resolved: true }, { resolved: false }]);
	});
});
