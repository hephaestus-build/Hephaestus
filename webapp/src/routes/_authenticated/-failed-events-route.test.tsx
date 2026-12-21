import { cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

import type { ConsumerDeadLetter, CursorPageDtoConsumerDeadLetter } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { problemType } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { ObserverStub } from "@/test/observers";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

const WORKSPACE_PAGE = "/w/acme/admin/integrations/failed-events";
const INSTANCE_PAGE = "/admin/failed-events";
const OVERVIEW_PAGE = "/w/acme/admin/integrations";

beforeAll(
	async () => loadRouteCode(WORKSPACE_PAGE, INSTANCE_PAGE, OVERVIEW_PAGE),
	ROUTE_RENDER_WAIT.timeout,
);

vi.mock("@/areas/connections/hooks/use-sync-events", () => ({ useSyncEvents: () => false }));
vi.mock(import("@/lib/toast"), async (importOriginal) => {
	const actual = await importOriginal();
	return { ...actual, toast: { ...actual.toast, success: vi.fn(), error: vi.fn() } };
});

const event: Wire<ConsumerDeadLetter> = {
	id: 4821,
	provider: "github",
	errorClass: "java.lang.IllegalStateException",
	receivedAt: "2026-11-01T08:00:00Z",
	failedAt: "2026-11-01T09:00:00Z",
};
const REPLAYED_AT = "2026-11-02T09:00:00Z";

/** Serves one console's dead letters by cursor, and records what the page sends to it. */
function serveEvents(path: string, pages: Record<string, Wire<CursorPageDtoConsumerDeadLetter>>) {
	const served = { pages, reads: [] as string[], replays: [] as string[] };
	server.use(
		http.get(path, ({ request }) => {
			const { searchParams } = new URL(request.url);
			served.reads.push(searchParams.toString());
			return HttpResponse.json(served.pages[searchParams.get("cursor") ?? "first"]);
		}),
		http.post(`${path}/:id/replays`, ({ params }) => {
			served.replays.push(String(params.id));
			served.pages = { first: { content: [] } };
			return HttpResponse.json({ ...event, replayedAt: REPLAYED_AT, replayedBy: 7 });
		}),
	);
	return served;
}

const WORKSPACE_API = "*/workspaces/acme/integrations/dead-letters";
const INSTANCE_API = "*/admin/integration/dead-letters";

const replayButton = async (id: number) =>
	screen.findByRole("button", { name: `Replay event ${id}` }, ROUTE_RENDER_WAIT);

beforeEach(() => {
	vi.stubGlobal("IntersectionObserver", ObserverStub);
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("ADMIN")),
		),
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () => HttpResponse.json([])),
	);
	return () => vi.unstubAllGlobals();
});

describe("workspace failed events route", () => {
	it("replays an event of this workspace and keeps its row, without claiming a success", async () => {
		const served = serveEvents(WORKSPACE_API, { first: { content: [event] } });
		renderRouteAt(WORKSPACE_PAGE);
		const user = userEvent.setup();

		await user.click(await replayButton(4821));

		await screen.findByText(/It has not failed again\./u);
		expect(served.replays).toStrictEqual(["4821"]);
		await waitFor(() => expect(served.reads).toHaveLength(2));
		// The list no longer holds the event, but the reader who replayed it still sees it.
		const row = screen.getByRole("row", { name: /GitHub event 4821/u });
		expect(within(row).queryByRole("button", { name: /^Replay event/u })).toBeNull();
		expect(toast.success).toHaveBeenCalledWith("Event 4821 waits to be handled again", {
			description: "If it fails again, this page says so.",
		});
		expect(document.activeElement?.textContent).toBe("GitHub event 4821");
	});

	it("says that a replayed event failed again and offers another replay", async () => {
		serveEvents(WORKSPACE_API, {
			first: { content: [{ ...event, failedAt: "2026-11-03T09:00:00Z", replayedAt: REPLAYED_AT }] },
		});
		renderRouteAt(WORKSPACE_PAGE);

		await replayButton(4821);

		screen.getByText("Failed again");
	});

	it("reads the next page with the cursor of the page before", async () => {
		const served = serveEvents(WORKSPACE_API, {
			first: { content: [event], nextCursor: "4821" },
			"4821": { content: [{ ...event, id: 4907 }] },
		});
		renderRouteAt(WORKSPACE_PAGE);
		await replayButton(4821);

		await userEvent.setup().click(screen.getByRole("button", { name: "View more failed events" }));

		await replayButton(4907);
		await replayButton(4821);
		expect(served.reads).toStrictEqual(["size=50", "size=50&cursor=4821"]);
	});

	it("says that an event is gone when someone else replayed it first", async () => {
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
		expect(toast.error).toHaveBeenCalledWith("Event 4821 is no longer a failed event", {
			description: "Someone else replayed it, or Hephaestus deleted it after 30 days.",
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
		expect(screen.queryByRole("link", { name: "Review failed events" })).toBeNull();
	});
});

describe("instance failed events route", () => {
	beforeEach(() => {
		server.use(
			http.get("*/admin/settings", () =>
				HttpResponse.json({ silentModeEngaged: false, etag: '"0"' }),
			),
		);
	});

	it("replays an installation event at the instance address", async () => {
		const served = serveEvents(INSTANCE_API, { first: { content: [event] } });
		renderRouteAt(INSTANCE_PAGE);

		await userEvent.setup().click(await replayButton(4821));

		await screen.findByText(/It has not failed again\./u);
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
