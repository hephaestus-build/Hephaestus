import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it } from "vitest";
import { z } from "zod";

import type { TeamProject, WorkspaceMembership } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { problemType } from "@/lib/problem-detail";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

const PATH = "/w/acme/admin/team-projects";
const TEAMS = "*/workspaces/acme/admin/team-projects";

beforeAll(async () => loadRouteCode(PATH), ROUTE_RENDER_WAIT.timeout);

function member(id: number, displayName: string, login: string): Wire<WorkspaceMembership> {
	return ownMembership("MEMBER", {
		account: {
			id: String(id),
			status: "ACTIVE",
			displayName,
			identities: [{ provider: "GITHUB", login }],
		},
	});
}

const ADA = member(1, "Ada Lovelace", "ada");
const ALAN = member(2, "Alan Turing", "alan");

function page<T>(content: T[], pageNumber = 0, totalPages = 1) {
	return { content, page: pageNumber, size: 100, totalElements: content.length, totalPages };
}

/** What the server holds for acme, which the tests change through the API. */
interface Acme {
	mentorOn: boolean;
	teams: TeamProject[];
	members: Wire<WorkspaceMembership>[][];
}

function serveAcme(acme: Acme) {
	const reads = { teams: 0, memberPages: [] as string[] };
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme", () =>
			HttpResponse.json({ ...workspaceListItem("acme"), teamMentorEnabled: acme.mentorOn }),
		),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("ADMIN")),
		),
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/members", ({ request }) => {
			const pageNumber = Number(new URL(request.url).searchParams.get("page") ?? "0");
			reads.memberPages.push(new URL(request.url).searchParams.toString());
			return HttpResponse.json(
				page(acme.members[pageNumber] ?? [], pageNumber, acme.members.length),
			);
		}),
		http.get(TEAMS, () => {
			reads.teams += 1;
			if (!acme.mentorOn) {
				return HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 });
			}
			return HttpResponse.json(page(acme.teams));
		}),
		http.patch("*/workspaces/acme/features", async ({ request }) => {
			const body = FeaturesBody.parse(await request.json());
			acme.mentorOn = body.teamMentorEnabled ?? acme.mentorOn;
			return HttpResponse.json({ ...workspaceListItem("acme"), teamMentorEnabled: acme.mentorOn });
		}),
	);
	return reads;
}

const FeaturesBody = z.object({ teamMentorEnabled: z.boolean().optional() });
const CreateBody = z.object({ name: z.string(), requestKey: z.uuid() });

const WAYFINDING: TeamProject = {
	id: "c1000000-0000-4000-8000-000000000001",
	name: "Wayfinding",
	members: [],
};

describe("team projects admin page", () => {
	it("reads no team projects while the team mentor is off, and turning it on shows them", async () => {
		const user = userEvent.setup();
		const acme: Acme = { mentorOn: false, teams: [WAYFINDING], members: [[ADA]] };
		const reads = serveAcme(acme);
		let patched: unknown;
		server.use(
			http.patch("*/workspaces/acme/features", async ({ request }) => {
				patched = await request.json();
				acme.mentorOn = true;
				return HttpResponse.json({ ...workspaceListItem("acme"), teamMentorEnabled: true });
			}),
		);
		renderRouteAt(PATH);

		await screen.findByRole("heading", { name: "The team mentor is off" }, ROUTE_RENDER_WAIT);
		expect(reads.teams).toBe(0);
		expect(screen.queryByRole("textbox", { name: "Team project name" })).toBeNull();

		await user.click(screen.getByRole("switch", { name: "Team mentor" }));

		await screen.findByRole("article", { name: "Team Wayfinding" }, ROUTE_RENDER_WAIT);
		expect(patched).toStrictEqual({ teamMentorEnabled: true });
		expect(screen.getByRole("switch", { name: "Team mentor" }).getAttribute("aria-checked")).toBe(
			"true",
		);
	});

	it("turns the team mentor off again", async () => {
		const user = userEvent.setup();
		const acme: Acme = { mentorOn: true, teams: [WAYFINDING], members: [[ADA]] };
		serveAcme(acme);
		renderRouteAt(PATH);
		const toggle = await screen.findByRole("switch", { name: "Team mentor" }, ROUTE_RENDER_WAIT);
		await screen.findByRole("article", { name: "Team Wayfinding" }, ROUTE_RENDER_WAIT);

		await user.click(toggle);

		await screen.findByRole("heading", { name: "The team mentor is off" }, ROUTE_RENDER_WAIT);
		expect(acme.mentorOn).toBe(false);
		expect(screen.queryByRole("article", { name: "Team Wayfinding" })).toBeNull();
	});

	it("creates a team project with a new request key and shows it", async () => {
		const user = userEvent.setup();
		const acme: Acme = { mentorOn: true, teams: [], members: [[ADA]] };
		serveAcme(acme);
		const created: string[] = [];
		server.use(
			http.post(TEAMS, async ({ request }) => {
				const body = CreateBody.parse(await request.json());
				created.push(body.name);
				const team = { id: "c1000000-0000-4000-8000-000000000009", name: body.name, members: [] };
				acme.teams = [...acme.teams, team];
				return HttpResponse.json(team, { status: 201 });
			}),
		);
		renderRouteAt(PATH);
		await screen.findByRole("heading", { name: "No team projects yet" }, ROUTE_RENDER_WAIT);

		await user.type(screen.getByRole("textbox", { name: "Team project name" }), "  Library ");
		await user.click(screen.getByRole("button", { name: "Create team project" }));

		await screen.findByRole("article", { name: "Team Library" }, ROUTE_RENDER_WAIT);
		// CreateBody refuses a body without a UUID request key.
		expect(created).toStrictEqual(["Library"]);
	});

	it("offers members from every page of the workspace and adds the chosen one", async () => {
		const user = userEvent.setup();
		const acme: Acme = { mentorOn: true, teams: [WAYFINDING], members: [[ADA], [ALAN]] };
		const reads = serveAcme(acme);
		const added: string[] = [];
		server.use(
			http.put(`${TEAMS}/:teamId/members/:accountId`, ({ params }) => {
				added.push(`${String(params.teamId)} ${String(params.accountId)}`);
				acme.teams = [
					{ ...WAYFINDING, members: [{ accountId: 2, displayName: "Alan Turing", login: "alan" }] },
				];
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAt(PATH);
		const team = await screen.findByRole("article", { name: "Team Wayfinding" }, ROUTE_RENDER_WAIT);

		await user.click(
			within(team).getByRole("combobox", { name: "Choose a member to add to Team Wayfinding" }),
		);
		await user.click(await screen.findByRole("option", { name: "Alan Turing (alan)" }));
		await user.click(within(team).getByRole("button", { name: "Add to team" }));

		await within(team).findByRole(
			"list",
			{ name: "Members of Team Wayfinding" },
			ROUTE_RENDER_WAIT,
		);
		expect(added).toStrictEqual([`${WAYFINDING.id} 2`]);
		expect(reads.memberPages).toStrictEqual(["page=0&size=100", "page=1&size=100"]);
	});

	it("removes a member after the admin confirms", async () => {
		const user = userEvent.setup();
		const withAlan = { ...WAYFINDING, members: [{ accountId: 2, displayName: "Alan Turing" }] };
		const acme: Acme = { mentorOn: true, teams: [withAlan], members: [[ADA, ALAN]] };
		serveAcme(acme);
		const removed: string[] = [];
		server.use(
			http.delete(`${TEAMS}/:teamId/members/:accountId`, ({ params }) => {
				removed.push(`${String(params.teamId)} ${String(params.accountId)}`);
				acme.teams = [WAYFINDING];
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAt(PATH);
		await screen.findByRole("article", { name: "Team Wayfinding" }, ROUTE_RENDER_WAIT);

		await user.click(
			screen.getByRole("button", { name: "Remove Alan Turing from Team Wayfinding" }),
		);
		expect(removed).toStrictEqual([]);
		await user.click(await screen.findByRole("button", { name: "Remove from team" }));

		await screen.findByText("No members yet. Add one below.", undefined, ROUTE_RENDER_WAIT);
		expect(removed).toStrictEqual([`${WAYFINDING.id} 2`]);
	});

	it("shows a removal whose recovery record waits as done", async () => {
		const user = userEvent.setup();
		const withAlan = { ...WAYFINDING, members: [{ accountId: 2, displayName: "Alan Turing" }] };
		const acme: Acme = { mentorOn: true, teams: [withAlan], members: [[ADA, ALAN]] };
		serveAcme(acme);
		server.use(
			http.delete(`${TEAMS}/:teamId/members/:accountId`, () => {
				acme.teams = [WAYFINDING];
				return HttpResponse.json(
					{ status: 503, type: problemType("journal-pending") },
					{ status: 503 },
				);
			}),
		);
		renderRouteAt(PATH);
		await screen.findByRole("article", { name: "Team Wayfinding" }, ROUTE_RENDER_WAIT);

		await user.click(
			screen.getByRole("button", { name: "Remove Alan Turing from Team Wayfinding" }),
		);
		await user.click(await screen.findByRole("button", { name: "Remove from team" }));

		await screen.findByText("No members yet. Add one below.", undefined, ROUTE_RENDER_WAIT);
		expect(
			screen.queryByText("Your last change to this team was not saved. Try again."),
		).toBeNull();
	});

	it("says on the team that a refused removal was not saved", async () => {
		const user = userEvent.setup();
		const withAlan = { ...WAYFINDING, members: [{ accountId: 2, displayName: "Alan Turing" }] };
		const acme: Acme = { mentorOn: true, teams: [withAlan], members: [[ADA, ALAN]] };
		serveAcme(acme);
		server.use(
			http.delete(`${TEAMS}/:teamId/members/:accountId`, () =>
				HttpResponse.json(
					{ status: 409, type: problemType("concurrent-modification") },
					{ status: 409 },
				),
			),
		);
		renderRouteAt(PATH);
		const team = await screen.findByRole("article", { name: "Team Wayfinding" }, ROUTE_RENDER_WAIT);

		await user.click(
			within(team).getByRole("button", { name: "Remove Alan Turing from Team Wayfinding" }),
		);
		await user.click(await screen.findByRole("button", { name: "Remove from team" }));

		await within(team).findByText(
			"Your last change to this team was not saved. Try again.",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		// The member stays, because the server refused the removal.
		within(team).getByText("Alan Turing");
	});

	it("says the team projects could not load and reads again on retry", async () => {
		const user = userEvent.setup();
		const acme: Acme = { mentorOn: true, teams: [WAYFINDING], members: [[ADA]] };
		serveAcme(acme);
		server.use(
			http.get(
				TEAMS,
				() => HttpResponse.json({ status: 500, title: "Internal Server Error" }, { status: 500 }),
				{ once: true },
			),
		);
		renderRouteAt(PATH);

		await screen.findByText("Team projects could not load", undefined, ROUTE_RENDER_WAIT);
		await user.click(screen.getByRole("button", { name: /retry|try again/iu }));
		await screen.findByRole("article", { name: "Team Wayfinding" }, ROUTE_RENDER_WAIT);
	});
});
