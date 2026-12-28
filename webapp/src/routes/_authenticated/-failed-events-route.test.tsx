import { notifyManager } from "@tanstack/react-query";
import { act, cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it, onTestFinished, vi } from "vitest";

import type { FailedEvent, CursorPageDtoFailedEvent, WorkspaceProviders } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { problemType } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { QUERY_STALE_TIME_MS } from "@/runtime/tanstack-query/query-defaults";
import { deferred } from "@/test/async";
import { ConversationFake } from "@/test/conversation-server";
import { ObserverStub } from "@/test/observers";
import {
	loadRouteCode,
	ROUTE_RENDER_WAIT,
	renderRouteAt,
	testQueryClient,
} from "@/test/router-harness";

const WORKSPACE_PAGE = "/w/acme/integrations/failed-events";
const INSTANCE_PAGE = "/admin/workspaces/access";
const OLD_INSTANCE_PAGE = "/admin/failed-events";
const OVERVIEW_PAGE = "/w/acme/integrations";

beforeAll(
	async () => loadRouteCode(WORKSPACE_PAGE, INSTANCE_PAGE, OLD_INSTANCE_PAGE, OVERVIEW_PAGE),
	ROUTE_RENDER_WAIT.timeout,
);

vi.mock(import("@/lib/toast"), async (importOriginal) => {
	const actual = await importOriginal();
	return { ...actual, toast: { ...actual.toast, success: vi.fn(), error: vi.fn() } };
});

const event: Wire<FailedEvent> = {
	id: 4821,
	provider: "GITHUB",
	errorClass: "java.lang.IllegalStateException",
	receivedAt: "2026-11-01T08:00:00Z",
	failedAt: "2026-11-01T09:00:00Z",
};
const REPLAYED_AT = "2026-11-02T09:00:00Z";

/** Serves one console's failed events by cursor, and records what the page sends to it. */
function serveEvents(path: string, pages: Record<string, Wire<CursorPageDtoFailedEvent>>) {
	const served = {
		pages,
		reads: [] as string[],
		replays: [] as string[],
		afterReplay: [] as Wire<FailedEvent>[],
	};
	server.use(
		http.get(path, ({ request }) => {
			const { searchParams } = new URL(request.url);
			served.reads.push(searchParams.toString());
			return HttpResponse.json(served.pages[searchParams.get("cursor") ?? "first"]);
		}),
		http.post(`${path}/:id/replays`, ({ params }) => {
			served.replays.push(String(params.id));
			served.pages = { first: { content: served.afterReplay } };
			return HttpResponse.json({
				...event,
				id: Number(params.id),
				replayedAt: REPLAYED_AT,
				replayedBy: 7,
			});
		}),
	);
	return served;
}

const WORKSPACE_API = "*/workspaces/acme/failed-events";
const INSTANCE_API = "*/admin/failed-events";

const replayButton = async (id: number) =>
	screen.findByRole("button", { name: `Replay event ${id}` }, ROUTE_RENDER_WAIT);

beforeEach(() => {
	vi.stubGlobal("IntersectionObserver", ObserverStub);
	server.use(
		...new ConversationFake().handlers(),
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("ADMIN")),
		),
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug", () => HttpResponse.json(workspaceListItem("acme"))),
	);
	return () => vi.unstubAllGlobals();
});

describe("workspace failed events route", () => {
	it("replays an event of this workspace and keeps its row, without claiming a success", async () => {
		const served = serveEvents(WORKSPACE_API, { first: { content: [event] } });
		served.afterReplay = [{ ...event, id: 4907 }];
		renderRouteAt(WORKSPACE_PAGE);
		const user = userEvent.setup();

		await user.click(await replayButton(4821));

		await screen.findByText("Replayed", { exact: true });
		expect(served.replays).toStrictEqual(["4821"]);
		// Only the read after the replay holds event 4907, and it no longer holds event 4821.
		await screen.findByRole("row", { name: /GitHub event 4907/u });
		const row = screen.getByRole("row", { name: /GitHub event 4821/u });
		expect(within(row).queryByRole("button", { name: /^Replay event/u })).toBeNull();
		expect(toast.success).toHaveBeenCalledWith("Event 4821 waits to be handled again", {
			description: "If it fails again, this page says so.",
		});
		expect(document.activeElement?.textContent).toMatch(/^Replayed/u);
	});

	it("says that a replayed event failed again and offers another replay", async () => {
		serveEvents(WORKSPACE_API, {
			first: { content: [{ ...event, failedAt: "2026-11-03T09:00:00Z", replayedAt: REPLAYED_AT }] },
		});
		renderRouteAt(WORKSPACE_PAGE);

		await replayButton(4821);

		screen.getByText("Failed again");
	});

	it("marks an event that fails again after its replay", async () => {
		const served = serveEvents(WORKSPACE_API, { first: { content: [event] } });
		renderRouteAt(WORKSPACE_PAGE);
		const replay = await replayButton(4821);
		vi.useFakeTimers({ shouldAdvanceTime: true });
		onTestFinished(() => {
			vi.useRealTimers();
		});

		await userEvent.setup({ advanceTimers: vi.advanceTimersByTime }).click(replay);
		await screen.findByText("Replayed", { exact: true });
		await waitFor(() => expect(served.reads).toHaveLength(2));
		served.pages = {
			first: { content: [{ ...event, failedAt: "2026-11-03T09:00:00Z", replayedAt: REPLAYED_AT }] },
		};
		await act(async () => vi.advanceTimersByTimeAsync(15_000));

		await screen.findByText("Failed again");
		await replayButton(4821);
	});

	it("finds an event that fails again behind the pages that are left", async () => {
		const failedAgain = { ...event, id: 4907, replayedAt: REPLAYED_AT };
		const served = serveEvents(WORKSPACE_API, {
			first: { content: [event], nextCursor: "4821" },
			"4821": { content: [{ ...event, id: 4907 }] },
		});
		served.afterReplay = [event];
		renderRouteAt(WORKSPACE_PAGE);
		await replayButton(4821);
		await userEvent.setup().click(screen.getByRole("button", { name: "Show more failed events" }));
		const replay = await replayButton(4907);
		vi.useFakeTimers({ shouldAdvanceTime: true });
		onTestFinished(() => {
			vi.useRealTimers();
		});

		await userEvent.setup({ advanceTimers: vi.advanceTimersByTime }).click(replay);
		await screen.findByText("Replayed", { exact: true });
		// The shorter list fits one page, so the button for the next page leaves.
		await waitFor(() =>
			expect(screen.queryByRole("button", { name: "Show more failed events" })).toBeNull(),
		);
		served.pages = {
			first: { content: [event], nextCursor: "4821" },
			"4821": { content: [{ ...failedAgain, failedAt: "2026-11-03T09:00:00Z" }] },
		};
		await act(async () => vi.advanceTimersByTimeAsync(15_000));

		await screen.findByText("Failed again");
	});

	it("stops reading the list after a replay when the reader loses access", async () => {
		serveEvents(WORKSPACE_API, { first: { content: [event] } });
		renderRouteAt(WORKSPACE_PAGE);
		const replay = await replayButton(4821);
		vi.useFakeTimers({ shouldAdvanceTime: true });
		onTestFinished(() => {
			vi.useRealTimers();
		});
		await userEvent.setup({ advanceTimers: vi.advanceTimersByTime }).click(replay);
		await screen.findByText("Replayed", { exact: true });
		let refusedReads = 0;
		server.use(
			http.get(WORKSPACE_API, () => {
				refusedReads += 1;
				return HttpResponse.json({ status: 404 }, { status: 404 });
			}),
		);

		await act(async () => vi.advanceTimersByTimeAsync(15_000));
		await waitFor(() => expect(screen.queryByRole("table")).toBeNull());
		await act(async () => vi.advanceTimersByTimeAsync(45_000));

		expect(refusedReads).toBe(1);
	});

	it("reads the next page with the cursor of the page before", async () => {
		const served = serveEvents(WORKSPACE_API, {
			first: { content: [event], nextCursor: "4821" },
			"4821": { content: [{ ...event, id: 4907 }] },
		});
		renderRouteAt(WORKSPACE_PAGE);
		await replayButton(4821);

		await userEvent.setup().click(screen.getByRole("button", { name: "Show more failed events" }));

		await replayButton(4907);
		await replayButton(4821);
		expect(served.reads).toStrictEqual(["size=50", "size=50&cursor=4821"]);
	});

	it("reads the integrations and the workspace that the app shows around it once a minute", async () => {
		vi.useFakeTimers();
		onTestFinished(() => {
			vi.useRealTimers();
		});
		serveEvents(WORKSPACE_API, { first: { content: [event] } });
		const reads: string[] = [];
		server.use(
			http.get("*/workspaces/acme/connections/catalog", () => {
				reads.push("catalog");
				return HttpResponse.json([]);
			}),
			http.get("*/workspaces/acme", () => {
				reads.push("workspace");
				return HttpResponse.json(workspaceListItem("acme"));
			}),
		);
		renderRouteAt(WORKSPACE_PAGE);
		// Unlike Testing Library's queries, this wait also advances the fake timers.
		await vi.waitFor(
			() => screen.getByRole("button", { name: "Replay event 4821" }),
			ROUTE_RENDER_WAIT,
		);
		await act(async () => vi.advanceTimersByTimeAsync(1000));
		expect(new Set(reads)).toStrictEqual(new Set(["catalog", "workspace"]));

		reads.length = 0;
		await act(async () => vi.advanceTimersByTimeAsync(50_000));
		expect(reads).toStrictEqual([]);
		await act(async () => vi.advanceTimersByTimeAsync(10_000));
		expect(reads.sort()).toStrictEqual(["catalog", "workspace"]);
	});

	it("does not claim why an event is gone when the server no longer finds it", async () => {
		const served = serveEvents(WORKSPACE_API, { first: { content: [event] } });
		server.use(
			http.post(`${WORKSPACE_API}/:id/replays`, () => {
				served.pages = { first: { content: [] } };
				return HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 });
			}),
		);
		renderRouteAt(WORKSPACE_PAGE);

		await userEvent.setup().click(await replayButton(4821));

		await screen.findByRole("heading", { name: "No failed events" });
		expect(toast.error).toHaveBeenCalledWith("We could not replay event 4821", {
			description: "It is no longer a failed event, or you no longer have access to it.",
		});
	});

	it("shows no event when the server refuses the read", async () => {
		server.use(http.get(WORKSPACE_API, () => HttpResponse.json({ status: 403 }, { status: 403 })));
		renderRouteAt(WORKSPACE_PAGE);

		await screen.findByText("You do not have access to failed events", {}, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("table")).toBeNull();
	});
});

describe("integrations overview", () => {
	beforeEach(() => {
		server.use(http.get("*/workspaces/acme/notices", () => HttpResponse.json([])));
	});

	it("leads to the failed events only while the workspace has one", async () => {
		const served = serveEvents(WORKSPACE_API, { first: { content: [event] } });
		renderRouteAt(OVERVIEW_PAGE);

		const link = await screen.findByRole(
			"link",
			{ name: "Review failed events" },
			ROUTE_RENDER_WAIT,
		);
		expect(link.getAttribute("href")).toBe(WORKSPACE_PAGE);
		expect(served.reads).toStrictEqual(["size=1"]);

		cleanup();
		served.pages = { first: { content: [] } };
		renderRouteAt(OVERVIEW_PAGE);
		await screen.findByRole("heading", { name: "Integrations" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(served.reads).toHaveLength(2));
		// A late warning has this long to appear.
		await expect(screen.findByRole("link", { name: "Review failed events" })).rejects.toThrow(
			/Unable to find/u,
		);
	});

	it("says that the check failed instead of showing nothing, and checks again", async () => {
		server.use(http.get(WORKSPACE_API, () => HttpResponse.json({ status: 503 }, { status: 503 })));
		renderRouteAt(OVERVIEW_PAGE);

		await screen.findByText("We could not check for failed events", {}, ROUTE_RENDER_WAIT);
		serveEvents(WORKSPACE_API, { first: { content: [event] } });
		await userEvent.setup().click(screen.getByRole("button", { name: "Retry" }));

		await screen.findByRole("link", { name: "Review failed events" });
		expect(screen.queryByText("We could not check for failed events")).toBeNull();
	});

	it("keeps the warning through an outage, but not after a refusal", async () => {
		serveEvents(WORKSPACE_API, { first: { content: [event] } });
		const queryClient = testQueryClient();
		const readAgainWith = async (status: number) => {
			server.use(http.get(WORKSPACE_API, () => HttpResponse.json({ status }, { status })));
			await act(async () => {
				await queryClient.invalidateQueries();
				// TanStack Query tells React about a settled read later, in the order of this queue.
				const told = deferred();
				notifyManager.schedule(() => told.resolve());
				await told.promise;
			});
		};
		renderRouteAt(OVERVIEW_PAGE, queryClient);
		await screen.findByRole("link", { name: "Review failed events" }, ROUTE_RENDER_WAIT);

		await readAgainWith(503);
		screen.getByRole("link", { name: "Review failed events" });

		await readAgainWith(404);
		await waitFor(() =>
			expect(screen.queryByRole("link", { name: "Review failed events" })).toBeNull(),
		);

		await readAgainWith(503);
		await screen.findByText("We could not check for failed events");
		expect(screen.queryByRole("link", { name: "Review failed events" })).toBeNull();
	});

	it("ends the warning on the overview after the replay", async () => {
		serveEvents(WORKSPACE_API, { first: { content: [event] } });
		// The app keeps a read fresh for a while, so only the replay can make the overview read again.
		renderRouteAt(OVERVIEW_PAGE, testQueryClient({ staleTime: QUERY_STALE_TIME_MS }));
		const user = userEvent.setup();
		await user.click(
			await screen.findByRole("link", { name: "Review failed events" }, ROUTE_RENDER_WAIT),
		);
		await user.click(await replayButton(4821));
		await screen.findByText("Replayed", { exact: true });

		await user.click(screen.getByRole("button", { name: "Back" }));

		await screen.findByRole("heading", { name: "Integrations" }, ROUTE_RENDER_WAIT);
		await waitFor(() =>
			expect(screen.queryByRole("link", { name: "Review failed events" })).toBeNull(),
		);
	});
});

describe("instance failed events route", () => {
	beforeEach(() => {
		server.use(
			http.get("*/admin/settings/silent-mode", () =>
				HttpResponse.json({ engaged: false, etag: '"0"' }),
			),
			http.get("*/workspaces/providers", () =>
				HttpResponse.json({
					available: [{ kind: "GITHUB", setupUrl: "https://github.example/setup" }],
					creationPolicy: "ADMIN_ONLY",
				} satisfies WorkspaceProviders),
			),
		);
	});

	it("replays an installation event at the instance address", async () => {
		const served = serveEvents(INSTANCE_API, { first: { content: [event] } });
		renderRouteAt(OLD_INSTANCE_PAGE);

		await userEvent.setup().click(await replayButton(4821));

		await screen.findByText("Replayed", { exact: true });
		expect(served.replays).toStrictEqual(["4821"]);
	});

	it("asks for a fresh sign-in when the replay needs one", async () => {
		serveEvents(INSTANCE_API, { first: { content: [event] } });
		server.use(
			http.post(`${INSTANCE_API}/:id/replays`, () =>
				HttpResponse.json(
					{ status: 403, type: problemType("step-up-required"), maxAgeSeconds: 300 },
					{ status: 403 },
				),
			),
		);
		renderRouteAt(INSTANCE_PAGE);

		await userEvent.setup().click(await replayButton(4821));

		await screen.findByRole("dialog", { name: "Confirm access" });
		expect(toast.error).not.toHaveBeenCalled();
	});

	it("keeps an event failed when the server could not record its replay", async () => {
		serveEvents(INSTANCE_API, { first: { content: [event] } });
		server.use(
			http.post(`${INSTANCE_API}/:id/replays`, () =>
				HttpResponse.json(
					{ status: 503, detail: "The replay could not be recorded." },
					{ status: 503 },
				),
			),
		);
		renderRouteAt(INSTANCE_PAGE);

		await userEvent.setup().click(await replayButton(4821));

		await waitFor(() =>
			expect(toast.error).toHaveBeenCalledWith("We could not replay event 4821", {
				description: "The replay could not be recorded.",
			}),
		);
		await replayButton(4821);
	});
});
