import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http, type PathParams } from "msw";
import { beforeAll, describe, expect, it } from "vitest";

import type {
	CheckIn,
	CreateCheckInRequest,
	UpdateCheckInRequest,
} from "@tumaet/hephaestus-sdk/generated/types.gen";
import type { Wire } from "@/lib/dates";
import { server } from "@/mocks/server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/our-work"), ROUTE_RENDER_WAIT.timeout);

const ACTIVE: Wire<CheckIn> = {
	id: "8f0c2b52-3a4e-4d0e-9a0b-1c2d3e4f5a60",
	state: "ACTIVE",
	aboutGoal: false,
	weekday: "MONDAY",
	localTime: "09:00",
	timeZone: "Europe/Berlin",
	nextOccurrenceAt: "2026-12-07T08:00:00Z",
	revision: 2,
};

/** A check-in server: it keeps the list and the bodies it received, and refuses as told. */
function serve(
	checkIns: Wire<CheckIn>[],
	{ goal = false, refuse }: { goal?: boolean; refuse?: { status: number; code?: string } } = {},
) {
	const creates: CreateCheckInRequest[] = [];
	const updates: UpdateCheckInRequest[] = [];
	const refusal = () => {
		if (refuse === undefined) {
			return;
		}
		const label = refuse.code === undefined ? {} : { label: { code: refuse.code, text: "" } };
		return HttpResponse.json(
			{ status: refuse.status, title: "Refused", ...label },
			{ status: refuse.status },
		);
	};
	server.use(
		// The page needs no workspace.
		http.get("*/workspaces", () => HttpResponse.json([])),
		http.get("*/user/personal-goal", () =>
			HttpResponse.json(goal ? { revision: 1, words: "Review smaller changes" } : { revision: 0 }),
		),
		http.get("*/user/check-ins", () => HttpResponse.json(checkIns)),
		http.post<PathParams, CreateCheckInRequest>("*/user/check-ins", async ({ request }) => {
			const body = await request.json();
			creates.push(body);
			const created: Wire<CheckIn> = {
				id: "new-id",
				state: "ACTIVE",
				aboutGoal: body.aboutGoal,
				weekday: body.weekday,
				localTime: body.localTime,
				timeZone: body.timeZone,
				nextOccurrenceAt: "2026-12-14T08:00:00Z",
				revision: 0,
			};
			return refusal() ?? HttpResponse.json(created, { status: 201 });
		}),
		http.patch<{ checkInId: string }, UpdateCheckInRequest>(
			"*/user/check-ins/:checkInId",
			async ({ request, params }) => {
				const body = await request.json();
				updates.push(body);
				const shown = checkIns.find(({ id }) => id === params.checkInId) ?? ACTIVE;
				// A paused check-in has no next occurrence.
				const updated = {
					...shown,
					nextOccurrenceAt: undefined,
					state: body.state,
					revision: body.revision + 1,
				};
				return refusal() ?? HttpResponse.json(updated);
			},
		),
	);
	return { creates, updates };
}

async function section() {
	renderRouteAt("/our-work");
	const region = await screen.findByRole("region", { name: "Check-ins" }, ROUTE_RENDER_WAIT);
	return within(region);
}

describe("check-ins on Our work", () => {
	it("pauses an active check-in at its revision, and Resume is its reverse", async () => {
		const received = serve([ACTIVE]);
		const checkIns = await section();
		await userEvent.click(await checkIns.findByRole("button", { name: "Pause" }));
		await checkIns.findByRole("button", { name: "Resume" });
		expect(received.updates).toStrictEqual([{ state: "PAUSED", revision: 2 }]);
		checkIns.getByText("Paused. Resume it to make it active again.");
	});

	it("adds a check-in with one request id and shows the next occurrence the server returns", async () => {
		const received = serve([]);
		const checkIns = await section();
		await userEvent.click(await checkIns.findByRole("button", { name: "Add check-in" }));
		await checkIns.findByText(/^Next: /u);
		expect(received.creates).toHaveLength(1);
		expect(received.creates[0]).toMatchObject({
			weekday: "MONDAY",
			localTime: "09:00",
			aboutGoal: false,
		});
		expect(received.creates[0]?.requestId).toMatch(/^[0-9a-f-]{36}$/u);
	});

	it.each([
		[409, "check-in.rejected.stale-revision", "This check-in changed somewhere else"],
		[409, "check-in.rejected.stopped", "This check-in is stopped"],
		[404, undefined, "This check-in is no longer available"],
		[503, undefined, "Your change was not saved"],
	])("names a %i %s refusal of a change", async (status, code, title) => {
		serve([ACTIVE], { refuse: { status, code } });
		const checkIns = await section();
		await userEvent.click(await checkIns.findByRole("button", { name: "Pause" }));
		await checkIns.findByText(title);
	});

	it("says nothing was added when the goal is gone, and offers no goal follow-up", async () => {
		serve([], { goal: true, refuse: { status: 409, code: "check-in.rejected.no-goal" } });
		const checkIns = await section();
		await userEvent.click(
			await checkIns.findByRole("checkbox", { name: "Follow up on your goal" }),
		);
		serve([], { goal: false, refuse: { status: 409, code: "check-in.rejected.no-goal" } });
		await userEvent.click(checkIns.getByRole("button", { name: "Add check-in" }));
		await checkIns.findByText("You have no goal to check in on");
		await waitFor(() => expect(checkIns.queryByRole("checkbox")).toBeNull());
	});
});
