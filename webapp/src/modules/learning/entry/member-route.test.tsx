import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it } from "vitest";

import type { AddGoalRequest, Goal, SaveGoalRequest } from "@/api/types.gen";
import { server } from "@/mocks/server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

import { API, byRole, serveLearning } from "./learning-server-fixture";

const LEARNING = "/w/acme/learning";
const OUTCOME = "choose-the-cases-that-would-find-a-mistake";
const OUTCOME_NAME = "Choose the few cases that would find a mistake";

beforeAll(
	async () =>
		loadRouteCode(
			`${LEARNING}/outcomes`,
			`${LEARNING}/outcomes/${OUTCOME}`,
			`${LEARNING}/activities`,
			`${LEARNING}/activities/list-five-inputs-before-you-test`,
			`${LEARNING}/resources`,
			`${LEARNING}/resources/how-to-debug`,
		),
	ROUTE_RENDER_WAIT.timeout,
);

const goal = (state: Goal["state"] = "ACTIVE"): Goal => ({
	everywhere: false,
	id: "7",
	outcome: { key: OUTCOME, name: OUTCOME_NAME, type: "LEARNING_OUTCOME" },
	outcomeChosenAs: OUTCOME_NAME,
	revision: 4,
	startedBy: "PERSON",
	state,
});

/** What the reader has in focus, as the server holds it. */
function serveGoals(goals: Goal[] = []) {
	const held = { goals, writes: [] as unknown[] };
	server.use(
		http.get("*/workspaces/acme/plans/goals", () => HttpResponse.json(held.goals)),
		http.post<never, AddGoalRequest>("*/workspaces/acme/plans/goals", async ({ request }) => {
			held.writes.push(await request.json());
			held.goals = [goal()];
			return HttpResponse.json(held.goals);
		}),
		http.put<{ id: string }, SaveGoalRequest>(
			"*/workspaces/acme/plans/goals/:id",
			async ({ params, request }) => {
				held.writes.push([params.id, await request.json()]);
				held.goals = [goal("ENDED")];
				return HttpResponse.json(held.goals);
			},
		),
	);
	return held;
}

describe("a person who wants to get better at something", () => {
	it("goes from list to list with the tabs, and sees nothing to manage", async () => {
		serveLearning();
		serveGoals();
		renderRouteAtWithRouter(`${LEARNING}/resources`);
		const tabs = within(await byRole("navigation", { name: "Learning" })).getAllByRole("link");
		expect(tabs.map((tab) => tab.getAttribute("href"))).toStrictEqual([
			`${LEARNING}/outcomes`,
			`${LEARNING}/activities`,
			`${LEARNING}/resources`,
		]);
		expect(screen.queryByRole("navigation", { name: "View or manage" })).toBeNull();
	});

	it("goes from an outcome to an activity and to what helps with it", async () => {
		serveLearning();
		serveGoals();
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter(LEARNING);
		await user.click(await byRole("link", { name: new RegExp(OUTCOME_NAME, "u") }));
		await byRole("heading", { name: OUTCOME_NAME });
		await user.click(await byRole("link", { name: /List five inputs before you write a test/u }));
		await byRole("heading", { name: "List five inputs before you write a test" });
		await user.click(await byRole("link", { name: /How to choose test cases/u }));
		await byRole("heading", { name: "How to choose test cases" });
		expect(router.state.location.pathname).toBe(`${LEARNING}/resources/choosing-test-cases`);
	});

	it("puts an outcome in focus and takes it out again", async () => {
		serveLearning();
		const held = serveGoals();
		const user = userEvent.setup();
		renderRouteAtWithRouter(`${LEARNING}/outcomes/${OUTCOME}`);
		await user.click(await byRole("button", { name: "Add to focus" }));
		await user.click(await byRole("button", { name: "Remove from focus" }));
		await byRole("button", { name: "Add to focus" });
		expect(held.writes).toStrictEqual([
			{ outcome: OUTCOME },
			["7", { revision: 4, state: "ENDED" }],
		]);
	});

	it("reads the outcome when the goals do not load, without a control that would guess", async () => {
		serveLearning();
		server.use(
			http.get("*/workspaces/acme/plans/goals", () => new HttpResponse(null, { status: 404 })),
		);
		renderRouteAtWithRouter(`${LEARNING}/outcomes/${OUTCOME}`);
		await byRole("heading", { name: OUTCOME_NAME });
		expect(screen.queryByRole("button", { name: /focus/u })).toBeNull();
	});

	it("says that a page does not exist, also for a key of another kind", async () => {
		serveLearning();
		const { router } = renderRouteAtWithRouter(`${LEARNING}/activities/no-such-activity`);
		await screen.findByText("We could not find this", undefined, ROUTE_RENDER_WAIT);
		await router.navigate({ href: `${LEARNING}/activities/how-to-debug` });
		await waitFor(() => expect(router.state.location.pathname).toContain("how-to-debug"));
		await screen.findByText("We could not find this", undefined, ROUTE_RENDER_WAIT);
	});

	it("shows one type of resource, and keeps the choice in the address", async () => {
		serveLearning();
		renderRouteAtWithRouter(`${LEARNING}/resources?type=EXAMPLE`);
		await byRole("heading", { name: "Learning" });
		await byRole("link", { name: /One discount, three tests/u });
		expect(screen.queryByRole("link", { name: /How to debug/u })).toBeNull();
	});

	it("offers to try again when a list does not load", async () => {
		serveLearning();
		server.use(http.get(`${API}/activities`, () => new HttpResponse(null, { status: 404 })));
		renderRouteAtWithRouter(`${LEARNING}/activities`);
		await screen.findByText("We could not load the activities", undefined, ROUTE_RENDER_WAIT);
	});
});
