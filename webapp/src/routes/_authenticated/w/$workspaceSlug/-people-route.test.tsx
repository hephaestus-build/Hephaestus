import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it } from "vitest";

import { parseSearch } from "@/lib/router-search";

import type { WorkspacePerson } from "@/api/types.gen";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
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
	);
}

describe("People", () => {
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
		renderRouteAt("/w/acme/people");
		await screen.findByText("We could not load people");
		await screen.findByRole("link", { name: "Telemetry" });
		expect(screen.queryByText("No people yet")).toBeNull();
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
