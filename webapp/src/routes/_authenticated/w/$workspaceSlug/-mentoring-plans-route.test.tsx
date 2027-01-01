import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it } from "vitest";

import type { OwnMentoringPlan, SetOwnMilestoneRequest } from "@/api/types.gen";
import { OWN_PLAN, ownPlanWith } from "@/areas/mentoring/plans/fixtures";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { ConversationFake } from "@/test/conversation-server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

const PAGE = "/w/acme/mentoring-plans";
const API = "*/workspaces/acme/mentoring-plans";

beforeAll(async () => loadRouteCode(PAGE), ROUTE_RENDER_WAIT.timeout);

interface Held {
	plans: OwnMentoringPlan[];
	/** Every change that the page sent, with the key of its milestone. */
	changes: [unknown, SetOwnMilestoneRequest][];
}

/** The server's side of the page: it stores the whole change of a milestone and answers with the plan. */
function serve(...plans: OwnMentoringPlan[]): Held {
	const held: Held = { plans, changes: [] };
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme", () => HttpResponse.json(workspaceListItem("acme"))),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("MEMBER")),
		),
		http.get(API, () => HttpResponse.json(held.plans)),
		http.put<{ planId: string; milestone: string }, SetOwnMilestoneRequest>(
			`${API}/:planId/milestones/:milestone`,
			async ({ params, request }) => {
				const { status, daysLater } = await request.json();
				held.changes.push([params.milestone, { status, daysLater }]);
				held.plans = held.plans.map((own) => ({
					...own,
					ownMilestones: own.ownMilestones.map((milestone) =>
						milestone.milestone === params.milestone
							? {
									...milestone,
									status,
									daysLater,
									date: new Date(Date.parse(milestone.planDate) + daysLater * 86_400_000)
										.toISOString()
										.slice(0, 10),
								}
							: milestone,
					),
				}));
				const changed = held.plans.find(({ id }) => id === params.planId);
				return changed === undefined
					? HttpResponse.json({ title: "Not found", status: 404 }, { status: 404 })
					: HttpResponse.json(changed);
			},
		),
		http.delete(`${API}/:planId/contact`, () => {
			held.plans = [];
			return new HttpResponse(null, { status: 204 });
		}),
		...new ConversationFake("acme").handlers(),
	);
	return held;
}

const button = async (name: string) => screen.findByRole("button", { name }, ROUTE_RENDER_WAIT);

describe("a person's own Mentoring Plans", () => {
	it("leaves the Conversation and Feedback tabs to the person, because opening one records a read", async () => {
		serve(ownPlanWith({ daysLater: 0, date: "2027-01-22" }));
		// Feedback is a tab only where the workspace reviews practices.
		const reviewed = workspaceListItem("acme", { practicesEnabled: true });
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([reviewed])),
			http.get("*/workspaces/acme", () => HttpResponse.json(reviewed)),
		);
		renderRouteAt(PAGE);
		const tabs = within(
			await screen.findByRole("navigation", { name: "Mentoring" }, ROUTE_RENDER_WAIT),
		);
		const conversation = await tabs.findByRole("link", { name: "Conversation" }, ROUTE_RENDER_WAIT);
		expect(conversation.dataset.agentConfirm).toBe(
			"Opens your conversation with Hephaestus and marks its answers read.",
		);
		expect(tabs.getByRole("link", { name: "Feedback" }).dataset.agentConfirm).toBe(
			"Opens your feedback and records that you have seen it.",
		);
		expect(tabs.getByRole("link", { name: "Plans" }).dataset.agentConfirm).toBeUndefined();
	});

	it("marks a milestone as done, and Undo puts back what was there before", async () => {
		const held = serve(ownPlanWith({ daysLater: 3, date: "2027-01-25" }));
		const user = userEvent.setup();
		renderRouteAt(PAGE);
		await user.click(await button("Mark as done (First demo)"));

		await screen.findByText("“First demo” is done");
		// The button of the milestone keeps the focus under its new name.
		expect(document.activeElement).toBe(await button("Mark as not done (First demo)"));
		await user.click(screen.getByRole("button", { name: "Undo" }));
		await button("Mark as done (First demo)");
		expect(held.changes).toStrictEqual([
			["first-demo", { status: "DONE", daysLater: 3 }],
			["first-demo", { status: "OPEN", daysLater: 3 }],
		]);
	});

	it("leaves a milestone out and brings it back, and the focus stays at the milestone", async () => {
		const held = serve(OWN_PLAN);
		const user = userEvent.setup();
		renderRouteAt(PAGE);
		await user.click(await button("Leave out (First demo)"));

		const bringBack = await button("Bring back (First demo)");
		await waitFor(() => expect(document.activeElement).toBe(bringBack.closest("li")));
		await user.click(bringBack);
		await button("Leave out (First demo)");
		expect(held.changes.map(([, { status }]) => status)).toStrictEqual(["LEFT_OUT", "OPEN"]);
	});

	it("moves a milestone some days later, and back to the date of the plan", async () => {
		const held = serve(OWN_PLAN);
		const user = userEvent.setup();
		renderRouteAt(PAGE);
		await user.click(await button("Move (First demo)"));
		const dialog = within(await screen.findByRole("dialog", { name: "Move “First demo”" }));
		await user.type(dialog.getByRole("textbox", { name: "Days later than the plan" }), "3");
		await user.click(dialog.getByRole("button", { name: "Move milestone" }));

		await screen.findByText(/3 days later than the plan’s 22 January 2027/u);
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		await user.click(await button("Use the plan’s date (First demo)"));
		await waitFor(() => expect(screen.queryByText(/later than the plan’s/u)).toBeNull());
		expect(held.changes).toStrictEqual([
			["first-demo", { status: "OPEN", daysLater: 3 }],
			["first-demo", { status: "OPEN", daysLater: 0 }],
		]);
	});

	it("shows what holds now when the plan ended before a change", async () => {
		const held = serve(OWN_PLAN);
		const user = userEvent.setup();
		renderRouteAt(PAGE);
		const done = await button("Mark as done (First demo)");
		held.plans = [];
		await user.click(done);

		await screen.findByText("We could not save your change");
		await screen.findByRole("heading", { name: "No mentoring plans yet" });
	});

	it("closes the dialog and says so when the plan ended before a move", async () => {
		const held = serve(OWN_PLAN);
		const user = userEvent.setup();
		renderRouteAt(PAGE);
		await user.click(await button("Move (First demo)"));
		const dialog = within(await screen.findByRole("dialog"));
		await user.type(dialog.getByRole("textbox", { name: "Days later than the plan" }), "3");
		held.plans = [];
		await user.click(dialog.getByRole("button", { name: "Move milestone" }));

		await screen.findByText("We could not save your change");
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
	});

	it("lets each milestone wait for its own change, and keeps an error after a later success", async () => {
		serve(OWN_PLAN);
		const refusal = deferred();
		server.use(
			http.put(`${API}/:planId/milestones/first-demo`, async () => {
				await refusal.promise;
				return HttpResponse.json({ title: "Unavailable", status: 503 }, { status: 503 });
			}),
		);
		const user = userEvent.setup();
		renderRouteAt(PAGE);
		await user.click(await button("Mark as done (First demo)"));
		await user.click(await button("Mark as done (Final talk)"));

		const waiting = await button("Leave out (First demo)");
		expect(waiting.getAttribute("aria-disabled")).toBe("true");
		refusal.resolve();
		await button("Mark as not done (Final talk)");
		screen.getByText("We could not save your change");
	});

	it("offers no Undo that would give a milestone a new day on which it was done", async () => {
		serve(ownPlanWith({ status: "DONE", doneAt: new Date("2027-01-20T10:00:00Z") }));
		const user = userEvent.setup();
		renderRouteAt(PAGE);
		await user.click(await button("Mark as not done (First demo)"));

		await screen.findByText("“First demo” is planned for 22 January 2027");
		expect(screen.queryByRole("button", { name: "Undo" })).toBeNull();
	});

	it("takes the person's own name off after a warning", async () => {
		serve({ ...OWN_PLAN, contactName: "Ada Lovelace", youAreContact: true });
		const user = userEvent.setup();
		renderRouteAt(PAGE);
		await user.click(await button("Take my name off"));
		const dialog = within(await screen.findByRole("alertdialog"));
		await user.click(dialog.getByRole("button", { name: "Take my name off" }));

		// The plan was not for this person otherwise, so it left with their name.
		await screen.findByRole("heading", { name: "No mentoring plans yet" });
		await waitFor(() =>
			expect(document.activeElement).toBe(screen.getByRole("heading", { name: "Mentoring" })),
		);
	});
});
