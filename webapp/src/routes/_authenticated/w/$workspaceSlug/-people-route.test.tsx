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
		http.get("*/workspaces/acme/teams", () => HttpResponse.json([team])),
		http.get("*/workspaces/acme/teams/21", () => HttpResponse.json(team)),
		http.get("*/workspaces/acme/activity/work", () => HttpResponse.json({ content: [] })),
		http.get("*/workspaces/acme/activity/facets", () =>
			HttpResponse.json({ teams: [], repositories: [] }),
		),
	);
}

describe("People", () => {
	it("keeps the existing Leave action for a team project when the team mentor is off", async () => {
		workspace();
		server.use(
			http.get("*/workspaces/acme", () =>
				HttpResponse.json({ ...workspaceListItem("acme"), teamMentorEnabled: false }),
			),
			http.get("*/workspaces/acme/teams", () => HttpResponse.json([])),
			http.get("*/workspaces/acme/team-projects/mine", () =>
				HttpResponse.json([{ id: "wayfinding", name: "Wayfinding" }]),
			),
			http.get("*/workspaces/acme/people", () =>
				HttpResponse.json({ content: [], page: 0, size: 10, totalElements: 0, totalPages: 0 }),
			),
		);
		renderRouteAt("/w/acme/people");
		await screen.findByRole("button", { name: "Leave Team Wayfinding" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("link", { name: "Wayfinding" })).toBeNull();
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
		screen.getByText("No work to show.");
		expect(screen.queryByText("Feedback")).toBeNull();
		expect(screen.queryByText("Included in reviews")).toBeNull();
	});

	it("keeps a failed roster read separate from teams", async () => {
		workspace();
		server.use(http.get("*/workspaces/acme/people", () => new HttpResponse(null, { status: 503 })));
		const user = userEvent.setup();
		renderRouteAt("/w/acme/people");
		await screen.findByRole("link", { name: "Telemetry" });
		expect(screen.queryByText("We could not load people")).toBeNull();
		await user.click(await screen.findByRole("radio", { name: "All people" }));
		await screen.findByText("We could not load people");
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
		renderRouteAt("/w/acme/teams/21");
		await userEvent.setup().click(await screen.findByRole("button", { name: "Hide team" }));
		await screen.findByRole("button", { name: "Show team" });
	});
});
