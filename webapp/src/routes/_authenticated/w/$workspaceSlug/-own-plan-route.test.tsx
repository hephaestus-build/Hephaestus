import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { expect, it } from "vitest";

import { OWN_PLAN, ownPlanWith } from "@/areas/mentor/plans/fixtures";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { ConversationFake } from "@/test/conversation-server";
import { ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

it("keeps a moved step's date after Done and Undo", async () => {
	const plan = ownPlanWith({ status: "OPEN", daysLater: 3, date: "2027-01-25" });
	const stamped = new Date("2027-01-22T13:00:00Z");
	const path = `*/workspaces/acme/mentoring-plans/${plan.id}`;
	const donePath = `${path}/milestones/first-demo/done`;
	let undoDate: string | null = null;
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme", () => HttpResponse.json(workspaceListItem("acme"))),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("MEMBER"))),
		http.get("*/user/home/activity", () => HttpResponse.json({ hasNew: false })),
		...new ConversationFake("acme").handlers(),
		http.get(path, () => HttpResponse.json(plan)),
		http.put(donePath, () =>
			HttpResponse.json(
				ownPlanWith({
					status: "DONE",
					daysLater: 3,
					date: "2027-01-25",
					doneAt: stamped,
				}),
			),
		),
		http.delete(donePath, ({ request }) => {
			undoDate = new URL(request.url).searchParams.get("doneAt");
			return HttpResponse.json(plan);
		}),
	);
	const user = userEvent.setup();
	renderRouteAt(`/w/acme/plans/${OWN_PLAN.id}?step=first-demo`);
	await user.click(
		await screen.findByRole("button", { name: "Done (First demo)" }, ROUTE_RENDER_WAIT),
	);
	await user.click(await screen.findByRole("button", { name: "Undo (First demo)" }));
	await waitFor(() => expect(undoDate).toBe(stamped.toISOString()));
	await screen.findByText("25 January 2027");
	await screen.findByText(/3 days later than the plan’s 22 January 2027/u);
});

it("shows a contact the plan and omits the personal milestone controls", async () => {
	const plan = { ...OWN_PLAN, inAudience: false, youAreContact: true, ownMilestones: [] };
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme", () => HttpResponse.json(workspaceListItem("acme"))),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("MEMBER"))),
		http.get("*/user/home/activity", () => HttpResponse.json({ hasNew: false })),
		...new ConversationFake("acme").handlers(),
		http.get(`*/workspaces/acme/mentoring-plans/${plan.id}`, () => HttpResponse.json(plan)),
	);
	renderRouteAt(`/w/acme/plans/${plan.id}`);
	await screen.findByRole("button", { name: "Take my name off" }, ROUTE_RENDER_WAIT);
	expect(screen.queryByRole("button", { name: /Done \(/u })).toBeNull();
});
