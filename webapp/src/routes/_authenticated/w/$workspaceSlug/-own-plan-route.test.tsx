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
		await screen.findByRole("button", { name: "Done: First demo" }, ROUTE_RENDER_WAIT),
	);
	await user.click(await screen.findByRole("button", { name: "Undo" }));
	await waitFor(() => expect(undoDate).toBe(stamped.toISOString()));
	await screen.findByText("25 January 2027 · In the plan: 22 January 2027");
});

it("redirects the old workspace plan list to All plans", async () => {
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme", () => HttpResponse.json(workspaceListItem("acme"))),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("MEMBER"))),
		http.get("*/user/home/activity", () => HttpResponse.json({ hasNew: false })),
		...new ConversationFake("acme").handlers(),
		http.get("*/user/home/plans", () => HttpResponse.json({ plans: [], unavailable: [] })),
	);
	renderRouteAt("/w/acme/mentoring-plans");
	await screen.findByRole("heading", { name: "All plans" }, ROUTE_RENDER_WAIT);
});
