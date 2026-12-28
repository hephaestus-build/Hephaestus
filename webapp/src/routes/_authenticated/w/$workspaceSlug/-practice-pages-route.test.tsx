import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, expect, it, vi } from "vitest";

import { workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { loadRouteCode, renderRouteAtWithRouter, ROUTE_RENDER_WAIT } from "@/test/router-harness";
import { handlers as practices } from "../../../../../e2e/screenshots/areas/practices";
import { handlers as workspace } from "../../../../../e2e/screenshots/workspace";

const list = "/w/orbit/practices?view=workspace";
const guide = "/w/orbit/practices/214";
const add = "/w/orbit/practices/new";

beforeAll(
	async () =>
		loadRouteCode(list, guide, add, "/w/orbit/practices/219/versions", "/w/orbit/admin/settings"),
	ROUTE_RENDER_WAIT.timeout,
);

it("takes a member from the workspace list to their guide and refuses Add practice", async () => {
	server.use(...practices("MEMBER"), ...workspace("MEMBER"));
	const { router } = renderRouteAtWithRouter(add);
	const link = await screen.findByRole(
		"link",
		{ name: "State how to verify the change" },
		ROUTE_RENDER_WAIT,
	);
	expect(router.state.location.pathname).toBe("/w/orbit/practices");
	expect(screen.queryByRole("button", { name: "Edit list" })).toBeNull();
	await userEvent.click(link);
	await screen.findByRole("heading", { name: "State how to verify the change" }, ROUTE_RENDER_WAIT);
	expect(router.state.location.pathname).toBe(guide);
	expect(screen.queryByRole("link", { name: "Workflow" })).toBeNull();
	expect(screen.getByRole("link", { name: "Your feedback" })).not.toBeNull();
});

it("lets a workspace admin open the waiting version on its practice", async () => {
	server.use(...practices("ADMIN"), ...workspace("ADMIN"));
	renderRouteAtWithRouter("/w/orbit/practices/219/versions");
	await screen.findByRole("button", { name: "Use this version" }, ROUTE_RENDER_WAIT);
	expect(screen.getByRole("link", { name: "Workflow" })).not.toBeNull();
	expect(screen.getByRole("heading", { name: "Version 8" })).not.toBeNull();
});

it("opens the admin practice list for an instance admin without reading member data", async () => {
	const memberRead = vi.fn(() => HttpResponse.json({ status: 403 }, { status: 403 }));
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([])),
		http.get("*/workspaces/orbit/practice-pages", memberRead),
		http.get("*/workspaces/orbit/practice-pages/214", memberRead),
		http.get("*/workspaces/orbit/practices/workspace-overview", memberRead),
		...practices("MEMBER", true),
		...workspace("MEMBER", true),
	);
	const { router } = renderRouteAtWithRouter("/w/orbit/practices?view=yours");
	await screen.findByRole("button", { name: "Edit list" }, ROUTE_RENDER_WAIT);
	expect(router.state.location.search.view).toBe("workspace");
	expect(screen.queryByRole("link", { name: "Yours" })).toBeNull();
	await userEvent.click(
		await screen.findByRole("link", { name: "State how to verify the change" }, ROUTE_RENDER_WAIT),
	);
	await screen.findByRole("link", { name: "Workflow" }, ROUTE_RENDER_WAIT);
	expect(screen.queryByRole("link", { name: "Your feedback" })).toBeNull();
	expect(memberRead).not.toHaveBeenCalled();
});

it("routes a suspended workspace to Settings before reading any practice", async () => {
	const practiceRead = vi.fn(() => HttpResponse.json([]));
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("orbit", { status: "SUSPENDED" })]),
		),
		http.get("*/workspaces/orbit/practice-pages/admin", practiceRead),
		http.get("*/workspaces/orbit/practice-pages/214/admin", practiceRead),
		...workspace("ADMIN"),
	);
	const { router } = renderRouteAtWithRouter(guide);
	await waitFor(
		() => expect(router.state.location.pathname).toBe("/w/orbit/admin/settings"),
		ROUTE_RENDER_WAIT,
	);
	expect(practiceRead).not.toHaveBeenCalled();
});

it("keeps the active version in use while an admin saves and publishes an edit", async () => {
	server.use(...practices("ADMIN"), ...workspace("ADMIN"));
	renderRouteAtWithRouter(`${guide}/workflow`);
	const edit = await screen.findByRole("button", { name: "Edit instructions" }, ROUTE_RENDER_WAIT);
	const user = userEvent.setup();
	await user.click(edit);
	const instructions = screen.getByRole("textbox", { name: "Instructions" });
	await user.type(instructions, " Check the verification command.");
	await user.click(screen.getByRole("button", { name: "Save draft" }));
	const publish = await screen.findByRole("button", { name: "Publish version" }, ROUTE_RENDER_WAIT);
	expect(screen.getByText("In use · Version 7")).not.toBeNull();
	await user.click(screen.getByRole("checkbox", { name: "Publish without a test" }));
	await user.click(publish);
	const useVersion = await screen.findByRole(
		"button",
		{ name: "Use this version" },
		ROUTE_RENDER_WAIT,
	);
	expect(screen.getByText("In use · Version 7")).not.toBeNull();
	await user.click(useVersion);
	await screen.findByText("In use · Version 8", undefined, ROUTE_RENDER_WAIT);
});
