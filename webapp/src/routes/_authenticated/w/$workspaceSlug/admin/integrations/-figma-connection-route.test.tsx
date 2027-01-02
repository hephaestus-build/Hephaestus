import { cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it, vi } from "vitest";

import type { FigmaSelection, IntegrationCatalogEntry, Workspace } from "@/api/types.gen";
import { DISCONNECT_EFFECTS } from "@/areas/context/connections/admin/integrations/disconnect-fixtures";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { authClient } from "@/runtime/auth/auth-client";
import { exampleReference } from "@/stories/integrations/test-data";
import { dismissConfirmAccess } from "@/test/confirm-access";
import { connectionsOf } from "@/test/connections";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";
import { ok, serve, signInAgain } from "@/test/serve";

const SLUG = "intro-course";
const OVERVIEW_PAGE = `/w/${SLUG}/admin/integrations`;
const ADD_PAGE = `${OVERVIEW_PAGE}?detail=add%3AFIGMA`;
const CONNECTION_PAGE = `${OVERVIEW_PAGE}?detail=connection%3A7`;

const FILE_KEY = "Qm3xLp0aVtR8sKd2WzYb1N";
const NEW_KEY = "Hk7cTn4eJw2uPq9sLm5xAd";
const PAYMENT = {
	id: "6c1f2a9e-0d5b-4f0e-9a57-2f6f6f1c8a11",
	name: "Payment",
	scope: `file:${FILE_KEY}`,
};
const RESEARCH = {
	id: "b0a1c7d2-3e4f-4a5b-8c6d-7e8f9a0b1c2d",
	name: "Research",
	scope: "folder:104829371",
};

beforeAll(async () => loadRouteCode(OVERVIEW_PAGE), ROUTE_RENDER_WAIT.timeout);

const noContent = () => new HttpResponse(null, { status: 204 });

const offered = {
	kind: "FIGMA",
	reference: exampleReference({ provider: "FIGMA", kind: "tool", id: "7", title: "Acme Design" }),
	displayName: "Figma",
	severalConnections: false,
	nextAction: "CONNECT",
	managedAtProvider: false,
	credentialsStored: false,
} satisfies IntegrationCatalogEntry;

const connected = {
	...offered,
	nextAction: "NONE",
	credentialsStored: true,
	connectionId: 7,
	connectionState: "ACTIVE",
	connectionEtag: '"4"',
	disconnectEffects: DISCONNECT_EFFECTS.FIGMA,
} satisfies IntegrationCatalogEntry;

/** An admin of a workspace whose catalog has one Figma entry, with the files that it includes. */
function serveFigma(entry: IntegrationCatalogEntry, included: FigmaSelection[] = []) {
	const listed = workspaceListItem(SLUG);
	const workspace = {
		...listed,
		practicesEnabled: true,
		hasRoster: true,
		hasScmIdentity: true,
		ownActivitySources: [],
		practiceReviewEventEnabled: false,
		practiceReviewRequestEnabled: false,
		boardReviewsEnabled: false,
		updatedAt: listed.createdAt,
	} satisfies Workspace;
	const selections = [...included];
	const requests: { method: string; path: string; body?: unknown }[] = [];
	const record = async (request: Request) => {
		const { pathname, search } = new URL(request.url);
		requests.push({
			method: request.method,
			path: `${pathname.slice(pathname.indexOf("/connections"))}${search}`,
			body: request.method === "POST" ? await request.json() : undefined,
		});
	};
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([listed])),
		http.get("*/workspaces/:workspaceSlug", () => HttpResponse.json(workspace)),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("ADMIN")),
		),
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () => HttpResponse.json([entry])),
		http.get("*/workspaces/:workspaceSlug/connections", () =>
			HttpResponse.json(
				entry.connectionId === undefined
					? []
					: [
							{
								id: entry.connectionId,
								kind: entry.kind,
								family: "DESIGN",
								reference: entry.reference,
								displayName: entry.displayName,
								state: "ACTIVE",
								etag: '"4"',
								createdAt: "2026-11-10T14:05:00Z",
								updatedAt: "2026-11-10T14:05:00Z",
								problem: entry.problem,
							},
						],
			),
		),
		http.post("*/workspaces/:workspaceSlug/connections", async ({ request }) => {
			await record(request);
			return HttpResponse.json({ detail: "Figma is busy." }, { status: 503 });
		}),
		http.get("*/workspaces/:workspaceSlug/connections/7/provider-resource-cleanup", () =>
			HttpResponse.json([]),
		),
		http.get("*/workspaces/:workspaceSlug/connections/7/conversations", () =>
			HttpResponse.json({ sharedConversations: { enabled: true } }),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/connections/7/last-change", () =>
			HttpResponse.json({}),
		),
		http.get("*/workspaces/:workspaceSlug/connections/7/figma/selections", async ({ request }) => {
			await record(request);
			return HttpResponse.json(selections);
		}),
		http.get("*/workspaces/:workspaceSlug/connections/7/figma/check", async ({ request }) => {
			await record(request);
			return HttpResponse.json({ name: "Payment", files: 1 });
		}),
		http.post("*/workspaces/:workspaceSlug/connections/7/figma/selections", async ({ request }) => {
			await record(request);
			const added = {
				id: "0f7d2c",
				name: "Payment",
				scope: `file:${NEW_KEY}`,
				workspaceVisible: true,
			};
			selections.push(added);
			return HttpResponse.json(added);
		}),
		http.delete(
			"*/workspaces/:workspaceSlug/connections/7/figma/selections/:selection",
			async ({ request, params }) => {
				await record(request);
				selections.splice(
					selections.findIndex(({ id }) => id === params.selection),
					1,
				);
				return new HttpResponse(null, { status: 204 });
			},
		),
	);
	return { requests };
}

function placesOf(level: HTMLElement) {
	const places = [...level.querySelectorAll("[data-place]")];
	expect(places.filter((place) => place.childElementCount === 0)).toStrictEqual([]);
	return places.map((place) => (place instanceof HTMLElement ? place.dataset.place : undefined));
}

async function openLevel(page: string) {
	renderRouteAt(page);
	const dialog = await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT);
	return { dialog, level: within(dialog) };
}

/** Opens the choice, checks a frame link, and chooses the members with Figma access. */
async function chooseForMembers() {
	await userEvent.click(
		await screen.findByRole("button", { name: "Include files" }, ROUTE_RENDER_WAIT),
	);
	const choice = within(await screen.findByRole("dialog", { name: "Include files" }));
	await userEvent.type(
		choice.getByLabelText("Figma link or folder ID"),
		`https://www.figma.com/design/${NEW_KEY}/Payment?node-id=6-7`,
	);
	await userEvent.click(choice.getByRole("button", { name: "Check files" }));
	await userEvent.click(
		await choice.findByRole("radio", { name: "Only members with confirmed Figma access" }),
	);
	await userEvent.click(choice.getByRole("button", { name: "Include file" }));
}

/** The choice as it comes back: the file, its check, and the audience. */
async function keptChoice() {
	const dialog = await screen.findByRole("dialog", { name: "Include files" }, ROUTE_RENDER_WAIT);
	const choice = within(dialog);
	expect(choice.getByLabelText("Figma link or folder ID")).toHaveProperty(
		"value",
		`https://www.figma.com/file/${NEW_KEY}`,
	);
	await choice.findByText("Payment · 1 file");
	expect(
		choice.getByRole("radio", { name: "Only members with confirmed Figma access" }),
	).toHaveProperty("ariaChecked", "true");
	return { dialog, choice };
}

describe("the Figma connection of a workspace", () => {
	it("starts the sign-in at Figma from the one step of a workspace without a connection", async () => {
		const { requests } = serveFigma(offered);
		const { dialog, level } = await openLevel(ADD_PAGE);

		await userEvent.click(
			await level.findByRole("button", { name: "Connect Figma" }, ROUTE_RENDER_WAIT),
		);

		await waitFor(() =>
			expect(requests).toStrictEqual([
				{ method: "POST", path: "/connections", body: { kind: "FIGMA" } },
			]),
		);
		expect(placesOf(dialog)).toStrictEqual(["access"]);
		// The list behind the step says what the connection brings.
		screen.getByText("Designs and boards in Work, and reviews of the files you choose.");
		// No connection means no files to read: the level asks for none.
		expect(level.queryByRole("heading", { name: "Files" })).toBeNull();
	});

	it("shows the files, Reviews, the account and the way out, in the order of every connection", async () => {
		serveFigma(connected, [
			{ ...PAYMENT, workspaceVisible: true },
			{ ...RESEARCH, workspaceVisible: false },
		]);
		const { dialog, level } = await openLevel(CONNECTION_PAGE);

		const file = await level.findByRole("link", { name: `File ${FILE_KEY}` }, ROUTE_RENDER_WAIT);
		expect(file.getAttribute("href")).toBe(`https://www.figma.com/file/${FILE_KEY}`);
		level.getByRole("button", { name: "Remove… Folder 104829371" });
		level.getByText("Only members with confirmed Figma access");
		await level.findByText("Hephaestus can read these files.");
		expect(placesOf(dialog)).toStrictEqual(["reads", "writes", "access", "pause", "end"]);
		// The id that Hephaestus gave the selection is not a name.
		expect(level.queryByText(new RegExp(PAYMENT.id, "u"))).toBeNull();
	});

	it("checks a link, stores the choice with its audience, and reads the list again", async () => {
		const { requests } = serveFigma(connected);
		const { level } = await openLevel(CONNECTION_PAGE);
		await level.findByText("No files yet", undefined, ROUTE_RENDER_WAIT);
		await level.findByText("Choose files to review.");

		await userEvent.click(level.getByRole("button", { name: "Include files" }));
		const choice = within(await screen.findByRole("dialog", { name: "Include files" }));
		await userEvent.type(
			choice.getByLabelText("Figma link or folder ID"),
			`https://www.figma.com/design/${NEW_KEY}/Payment?node-id=6-7`,
		);
		await userEvent.click(choice.getByRole("button", { name: "Check files" }));
		await choice.findByText("Payment · 1 file");
		// The check adds nothing.
		expect(requests.filter(({ method }) => method === "POST")).toStrictEqual([]);
		await userEvent.click(choice.getByRole("button", { name: "Include file" }));

		await level.findByRole("link", { name: `File ${NEW_KEY}` });
		await waitFor(() => expect(screen.queryByRole("dialog", { name: "Include files" })).toBeNull());
		await level.findByText("Hephaestus can read these files.");
		expect(requests.slice(1)).toStrictEqual([
			{
				method: "GET",
				path: `/connections/7/figma/check?scope=file%3A${NEW_KEY}`,
				body: undefined,
			},
			{
				method: "POST",
				path: "/connections/7/figma/selections",
				body: { scope: `file:${NEW_KEY}`, workspaceVisible: true },
			},
			{ method: "GET", path: "/connections/7/figma/selections", body: undefined },
		]);
	});

	it("removes a selection by the id that the server gave it", async () => {
		const { requests } = serveFigma(connected, [
			{ ...PAYMENT, workspaceVisible: true },
			{ ...RESEARCH, workspaceVisible: false },
		]);
		const { level } = await openLevel(CONNECTION_PAGE);

		await userEvent.click(
			await level.findByRole("button", { name: "Remove… Folder 104829371" }, ROUTE_RENDER_WAIT),
		);
		const question = within(
			await screen.findByRole("alertdialog", { name: "Remove Folder 104829371?" }),
		);
		question.getByText("The originals and comments stay in Figma.");
		await userEvent.click(question.getByRole("button", { name: "Remove" }));

		await waitFor(() =>
			expect(level.queryByRole("button", { name: "Remove… Folder 104829371" })).toBeNull(),
		);
		level.getByRole("link", { name: `File ${FILE_KEY}` });
		expect(requests.filter(({ method }) => method === "DELETE")).toStrictEqual([
			{
				method: "DELETE",
				path: `/connections/7/figma/selections/${RESEARCH.id}`,
				body: undefined,
			},
		]);
	});

	it("puts the account before the files when Figma refuses the token, and lets Reviews wait", async () => {
		serveFigma(
			{
				...connected,
				noActionReason: "PROBLEM",
				problem: { type: "CREDENTIAL_REFUSED", action: "RECONNECT" },
			},
			[{ ...PAYMENT, workspaceVisible: true }],
		);
		const { dialog, level } = await openLevel(CONNECTION_PAGE);

		await level.findByText("Figma no longer accepts this token", undefined, ROUTE_RENDER_WAIT);
		await level.findByText("Reviews wait until the connection syncs again.");
		expect(placesOf(dialog)).toStrictEqual(["access", "reads", "writes", "pause", "end"]);
		level.getByRole("button", { name: "Reconnect Figma" });
	});

	it("pauses the connection, says since when and by whom, and resumes it", async () => {
		serveFigma(connected);
		const connection = connectionsOf([connected])[0];
		const list = serve("get", "*/workspaces/:workspaceSlug/connections", ok([connection]));
		const pauses = serve("put", "*/workspaces/:workspaceSlug/connections/7/pause", () => {
			list.answer = ok([
				{
					...connection,
					pause: { since: "2026-11-10T14:05:00Z", by: "Ada Lovelace" },
				},
			]);
			return noContent();
		});
		const resumes = serve("delete", "*/workspaces/:workspaceSlug/connections/7/pause", noContent);
		const { level } = await openLevel(CONNECTION_PAGE);

		await userEvent.click(
			await level.findByRole("button", { name: "Pause Figma" }, ROUTE_RENDER_WAIT),
		);
		const resume = await level.findByRole("button", { name: "Resume Figma" });
		level.getByText(/by Ada Lovelace/u);
		expect(pauses.requests).toHaveLength(1);

		list.answer = ok([connection]);
		await userEvent.click(resume);
		await level.findByRole("button", { name: "Pause Figma" });
		expect(level.queryByText(/by Ada Lovelace/u)).toBeNull();
		expect(resumes.requests).toHaveLength(1);
	});

	it("offers only the pause and the way out while the Figma app is unavailable, and asks for no files", async () => {
		const { requests } = serveFigma({ ...connected, noActionReason: "APP_UNAVAILABLE" });
		const { dialog, level } = await openLevel(CONNECTION_PAGE);

		await level.findByText("The Figma app is unavailable", undefined, ROUTE_RENDER_WAIT);
		await level.findByRole("button", { name: "Disconnect Figma…" });
		expect(placesOf(dialog)).toStrictEqual(["pause", "end"]);
		expect(level.queryByRole("button", { name: /reconnect|include/iu })).toBeNull();
		expect(requests).toStrictEqual([]);
	});

	it("offers no step on a connection from before the instance turned Figma off", async () => {
		const { requests } = serveFigma({
			...connected,
			noActionReason: "NOT_ENABLED",
			problem: { type: "CREDENTIAL_REFUSED", action: "RECONNECT" },
			disconnectEffects: undefined,
		});
		const { dialog, level } = await openLevel(CONNECTION_PAGE);

		await level.findByText("Figma is not enabled on this instance", undefined, ROUTE_RENDER_WAIT);
		expect(placesOf(dialog)).toStrictEqual(["access"]);
		expect(level.queryByRole("button", { name: /figma|include/iu })).toBeNull();
		// The server refuses a reconnect too, so nothing tells the admin to start one.
		expect(level.queryByText(/reconnect figma/iu)).toBeNull();
		expect(requests).toStrictEqual([]);
	});

	it("gives the choice back when the admin does not confirm the sign-in", async () => {
		serveFigma(connected);
		const writes = serve(
			"post",
			"*/workspaces/:workspaceSlug/connections/7/figma/selections",
			signInAgain,
		);
		await openLevel(CONNECTION_PAGE);

		await chooseForMembers();
		await screen.findByRole("dialog", { name: "Confirm access" }, ROUTE_RENDER_WAIT);
		// The confirmation takes the place of the choice.
		expect(screen.queryByRole("dialog", { name: "Include files" })).toBeNull();
		await dismissConfirmAccess();

		const { dialog, choice } = await keptChoice();
		await waitFor(() => expect(dialog.contains(document.activeElement)).toBe(true));
		writes.answer = ok({ id: "0f7d2c", scope: `file:${NEW_KEY}`, workspaceVisible: false });
		await userEvent.click(choice.getByRole("button", { name: "Include file" }));
		await waitFor(() => expect(screen.queryByRole("dialog", { name: "Include files" })).toBeNull());
		expect(writes.requests.map(({ body }) => body)).toStrictEqual([
			{ scope: `file:${NEW_KEY}`, workspaceVisible: false },
			{ scope: `file:${NEW_KEY}`, workspaceVisible: false },
		]);
	});

	it("carries the choice through the sign-in, for one visit, and adds nothing by itself", async () => {
		serveFigma(connected);
		const writes = serve(
			"post",
			"*/workspaces/:workspaceSlug/connections/7/figma/selections",
			signInAgain,
		);
		const login = vi.spyOn(authClient, "login").mockReturnValue(undefined);
		try {
			await openLevel(CONNECTION_PAGE);
			await chooseForMembers();
			await userEvent.click(
				await screen.findByRole("button", { name: "Continue with GitLab" }, ROUTE_RENDER_WAIT),
			);
			expect(login).toHaveBeenCalledOnce();
			// Only the file crosses the sign-in. The frame of the pasted link does not.
			expect(JSON.stringify(sessionStorage)).toContain(`file:${NEW_KEY}`);
			expect(JSON.stringify(sessionStorage)).not.toContain("node-id");
			cleanup();

			const { level } = await openLevel(CONNECTION_PAGE);
			const { choice } = await keptChoice();
			expect(JSON.stringify(sessionStorage)).not.toContain(NEW_KEY);
			expect(writes.requests).toHaveLength(1);

			await userEvent.click(choice.getByRole("button", { name: "Close" }));
			const open = level.getByRole("button", { name: "Include files" });
			await waitFor(() => expect(document.activeElement).toBe(open));
			await userEvent.click(open);
			const fresh = within(await screen.findByRole("dialog", { name: "Include files" }));
			expect(fresh.getByLabelText("Figma link or folder ID")).toHaveProperty("value", "");
		} finally {
			login.mockRestore();
		}
	});
});
