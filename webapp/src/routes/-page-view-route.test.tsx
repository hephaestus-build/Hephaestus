import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, type HttpHandler, HttpResponse } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import type { WorkspaceMembership } from "@/api/types.gen";
import { ownMembership } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { pull } from "@/stories/integrations/examples";
import { OVERVIEW_FIXTURE } from "@/stories/practice-profile-story-mock-data";
import {
	accountHandlers,
	instanceHandlers,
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

async function switchLinks() {
	const part = await screen.findByRole("navigation", { name: "View or manage" }, ROUTE_RENDER_WAIT);
	return within(part).getAllByRole("link");
}

async function workScope() {
	return within(await screen.findByRole("radiogroup", { name: "Whose work" }, ROUTE_RENDER_WAIT));
}

const textOf = (links: HTMLElement[]) => links.map((link) => link.textContent);

/**
 * Answers the two questions of the entry about the reader's own work, which ask for one row, and
 * keeps them. The page under the entry reads its own lists, and those are empty.
 */
function serveOwnWork(answers: { activity: () => Response; open: () => Response }) {
	const asked: URLSearchParams[] = [];
	const handler = http.get("*/workspaces/acme/work/items", ({ request }) => {
		const query = new URL(request.url).searchParams;
		if (query.get("size") !== "1") {
			return noRow();
		}
		asked.push(query);
		return query.has("of") ? answers.activity() : answers.open();
	});
	return { asked, handler };
}
const oneRow = () =>
	HttpResponse.json({
		content: [{ id: "101", type: "github.pull_request", reference: pull, people: [] }],
	});
const noRow = () => HttpResponse.json({ content: [] });
const unavailable = () => new HttpResponse(null, { status: 503 });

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
		{ case: "activity in the period", activity: oneRow, open: noRow, view: "yours", questions: 1 },
		{ case: "open work alone", activity: noRow, open: oneRow, view: "yours", questions: 2 },
		{ case: "nothing", activity: noRow, open: noRow, view: "workspace", questions: 2 },
	])("follows the reader's own work: $case", async ({ activity, open, view, questions }) => {
		const { asked, handler } = serveOwnWork({ activity, open });
		const { router } = openAs("MEMBER", WORK, handler);
		await workScope();
		expect(router.state.location.search).toMatchObject({ view });
		expect(asked).toHaveLength(questions);
		expect(asked.map((query) => query.get("person"))).toStrictEqual(
			Array.from({ length: questions }, () => "me"),
		);
	});

	it("is their own when the read fails", async () => {
		const { handler } = serveOwnWork({ activity: unavailable, open: unavailable });
		const { router } = openAs("MEMBER", WORK, handler);
		await workScope();
		expect(router.state.location.search).toMatchObject({ view: "yours" });
	});
});

describe("switching views", () => {
	it("keeps the active Work scope checked with filters", async () => {
		openAs("MEMBER", `${WORK}?view=workspace&type=github.issue`);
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

	it("show a member nothing to manage in Practices", async () => {
		openAs("MEMBER", `${PRACTICES}?view=yours`);
		expect(textOf(await tabsOf("Practices"))).toStrictEqual(["Yours", "Workspace"]);
		expect(screen.queryByRole("link", { name: "Practice setup" })).toBeNull();
	});

	it("lead from a person's own practices to nothing of Mentoring", async () => {
		openAs("MEMBER", `${PRACTICES}?view=yours`);
		await tabsOf("Practices");
		expect(screen.queryByRole("link", { name: /Goals/u })).toBeNull();
	});

	it("show the goals and the plans as tabs of Mentoring", async () => {
		const { router } = openAs("MEMBER", "/w/acme/mentoring-plans");
		const links = await tabsOf("Mentoring");
		expect(textOf(links)).toStrictEqual(["Conversation", "Feedback", "Goals", "Plans"]);
		fireEvent.click(screen.getByRole("link", { name: "Goals" }));
		await waitFor(() => expect(router.state.location.pathname).toBe("/our-work"));
		expect(textOf(await tabsOf("Mentoring"))).toStrictEqual([
			"Conversation",
			"Feedback",
			"Goals",
			"Plans",
		]);
		expect(screen.queryByRole("link", { name: "Plan setup" })).toBeNull();
	});

	it("lead an admin from their own plans to the setup of plans", async () => {
		openAs("ADMIN", "/w/acme/mentoring-plans");
		await tabsOf("Mentoring");
		expect(screen.getByRole("link", { name: "Plan setup" }).getAttribute("href")).toBe(
			"/w/acme/admin/mentoring-plans",
		);
	});

	it("shows a member People without tabs, without a switch and without Invite", async () => {
		openAs("MEMBER", PEOPLE);
		await screen.findByRole("heading", { level: 1, name: "People" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("navigation", { name: "People" })).toBeNull();
		expect(screen.queryByRole("navigation", { name: "View or manage" })).toBeNull();
		expect(screen.queryByRole("link", { name: "Invite" })).toBeNull();
	});

	it("gives an admin the switch on People, in place of tabs and Invite", async () => {
		openAs("ADMIN", `${PEOPLE}?q=ada`);
		const [view, manage] = await switchLinks();
		expect(view?.getAttribute("aria-current")).toBe("page");
		expect(view?.getAttribute("href")).toBe("/w/acme/people?q=ada");
		expect(manage?.getAttribute("aria-current")).toBeNull();
		// The search stays. What only People has, such as an open person, does not reach Manage.
		expect(manage?.getAttribute("href")).toBe("/w/acme/admin/members?q=ada");
		expect(screen.queryByRole("navigation", { name: "People" })).toBeNull();
		expect(screen.queryByRole("link", { name: "Invite" })).toBeNull();
	});

	it("heads Manage as People for an admin and leads back with the search and the team", async () => {
		openAs("ADMIN", "/w/acme/admin/members?q=ada&team=42&page=1");
		const [view, manage] = await switchLinks();
		screen.getByRole("heading", { level: 1, name: "People" });
		expect(manage?.getAttribute("aria-current")).toBe("page");
		// The open page keeps its whole address.
		expect(manage?.getAttribute("href")).toContain("page=1");
		expect(view?.getAttribute("aria-current")).toBeNull();
		expect(view?.getAttribute("href")).toBe("/w/acme/people?q=ada&tool=GITHUB&team=42");
	});

	it("keeps keyboard focus on the part of the switch that the reader pressed", async () => {
		const user = userEvent.setup();
		const { router } = openAs("ADMIN", PEOPLE);
		const [, manage] = await switchLinks();
		manage?.focus();
		await user.keyboard("{Enter}");
		await waitFor(
			() => expect(router.state.resolvedLocation?.pathname).toBe("/w/acme/admin/members"),
			ROUTE_RENDER_WAIT,
		);
		await waitFor(async () => {
			const [, current] = await switchLinks();
			expect(current?.getAttribute("aria-current")).toBe("page");
			expect(current).toBe(document.activeElement);
		}, ROUTE_RENDER_WAIT);
	});

	it("gives an instance admin who is not a member Manage without a switch or a link to People", async () => {
		openAs(
			"ADMIN",
			"/w/tutors/admin/members",
			// The server answers a non-member with 400, not 403.
			http.get("*/workspaces/tutors/members/me", () =>
				HttpResponse.json({ status: 400, title: "Bad Request" }, { status: 400 }),
			),
		);
		await screen.findByRole("heading", { level: 1, name: "People: Manage" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("navigation", { name: "View or manage" })).toBeNull();
		const links = screen.getAllByRole("link").map((link) => link.getAttribute("href"));
		expect(links.filter((href) => href?.startsWith("/w/tutors/people") === true)).toStrictEqual([]);
	});
});
