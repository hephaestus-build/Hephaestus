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
	main.getByText("Hephaestus gets to know you and helps you grow.");
	expect(main.getByRole("link", { name: /^What can I ask/u }).getAttribute("href")).toContain(
		"user/ask-hephaestus#try-something-out",
	);
	expect(
		main.getAllByRole("heading", { level: 2 }).map((heading) => heading.textContent),
	).toStrictEqual([
		"How Hephaestus gets to know you",
		"Learn from a change you made.",
		"How the feedback works",
		"Open source, from TUM",
		"Frequently asked questions",
		"Start with the work in front of you.",
	]);
	const example = main.getByRole("link", { name: "See an example of feedback" });
	expect(example.getAttribute("href")).toBe("/example");
	await userEvent.click(example);
	const notice = await main.findByRole("region", { name: "This is an example, not your work" });
	expect(notice.textContent).toMatch(/A made-up pull request on GitHub/u);
});
