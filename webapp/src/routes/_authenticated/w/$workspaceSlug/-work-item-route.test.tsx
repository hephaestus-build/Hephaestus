import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, expect, it, vi } from "vitest";

import { getWorkItemQueryKey } from "@/api/@tanstack/react-query.gen";
import type { GetWorkItemResponse } from "@/api/types.gen";
import { server } from "@/mocks/server";
import { WORK_LOG } from "@/stories/activity-story-data";
import { pull, issue, thread } from "@/stories/integrations/examples";
import { ObserverStub } from "@/test/observers";
import {
	loadRouteCode,
	ROUTE_RENDER_WAIT,
	renderRouteAt,
	renderRouteAtWithRouter,
} from "@/test/router-harness";

const timeline = "/w/acme/work?view=workspace&list=timeline";
const page = "/w/acme/work/items/901";
const path = "*/workspaces/:workspaceSlug/work/items/:itemId";
const request = { id: "901", kind: pull.kind, reference: pull };
const bug = { id: "902", kind: issue.kind, reference: issue };
const queryKey = getWorkItemQueryKey({ path: { workspaceSlug: "acme", itemId: request.id } });
const reviewId = "6a3f581d-338a-473c-9037-28ca4c36c17a";
const detail = {
	outcome: {
		reviewId,
		recordedAt: new Date("2026-10-19T13:32:00Z"),
		resultIds: ["14ba0646-d504-483f-af7d-a09ad34b2c31", "430a6fac-22ab-4c0c-ba8d-4c75f5a569a8"],
		counts: { NOT_MET: 1, MET: 1 },
	},
	item: request,
	asOf: new Date("2026-10-19T13:40:00Z"),
	relations: [{ kind: "CLOSES", item: bug }],
} satisfies GetWorkItemResponse;

function readItems(reads: string[]) {
	return http.get(path, ({ params }) => {
		reads.push(`${String(params.workspaceSlug)}/${String(params.itemId)}`);
		if (params.itemId === bug.id) {
			return HttpResponse.json({ ...detail, item: bug, relations: [], outcome: null });
		}
		return HttpResponse.json(detail);
	});
}

beforeAll(async () => loadRouteCode(timeline, page), ROUTE_RENDER_WAIT.timeout);

it("reads the admitted item on demand and follows its peer in the same workspace", async () => {
	vi.stubGlobal("IntersectionObserver", ObserverStub);
	const reads: string[] = [];
	server.use(
		http.get("*/workspaces/acme/activity/facets", () =>
			HttpResponse.json({ teams: [], repositories: [] }),
		),
		http.get("*/workspaces/acme/activity/work", () =>
			HttpResponse.json({
				content: [
					{
						...WORK_LOG[0],
						work: { ...WORK_LOG[0]?.work, reference: pull },
						itemId: request.id,
						hasLinkedWork: true,
					},
					{ ...WORK_LOG[1], itemId: "903", hasLinkedWork: false },
				],
			}),
		),
		readItems(reads),
	);
	const { router, queryClient } = renderRouteAtWithRouter(timeline);
	const trigger = await screen.findByRole(
		"link",
		{ name: /^Linked work for /u },
		ROUTE_RENDER_WAIT,
	);
	expect(reads).toStrictEqual([]);
	const user = userEvent.setup();
	await user.click(trigger);
	const panel = within(
		await screen.findByRole("dialog", { name: /Save the last stop/u }, ROUTE_RENDER_WAIT),
	);
	expect(panel.getByRole("link", { name: "Open as page" }).getAttribute("href")).toBe(page);
	const review = new URL(panel.getByRole<HTMLAnchorElement>("link", { name: "Open review" }).href);
	expect(review.pathname).toBe("/w/acme/practices");
	expect(review.searchParams.get("view")).toBe("yours");
	expect(review.searchParams.get("detail")).toContain(`review:${reviewId}`);
	expect(panel.getByRole("list", { name: "Observations in this review" }).textContent).toContain(
		"1 not met",
	);
	await user.click(panel.getByRole("link", { name: /Closes.*#41/u }));
	await screen.findByRole(
		"heading",
		{ level: 1, name: /Saved stops disappear/u },
		ROUTE_RENDER_WAIT,
	);
	expect(screen.queryByRole("link", { name: "Open review" })).toBeNull();
	expect(router.state.location.pathname).toBe("/w/acme/work/items/902");
	expect(reads).toStrictEqual(["acme/901", "acme/902"]);
	await waitFor(() => expect(queryClient.getQueryData(queryKey)).toBeUndefined());
});

it("removes the previous title and all peers when access is refused", async () => {
	server.use(http.get(path, () => HttpResponse.json(detail)));
	const client = renderRouteAt(page);
	await screen.findByRole("link", { name: /Closes.*#41/u }, ROUTE_RENDER_WAIT);
	await screen.findByRole("link", { name: "Open review" }, ROUTE_RENDER_WAIT);
	server.use(http.get(path, () => new HttpResponse(null, { status: 404 })));
	await act(async () => {
		await client.invalidateQueries({ queryKey });
	});
	await waitFor(() => expect(client.getQueryData(queryKey)).toBeUndefined());
	expect(
		screen.queryByText(
			/Save the last stop|Saved stops disappear|Linked work|Your latest review|Open review/u,
		),
	).toBeNull();
});

it("removes a discussion when the reader can still open the item but no longer read the messages", async () => {
	const threadTs = "1792411200.000100";
	const message = {
		ts: threadTs,
		sentAt: new Date("2026-10-19T12:00:00Z"),
		author: "Ali",
		reply: false,
		edited: false,
		text: "I can reproduce it offline.",
		details: {
			observedAt: detail.asOf,
			reactions: { eyes: 2 },
			files: [{ type: "png", bytes: 860 }],
		},
	};
	const item = { id: request.id, kind: thread.kind, reference: thread };
	const current = {
		item,
		asOf: detail.asOf,
		relations: [],
		discussion: { threadTs, partial: false, messages: [message] },
	} satisfies GetWorkItemResponse;
	server.use(http.get(path, () => HttpResponse.json(current)));
	const client = renderRouteAt(page);
	await screen.findByText(message.text, {}, ROUTE_RENDER_WAIT);
	screen.getByText("860 bytes · png");
	server.use(http.get(path, () => HttpResponse.json({ ...current, discussion: null })));
	await act(async () => {
		await client.invalidateQueries({ queryKey });
	});
	await waitFor(() => expect(screen.queryByText(message.text)).toBeNull());
	expect(screen.queryByText("Current discussion")).toBeNull();
	expect(screen.getByRole("heading", { level: 1 }).textContent).toContain(thread.title);
});
