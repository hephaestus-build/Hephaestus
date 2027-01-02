import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it } from "vitest";

import type { OwnProgram, SetOwnStepRequest } from "@/api/types.gen";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { OWN_PROGRAM, ownProgramWith } from "@/modules/plans/steps/own-program-examples";
import { deferred } from "@/test/async";
import { ConversationFake } from "@/test/conversation-server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

const PAGE = "/w/acme/plans/programs";
const API = "*/workspaces/acme/plans/programs";

beforeAll(async () => loadRouteCode(PAGE), ROUTE_RENDER_WAIT.timeout);

interface Held {
	programs: OwnProgram[];
	/** Every change that the page sent, with the key of its step. */
	changes: [unknown, SetOwnStepRequest][];
}

/** The server's side of the page: it stores the whole change of a step and answers with the program. */
function serve(...programs: OwnProgram[]): Held {
	const held: Held = { programs, changes: [] };
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme", () => HttpResponse.json(workspaceListItem("acme"))),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("MEMBER")),
		),
		http.get(API, () => HttpResponse.json(held.programs)),
		http.put<{ programId: string; step: string }, SetOwnStepRequest>(
			`${API}/:programId/steps/:step`,
			async ({ params, request }) => {
				const change = await request.json();
				held.changes.push([params.step, change]);
				held.programs = held.programs.map((own) => ({
					...own,
					ownSteps: own.ownSteps.map((step) =>
						step.step === params.step
							? {
									...step,
									...change,
									dueOn: new Date(Date.parse(step.originallyDueOn) + change.daysLater * 86_400_000)
										.toISOString()
										.slice(0, 10),
								}
							: step,
					),
				}));
				const changed = held.programs.find(({ id }) => id === params.programId);
				return changed === undefined
					? HttpResponse.json({ title: "Not found", status: 404 }, { status: 404 })
					: HttpResponse.json(changed);
			},
		),
		http.delete(`${API}/:programId/contact`, () => {
			held.programs = [];
			return new HttpResponse(null, { status: 204 });
		}),
		...new ConversationFake("acme").handlers(),
	);
	return held;
}

const button = async (name: string) => screen.findByRole("button", { name }, ROUTE_RENDER_WAIT);

describe("a person's own programs", () => {
	it("leaves the Conversation and Feedback tabs to the person, because opening one records a read", async () => {
		serve(ownProgramWith({ daysLater: 0, dueOn: "2027-01-22" }));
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
		expect(tabs.getByRole("link", { name: "Programs" }).dataset.agentConfirm).toBeUndefined();
	});

	it("marks a step as done, and Undo puts back what was there before", async () => {
		const held = serve(ownProgramWith({ daysLater: 3, dueOn: "2027-01-25" }));
		const user = userEvent.setup();
		renderRouteAt(PAGE);
		await user.click(await button("Mark as done (First demo)"));

		await screen.findByText("“First demo” is done");
		// The button of the step keeps the focus under its new name.
		expect(document.activeElement).toBe(await button("Mark as not done (First demo)"));
		await user.click(screen.getByRole("button", { name: "Undo" }));
		await button("Mark as done (First demo)");
		expect(held.changes).toStrictEqual([
			["first-demo", { status: "DONE", leftOut: false, daysLater: 3 }],
			["first-demo", { status: "OPEN", leftOut: false, daysLater: 3 }],
		]);
	});

	it("leaves a step out and brings it back, and the focus stays at the step", async () => {
		const held = serve(OWN_PROGRAM);
		const user = userEvent.setup();
		renderRouteAt(PAGE);
		await user.click(await button("Leave out (First demo)"));

		const bringBack = await button("Bring back (First demo)");
		await waitFor(() => expect(document.activeElement).toBe(bringBack.closest("li")));
		await user.click(bringBack);
		await button("Leave out (First demo)");
		await screen.findByText("“First demo” is back");
		expect(held.changes.map(([, { leftOut }]) => leftOut)).toStrictEqual([true, false]);
	});

	it("brings a step back as done as it was, with the day on which it was done", async () => {
		const doneAt = new Date("2027-01-20T10:00:00Z");
		const held = serve(ownProgramWith({ status: "DONE", doneAt, leftOut: true }));
		const user = userEvent.setup();
		renderRouteAt(PAGE);
		await user.click(await button("Bring back (First demo)"));

		await screen.findByText("“First demo” is done");
		await screen.findByText("Marked as done on 20 January 2027.");
		await user.click(screen.getByRole("button", { name: "Undo" }));
		await button("Bring back (First demo)");
		expect(held.changes).toStrictEqual([
			["first-demo", { status: "DONE", leftOut: false, daysLater: 0 }],
			["first-demo", { status: "DONE", leftOut: true, daysLater: 0 }],
		]);
	});

	it("moves a step some days later, and back to its original due date", async () => {
		const held = serve(OWN_PROGRAM);
		const user = userEvent.setup();
		renderRouteAt(PAGE);
		await user.click(await button("Move (First demo)"));
		const dialog = within(await screen.findByRole("dialog", { name: "Move “First demo”" }));
		await user.type(dialog.getByRole("textbox", { name: "Days after the original due date" }), "3");
		await user.click(dialog.getByRole("button", { name: "Move step" }));

		await screen.findByText(/originally due 22 January 2027, 3 days later/u);
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		await user.click(await button("Use the original due date (First demo)"));
		await waitFor(() => expect(screen.queryByText(/originally due/u)).toBeNull());
		expect(held.changes).toStrictEqual([
			["first-demo", { status: "OPEN", leftOut: false, daysLater: 3 }],
			["first-demo", { status: "OPEN", leftOut: false, daysLater: 0 }],
		]);
	});

	it("shows what holds now when the program ended before a change", async () => {
		const held = serve(OWN_PROGRAM);
		const user = userEvent.setup();
		renderRouteAt(PAGE);
		const done = await button("Mark as done (First demo)");
		held.programs = [];
		await user.click(done);

		await screen.findByText("We could not save your change");
		await screen.findByRole("heading", { name: "No programs yet" });
	});

	it("closes the dialog and says so when the program ended before a move", async () => {
		const held = serve(OWN_PROGRAM);
		const user = userEvent.setup();
		renderRouteAt(PAGE);
		await user.click(await button("Move (First demo)"));
		const dialog = within(await screen.findByRole("dialog"));
		await user.type(dialog.getByRole("textbox", { name: "Days after the original due date" }), "3");
		held.programs = [];
		await user.click(dialog.getByRole("button", { name: "Move step" }));

		await screen.findByText("We could not save your change");
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
	});

	it("lets each step wait for its own change, and keeps an error after a later success", async () => {
		serve(OWN_PROGRAM);
		const refusal = deferred();
		server.use(
			http.put(`${API}/:programId/steps/first-demo`, async () => {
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

	it("offers no Undo that would give a step a new day on which it was done", async () => {
		serve(ownProgramWith({ status: "DONE", doneAt: new Date("2027-01-20T10:00:00Z") }));
		const user = userEvent.setup();
		renderRouteAt(PAGE);
		await user.click(await button("Mark as not done (First demo)"));

		await screen.findByText("“First demo” is due 22 January 2027");
		expect(screen.queryByRole("button", { name: "Undo" })).toBeNull();
	});

	it("takes the person's own name off after a warning", async () => {
		serve({ ...OWN_PROGRAM, contactName: "Ada Lovelace", youAreContact: true });
		const user = userEvent.setup();
		renderRouteAt(PAGE);
		await user.click(await button("Take my name off"));
		const dialog = within(await screen.findByRole("alertdialog"));
		await user.click(dialog.getByRole("button", { name: "Take my name off" }));

		// The program was not for this person otherwise, so it left with their name.
		await screen.findByRole("heading", { name: "No programs yet" });
		await waitFor(() =>
			expect(document.activeElement).toBe(screen.getByRole("heading", { name: "Mentoring" })),
		);
	});
});
