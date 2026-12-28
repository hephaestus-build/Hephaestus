import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it, vi } from "vitest";

import { problemType } from "@/lib/problem-detail";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { ObserverStub } from "@/test/observers";
import {
	loadRouteCode,
	ROUTE_RENDER_WAIT,
	renderRouteAt,
	renderRouteAtWithRouter,
} from "@/test/router-harness";

const TEAM = "7a000000-0000-4000-8000-000000000001";
const PAGE = `/w/acme/team-projects/${TEAM}`;
const TEAM_URL = `*/workspaces/acme/team-projects/${TEAM}`;
const LEAVE_URL = `${TEAM_URL}/members/me`;

beforeAll(async () => loadRouteCode(PAGE, "/w/acme/people"), ROUTE_RENDER_WAIT.timeout);

const notFound = () => HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 });

/** A member of Team Wayfinding. `inTeam` is what the server holds, and the reads follow it. */
function serveTeam() {
	const held_ = { inTeam: true };
	vi.stubGlobal("IntersectionObserver", ObserverStub);
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme", () =>
			HttpResponse.json({ ...workspaceListItem("acme"), teamMentorEnabled: true }),
		),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("MEMBER"))),
		http.get("*/workspaces/acme/teams", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/people", () =>
			HttpResponse.json({ content: [], page: 0, size: 10, totalElements: 0, totalPages: 0 }),
		),
		http.get("*/workspaces/acme/conversation", () => notFound()),
		http.get("*/workspaces/acme/team-projects/mine", () =>
			HttpResponse.json(held_.inTeam ? [{ id: TEAM, name: "Wayfinding" }] : []),
		),
		http.get(`${TEAM_URL}/versions`, () =>
			held_.inTeam ? HttpResponse.json({ content: [] }) : notFound(),
		),
		http.get(`${TEAM_URL}/reviews`, () =>
			held_.inTeam ? HttpResponse.json({ content: [] }) : notFound(),
		),
		http.get(TEAM_URL, () =>
			held_.inTeam
				? HttpResponse.json({
						id: TEAM,
						name: "Wayfinding",
						members: [{ displayName: "Ada Lovelace" }, { displayName: "Alan Turing" }],
					})
				: notFound(),
		),
	);
	return held_;
}

async function leaveTheTeam(user: ReturnType<typeof userEvent.setup>) {
	await user.click(await screen.findByRole("button", { name: "Leave team" }, ROUTE_RENDER_WAIT));
	const dialog = await screen.findByRole("alertdialog", { name: "Leave Team Wayfinding?" });
	await user.click(within(dialog).getByRole("button", { name: "Leave team" }));
}

describe("the page of a team project", () => {
	it("names the team and its members, and links to its reviews", async () => {
		serveTeam();
		renderRouteAt(PAGE);

		await screen.findByRole("heading", { name: "Team Wayfinding" }, ROUTE_RENDER_WAIT);
		const members = within(screen.getByRole("list", { name: "2 members" })).getAllByRole(
			"listitem",
		);
		expect(members.map((member) => member.textContent)).toStrictEqual([
			"Ada Lovelace",
			"Alan Turing",
		]);
		expect(screen.getByRole("link", { name: "Back to People" }).getAttribute("href")).toBe(
			"/w/acme/people",
		);
		expect(screen.getByRole("link", { name: "Open reviews" }).getAttribute("href")).toBe(
			`${PAGE}/reviews`,
		);
	});

	it.each([
		{ who: "a person outside the team", path: PAGE },
		{ who: "an address that names no team", path: "/w/acme/team-projects/not-a-team" },
	])("is not found for $who", async ({ path }) => {
		serveTeam().inTeam = false;
		renderRouteAt(path);

		await screen.findByRole("heading", { name: /not find this page/u }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: "Leave team" })).toBeNull();
	});

	it.each([
		{ answer: "204", reply: () => new HttpResponse(null, { status: 204 }) },
		{
			answer: "the person left and only the recovery record waits",
			reply: () =>
				HttpResponse.json({ status: 503, type: problemType("journal-pending") }, { status: 503 }),
		},
	])("leaves the team and opens People: $answer", async ({ reply }) => {
		const user = userEvent.setup();
		const held = serveTeam();
		server.use(
			http.delete(LEAVE_URL, () => {
				held.inTeam = false;
				return reply();
			}),
		);
		const { router } = renderRouteAtWithRouter(PAGE);

		await leaveTheTeam(user);

		await screen.findByText("You left Team Wayfinding", undefined, ROUTE_RENDER_WAIT);
		await waitFor(
			() => expect(router.state.location.pathname).toBe("/w/acme/people"),
			ROUTE_RENDER_WAIT,
		);
		await screen.findByRole("heading", { level: 1, name: "People" }, ROUTE_RENDER_WAIT);
		await waitFor(
			() => expect(screen.queryByRole("link", { name: "Team Wayfinding" })).toBeNull(),
			ROUTE_RENDER_WAIT,
		);
	});

	it.each([
		{
			name: "shows the server's reason",
			reply: { status: 409, detail: "Another change got in the way. Try again." },
			shown: "Another change got in the way. Try again.",
		},
		{
			name: "does not claim that the person stayed after a server failure",
			reply: { status: 500, detail: "Something broke." },
			shown: "We could not confirm that you left the team. Try again.",
		},
	])("keeps the page when the leave fails, and $name", async ({ reply, shown }) => {
		const user = userEvent.setup();
		serveTeam();
		server.use(http.delete(LEAVE_URL, () => HttpResponse.json(reply, { status: reply.status })));
		const { router } = renderRouteAtWithRouter(PAGE);

		await leaveTheTeam(user);

		await screen.findByText(shown, undefined, ROUTE_RENDER_WAIT);
		expect(router.state.location.pathname).toBe(PAGE);
	});
});
