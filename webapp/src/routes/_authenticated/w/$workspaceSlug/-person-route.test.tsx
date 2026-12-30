import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, expect, it, vi } from "vitest";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { exampleReference } from "@/stories/integrations/test-data";
import { ObserverStub } from "@/test/observers";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

const address = "/w/acme/people/member.7?place=org%3A17";
const place = {
	key: "org:17",
	kind: "ORGANIZATION",
	membersVisible: true,
	tool: "GITHUB",
	connections: [],
	reference: exampleReference({
		provider: "GITHUB",
		kind: "ORGANIZATION",
		id: "17",
		title: "Atlas",
	}),
};
const person = {
	key: "member.7",
	name: "Ada",
	accounts: [
		{
			key: "actor.8",
			automated: false,
			places: [{ placeKey: place.key, role: "OWNER" }],
			reference: exampleReference({
				provider: "GITHUB",
				kind: "USER",
				id: "8",
				title: "Ada on GitHub",
				nativeLabel: "ada-17",
			}),
		},
	],
};
beforeAll(async () => loadRouteCode(address, "/w/acme/people"), ROUTE_RENDER_WAIT.timeout);
beforeEach(() => {
	vi.stubGlobal("IntersectionObserver", ObserverStub);
	server.use(
		http.get("*/workspaces/acme/conversation", () =>
			HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 }),
		),
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("MEMBER"))),
		http.get("*/workspaces/acme/places", () => HttpResponse.json([place])),
		http.get("*/workspaces/acme/tools", () =>
			HttpResponse.json([
				{
					key: "GITHUB",
					name: "GitHub",
					connected: true,
					activities: [],
					workKinds: [],
					placeKinds: [
						{
							code: place.kind,
							name: { one: "organization", many: "organizations" },
							within: [],
							roles: [{ code: "OWNER", name: "Owner" }],
						},
					],
				},
			]),
		),
		http.get("*/workspaces/acme/people/member.7", () => HttpResponse.json(person)),
	);
});
it("opens a person by key, keeps the place on Work and reads its roster separately", async () => {
	const user = userEvent.setup();
	const reads: URL[] = [];
	server.use(
		http.get("*/workspaces/acme/people", ({ request }) => {
			reads.push(new URL(request.url));
			return HttpResponse.json({ content: [person] });
		}),
	);
	renderRouteAtWithRouter(address);
	await screen.findByRole("heading", { name: "Ada" }, ROUTE_RENDER_WAIT);
	screen.getByText("Owner");
	expect(screen.getByRole("link", { name: "Work by Ada" }).getAttribute("href")).toBe(
		"/w/acme/work?view=people&place=org%3A17&person=member.7",
	);
	expect(reads).toHaveLength(0);
	await user.click(screen.getByRole("link", { name: /^Atlas/u }));
	const level = within(await screen.findByRole("dialog", { name: "Atlas" }));
	await level.findByRole("link", { name: /^Ada/u });
	expect(reads[0]?.searchParams.get("place")).toBe(place.key);
});
it("resolves a shared person address outside the loaded rows without adding it to the list", async () => {
	server.use(http.get("*/workspaces/acme/people", () => HttpResponse.json({ content: [] })));
	renderRouteAtWithRouter("/w/acme/people?q=Bob&detail=person:member.7");
	const panel = await screen.findByRole("dialog", { name: "Ada" }, ROUTE_RENDER_WAIT);
	within(panel).getByText("Owner");
	expect(within(panel).getByRole("link", { name: "Open as page" }).getAttribute("href")).toBe(
		"/w/acme/people/member.7?q=Bob",
	);
	await screen.findByText("No matching people");
});
it("keeps a refused person out of the page", async () => {
	server.use(
		http.get("*/workspaces/acme/people/member.7", () =>
			HttpResponse.json({ status: 403 }, { status: 403 }),
		),
	);
	renderRouteAtWithRouter(address);
	await screen.findByText("You do not have access to this person", undefined, ROUTE_RENDER_WAIT);
	expect(screen.queryByText("Ada")).toBeNull();
});

it("keeps the person address through a workspace outage and waits for access before reading", async () => {
	const user = userEvent.setup();
	const personRead = vi.fn(() => HttpResponse.json(person));
	server.use(
		http.get("*/workspaces", () => new HttpResponse(null, { status: 503 })),
		http.get("*/workspaces/acme/people/member.7", personRead),
	);
	const { router } = renderRouteAtWithRouter(address);
	await screen.findByText("Couldn’t check workspace access", undefined, ROUTE_RENDER_WAIT);
	const retry = await screen.findByRole("button", { name: "Retry" }, ROUTE_RENDER_WAIT);
	expect(personRead).not.toHaveBeenCalled();
	expect(router.state.location.pathname).toBe("/w/acme/people/member.7");
	server.use(http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])));
	await user.click(retry);
	await screen.findByRole("heading", { name: "Ada" }, ROUTE_RENDER_WAIT);
	expect(personRead).toHaveBeenCalledOnce();
});
