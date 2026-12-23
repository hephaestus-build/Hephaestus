import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it } from "vitest";
import { z } from "zod";

import type {
	Practice,
	TeamProject,
	TeamProjectJoinLink,
	WorkspaceMembership,
} from "@/api/types.gen";
import { definitionOf } from "@/areas/practices/admin/practice-editor/fixtures";
import { mockPracticeOf } from "@/areas/practices/admin/practices/fixtures";
import type { Wire } from "@/lib/dates";
import { problemType } from "@/lib/problem-detail";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { type Deferred, deferred } from "@/test/async";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

const PATH = "/w/acme/admin/team-projects";
const TEAMS = "*/workspaces/acme/admin/team-projects";

beforeAll(async () => loadRouteCode(PATH), ROUTE_RENDER_WAIT.timeout);

function member(
	id: number,
	displayName: string,
	login: string,
	status = "ACTIVE",
): Wire<WorkspaceMembership> {
	return ownMembership("MEMBER", {
		account: {
			id: String(id),
			status,
			displayName,
			identities: [{ provider: "GITHUB", login }],
		},
	});
}

const ADA = member(1, "Ada Lovelace", "ada");
const ALAN = member(2, "Alan Turing", "alan");
// A current member whose account is not active: the server answers the add of this account with 404.
const GRACE = member(3, "Grace Hopper", "grace", "SUSPENDED");

const isDisabled = (element: HTMLElement) =>
	element.hasAttribute("disabled") || element.getAttribute("aria-disabled") === "true";

function page<T>(content: T[], pageNumber = 0, totalPages = 1) {
	return { content, page: pageNumber, size: 100, totalElements: content.length, totalPages };
}

function teamPractice(
	id: string,
	slug: string,
	name: string,
	by: "HEPHAESTUS" | "PEOPLE",
	kind = "team.board",
) {
	return mockPracticeOf({
		id,
		slug,
		kind,
		groupSlug: null,
		definition: definitionOf({
			name,
			reviewedBy: {
				by,
				humanReason:
					by === "PEOPLE"
						? { code: "PEOPLE_SEE_MORE", description: "A facilitator watches the session." }
						: null,
				limits: [],
			},
		}),
	});
}

const CLARITY = teamPractice("11", "board-clarity", "Board clarity", "HEPHAESTUS");
const LABELS = teamPractice("12", "board-labels", "Meaningful labels", "HEPHAESTUS");
const FACILITATION = teamPractice("13", "facilitation", "Facilitation notes", "PEOPLE");
const MODEL_FIT = teamPractice("14", "model-fit", "Model fit", "HEPHAESTUS", "team.model");

const slugOfPractice = (id: number) =>
	[CLARITY, LABELS, FACILITATION, MODEL_FIT].find((practice) => Number(practice.id) === id)?.slug ??
	"unknown";

/** What the server holds for acme, which the tests change through the API. */
interface Acme {
	mentorOn: boolean;
	teams: TeamProject[];
	members: Wire<WorkspaceMembership>[][];
	/** The active practices of the workspace. */
	practices?: Practice[];
	/** The working join link of each team that has one, by team id. */
	links?: Map<string, Wire<TeamProjectJoinLink>>;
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
		http.get("*/workspaces/acme/practices", () =>
			HttpResponse.json(acme.practices ?? [CLARITY, LABELS, FACILITATION]),
		),
		http.get(TEAMS, () => {
			reads.teams += 1;
			return HttpResponse.json(page(acme.teams));
		}),
		http.get(`${TEAMS}/:teamId/join-link`, ({ params }) => {
			const link = acme.links?.get(String(params.teamId));
			return link === undefined
				? HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 })
				: HttpResponse.json(link);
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
const OfferBody = z.object({ practiceIds: z.array(z.number()), requestKey: z.uuid() });

const WAYFINDING: TeamProject = {
	id: "c1000000-0000-4000-8000-000000000001",
	name: "Wayfinding",
	members: [],
};

describe("team projects admin page", () => {
	it("only takes access away while the team mentor is off, and turning it on gives it again", async () => {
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
		const off = await screen.findByRole("article", { name: "Team Wayfinding" });
		within(off).getByRole("button", { name: "Remove team project" });
		expect(within(off).queryByRole("combobox")).toBeNull();
		expect(reads.memberPages).toStrictEqual([]);
		expect(screen.queryByRole("textbox", { name: "Team project name" })).toBeNull();

		await user.click(screen.getByRole("switch", { name: "Team mentor" }));

		await screen.findByRole(
			"combobox",
			{ name: "Choose a member to add to Team Wayfinding" },
			ROUTE_RENDER_WAIT,
		);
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
		const team = screen.getByRole("article", { name: "Team Wayfinding" });
		expect(within(team).queryByRole("button", { name: "Add to team" })).toBeNull();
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

	it("offers only members whose account is active", async () => {
		const user = userEvent.setup();
		const acme: Acme = { mentorOn: true, teams: [WAYFINDING], members: [[ADA, GRACE]] };
		serveAcme(acme);
		renderRouteAt(PATH);
		const team = await screen.findByRole("article", { name: "Team Wayfinding" }, ROUTE_RENDER_WAIT);

		await user.click(
			within(team).getByRole("combobox", { name: "Choose a member to add to Team Wayfinding" }),
		);

		await screen.findByRole("option", { name: "Ada Lovelace (ada)" });
		expect(screen.queryByRole("option", { name: "Grace Hopper (grace)" })).toBeNull();
	});

	it("removes a team project after the admin confirms", async () => {
		const user = userEvent.setup();
		const acme: Acme = { mentorOn: true, teams: [WAYFINDING], members: [[ADA]] };
		serveAcme(acme);
		const removed: string[] = [];
		server.use(
			http.delete(`${TEAMS}/:teamId`, ({ params }) => {
				removed.push(String(params.teamId));
				acme.teams = [];
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAt(PATH);
		const team = await screen.findByRole("article", { name: "Team Wayfinding" }, ROUTE_RENDER_WAIT);

		await user.click(within(team).getByRole("button", { name: "Remove team project" }));
		expect(removed).toStrictEqual([]);
		const dialog = await screen.findByRole("alertdialog", { name: "Remove Team Wayfinding?" });
		await user.click(within(dialog).getByRole("button", { name: "Remove team project" }));

		await screen.findByRole("heading", { name: "No team projects yet" }, ROUTE_RENDER_WAIT);
		expect(removed).toStrictEqual([WAYFINDING.id]);
	});

	it("keeps the switch at the saved value when the change is not saved", async () => {
		const user = userEvent.setup();
		const acme: Acme = { mentorOn: true, teams: [WAYFINDING], members: [[ADA]] };
		serveAcme(acme);
		let patches = 0;
		server.use(
			http.patch("*/workspaces/acme/features", () => {
				patches += 1;
				return HttpResponse.json({ status: 500, title: "Internal Server Error" }, { status: 500 });
			}),
		);
		renderRouteAt(PATH);
		const toggle = await screen.findByRole("switch", { name: "Team mentor" }, ROUTE_RENDER_WAIT);
		await screen.findByRole("article", { name: "Team Wayfinding" }, ROUTE_RENDER_WAIT);

		await user.click(toggle);

		await waitFor(() => expect(patches).toBe(1), ROUTE_RENDER_WAIT);
		await waitFor(() => expect(isDisabled(toggle)).toBe(false), ROUTE_RENDER_WAIT);
		expect(toggle.getAttribute("aria-checked")).toBe("true");
		screen.getByRole("article", { name: "Team Wayfinding" });
		expect(screen.queryByRole("heading", { name: "The team mentor is off" })).toBeNull();
	});

	it("shows the mentor as off, and reads no team, when it is turned off after a read failed", async () => {
		const user = userEvent.setup();
		const acme: Acme = { mentorOn: true, teams: [WAYFINDING], members: [[ADA]] };
		serveAcme(acme);
		let teamReads = 0;
		server.use(
			http.get(TEAMS, () => {
				teamReads += 1;
				return HttpResponse.json({ status: 500, title: "Internal Server Error" }, { status: 500 });
			}),
		);
		renderRouteAt(PATH);
		await screen.findByText("Team projects could not load", undefined, ROUTE_RENDER_WAIT);
		const readsBefore = teamReads;

		await user.click(screen.getByRole("switch", { name: "Team mentor" }));

		await screen.findByRole("heading", { name: "The team mentor is off" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("Team projects could not load")).toBeNull();
		expect(teamReads).toBe(readsBefore);
	});

	describe("join link", () => {
		const LINK: Wire<TeamProjectJoinLink> = {
			token: "made-up-token",
			createdAt: "2026-12-01T12:00:00Z",
			expiresAt: "2026-12-31T12:00:00Z",
			onlyCurrentMembersCanJoin: false,
		};

		it("creates a link, shows the address that the join page opens, and copies it", async () => {
			const user = userEvent.setup();
			const links = new Map<string, Wire<TeamProjectJoinLink>>();
			serveAcme({ mentorOn: true, teams: [WAYFINDING], members: [[ADA]], links });
			server.use(
				http.post(`${TEAMS}/:teamId/join-link`, ({ params }) => {
					links.set(String(params.teamId), LINK);
					return HttpResponse.json(LINK, { status: 201 });
				}),
			);
			renderRouteAt(PATH);

			await user.click(
				await screen.findByRole(
					"button",
					{ name: "Create join link for Team Wayfinding" },
					ROUTE_RENDER_WAIT,
				),
			);

			const address = `${window.location.origin}/join/acme#made-up-token`;
			const link = await screen.findByRole("textbox", { name: "Join link" }, ROUTE_RENDER_WAIT);
			expect(link.getAttribute("value")).toBe(address);
			expect(document.activeElement).toBe(screen.getByRole("heading", { name: "Join link" }));
			screen.getByText(/Stops working on 31 December 2026\./u);

			await user.click(screen.getByRole("button", { name: "Copy link of Team Wayfinding" }));
			await waitFor(async () => expect(navigator.clipboard.readText()).resolves.toBe(address));
		});

		it("revokes a link only after the admin confirms, and then shows no link", async () => {
			const user = userEvent.setup();
			const links = new Map([[WAYFINDING.id, LINK]]);
			serveAcme({ mentorOn: true, teams: [WAYFINDING], members: [[ADA]], links });
			const revoked: string[] = [];
			server.use(
				http.delete(`${TEAMS}/:teamId/join-link`, ({ params }) => {
					revoked.push(String(params.teamId));
					links.delete(String(params.teamId));
					return new HttpResponse(null, { status: 204 });
				}),
			);
			renderRouteAt(PATH);

			await user.click(
				await screen.findByRole(
					"button",
					{ name: "Revoke link of Team Wayfinding" },
					ROUTE_RENDER_WAIT,
				),
			);
			expect(revoked).toStrictEqual([]);
			await user.click(await screen.findByRole("button", { name: "Revoke link" }));

			await screen.findByRole(
				"button",
				{ name: "Create join link for Team Wayfinding" },
				ROUTE_RENDER_WAIT,
			);
			expect(revoked).toStrictEqual([WAYFINDING.id]);
			expect(document.activeElement).toBe(screen.getByRole("heading", { name: "Join link" }));
			expect(screen.queryByRole("textbox", { name: "Join link" })).toBeNull();
		});

		it("keeps focus in the section when the admin moves on while the revoke runs", async () => {
			const user = userEvent.setup();
			const links = new Map([[WAYFINDING.id, LINK]]);
			serveAcme({ mentorOn: true, teams: [WAYFINDING], members: [[ADA]], links });
			const answered = deferred();
			server.use(
				http.delete(`${TEAMS}/:teamId/join-link`, async () => {
					await answered.promise;
					links.clear();
					return new HttpResponse(null, { status: 204 });
				}),
			);
			renderRouteAt(PATH);
			const revoke = await screen.findByRole(
				"button",
				{ name: "Revoke link of Team Wayfinding" },
				ROUTE_RENDER_WAIT,
			);
			await user.click(revoke);
			await user.click(await screen.findByRole("button", { name: "Revoke link" }));
			await waitFor(() => expect(document.activeElement).toBe(revoke));

			await user.tab({ shift: true });
			expect(document.activeElement).toBe(
				screen.getByRole("button", { name: "Copy link of Team Wayfinding" }),
			);
			answered.resolve();

			await screen.findByRole(
				"button",
				{ name: "Create join link for Team Wayfinding" },
				ROUTE_RENDER_WAIT,
			);
			expect(document.activeElement).toBe(screen.getByRole("heading", { name: "Join link" }));
		});

		it("keeps focus in the section when a retry loads the link", async () => {
			const user = userEvent.setup();
			const links = new Map([[WAYFINDING.id, LINK]]);
			serveAcme({ mentorOn: true, teams: [WAYFINDING], members: [[ADA]], links });
			server.use(
				http.get(
					`${TEAMS}/:teamId/join-link`,
					() => HttpResponse.json({ status: 500, title: "Internal Server Error" }, { status: 500 }),
					{ once: true },
				),
			);
			renderRouteAt(PATH);
			await user.click(await screen.findByRole("button", { name: "Retry" }, ROUTE_RENDER_WAIT));

			await screen.findByRole("textbox", { name: "Join link" }, ROUTE_RENDER_WAIT);
			expect(document.activeElement).toBe(screen.getByRole("heading", { name: "Join link" }));
		});

		it("keeps the link on the page when the server refuses to revoke it", async () => {
			const user = userEvent.setup();
			const links = new Map([[WAYFINDING.id, LINK]]);
			serveAcme({ mentorOn: true, teams: [WAYFINDING], members: [[ADA]], links });
			server.use(
				http.delete(`${TEAMS}/:teamId/join-link`, () =>
					HttpResponse.json(
						{ status: 409, detail: "Another change got in the way. Try again." },
						{ status: 409 },
					),
				),
			);
			renderRouteAt(PATH);

			await user.click(
				await screen.findByRole(
					"button",
					{ name: "Revoke link of Team Wayfinding" },
					ROUTE_RENDER_WAIT,
				),
			);
			await user.click(await screen.findByRole("button", { name: "Revoke link" }));

			await screen.findByText("The join link was not revoked.", undefined, ROUTE_RENDER_WAIT);
			screen.getByRole("textbox", { name: "Join link" });
		});
	});

	describe("review setup", () => {
		const SETUP = "d1000000-0000-4000-8000-000000000001";
		const REVIEW_SETUP = `${TEAMS}/:teamId/review-setup`;

		it("offers a setup, names its practices with who reviews each, and shows it without a reload", async () => {
			const user = userEvent.setup();
			const acme: Acme = { mentorOn: true, teams: [WAYFINDING], members: [[ADA]] };
			const reads = serveAcme(acme);
			const offered: unknown[] = [];
			server.use(
				http.post(REVIEW_SETUP, async ({ request }) => {
					const body = OfferBody.parse(await request.json());
					offered.push(body.practiceIds);
					acme.teams = [
						{
							...WAYFINDING,
							reviewSetup: { setupId: SETUP, practiceSlugs: body.practiceIds.map(slugOfPractice) },
						},
					];
					return HttpResponse.json({ id: SETUP, practiceIds: body.practiceIds }, { status: 201 });
				}),
			);
			renderRouteAt(PATH);
			const team = await screen.findByRole(
				"article",
				{ name: "Team Wayfinding" },
				ROUTE_RENDER_WAIT,
			);
			within(team).getByText(/No review setup\./u);

			await user.click(within(team).getByRole("button", { name: "Offer a review setup" }));
			const dialog = await screen.findByRole("dialog", {
				name: "Offer a review setup to Team Wayfinding",
			});
			await user.click(within(dialog).getByRole("checkbox", { name: "Board clarity" }));
			within(dialog).getByText("You offer Board clarity.");
			await user.click(within(dialog).getByRole("button", { name: "Offer review setup" }));

			await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull(), ROUTE_RENDER_WAIT);
			const list = await within(team).findByRole(
				"list",
				{ name: "Practices in the review setup of Team Wayfinding" },
				ROUTE_RENDER_WAIT,
			);
			expect(offered).toStrictEqual([[11]]);
			expect(reads.teams).toBeGreaterThan(1);
			// The card lists what the admin offered, and nothing else.
			expect(within(list).getAllByRole("listitem")).toHaveLength(1);
			within(list).getByText("Board clarity");
			within(list).getByText("Reviewed by Hephaestus");
		});

		it("replaces the setup: the new set takes the card, and a stopped practice leaves with a note", async () => {
			const user = userEvent.setup();
			const acme: Acme = {
				mentorOn: true,
				teams: [
					{
						...WAYFINDING,
						reviewSetup: { setupId: SETUP, practiceSlugs: ["board-clarity", "facilitation"] },
					},
				],
				members: [[ADA]],
			};
			serveAcme(acme);
			const offered: unknown[] = [];
			server.use(
				http.post(REVIEW_SETUP, async ({ request }) => {
					const body = OfferBody.parse(await request.json());
					offered.push(body.practiceIds);
					acme.teams = [
						{
							...WAYFINDING,
							reviewSetup: { setupId: SETUP, practiceSlugs: body.practiceIds.map(slugOfPractice) },
						},
					];
					return HttpResponse.json({ id: SETUP, practiceIds: body.practiceIds }, { status: 201 });
				}),
			);
			renderRouteAt(PATH);
			const team = await screen.findByRole(
				"article",
				{ name: "Team Wayfinding" },
				ROUTE_RENDER_WAIT,
			);
			// The practice that people review stays in the setup, and the card says Hephaestus gives no review for it.
			within(team).getByText("Reviewed by People");
			within(team).getByText(
				"Hephaestus gives no review for this practice. A review request skips it.",
			);

			await user.click(within(team).getByRole("button", { name: "Replace review setup" }));
			const dialog = await screen.findByRole("dialog");
			expect(
				within(dialog)
					.getByRole("checkbox", { name: "Board clarity" })
					.getAttribute("aria-checked"),
			).toBe("true");
			within(dialog).getByText(
				"Facilitation notes leaves the setup: Hephaestus gives no review for it.",
			);
			await user.click(within(dialog).getByRole("checkbox", { name: "Board clarity" }));
			await user.click(within(dialog).getByRole("checkbox", { name: "Meaningful labels" }));
			await user.click(within(dialog).getByRole("button", { name: "Replace review setup" }));

			await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull(), ROUTE_RENDER_WAIT);
			const list = await within(team).findByRole(
				"list",
				{ name: "Practices in the review setup of Team Wayfinding" },
				ROUTE_RENDER_WAIT,
			);
			await waitFor(() => expect(within(list).queryByText("Board clarity")).toBeNull());
			expect(offered).toStrictEqual([[12]]);
			within(list).getByText("Meaningful labels");
			expect(within(list).queryByText("Reviewed by People")).toBeNull();
		});

		it("lets no practice of another kind join an offer, and never sends two kinds in one offer", async () => {
			const user = userEvent.setup();
			serveAcme({
				mentorOn: true,
				teams: [WAYFINDING],
				members: [[ADA]],
				practices: [CLARITY, MODEL_FIT],
			});
			const posted: number[][] = [];
			server.use(
				http.post(REVIEW_SETUP, async ({ request }) => {
					const body = OfferBody.parse(await request.json());
					posted.push(body.practiceIds);
					return HttpResponse.json({ id: SETUP, practiceIds: body.practiceIds }, { status: 201 });
				}),
			);
			renderRouteAt(PATH);
			const team = await screen.findByRole(
				"article",
				{ name: "Team Wayfinding" },
				ROUTE_RENDER_WAIT,
			);

			await user.click(within(team).getByRole("button", { name: "Offer a review setup" }));
			const dialog = await screen.findByRole("dialog");
			await user.click(within(dialog).getByRole("checkbox", { name: "Board clarity" }));
			const other = within(dialog).getByRole("checkbox", { name: "Model fit" });
			expect(isDisabled(other)).toBe(true);
			await user.click(other);

			within(dialog).getByText(
				/It reviews another kind of team work than the practices you chose\./u,
			);
			within(dialog).getByText("You offer Board clarity.");
			await user.click(within(dialog).getByRole("button", { name: "Offer review setup" }));

			// The offer holds the board practice only, so the server has no mixed kinds to refuse.
			await waitFor(() => expect(posted).toStrictEqual([[11]]), ROUTE_RENDER_WAIT);
		});

		it("sends one offer when Enter is pressed twice, and holds the dialog open while it is out", async () => {
			const user = userEvent.setup();
			serveAcme({ mentorOn: true, teams: [WAYFINDING], members: [[ADA]] });
			const held = deferred<undefined>();
			let posts = 0;
			server.use(
				http.post(REVIEW_SETUP, async () => {
					posts += 1;
					await held.promise;
					return HttpResponse.json({ id: SETUP, practiceIds: [11] }, { status: 201 });
				}),
			);
			renderRouteAt(PATH);
			const team = await screen.findByRole(
				"article",
				{ name: "Team Wayfinding" },
				ROUTE_RENDER_WAIT,
			);

			await user.click(within(team).getByRole("button", { name: "Offer a review setup" }));
			const dialog = await screen.findByRole("dialog");
			await user.click(within(dialog).getByRole("checkbox", { name: "Board clarity" }));
			within(dialog).getByRole("checkbox", { name: "Board clarity" }).focus();
			await user.keyboard("{Enter}{Enter}");

			await waitFor(() => expect(posts).toBe(1), ROUTE_RENDER_WAIT);
			// The controls are disabled while the offer is out, but a submit from anywhere in the form must also send nothing.
			fireEvent.submit(within(dialog).getByRole("button", { name: "Offer review setup" }));
			expect(isDisabled(within(dialog).getByRole("button", { name: "Cancel" }))).toBe(true);
			await user.keyboard("{Escape}");
			expect(screen.queryByRole("dialog")).not.toBeNull();
			held.resolve(undefined);
			await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull(), ROUTE_RENDER_WAIT);
			expect(posts).toBe(1);
		});

		it("withdraws a setup after the admin confirms, and shows the team without one", async () => {
			const user = userEvent.setup();
			const withSetup: TeamProject = {
				...WAYFINDING,
				reviewSetup: { setupId: SETUP, practiceSlugs: ["board-clarity", "board-labels"] },
			};
			const acme: Acme = { mentorOn: true, teams: [withSetup], members: [[ADA]] };
			serveAcme(acme);
			const withdrawn: string[] = [];
			server.use(
				http.delete(REVIEW_SETUP, ({ params }) => {
					withdrawn.push(String(params.teamId));
					acme.teams = [WAYFINDING];
					return new HttpResponse(null, { status: 204 });
				}),
			);
			renderRouteAt(PATH);
			const team = await screen.findByRole(
				"article",
				{ name: "Team Wayfinding" },
				ROUTE_RENDER_WAIT,
			);

			await user.click(within(team).getByRole("button", { name: "Withdraw review setup" }));
			const dialog = await screen.findByRole("alertdialog", {
				name: "Withdraw the review setup of Team Wayfinding?",
			});
			within(dialog).getByText(/A review that already started keeps its setup\./u);
			await user.click(within(dialog).getByRole("button", { name: "Withdraw review setup" }));

			await within(team).findByText(/No review setup\./u, undefined, ROUTE_RENDER_WAIT);
			expect(withdrawn).toStrictEqual([WAYFINDING.id]);
		});

		it("shows the reason when a withdrawal fails, and the setup stays", async () => {
			const user = userEvent.setup();
			const withSetup: TeamProject = {
				...WAYFINDING,
				reviewSetup: { setupId: SETUP, practiceSlugs: ["board-clarity"] },
			};
			serveAcme({ mentorOn: true, teams: [withSetup], members: [[ADA]] });
			server.use(
				http.delete(REVIEW_SETUP, () =>
					HttpResponse.json(
						{ status: 409, detail: "Another change got in the way. Try again." },
						{ status: 409 },
					),
				),
			);
			renderRouteAt(PATH);
			const team = await screen.findByRole(
				"article",
				{ name: "Team Wayfinding" },
				ROUTE_RENDER_WAIT,
			);

			await user.click(within(team).getByRole("button", { name: "Withdraw review setup" }));
			const dialog = await screen.findByRole("alertdialog");
			await user.click(within(dialog).getByRole("button", { name: "Withdraw review setup" }));

			await screen.findByText(
				"Another change got in the way. Try again.",
				undefined,
				ROUTE_RENDER_WAIT,
			);
			await within(team).findByText(
				"Your last change to this team was not saved. Try again.",
				undefined,
				ROUTE_RENDER_WAIT,
			);
			within(team).getByText("Board clarity");
		});

		it("withdraws nothing when the admin cancels the confirmation", async () => {
			const user = userEvent.setup();
			const withSetup: TeamProject = {
				...WAYFINDING,
				reviewSetup: { setupId: SETUP, practiceSlugs: ["board-clarity"] },
			};
			serveAcme({ mentorOn: true, teams: [withSetup], members: [[ADA]] });
			let withdrawals = 0;
			server.use(
				http.delete(REVIEW_SETUP, () => {
					withdrawals += 1;
					return new HttpResponse(null, { status: 204 });
				}),
			);
			renderRouteAt(PATH);
			const team = await screen.findByRole(
				"article",
				{ name: "Team Wayfinding" },
				ROUTE_RENDER_WAIT,
			);

			await user.click(within(team).getByRole("button", { name: "Withdraw review setup" }));
			const dialog = await screen.findByRole("alertdialog");
			await user.click(within(dialog).getByRole("button", { name: "Cancel" }));

			await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
			expect(withdrawals).toBe(0);
			within(team).getByText("Board clarity");
		});

		it("shows the server's reason when an offer fails, and changes nothing", async () => {
			const user = userEvent.setup();
			const acme: Acme = { mentorOn: true, teams: [WAYFINDING], members: [[ADA]] };
			serveAcme(acme);
			server.use(
				http.post(REVIEW_SETUP, () =>
					HttpResponse.json(
						{ status: 422, detail: "Choose practices that review the same kind of team work." },
						{ status: 422 },
					),
				),
			);
			renderRouteAt(PATH);
			const team = await screen.findByRole(
				"article",
				{ name: "Team Wayfinding" },
				ROUTE_RENDER_WAIT,
			);

			await user.click(within(team).getByRole("button", { name: "Offer a review setup" }));
			const dialog = await screen.findByRole("dialog");
			await user.click(within(dialog).getByRole("checkbox", { name: "Board clarity" }));
			await user.click(within(dialog).getByRole("button", { name: "Offer review setup" }));

			await within(dialog).findByText(
				"Choose practices that review the same kind of team work.",
				undefined,
				ROUTE_RENDER_WAIT,
			);
			// The dialog stays open with the choice, and the team still has no setup.
			expect(
				within(dialog)
					.getByRole("checkbox", { name: "Board clarity" })
					.getAttribute("aria-checked"),
			).toBe("true");
			within(team).getByText(/No review setup\./u);
		});
	});

	describe("changes to several teams", () => {
		const CANTEEN: TeamProject = {
			id: "c1000000-0000-4000-8000-000000000002",
			name: "Canteen",
			members: [{ accountId: 2, displayName: "Alan Turing" }],
		};
		const WAYFINDING_WITH_ALAN: TeamProject = {
			...WAYFINDING,
			members: [{ accountId: 2, displayName: "Alan Turing" }],
		};

		it("shows each team's change in flight, not only the first", async () => {
			const user = userEvent.setup();
			const acme: Acme = {
				mentorOn: true,
				teams: [WAYFINDING_WITH_ALAN, CANTEEN],
				members: [[ADA, ALAN]],
			};
			serveAcme(acme);
			const release = new Map<string, Deferred<undefined>>();
			server.use(
				http.delete(`${TEAMS}/:teamId/members/:accountId`, async ({ params }) => {
					const held = deferred<undefined>();
					release.set(String(params.teamId), held);
					await held.promise;
					return new HttpResponse(null, { status: 204 });
				}),
			);
			renderRouteAt(PATH);
			await screen.findByRole("article", { name: "Team Canteen" }, ROUTE_RENDER_WAIT);

			for (const team of ["Wayfinding", "Canteen"]) {
				await user.click(
					screen.getByRole("button", { name: `Remove Alan Turing from Team ${team}` }),
				);
				await user.click(await screen.findByRole("button", { name: "Remove from team" }));
			}

			await waitFor(() => expect(release.size).toBe(2), ROUTE_RENDER_WAIT);
			for (const team of ["Wayfinding", "Canteen"]) {
				expect(
					isDisabled(screen.getByRole("button", { name: `Remove Alan Turing from Team ${team}` })),
				).toBe(true);
				expect(
					isDisabled(
						within(screen.getByRole("article", { name: `Team ${team}` })).getByRole("button", {
							name: "Remove team project",
						}),
					),
				).toBe(true);
			}
			for (const held of release.values()) {
				held.resolve(undefined);
			}
		});

		it("keeps a team's failed change on it when another team changes", async () => {
			const user = userEvent.setup();
			const acme: Acme = {
				mentorOn: true,
				teams: [WAYFINDING_WITH_ALAN, CANTEEN],
				members: [[ADA, ALAN]],
			};
			serveAcme(acme);
			server.use(
				http.delete(`${TEAMS}/${WAYFINDING.id}/members/:accountId`, () =>
					HttpResponse.json(
						{ status: 409, type: problemType("concurrent-modification") },
						{ status: 409 },
					),
				),
				http.delete(`${TEAMS}/${CANTEEN.id}/members/:accountId`, () => {
					acme.teams = [WAYFINDING_WITH_ALAN, { ...CANTEEN, members: [] }];
					return new HttpResponse(null, { status: 204 });
				}),
			);
			renderRouteAt(PATH);
			await screen.findByRole("article", { name: "Team Canteen" }, ROUTE_RENDER_WAIT);

			await user.click(
				screen.getByRole("button", { name: "Remove Alan Turing from Team Wayfinding" }),
			);
			await user.click(await screen.findByRole("button", { name: "Remove from team" }));
			const wayfinding = screen.getByRole("article", { name: "Team Wayfinding" });
			await within(wayfinding).findByText(
				"Your last change to this team was not saved. Try again.",
				undefined,
				ROUTE_RENDER_WAIT,
			);

			await user.click(
				screen.getByRole("button", { name: "Remove Alan Turing from Team Canteen" }),
			);
			await user.click(await screen.findByRole("button", { name: "Remove from team" }));
			await within(screen.getByRole("article", { name: "Team Canteen" })).findByText(
				"No members yet. Add one below.",
				undefined,
				ROUTE_RENDER_WAIT,
			);

			within(wayfinding).getByText("Your last change to this team was not saved. Try again.");
			expect(
				within(screen.getByRole("article", { name: "Team Canteen" })).queryByText(
					"Your last change to this team was not saved. Try again.",
				),
			).toBeNull();
		});

		it("clears a team's failed change when its next change is saved", async () => {
			const user = userEvent.setup();
			const acme: Acme = { mentorOn: true, teams: [WAYFINDING_WITH_ALAN], members: [[ADA, ALAN]] };
			serveAcme(acme);
			server.use(
				http.delete(
					`${TEAMS}/${WAYFINDING.id}/members/:accountId`,
					() =>
						HttpResponse.json(
							{ status: 409, type: problemType("concurrent-modification") },
							{ status: 409 },
						),
					{ once: true },
				),
				http.delete(`${TEAMS}/${WAYFINDING.id}/members/:accountId`, () => {
					acme.teams = [{ ...WAYFINDING, members: [] }];
					return new HttpResponse(null, { status: 204 });
				}),
			);
			renderRouteAt(PATH);
			const wayfinding = await screen.findByRole(
				"article",
				{ name: "Team Wayfinding" },
				ROUTE_RENDER_WAIT,
			);
			const removeAlan = async () => {
				const remove = within(wayfinding).getByRole("button", {
					name: "Remove Alan Turing from Team Wayfinding",
				});
				// The alert can show while the team is still read again, and the button waits for that read.
				await waitFor(() => expect(isDisabled(remove)).toBe(false), ROUTE_RENDER_WAIT);
				await user.click(remove);
				await user.click(await screen.findByRole("button", { name: "Remove from team" }));
			};

			await removeAlan();
			await within(wayfinding).findByText(
				"Your last change to this team was not saved. Try again.",
				undefined,
				ROUTE_RENDER_WAIT,
			);
			await removeAlan();

			await within(wayfinding).findByText(
				"No members yet. Add one below.",
				undefined,
				ROUTE_RENDER_WAIT,
			);
			expect(
				within(wayfinding).queryByText("Your last change to this team was not saved. Try again."),
			).toBeNull();
		});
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
