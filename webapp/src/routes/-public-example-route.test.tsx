import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeAll, expect, it } from "vitest";

import { currentUser } from "@/mocks/fixtures/auth";
import { unauthenticatedUser } from "@/mocks/handlers";
import { server } from "@/mocks/server";
import { workspaceListOptions } from "@/modules/organizations/workspaces/workspace-cache";
import { currentUserQueryOptions } from "@/runtime/auth/guard";
import {
	loadRouteCode,
	renderRouteAt,
	ROUTE_RENDER_WAIT,
	testQueryClient,
} from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/example", "/login"), ROUTE_RENDER_WAIT.timeout);

it("lets a signed-out visitor follow the made-up example without an API request", async () => {
	server.use(unauthenticatedUser);
	const requests: string[] = [];
	const record = ({ request }: { request: Request }) => requests.push(request.url);
	server.events.on("request:start", record);
	try {
		renderRouteAt("/example");
		const main = await screen.findByRole("main", undefined, ROUTE_RENDER_WAIT);
		const example = within(main);
		const notice = await example.findByRole("region", {
			name: "This is an example, not your work",
		});
		expect(notice.textContent).toMatch(/A made-up pull request on GitHub/u);
		const workspace = screen.getByRole<HTMLAnchorElement>("link", { name: "Open your workspace" });
		const destination = new URL(workspace.href);
		expect(destination.pathname).toBe("/login");
		expect(destination.searchParams.get("returnTo")).toBeNull();
		expect(screen.queryByText("Sign in")).toBeNull();
		await userEvent.click(example.getByRole("link", { name: "Next: What the review found" }));
		await example.findByRole("heading", { name: /What the review found on/u });
		await userEvent.click(example.getByRole("link", { name: "Next: The revised work" }));
		await example.findByRole("heading", { name: /The revised work:/u });
		expect(requests).toStrictEqual([]);
	} finally {
		server.events.removeListener("request:start", record);
	}
});

it("keeps the account menu when a signed-in visitor opens the example", async () => {
	const queryClient = testQueryClient({ staleTime: Number.POSITIVE_INFINITY });
	queryClient.setQueryData(currentUserQueryOptions().queryKey, currentUser);
	queryClient.setQueryData(workspaceListOptions().queryKey, []);
	renderRouteAt("/example", queryClient);

	const notice = await screen.findByRole("region", { name: "This is an example, not your work" });
	expect(notice.textContent).toMatch(/A made-up pull request on GitHub/u);
	expect(screen.getByRole("button", { name: /^The Octocat/u }).getAttribute("aria-haspopup")).toBe(
		"menu",
	);
	expect(screen.queryByText("Sign in")).toBeNull();
	expect(screen.queryByRole("link", { name: "Open your workspace" })).toBeNull();
});

it("opens a shared revision and returns to the normal sign-in flow", async () => {
	server.use(unauthenticatedUser);
	renderRouteAt("/example/?view=revision");

	await screen.findByRole("heading", { name: /The revised work:/u }, ROUTE_RENDER_WAIT);
	await userEvent.click(screen.getByRole("link", { name: "Open your workspace" }));
	await screen.findByRole("heading", { name: "Sign in to Hephaestus" });
});
