import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeAll, expect, it } from "vitest";

import { unauthenticatedUser } from "@/mocks/handlers";
import { server } from "@/mocks/server";
import { loadRouteCode, renderRouteAt, ROUTE_RENDER_WAIT } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/", "/example"), ROUTE_RENDER_WAIT.timeout);

it("introduces Hephaestus and opens the example of feedback for a signed-out visitor", async () => {
	server.use(unauthenticatedUser);
	renderRouteAt("/");

	const main = within(await screen.findByRole("main", undefined, ROUTE_RENDER_WAIT));
	await main.findByRole("heading", { level: 1, name: "Your personal AI mentor." });
	expect(main.getByText(/^Hephaestus reads your pull requests and issues/u).textContent).toBe(
		"Get better at the work you already do. Hephaestus reads your pull requests and issues, and it can tell you what matters, why, and what to try next.",
	);
	expect(
		main.getAllByRole("heading", { level: 2 }).map((heading) => heading.textContent),
	).toStrictEqual([
		"Fix the work, ask why, or disagree.",
		"How the feedback works",
		"Open source, from TUM",
		"Frequently asked questions",
		"Start with the work in front of you.",
	]);
	const example = main.getByRole("link", { name: "See an example of feedback" });
	expect(example.getAttribute("href")).toBe("/example");
	await userEvent.click(example);
	await main.findByText(/A made-up pull request in a made-up web shop/u);
});
