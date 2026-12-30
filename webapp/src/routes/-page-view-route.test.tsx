import { fireEvent, screen, waitFor, within } from "@testing-library/react";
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

const textOf = (links: HTMLElement[]) => links.map((link) => link.textContent);

describe("the tab that an entry opens", () => {
	it.each([
		{ entry: "Work", path: WORK },
		{ entry: "Practices", path: PRACTICES },
	])("is the one the person chose last in $entry", async ({ entry, path }) => {
		const user = userEvent.setup();
		const { router } = openAs("MEMBER", `${path}?view=yours`);
		await tabsOf(entry);
		await user.click(screen.getByRole("link", { name: "Workspace" }));
		await waitFor(() => expect(router.state.location.search).toMatchObject({ view: "workspace" }));
		await router.navigate({ href: `${path}?view=yours` });
		expect(router.state.location.search).toMatchObject({ view: "yours" });

		await router.navigate({ href: path });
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
			await tabsOf("Work");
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
		await tabsOf("Work");
		expect(router.state.location.search).toMatchObject({ view: "workspace" });
		expect(reads).toStrictEqual([]);
	});

	it("is their own when the read fails", async () => {
		const { router } = openAs(
			"MEMBER",
			WORK,
			http.get("*/workspaces/acme/activity/me", () => new HttpResponse(null, { status: 503 })),
		);
		await tabsOf("Work");
		expect(router.state.location.search).toMatchObject({ view: "yours" });
	});
});

describe("the tabs of an entry", () => {
	it("keep the mark on the open one with filters", async () => {
		openAs("MEMBER", `${WORK}?view=workspace&list=timeline&team=core`);
		const [yours, workspace] = await tabsOf("Work");
		await waitFor(() => expect(workspace?.getAttribute("aria-current")).toBe("page"));
		expect(yours?.getAttribute("aria-current")).toBeNull();
	});

	it.each([
		{ entry: "Work", path: `${WORK}?view=yours`, tab: "Workspace" },
		{ entry: "AI models", path: "/w/acme/admin/models", tab: "Usage and budget" },
	])("keep the keyboard focus in $entry when the page changes", async ({ entry, path, tab }) => {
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

	it.each([
		{ entry: "Work", path: `${WORK}?view=yours`, tabs: ["Yours", "Workspace", "My reviews"] },
		{ entry: "Work", path: "/w/acme/my-reviews", tabs: ["Yours", "Workspace", "My reviews"] },
		{ entry: "Practices", path: `${PRACTICES}?view=yours`, tabs: ["Yours", "Workspace"] },
	])("show a member nothing to manage in $entry at $path", async ({ entry, path, tabs }) => {
		openAs("MEMBER", path);
		const links = await tabsOf(entry);
		expect(textOf(links)).toStrictEqual(tabs);
		expect(screen.queryByRole("link", { name: "Practice setup" })).toBeNull();
	});

	it("lead from a person's own practices to their goal and plans", async () => {
		const { router } = openAs("MEMBER", `${PRACTICES}?view=yours`);
		await tabsOf("Practices");
		fireEvent.click(screen.getByRole("link", { name: "Goal and plans" }));
		await waitFor(() => expect(router.state.location.pathname).toBe("/our-work"));
		const links = await tabsOf("Goal and plans");
		expect(textOf(links)).toStrictEqual(["Goal", "Plans"]);
	});

	it("show a member People without tabs", async () => {
		openAs("MEMBER", PEOPLE);
		await screen.findByRole("heading", { level: 1, name: "People" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("navigation", { name: "People" })).toBeNull();
	});

	it("show an admin the members and the team setup in People", async () => {
		openAs("ADMIN", PEOPLE);
		const links = await tabsOf("People");
		expect(textOf(links)).toStrictEqual(["Directory", "Members", "Team and group setup"]);
	});
});
