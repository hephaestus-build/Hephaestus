import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it } from "vitest";

import { parseSearch } from "@/lib/router-search";

import type { WorkspacePerson } from "@/api/types.gen";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { ownActivity } from "@/test/confirm-sweep-fixtures";
import {
	loadRouteCode,
	ROUTE_RENDER_WAIT,
	renderRouteAt,
	renderRouteAtWithRouter,
} from "@/test/router-harness";

beforeAll(
	async () => loadRouteCode("/w/acme/people", "/w/acme/people/7", "/w/acme/teams/21"),
	ROUTE_RENDER_WAIT.timeout,
);

const alex = {
	id: "7",
	name: "Alex Rivera",
	formerMember: false,
	teams: [],
} satisfies WorkspacePerson;
const team = {
	id: 21,
	slug: "telemetry",
	name: "Telemetry",
	hidden: false,
	labels: [],
	repositories: [
		{
			id: 21,
			name: "service",
			nameWithOwner: "orbit-labs/service",
			htmlUrl: "https://github.com/orbit-labs/service",
			hiddenFromContributions: false,
		},
	],
	members: [],
	membershipCount: 0,
	repoPermissionCount: 1,
};

function workspace(role: "MEMBER" | "ADMIN" = "MEMBER") {
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership(role))),
		http.get("*/workspaces/acme/reviewed-work", () => HttpResponse.json({ content: [] })),
		http.get("*/workspaces/acme/reviewed-work/members", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/people/open-work", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/teams", () => HttpResponse.json([team])),
		http.get("*/workspaces/acme/teams/21", () => HttpResponse.json(team)),
		http.get("*/workspaces/acme/activity/work", () => HttpResponse.json({ content: [] })),
		http.get("*/workspaces/acme/activity/facets", () =>
			HttpResponse.json({ teams: [], repositories: [] }),
		),
	);
}

describe("People", () => {
	it("shows missing reviews across all time without a repository and carries the period to the person", async () => {
		workspace("ADMIN");
		const windows: URLSearchParams[] = [];
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme", { providerType: undefined })]),
			),
			http.get("*/workspaces/acme/teams", () => HttpResponse.json([])),
			http.get("*/workspaces/acme/people", () =>
				HttpResponse.json({ content: [alex], totalElements: 1, totalPages: 1, page: 0, size: 10 }),
			),
			http.get("*/workspaces/acme/members", () =>
				HttpResponse.json({ content: [], totalElements: 0, totalPages: 0, page: 0, size: 2 }),
			),
			http.get("*/workspaces/acme/reviewed-work/members", ({ request }) => {
				windows.push(new URL(request.url).searchParams);
				return HttpResponse.json([
					{
						account: { id: "814", displayName: "Sam Carter", identities: [], status: "ACTIVE" },
						reviews: [],
					},
				]);
			}),
		);
		renderRouteAt("/w/acme/people?range=all");
		const missing = await screen.findByRole(
			"button",
			{ name: /No reviews in this period/u },
			ROUTE_RENDER_WAIT,
		);
		expect(windows[0]?.get("from")).toBe("1970-01-01T00:00:00.000Z");
		await userEvent.setup().click(missing);
		const link = await screen.findByRole<HTMLAnchorElement>("link", { name: "Sam Carter" });
		expect(new URL(link.href).pathname).toBe("/w/acme/people/814");
		expect(parseSearch(new URL(link.href).search).range).toBe("all");
	});

	it("keeps named review data off an instance admin's elevated view", async () => {
		workspace("ADMIN");
		const reads: string[] = [];
		server.use(
			http.get("*/workspaces/acme/members/me", () =>
				HttpResponse.json({ ...ownMembership("ADMIN"), elevatedViaInstanceAdmin: true }),
			),
			http.get("*/workspaces/acme/people/814", () => HttpResponse.json({ ...alex, id: "814" })),
			http.get("*/workspaces/acme/reviewed-work", ({ request }) => {
				reads.push(request.url);
				return HttpResponse.json({ content: [] });
			}),
			http.get("*/workspaces/acme/members", ({ request }) => {
				reads.push(request.url);
				return HttpResponse.json({ content: [] });
			}),
		);
		renderRouteAt("/w/acme/people/814");
		await screen.findByRole("link", { name: "Manage" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("heading", { name: "Hephaestus reviews" })).toBeNull();
		expect(reads).toStrictEqual([]);
	});

	it("searches the whole roster and opens a person who has no work", async () => {
		workspace();
		const requests: (string | null)[] = [];
		server.use(
			http.get("*/workspaces/acme/people", ({ request }) => {
				requests.push(new URL(request.url).searchParams.get("q"));
				return HttpResponse.json({
					content: [alex],
					totalElements: 300,
					page: 0,
					size: 10,
					totalPages: 30,
				});
			}),
			http.get("*/workspaces/acme/people/7", () => HttpResponse.json(alex)),
		);
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/w/acme/people");
		await user.click(await screen.findByRole("radio", { name: "All people" }));
		await user.type(await screen.findByRole("searchbox", { name: "Search people" }), "rivera");
		await waitFor(() => expect(requests).toContain("rivera"));
		const person = await screen.findByRole("link", { name: "Alex Rivera" });
		await user.click(person);
		await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/people/7"));
		await screen.findByRole("heading", { name: "Alex Rivera" });
		screen.getByText("No work to show");
		expect(screen.queryByText("Feedback")).toBeNull();
		expect(screen.queryByText("Included in reviews")).toBeNull();
	});

	it("keeps a failed roster read separate from teams", async () => {
		workspace();
		server.use(
			http.get("*/workspaces/acme/people", () => new HttpResponse(null, { status: 503 })),
			http.get("*/workspaces/acme/activity/people", () => new HttpResponse(null, { status: 503 })),
		);
		const user = userEvent.setup();
		renderRouteAt("/w/acme/people?all=false");
		await screen.findByRole("link", { name: "Telemetry" });
		expect(screen.queryByText("Couldn’t load people")).toBeNull();
		await user.click(await screen.findByRole("radio", { name: "All people" }));
		await screen.findByText("Couldn’t load people");
		await user.click(screen.getByRole("radio", { name: "Teams" }));
		await screen.findByRole("link", { name: "Telemetry" });
		expect(screen.queryByText("No people yet")).toBeNull();
	});

	it("keeps the selected Work scope through the canonical person link and category", async () => {
		workspace();
		const person = { ...alex, workAuthorId: 7 };
		const reads: URLSearchParams[] = [];
		server.use(
			http.get("*/workspaces/acme/people/:personId", () => HttpResponse.json(person)),
			http.get("*/workspaces/acme/activity/people/7", () => HttpResponse.json(ownActivity)),
			http.get("*/workspaces/acme/activity/people/7/work", ({ request }) => {
				reads.push(new URL(request.url).searchParams);
				return HttpResponse.json({ content: [] });
			}),
		);
		const { router } = renderRouteAtWithRouter(
			"/w/acme/people/scm-7?team=21&repo=orbit-labs/service&range=30d&category=reviews",
		);

		await screen.findByRole("heading", { name: "Alex Rivera" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(reads).toHaveLength(1));
		expect(router.state.location.pathname).toBe("/w/acme/people/7");
		expect(reads[0]?.get("team")).toBe("21");
		expect(reads[0]?.getAll("repo")).toStrictEqual(["orbit-labs/service"]);
		expect(reads[0]?.get("range")).toBe("30d");
		expect(reads[0]?.getAll("kinds")).toContain("REVIEW_APPROVED");
	});
});

describe("a team", () => {
	it("opens a team without members and links to the same team in Work", async () => {
		workspace();
		renderRouteAt("/w/acme/teams/21");
		await screen.findByRole("heading", { name: "Telemetry" });
		screen.getByText("No team members");
		const teamWork = screen.getByRole<HTMLAnchorElement>("link", { name: "Team work" });
		expect(parseSearch(new URL(teamWork.href).search).team).toBe("21");
		expect(screen.queryByRole("button", { name: "Hide team" })).toBeNull();
	});

	it("saves a visibility change for the open team only", async () => {
		workspace("ADMIN");
		let hidden = false;
		server.use(
			http.get("*/workspaces/acme/teams/21", () => HttpResponse.json({ ...team, hidden })),
			http.patch("*/workspaces/acme/teams/21/visibility", async ({ request }) => {
				await expect(request.json()).resolves.toStrictEqual({ hidden: true });
				hidden = true;
				return new HttpResponse(null, { status: 200 });
			}),
		);
		renderRouteAt("/w/acme/teams/21?range=30d");
		const user = userEvent.setup();
		await user.click(await screen.findByRole("link", { name: "Manage" }));
		await user.click(await screen.findByRole("button", { name: "Hide team" }));
		await screen.findByRole("button", { name: "Show team" });
		const back = screen.getByRole<HTMLAnchorElement>("link", { name: "Back to Telemetry" });
		expect(parseSearch(new URL(back.href).search).range).toBe("30d");
	});
});
