import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, type HttpHandler, HttpResponse } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import type { WorkspaceMembership } from "@/api/types.gen";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { NOTHING_OPEN, OPEN_WORK } from "@/stories/activity-story-data";
import { OVERVIEW_FIXTURE } from "@/stories/practice-profile-story-mock-data";
import {
	accountHandlers,
	instanceHandlers,
	ownActivity,
	workspaceHandlers,
} from "@/test/confirm-sweep-fixtures";
import { loadRouteCode, renderRouteAtWithRouter, ROUTE_RENDER_WAIT } from "@/test/router-harness";

const WORK = "/w/acme/work";
const PRACTICES = "/w/acme/practices";
const PEOPLE = "/w/acme/people";

beforeAll(
	async () =>
		loadRouteCode(
			WORK,
			PRACTICES,
			PEOPLE,
			"/w/acme/my-reviews",
			"/w/acme/admin/members",
			"/w/acme/admin/models",
			"/w/acme/admin/usage",
		),
	ROUTE_RENDER_WAIT.timeout,
);

beforeEach(() => window.localStorage.clear());

function openAs(role: WorkspaceMembership["role"], path: string, ...handlers: HttpHandler[]) {
	server.use(
		...handlers,
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership(role))),
		...accountHandlers,
		...instanceHandlers,
		...workspaceHandlers(),
	);
	return renderRouteAtWithRouter(path);
}

async function tabsOf(entry: string) {
	const tabs = await screen.findByRole("navigation", { name: entry }, ROUTE_RENDER_WAIT);
	return within(tabs).getAllByRole("link");
}

async function workScope() {
	return within(await screen.findByRole("radiogroup", { name: "Whose work" }, ROUTE_RENDER_WAIT));
}

const textOf = (links: HTMLElement[]) => links.map((link) => link.textContent);

describe("the view that an entry opens", () => {
	it.each([
		{ entry: "Work", path: WORK, role: "radio" },
		{ entry: "Practices", path: PRACTICES, role: "link" },
	])("is the one the person chose last in $entry", async ({ path, role }) => {
		const user = userEvent.setup();
		const { router } = openAs("MEMBER", `${path}?view=yours`);
		await user.click(await screen.findByRole(role, { name: "Workspace" }, ROUTE_RENDER_WAIT));
		await waitFor(() => expect(router.state.location.search).toMatchObject({ view: "workspace" }));
		await act(async () => router.navigate({ href: `${path}?view=yours` }));
		expect(router.state.location.search).toMatchObject({ view: "yours" });

		await act(async () => router.navigate({ href: path }));
		expect(router.state.location.search).toMatchObject({ view: "workspace" });
	});

	it("is the workspace's in Practices until a review of their work exists", async () => {
		const { router } = openAs(
			"MEMBER",
			PRACTICES,
			http.get("*/workspaces/acme/practice-profile/overview", () =>
				HttpResponse.json({ ...OVERVIEW_FIXTURE, latestReview: null }),
			),
		);
		await tabsOf("Practices");
		expect(router.state.location.search).toMatchObject({ view: "workspace" });
	});

	it.each([
		{ waiting: "open work", openWork: OPEN_WORK, view: "yours" },
		{ waiting: "nothing", openWork: NOTHING_OPEN, view: "workspace" },
	])(
		"follows open work when the period holds no activity: $waiting",
		async ({ openWork, view }) => {
			const { router } = openAs(
				"MEMBER",
				WORK,
				http.get("*/workspaces/acme/activity/me", () =>
					HttpResponse.json({ ...ownActivity, counts: {} }),
				),
				http.get("*/workspaces/acme/activity/me/open-work", () => HttpResponse.json(openWork)),
			);
			await workScope();
			expect(router.state.location.search).toMatchObject({ view });
		},
	);

	it("opens the workspace without requesting own activity when there is no code identity", async () => {
		const reads: string[] = [];
		const { router } = openAs(
			"MEMBER",
			WORK,
			http.get("*/workspaces/acme", () =>
				HttpResponse.json({
					...workspaceListItem("acme"),
					hasScmIdentity: false,
					ownActivitySources: [],
				}),
			),
			http.get("*/workspaces/acme/activity/me", ({ request }) => {
				reads.push(request.url);
				return HttpResponse.json(ownActivity);
			}),
			http.get("*/workspaces/acme/activity/me/open-work", ({ request }) => {
				reads.push(request.url);
				return HttpResponse.json(OPEN_WORK);
			}),
		);
		await workScope();
		expect(router.state.location.search).toMatchObject({ view: "workspace" });
		expect(reads).toStrictEqual([]);
	});

	it("is their own when the read fails", async () => {
		const { router } = openAs(
			"MEMBER",
			WORK,
			http.get("*/workspaces/acme/activity/me", () => new HttpResponse(null, { status: 503 })),
		);
		await workScope();
		expect(router.state.location.search).toMatchObject({ view: "yours" });
	});
});

describe("switching views", () => {
	it("keeps the active Work scope checked with filters", async () => {
		openAs("MEMBER", `${WORK}?view=workspace&list=timeline&team=core`);
		const scope = await workScope();
		expect(scope.getByRole("radio", { name: "Workspace" }).getAttribute("aria-checked")).toBe(
			"true",
		);
		expect(scope.getByRole("radio", { name: "Yours" }).getAttribute("aria-checked")).toBe("false");
	});

	it("keeps keyboard focus on the chosen Work scope in both directions", async () => {
		const user = userEvent.setup();
		const { router } = openAs("MEMBER", `${WORK}?view=yours`);
		const scope = await workScope();
		scope.getByRole("radio", { name: "Yours" }).focus();
		await user.keyboard("{ArrowRight}");
		await waitFor(() => expect(router.state.resolvedLocation?.search.view).toBe("workspace"));
		await waitFor(() =>
			expect(screen.getByRole("radio", { name: "Workspace", checked: true })).toBe(
				document.activeElement,
			),
		);
		await user.keyboard("{ArrowLeft}");
		await waitFor(() => expect(router.state.resolvedLocation?.search.view).toBe("yours"));
		await waitFor(() =>
			expect(screen.getByRole("radio", { name: "Yours", checked: true })).toBe(
				document.activeElement,
			),
		);
	});

	it("keeps keyboard focus in AI models when the page changes", async () => {
		const entry = "AI models";
		const path = "/w/acme/admin/models";
		const tab = "Usage and budget";
		const user = userEvent.setup();
		const { router } = openAs("ADMIN", path);
		await tabsOf(entry);
		const address = router.state.location.href;
		screen.getByRole("link", { name: tab }).focus();
		await user.keyboard("{Enter}");
		await waitFor(() => expect(router.state.resolvedLocation?.href).not.toBe(address));
		await waitFor(
			() => expect(document.activeElement).toBe(screen.getByRole("link", { name: tab })),
			ROUTE_RENDER_WAIT,
		);
	});

	it("lets a member open My reviews from Work without showing admin controls", async () => {
		openAs("MEMBER", `${WORK}?view=yours`);
		const scope = await workScope();
		expect(textOf(scope.getAllByRole("radio"))).toStrictEqual(["Yours", "Workspace"]);
		expect(screen.getByRole("link", { name: "My reviews" }).getAttribute("href")).toBe(
			"/w/acme/my-reviews",
		);
		expect(screen.queryByRole("link", { name: "Practice setup" })).toBeNull();
	});

	it.each([
		{ entry: "Work", path: "/w/acme/my-reviews", tabs: ["Yours", "Workspace", "My reviews"] },
		{ entry: "Practices", path: `${PRACTICES}?view=yours`, tabs: ["Yours", "Workspace"] },
	])("show a member nothing to manage in $entry at $path", async ({ entry, path, tabs }) => {
		openAs("MEMBER", path);
		const links = await tabsOf(entry);
		expect(textOf(links)).toStrictEqual(tabs);
		expect(screen.queryByRole("link", { name: "Practice setup" })).toBeNull();
	});

	it("lead from a person's own practices to their goals and plans", async () => {
		const { router } = openAs("MEMBER", `${PRACTICES}?view=yours`);
		await tabsOf("Practices");
		fireEvent.click(screen.getByRole("link", { name: "Goals and plans" }));
		await waitFor(() => expect(router.state.location.pathname).toBe("/our-work"));
		const links = await tabsOf("Goals and plans");
		expect(textOf(links)).toStrictEqual(["Goals", "Plans"]);
	});

	it.each(["MEMBER", "ADMIN"] as const)("shows %s the directory without tabs", async (role) => {
		openAs(role, PEOPLE);
		await screen.findByRole("heading", { level: 1, name: "People" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("navigation", { name: "People" })).toBeNull();
	});

	it("keeps the directory and team setup reachable from Members for admins", async () => {
		openAs("ADMIN", "/w/acme/admin/members");
		const links = await tabsOf("People");
		expect(textOf(links)).toStrictEqual(["Directory", "Members", "Team and group setup"]);
	});
});
