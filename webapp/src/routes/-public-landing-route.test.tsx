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
	main.getByText("Hi, I’m Hephaestus.");
	expect(
		main.getAllByRole("heading", { level: 2 }).map((heading) => heading.textContent),
	).toStrictEqual([
		"I can point out what’s worth keeping.",
		"Want to try it on me first?",
		"We can pick up where we left off.",
		"I’d love to hear about two first talks.",
		"You can talk to me in private.",
		"I’m starting with teams that build software.",
		"I’m open source.",
		"What else would you like to know?",
		"What shall we look at together?",
	]);
	const example = main.getByRole("link", { name: "See sample feedback" });
	expect(example.getAttribute("href")).toBe("/example");
	await userEvent.click(example);
	await main.findByText(/A made-up pull request in a made-up web shop/u);
});
