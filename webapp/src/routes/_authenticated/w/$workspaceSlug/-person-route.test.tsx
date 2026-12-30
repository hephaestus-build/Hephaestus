import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { assert, beforeAll, beforeEach, expect, it, vi } from "vitest";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { exampleReference } from "@/stories/integrations/test-data";
import { deferred } from "@/test/async";
import { ObserverStub } from "@/test/observers";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

const address = "/w/acme/people/member.7?tool=GITHUB&organization=17";
const atlas = { id: "17", name: "Atlas", server: "github.com", membersVisible: true };
const owner = { code: "OWNER", name: "Owner" };
const person = {
	key: "member.7",
	name: "Ada",
	accounts: [
		{
			key: "actor.8",
			automated: false,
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
		http.get("*/workspaces/acme/tools", () =>
			HttpResponse.json([
				{
					key: "GITHUB",
					name: "GitHub",
					connected: true,
					activities: [],
					workKinds: [],
					placeKinds: [],
				},
			]),
		),
		http.get("*/workspaces/acme/work/github/organizations", () => HttpResponse.json([atlas])),
		http.get("*/workspaces/acme/work/github/teams", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/work/github/repositories", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/work/github/memberships", () =>
			HttpResponse.json([
				{
					personKey: person.key,
					accountKey: "actor.8",
					organizations: [{ id: atlas.id, role: owner }],
					teams: [],
				},
			]),
		),
		http.get("*/workspaces/acme/people/member.7", () => HttpResponse.json(person)),
	);
});
it("opens a person by key and reads the organization’s members at GitHub’s own address", async () => {
	const user = userEvent.setup();
	const everybody = vi.fn(() => HttpResponse.json({ content: [person] }));
	const reads: URL[] = [];
	server.use(
		http.get("*/workspaces/acme/people", everybody),
		http.get("*/workspaces/acme/work/github/organizations/17/members", ({ request }) => {
			reads.push(new URL(request.url));
			return HttpResponse.json({
				content: [{ person, memberships: [{ accountKey: "actor.8", role: owner }] }],
			});
		}),
	);
	renderRouteAtWithRouter(address);
	await screen.findByRole("heading", { name: "Ada" }, ROUTE_RENDER_WAIT);
	await screen.findByText("Owner");

	expect(reads).toHaveLength(0);
	await user.click(screen.getByRole("link", { name: /^Atlas/u }));
	const level = within(await screen.findByRole("dialog", { name: "Atlas" }));
	await level.findByRole("link", { name: /^Ada/u });
	expect(reads[0]?.searchParams.get("automated")).toBe("false");
	expect(everybody).not.toHaveBeenCalled();
});
it("shows a team whose members are not visible without reading or inventing its members", async () => {
	const read = vi.fn(() => HttpResponse.json({ content: [] }));
	server.use(
		http.get("*/workspaces/acme/work/github/teams", () =>
			HttpResponse.json([
				{
					id: "42",
					name: "Design",
					organizationId: atlas.id,
					server: "github.com",
					membersVisible: false,
				},
			]),
		),
		http.get("*/workspaces/acme/work/github/teams/42/members", read),
		http.get("*/workspaces/acme/people", read),
	);
	renderRouteAtWithRouter("/w/acme/people?tool=GITHUB&team=42");
	const heading = await screen.findByRole("heading", { name: "Design" }, ROUTE_RENDER_WAIT);
	screen.getByText("Members not visible");
	expect(screen.queryByText("No people")).toBeNull();
	await userEvent.click(within(heading).getByRole("link"));
	const panel = within(await screen.findByRole("dialog", { name: "Design" }));
	await panel.findByText("Members not visible");
	expect(read).not.toHaveBeenCalled();
});
it("resolves a shared person address outside the loaded rows without adding it to the list", async () => {
	server.use(http.get("*/workspaces/acme/people", () => HttpResponse.json({ content: [] })));
	renderRouteAtWithRouter("/w/acme/people?q=Bob&detail=person:member.7");
	const panel = await screen.findByRole("dialog", { name: "Ada" }, ROUTE_RENDER_WAIT);
	await within(panel).findByText("Owner");
	expect(
		within(panel).getAllByRole("link", { name: "Open as page" })[0]?.getAttribute("href"),
	).toBe("/w/acme/people/member.7?q=Bob");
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

const member = { id: "87", displayName: "Ada", identities: [], status: "ACTIVE" as const };
it("keeps a GitHub owner’s workspace role separate and refreshes it after a change", async () => {
	const user = userEvent.setup();
	let membership = ownMembership("MEMBER", { account: member });
	server.use(
		http.get("*/workspaces/acme", () =>
			HttpResponse.json({ ...workspaceListItem("acme"), hasRoster: false }),
		),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("ADMIN"))),
		http.get("*/workspaces/acme/members/87", () => HttpResponse.json(membership)),
		http.post("*/workspaces/acme/members/assign", () => {
			membership = ownMembership("ADMIN", { account: member });
			return HttpResponse.json(membership);
		}),
		http.get("*/workspaces/acme/people", () =>
			HttpResponse.json({ content: [{ ...person, member, membership }] }),
		),
	);
	renderRouteAtWithRouter("/w/acme/people");
	await screen.findByRole("link", { name: "Ada" }, ROUTE_RENDER_WAIT);
	const table = within(screen.getByRole("table", { name: "People" }));
	table.getByRole("columnheader", { name: "Workspace role" });
	table.getByRole("cell", { name: "Member" });
	expect(table.queryByText("Owner")).toBeNull();
	await user.click(table.getByRole("link", { name: "Ada" }));
	const panel = within(await screen.findByRole("dialog", { name: "Ada" }));
	await panel.findByText("Owner");
	await user.click(await panel.findByRole("combobox", { name: "Role of Ada" }));
	await user.click(await screen.findByRole("option", { name: "Admin" }));
	await user.click(panel.getByRole("button", { name: "Close" }));
	await table.findByRole("cell", { name: "Admin" });
});
function memberDrawer(reader: "MEMBER" | "ADMIN", target: "OWNER" | "MEMBER") {
	const read = vi.fn();
	server.use(
		http.get("*/workspaces/acme", () =>
			HttpResponse.json({ ...workspaceListItem("acme"), hasRoster: false }),
		),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership(reader))),
		http.get("*/workspaces/acme/members/87", () => {
			read();
			return HttpResponse.json(ownMembership(target, { account: member }));
		}),
		http.get("*/workspaces/acme/people", () =>
			HttpResponse.json({ content: [{ ...person, member }] }),
		),
		http.get("*/workspaces/acme/people/member.7", () => HttpResponse.json({ ...person, member })),
	);
	renderRouteAtWithRouter("/w/acme/people?detail=person:member.7");
	return read;
}

it("lets an admin manage workspace access from a person and cancel removal", async () => {
	const user = userEvent.setup();
	memberDrawer("ADMIN", "MEMBER");
	const panel = within(await screen.findByRole("dialog", { name: "Ada" }, ROUTE_RENDER_WAIT));
	await panel.findByRole("combobox", { name: "Role of Ada" }, ROUTE_RENDER_WAIT);
	await user.click(panel.getByRole("button", { name: "Actions for Ada" }));
	await user.click(await screen.findByRole("menuitem", { name: "Remove from workspace" }));
	const dialog = await screen.findByRole("alertdialog", {
		name: "Remove Ada from this workspace?",
	});
	await user.click(within(dialog).getByRole("button", { name: "Cancel" }));
	await panel.findByRole("button", { name: "Actions for Ada" });
});
it("keeps removal disabled when a role change outlives the drawer", async () => {
	const user = userEvent.setup();
	const change = deferred();
	const started = deferred();
	let membership = ownMembership("MEMBER", { account: member });
	memberDrawer("ADMIN", "MEMBER");
	server.use(
		http.post("*/workspaces/acme/members/assign", async () => {
			started.resolve();
			await change.promise;
			membership = ownMembership("ADMIN", { account: member });
			return HttpResponse.json(membership);
		}),
		http.get("*/workspaces/acme/members/87", () => HttpResponse.json(membership)),
	);
	try {
		const panel = within(await screen.findByRole("dialog", { name: "Ada" }, ROUTE_RENDER_WAIT));
		await user.click(await panel.findByRole("combobox", { name: "Role of Ada" }));
		await user.click(await screen.findByRole("option", { name: "Admin" }));
		await started.promise;
		const [page] = panel.getAllByRole("link", { name: "Open as page" });
		assert.isDefined(page);
		await user.click(page);
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		const actions = await screen.findByRole(
			"button",
			{ name: "Actions for Ada" },
			ROUTE_RENDER_WAIT,
		);
		expect(actions.getAttribute("aria-disabled")).toBe("true");
	} finally {
		change.resolve();
	}
	await waitFor(() =>
		within(screen.getByRole("combobox", { name: "Role of Ada" })).getByText("Admin"),
	);
});
it("keeps an owner's workspace access read-only for an admin", async () => {
	memberDrawer("ADMIN", "OWNER");
	const panel = within(await screen.findByRole("dialog", { name: "Ada" }, ROUTE_RENDER_WAIT));
	const section = within(
		await panel.findByRole("region", { name: "Workspace access" }, ROUTE_RENDER_WAIT),
	);
	await section.findByText("Owner");
	expect(section.queryByRole("combobox")).toBeNull();
	expect(section.queryByRole("button", { name: "Actions for Ada" })).toBeNull();
});
it("does not read workspace access for a regular member", async () => {
	const read = memberDrawer("MEMBER", "MEMBER");
	const panel = within(await screen.findByRole("dialog", { name: "Ada" }, ROUTE_RENDER_WAIT));
	await panel.findByText("Owner");
	expect(panel.queryByRole("region", { name: "Workspace access" })).toBeNull();
	expect(read).not.toHaveBeenCalled();
});
