import { screen } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import { beforeAll, beforeEach, expect, it, vi } from "vitest";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { OVERVIEW_FIXTURE } from "@/stories/practice-profile-story-mock-data";
import { ObserverStub } from "@/test/observers";
import { loadRouteCode, renderRouteAt, ROUTE_RENDER_WAIT } from "@/test/router-harness";
import { practiceDetail } from "./-workspace-details";

const practice = {
	slug: "explain-the-change",
	name: "Explain the change",
	whyItMatters: "Readers need context.",
	whatGoodLooksLike: null,
	group: null,
};
const pathname = `/w/acme/practices/${practice.slug}`;
const address = { pathname, search: {}, hash: "" };

beforeAll(async () => loadRouteCode(pathname), ROUTE_RENDER_WAIT.timeout);
beforeEach(() => {
	vi.stubGlobal("IntersectionObserver", ObserverStub);
	server.use(
		http.get("*/workspaces/acme/practice-profile/overview", () =>
			HttpResponse.json(OVERVIEW_FIXTURE),
		),
		http.get("*/workspaces/acme/conversation", () =>
			HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 }),
		),
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme", { practicesEnabled: true })]),
		),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership())),
		http.get("*/workspaces/acme/practices/reviewed", () => HttpResponse.json([practice])),
		http.get(`*/workspaces/acme/practices/${practice.slug}/guidance`, () =>
			HttpResponse.json({ practiceSlug: practice.slug, guide: null, visual: null }),
		),
	);
});
it("opens a member's practice with their profile link and no setup link", async () => {
	renderRouteAt(pathname);
	await screen.findByRole("heading", { name: practice.name }, ROUTE_RENDER_WAIT);
	expect(screen.queryByText(practice.whyItMatters)).not.toBeNull();
	expect(
		screen.getByRole("link", { name: "View in your practice profile" }).getAttribute("href"),
	).toContain(practice.slug);
	expect(screen.queryByRole("link", { name: "Practice setup" })).toBeNull();
});
it("resolves only the current workspace's canonical practice address while practices are enabled", () => {
	expect(practiceDetail(address, "acme", true)?.title).toBe("Practice");
	expect(practiceDetail(address, "other", true)).toBeUndefined();
	expect(practiceDetail(address, "acme", false)).toBeUndefined();
	for (const invalid of [
		{ hash: "extra" },
		{ search: { detail: "other" } },
		{ pathname: `${pathname}/extra` },
		{ pathname: "/w/acme/practices/reviewed" },
		{ pathname: `/w/acme/practices/${"a".repeat(65)}` },
	]) {
		expect(practiceDetail({ ...address, ...invalid }, "acme", true)).toBeUndefined();
	}
});

it("offers setup to the admin of this workspace", async () => {
	server.use(
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("ADMIN"))),
	);
	renderRouteAt(pathname);
	const setup = await screen.findByRole("link", { name: "Practice setup" }, ROUTE_RENDER_WAIT);
	expect(setup.getAttribute("href")).toContain("/w/acme/admin/practices?");
	expect(setup.getAttribute("href")).toContain(practice.slug);
});

it("does not fetch a practice in a workspace with practice reviews off", async () => {
	const catalog = vi.fn(() => HttpResponse.json([practice]));
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme", { practicesEnabled: false })]),
		),
		http.get("*/workspaces/acme/practices/reviewed", catalog),
	);
	renderRouteAt(pathname);
	await screen.findByRole("heading", { name: "We could not find this page" }, ROUTE_RENDER_WAIT);
	expect(catalog).not.toHaveBeenCalled();
});
