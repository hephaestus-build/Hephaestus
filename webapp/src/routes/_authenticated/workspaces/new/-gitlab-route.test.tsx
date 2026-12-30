import { cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse, type PathParams } from "msw";
import { beforeAll, describe, expect, it, vi } from "vitest";
import { authClient } from "@/runtime/auth/auth-client";
import { serve, signInAgain } from "@/test/serve";

import type {
	CreateWorkspaceRequest,
	CursorPageDtoGitLabGroup,
	GitLabGroup,
	GitLabTokenValidationRequest,
	GitLabTokenValidationResponse,
	GitLabProject,
	CursorPageDtoGitLabProject,
	WorkspaceProviders,
} from "@/api/types.gen";
import { currentUser, identityProviders } from "@/mocks/fixtures/auth";
import { server } from "@/mocks/server";
import { deferred, nextFrame } from "@/test/async";
import { dismissConfirmAccess } from "@/test/confirm-access";
import {
	loadRouteCode,
	renderRouteAt,
	renderRouteAtWithRouter,
	ROUTE_RENDER_WAIT,
} from "@/test/router-harness";

beforeAll(
	async () => loadRouteCode("/workspaces/new/gitlab", "/w/hephaestus/work?view=yours"),
	ROUTE_RENDER_WAIT.timeout,
);

// The GitLab instance the shared fixtures configure a login for and link the current user on.
const lrz = "https://gitlab.lrz.de";

/** The workspace the server answers a creation with; a new one does not review practices yet. */
function created(body: CreateWorkspaceRequest) {
	return {
		id: 1,
		workspaceSlug: body.workspaceSlug,
		displayName: body.displayName,
		accountLogin: body.accountLogin,
		sites: [],
		workSources: [],
		activitySources: [],
		createdAt: "2026-09-26T10:00:00Z",
		practicesEnabled: false,
	};
}

const project = (id: number, name: string, group: string): GitLabProject => ({
	id,
	name,
	fullPath: `${group}/${name.toLowerCase()}`,
});

/** The projects each group's token can read, in path order. */
const PROJECTS: Record<string, GitLabProject[]> = {
	"ls1intum/hephaestus": [
		project(11, "API", "ls1intum/hephaestus"),
		project(12, "Docs", "ls1intum/hephaestus"),
		project(13, "Web", "ls1intum/hephaestus"),
	],
	"ls1intum/artemis": [project(21, "Server", "ls1intum/artemis")],
};

const GROUPS: GitLabGroup[] = [
	{ id: 1, name: "Hephaestus", fullPath: "ls1intum/hephaestus" },
	{ id: 2, name: "Artemis", fullPath: "ls1intum/artemis" },
];

/** Small pages, so a test can step through them. */
const PAGE_SIZE = 2;

/** The page of the matching items that the request asks for, as GitLab searches and pages a list. */
function pageOf<Item extends { name: string }>(items: Item[], url: URL) {
	const page = Number(url.searchParams.get("cursor") ?? "1");
	const search = (url.searchParams.get("search") ?? "").toLowerCase();
	const matching = items.filter(({ name }) => name.toLowerCase().includes(search));
	const end = page * PAGE_SIZE;
	return {
		content: matching.slice(end - PAGE_SIZE, end),
		...(matching.length > end ? { nextCursor: String(page + 1) } : {}),
	};
}

/** The server's rule for a GitLab request's project choice: IDs exactly with SELECTED, each positive. */
function consistentSelection({ repositorySelection, selectedProjectIds }: CreateWorkspaceRequest) {
	if (repositorySelection !== "SELECTED") {
		return selectedProjectIds === undefined;
	}
	return (
		selectedProjectIds !== undefined &&
		selectedProjectIds.length > 0 &&
		selectedProjectIds.every((id) => id > 0)
	);
}

/**
 * The server creates GitLab workspaces on `instance`. Every token validates; the first validation
 * answers only once `firstTokenValidationHeld` settles, and the first project list once
 * `firstProjectsHeld` does.
 */
function serveGitLab({
	instance = lrz,
	groups = GROUPS,
	firstTokenValidationHeld,
	firstProjectsHeld,
}: {
	instance?: string;
	groups?: GitLabGroup[];
	firstTokenValidationHeld?: Promise<void>;
	firstProjectsHeld?: Promise<void>;
} = {}) {
	const requests = {
		tokenValidation: [] as GitLabTokenValidationRequest[],
		groups: [] as GitLabTokenValidationRequest[],
		groupUrls: [] as URL[],
		projects: [] as { body: GitLabTokenValidationRequest; url: URL }[],
		create: [] as CreateWorkspaceRequest[],
	};
	server.use(
		http.get("*/workspaces/providers", () =>
			HttpResponse.json({
				creationPolicy: "SELF_SERVICE",
				available: [{ kind: "GITLAB", setupUrl: instance }],
			} satisfies WorkspaceProviders),
		),
		http.post<PathParams, GitLabTokenValidationRequest>(
			"*/workspaces/gitlab/token-validation",
			async ({ request }) => {
				requests.tokenValidation.push(await request.json());
				if (requests.tokenValidation.length === 1) {
					await firstTokenValidationHeld;
				}
				return HttpResponse.json({
					username: "hephaestus",
					userId: 42,
				} satisfies GitLabTokenValidationResponse);
			},
		),
		http.post<PathParams, GitLabTokenValidationRequest>(
			"*/workspaces/gitlab/groups",
			async ({ request }) => {
				const url = new URL(request.url);
				requests.groups.push(await request.json());
				requests.groupUrls.push(url);
				return HttpResponse.json(pageOf(groups, url) satisfies CursorPageDtoGitLabGroup);
			},
		),
		http.post<PathParams, GitLabTokenValidationRequest>(
			"*/workspaces/gitlab/projects",
			async ({ request }) => {
				const body = await request.json();
				const url = new URL(request.url);
				requests.projects.push({ body, url });
				if (requests.projects.length === 1) {
					await firstProjectsHeld;
				}
				return HttpResponse.json(
					pageOf(
						PROJECTS[body.groupFullPath ?? ""] ?? [],
						url,
					) satisfies CursorPageDtoGitLabProject,
				);
			},
		),
		http.post<PathParams, CreateWorkspaceRequest>("*/workspaces", async ({ request }) => {
			const body = await request.json();
			requests.create.push(body);
			if (!consistentSelection(body)) {
				return HttpResponse.json(
					{ title: "Bad Request", status: 400, detail: "Inconsistent project choice." },
					{ status: 400, headers: { "Content-Type": "application/problem+json" } },
				);
			}
			return HttpResponse.json(created(body), { status: 201 });
		}),
		// The list the wizard refreshes once the workspace exists.
		http.get("*/workspaces", () => HttpResponse.json(requests.create.map(created))),
	);
	return requests;
}

/** Holds the answer to one search of groups until `until` settles; resolves once it was sent. */
async function holdGroupSearch(search: string, until: Promise<void>): Promise<void> {
	const isHeld = (request: Request) => new URL(request.url).searchParams.get("search") === search;
	const sent = deferred();
	server.use(
		http.post("*/workspaces/gitlab/groups", async ({ request }) => {
			if (isHeld(request)) {
				await until;
			}
			return HttpResponse.json(
				pageOf(GROUPS, new URL(request.url)) satisfies CursorPageDtoGitLabGroup,
			);
		}),
	);
	server.events.on("response:mocked", ({ request }) => {
		if (isHeld(request)) {
			sent.resolve();
		}
	});
	return sent.promise;
}

/** A provider cursor may name a page other than the next integer. */
function serveNoncontiguousProjectPages() {
	const pages: (string | null)[] = [];
	server.use(
		http.post("*/workspaces/gitlab/projects", ({ request }) => {
			const page = new URL(request.url).searchParams.get("cursor");
			pages.push(page);
			return HttpResponse.json(
				page === null
					? {
							content: [project(11, "API", "ls1intum/hephaestus")],
							nextCursor: "3",
						}
					: { content: [project(13, "Web", "ls1intum/hephaestus")] },
			);
		}),
	);
	return pages;
}

const draftKey = `confirm-access:${String(currentUser.id)}:/workspaces/new/gitlab`;
// oxlint-disable-next-line no-restricted-properties -- Seed the same wall clock used for draft expiry.
const storedDraft = (groupId: number, time = Date.now()) =>
	JSON.stringify({
		time,
		fields: {
			groupId,
			serverUrl: lrz,
			details: {
				displayName: "Saved team",
				workspaceSlug: "saved-team",
				slugManuallyEdited: true,
				projectScope: "SELECTED",
				selectedProjectIds: [11, 13, 99],
			},
		},
	});

describe("GitLab workspace wizard", () => {
	it.each([
		{ reason: "invalid JSON", key: draftKey, stored: "{" },
		{ reason: "missing fields", key: draftKey, stored: '{"fields":{}}' },
		{
			reason: "another account",
			key: "confirm-access:99:/workspaces/new/gitlab",
			stored: storedDraft(1),
		},
		{ reason: "another group", key: draftKey, stored: storedDraft(2) },
		{ reason: "an expired timestamp", key: draftKey, stored: storedDraft(1, 0) },
	])("ignores a draft with $reason", async ({ key, stored }) => {
		const user = userEvent.setup();
		serveGitLab();
		sessionStorage.setItem(key, stored);
		renderRouteAt("/workspaces/new/gitlab");
		await configure(user);
		expect(screen.getByRole("textbox", { name: "Display name" })).toHaveProperty(
			"value",
			"Hephaestus",
		);
		expect(sessionStorage.getItem(draftKey)).toBeNull();
	});

	it("says how many saved projects the new token has not listed, and sends only listed ones", async () => {
		const user = userEvent.setup();
		const requests = serveGitLab();
		sessionStorage.setItem(draftKey, storedDraft(1));
		renderRouteAt("/workspaces/new/gitlab");
		await configure(user);
		await screen.findByText("1 project selected");
		screen.getByText("2 projects you chose before are not selected");
		await user.click(screen.getByRole("button", { name: "Next page" }));
		await screen.findByText("2 projects selected");
		// The token cannot read project 99, so the form still names it when the reader creates.
		screen.getByText("1 project you chose before is not selected");
		await user.click(createButton());
		await waitFor(() => expect(requests.create[0]?.selectedProjectIds).toStrictEqual([11, 13]));
	});

	it("keeps every saved project for the next sign-in when the server asks again", async () => {
		const user = userEvent.setup();
		serveGitLab();
		serve("post", "*/workspaces", signInAgain);
		const login = vi.spyOn(authClient, "login").mockReturnValue(undefined);
		try {
			sessionStorage.setItem(draftKey, storedDraft(1));
			renderRouteAt("/workspaces/new/gitlab");
			await configure(user);
			await screen.findByText("1 project selected");
			await user.click(createButton());
			const confirm = await screen.findByRole("dialog", { name: "Confirm access" });
			await user.click(
				await within(confirm).findByRole("button", { name: "Continue with GitLab" }),
			);
			expect(sessionStorage.getItem(draftKey)).toContain('"selectedProjectIds":[11,13,99]');
		} finally {
			login.mockRestore();
		}
	});

	it("returns to the filled form and focuses its heading when the reader closes the dialog", async () => {
		const user = userEvent.setup();
		serveGitLab();
		serve("post", "*/workspaces", signInAgain);
		renderRouteAt("/workspaces/new/gitlab");
		await configure(user);
		await user.type(screen.getByRole("textbox", { name: "Display name" }), " Team");
		await user.click(createButton());
		await dismissConfirmAccess();
		const heading = screen.getByRole("heading", { level: 1, name: "Configure workspace" });
		await waitFor(() => expect(document.activeElement).toBe(heading));
		expect(screen.getByRole("textbox", { name: "Display name" })).toHaveProperty(
			"value",
			"Hephaestus Team",
		);
	});

	it("restores the draft for the same group after confirmation without saving or replaying the token", async () => {
		const user = userEvent.setup();
		serveGitLab();
		const writes = serve("post", "*/workspaces", signInAgain);
		const login = vi.spyOn(authClient, "login").mockReturnValue(undefined);
		try {
			renderRouteAt("/workspaces/new/gitlab");
			await configure(user);
			await user.type(screen.getByRole("textbox", { name: "Display name" }), " Team");
			await user.type(screen.getByRole("textbox", { name: "Short name" }), "-one");
			await user.click(screen.getByRole("radio", { name: /^Selected projects/u }));
			await user.click(await screen.findByRole("checkbox", { name: "API" }));
			await user.click(createButton());
			const confirm = await screen.findByRole("dialog", { name: "Confirm access" });
			expect(screen.queryByRole("textbox", { name: "Display name" })).toBeNull();
			await user.click(
				await within(confirm).findByRole("button", { name: "Continue with GitLab" }),
			);
			expect(login).toHaveBeenCalledOnce();
			expect(JSON.stringify(sessionStorage)).not.toContain("glpat-secret");
			cleanup();
			renderRouteAt("/workspaces/new/gitlab");
			await expect(
				screen.findByLabelText("Access token", {}, ROUTE_RENDER_WAIT),
			).resolves.toHaveProperty("value", "");
			await configure(user);
			expect(screen.getByRole("textbox", { name: "Display name" })).toHaveProperty(
				"value",
				"Hephaestus Team",
			);
			expect(screen.getByRole("textbox", { name: "Short name" })).toHaveProperty(
				"value",
				"hephaestus-team-one",
			);
			const restoredProject = await screen.findByRole("checkbox", { name: "API" });
			await waitFor(() => expect(restoredProject.getAttribute("aria-checked")).toBe("true"));
			expect(writes.requests).toHaveLength(1);
		} finally {
			login.mockRestore();
		}
	});

	it("creates the workspace on the server's GitLab instance", async () => {
		const user = userEvent.setup();
		const requests = serveGitLab();
		const { router } = renderRouteAtWithRouter("/workspaces/new/gitlab");

		await screen.findByDisplayValue(lrz, {}, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("combobox")).toBeNull();

		await user.type(screen.getByLabelText("Access token"), "glpat-secret");
		const regions = screen.getAllByRole("status");
		await user.click(screen.getByRole("button", { name: "Validate token" }));
		const valid = await screen.findByText("Token valid");
		expect(regions).toContain(valid.closest('[role="status"]'));
		await user.click(screen.getByRole("button", { name: "Next" }));
		await user.click(await screen.findByRole("radio", { name: /Hephaestus/u }));
		await user.click(screen.getByRole("button", { name: "Next" }));
		await user.click(
			await within(screen.getByRole("main")).findByRole("button", { name: "Create workspace" }),
		);

		await screen.findByText("Workspace “Hephaestus” created");
		await waitFor(() => {
			expect(router.state.location.pathname).toBe("/w/hephaestus/work");
		});
		expect(
			[...requests.tokenValidation, ...requests.groups, ...requests.create].map((r) => r.serverUrl),
		).toStrictEqual([lrz, lrz, lrz]);
	});

	it("announces a token that reads no groups in a live region mounted before the step", async () => {
		const user = userEvent.setup();
		serveGitLab();
		server.use(
			http.post("*/workspaces/gitlab/groups", () =>
				HttpResponse.json({ content: [] } satisfies CursorPageDtoGitLabGroup),
			),
		);
		renderRouteAtWithRouter("/workspaces/new/gitlab");

		await screen.findByDisplayValue(lrz, {}, ROUTE_RENDER_WAIT);
		await user.type(screen.getByLabelText("Access token"), "glpat-secret");
		await user.click(screen.getByRole("button", { name: "Validate token" }));
		await screen.findByText("Token valid");
		// A region that mounts with its text inside is not announced (ARIA22), so it is here first.
		const regionsBefore = screen.getAllByRole("status");
		await user.click(screen.getByRole("button", { name: "Next" }));

		const message = await screen.findByText(/No groups found/u);
		const region = message.closest("[role='status']");
		expect(region).not.toBeNull();
		expect(regionsBefore).toContain(region);
	});

	it("keeps the Back link focused if the user moved there while the groups loaded", async () => {
		const user = userEvent.setup();
		serveGitLab();
		const groups = deferred();
		server.use(
			http.post("*/workspaces/gitlab/groups", async () => {
				await groups.promise;
				return HttpResponse.json({ content: GROUPS } satisfies CursorPageDtoGitLabGroup);
			}),
		);
		renderRouteAt("/workspaces/new/gitlab");
		try {
			await user.type(
				await screen.findByLabelText("Access token", {}, ROUTE_RENDER_WAIT),
				"glpat-secret",
			);
			await user.click(screen.getByRole("button", { name: "Validate token" }));
			await screen.findByText("Token valid");
			await user.click(screen.getByRole("button", { name: "Next" }));
			const back = screen.getByRole("link", { name: "Back to provider selection" });
			back.focus();
			groups.resolve();
			await screen.findByRole("radio", { name: /Hephaestus/u });
			expect(document.activeElement).toBe(back);
		} finally {
			groups.resolve();
		}
	});

	it.each([
		{
			answer: "GitLab refuses the token",
			status: 422,
			detail: "GitLab does not accept this token. Check that you copied all of it.",
			title: "Token not accepted",
		},
		{
			answer: "GitLab limits requests",
			status: 503,
			detail: "GitLab limits requests at the moment. Try again in 2 minutes.",
			title: "We could not check that token",
		},
		{
			answer: "GitLab does not answer",
			status: 502,
			detail: "GitLab did not answer the token check. Try again in a moment.",
			title: "We could not check that token",
		},
		{
			answer: "the server limits this account",
			status: 429,
			detail: "Too many requests. Wait 420 seconds, then try again.",
			title: "We could not check that token",
		},
	])("shows the server's sentence when $answer", async ({ status, detail, title }) => {
		const user = userEvent.setup();
		serveGitLab();
		server.use(
			http.post("*/workspaces/gitlab/token-validation", () =>
				HttpResponse.json(
					{ title: "Refused", status, detail },
					{ status, headers: { "Content-Type": "application/problem+json" } },
				),
			),
		);
		renderRouteAt("/workspaces/new/gitlab");

		await screen.findByDisplayValue(lrz, {}, ROUTE_RENDER_WAIT);
		await user.type(screen.getByLabelText("Access token"), "glpat-secret");
		await user.click(screen.getByRole("button", { name: "Validate token" }));

		await screen.findByText(detail);
		screen.getByText(title);
		expect(screen.queryByText("Token valid")).toBeNull();
		expect(screen.getByRole<HTMLButtonElement>("button", { name: "Next" }).disabled).toBe(true);
	});

	it("drops the refusal once the token is edited", async () => {
		const user = userEvent.setup();
		serveGitLab();
		const detail = "GitLab does not accept this token. Check that you copied all of it.";
		server.use(
			http.post("*/workspaces/gitlab/token-validation", () =>
				HttpResponse.json(
					{ title: "Unprocessable Content", status: 422, detail },
					{ status: 422, headers: { "Content-Type": "application/problem+json" } },
				),
			),
		);
		renderRouteAt("/workspaces/new/gitlab");

		const token = await screen.findByLabelText("Access token", {}, ROUTE_RENDER_WAIT);
		await user.type(token, "glpat-secret");
		await user.click(screen.getByRole("button", { name: "Validate token" }));
		await screen.findByText(detail);
		await user.type(token, "2");

		expect(screen.queryByText(detail)).toBeNull();
	});

	it("ignores a validation that answers after the token was edited", async () => {
		const user = userEvent.setup();
		const firstAnswer = deferred();
		const requests = serveGitLab({ firstTokenValidationHeld: firstAnswer.promise });
		renderRouteAt("/workspaces/new/gitlab");

		const token = await screen.findByLabelText("Access token", {}, ROUTE_RENDER_WAIT);
		const validate = screen.getByRole<HTMLButtonElement>("button", { name: "Validate token" });
		await user.type(token, "glpat-old");
		await user.click(validate);
		await user.clear(token);
		await user.type(token, "glpat-new");
		firstAnswer.resolve();

		await waitFor(() => {
			expect(validate.disabled).toBe(false);
		});
		expect(screen.queryByText("Token valid")).toBeNull();
		expect(screen.getByRole<HTMLButtonElement>("button", { name: "Next" }).disabled).toBe(true);

		await user.click(validate);
		await screen.findByText("Token valid");
		await user.click(screen.getByRole("button", { name: "Next" }));

		await waitFor(() => {
			expect(requests.groups.map((r) => r.accessToken)).toStrictEqual(["glpat-new"]);
		});
	});

	it("asks to link the server's instance when the account is linked only on another", async () => {
		const example = "https://gitlab.example.com";
		serveGitLab({ instance: example });
		server.use(
			http.get("*/identity-providers", () =>
				HttpResponse.json([
					...identityProviders,
					{
						registrationId: "gitlab-example",
						displayName: "Example GitLab",
						providerType: "GITLAB",
						baseUrl: example,
					},
				]),
			),
		);
		renderRouteAt("/workspaces/new/gitlab");

		await screen.findByText(/Sign in at https:\/\/gitlab\.example\.com/u, {}, ROUTE_RENDER_WAIT);
		screen.getByRole("button", { name: "Connect GitLab account" });
		expect(screen.queryByLabelText("Access token")).toBeNull();
	});

	it("explains that the server's instance has no GitLab sign-in", async () => {
		serveGitLab({ instance: "https://gitlab.example.com" });
		renderRouteAt("/workspaces/new/gitlab");

		await screen.findByRole(
			"heading",
			{ name: "GitLab sign-in is not configured" },
			ROUTE_RENDER_WAIT,
		);
		screen.getByRole("link", { name: "Manage sign-in providers" });
		expect(screen.queryByLabelText("Access token")).toBeNull();
	});

	it("keeps the token step on a failed group load and recovers on retry", async () => {
		const user = userEvent.setup();
		serveGitLab();
		const detail = "GitLab refused this token. Check it and validate it again.";
		server.use(
			http.post(
				"*/workspaces/gitlab/groups",
				() =>
					HttpResponse.json(
						{ title: "Unprocessable Content", status: 422, detail },
						{ status: 422, headers: { "Content-Type": "application/problem+json" } },
					),
				{ once: true },
			),
		);
		renderRouteAt("/workspaces/new/gitlab");

		await user.type(
			await screen.findByLabelText("Access token", {}, ROUTE_RENDER_WAIT),
			"glpat-secret",
		);
		await user.click(screen.getByRole("button", { name: "Validate token" }));
		await screen.findByText("Token valid");
		await user.click(screen.getByRole("button", { name: "Next" }));

		await screen.findByText("We could not load your groups");
		screen.getByText(detail);
		expect(screen.queryByRole("radiogroup")).toBeNull();

		await user.click(screen.getByRole("button", { name: "Next" }));
		await screen.findByRole("radio", { name: /Hephaestus/u });
	});

	it("shows why the server refused to create the workspace", async () => {
		const user = userEvent.setup();
		serveGitLab();
		const detail =
			"Connect your GitLab account on https://gitlab.lrz.de before you create a workspace there. Do this in Your settings, under Connected accounts.";
		server.use(
			http.post("*/workspaces", () =>
				HttpResponse.json(
					{ type: "about:blank", title: "Conflict", status: 409, detail, instance: "/workspaces" },
					{ status: 409, headers: { "Content-Type": "application/problem+json" } },
				),
			),
		);
		renderRouteAt("/workspaces/new/gitlab");

		await user.type(
			await screen.findByLabelText("Access token", {}, ROUTE_RENDER_WAIT),
			"glpat-secret",
		);
		await user.click(screen.getByRole("button", { name: "Validate token" }));
		await screen.findByText("Token valid");
		await user.click(screen.getByRole("button", { name: "Next" }));
		await user.click(await screen.findByRole("radio", { name: /Hephaestus/u }));
		await user.click(screen.getByRole("button", { name: "Next" }));
		await user.click(
			await within(screen.getByRole("main")).findByRole("button", { name: "Create workspace" }),
		);

		await screen.findByText(detail);
	});
});

describe("GitLab workspace wizard: workspace address", () => {
	const shortSlug = "Enter a short name of 3 to 51 characters: a to z, 0 to 9, or hyphens";

	it.each([
		["QA", "qa"],
		["Команда", ""],
	])(
		"says how to fix the slug made from %s once Create workspace is pressed",
		async (name, slug) => {
			const user = userEvent.setup();
			const requests = serveGitLab();
			renderRouteAt("/workspaces/new/gitlab");
			await configure(user);

			const nameField = screen.getByRole("textbox", { name: "Display name" });
			await user.clear(nameField);
			await user.type(nameField, name);
			const slugField = screen.getByRole<HTMLInputElement>("textbox", { name: "Short name" });
			expect(slugField.value).toBe(slug);
			// Nothing interrupts the reader while they type.
			expect(slugField.getAttribute("aria-invalid")).toBeNull();

			await user.click(createButton());
			expect(
				screen.getByRole("textbox", {
					name: "Short name",
					description: new RegExp(shortSlug, "u"),
				}),
			).toBe(slugField);
			expect(document.activeElement).toBe(slugField);
			expect(requests.create).toStrictEqual([]);

			await user.clear(slugField);
			await user.type(slugField, "qa-team");
			expect(slugField.getAttribute("aria-invalid")).toBeNull();
			await user.click(createButton());
			await screen.findByText(`Workspace “${name}” created`);
			expect(requests.create.map((body) => body.workspaceSlug)).toStrictEqual(["qa-team"]);
		},
	);

	it("submits on Enter in a field, focuses the field to fix, and sends a typed slug in lowercase", async () => {
		const user = userEvent.setup();
		const requests = serveGitLab();
		renderRouteAt("/workspaces/new/gitlab");
		await configure(user);

		const slugField = screen.getByRole<HTMLInputElement>("textbox", { name: "Short name" });
		await user.clear(slugField);
		await user.type(screen.getByRole("textbox", { name: "Display name" }), "{Enter}");
		expect(document.activeElement).toBe(slugField);
		expect(slugField.getAttribute("aria-invalid")).toBe("true");
		expect(requests.create).toStrictEqual([]);

		await user.type(slugField, "QA Team{Enter}");
		await screen.findByText("Workspace “Hephaestus” created");
		expect(requests.create.map((body) => body.workspaceSlug)).toStrictEqual(["qa-team"]);
	});

	// The form checks the trimmed name, and the server refuses a byte order mark or a line separator
	// that the trim takes off, so the request carries the name the form checked.
	it.each(["Cups\uFEFF", "\uFEFFCups", "Cups\u2028", "  Cups "])(
		"sends the display name %j as the form checked it",
		async (name) => {
			const user = userEvent.setup();
			const requests = serveGitLab();
			renderRouteAt("/workspaces/new/gitlab");
			await configure(user);

			const nameField = screen.getByRole("textbox", { name: "Display name" });
			await user.clear(nameField);
			await user.type(nameField, name);
			const slugField = screen.getByRole("textbox", { name: "Short name" });
			await user.clear(slugField);
			await user.type(slugField, "cups");
			await user.click(createButton());

			await screen.findByText("Workspace “Cups” created");
			expect(requests.create.map((body) => body.displayName)).toStrictEqual(["Cups"]);
		},
	);
});

/** Validates a token and arrives at the first page of groups. */
async function listGroups(user: ReturnType<typeof userEvent.setup>) {
	await user.type(
		await screen.findByLabelText("Access token", {}, ROUTE_RENDER_WAIT),
		"glpat-secret",
	);
	await user.click(screen.getByRole("button", { name: "Validate token" }));
	await screen.findByText("Token valid");
	await user.click(screen.getByRole("button", { name: "Next" }));
	await screen.findByRole("radiogroup", { name: "Available GitLab groups" });
}

/** Validates a token, chooses `group` and arrives at the configure step. */
async function configure(user: ReturnType<typeof userEvent.setup>, group = /Hephaestus/u) {
	await listGroups(user);
	await user.click(screen.getByRole("radio", { name: group }));
	await user.click(screen.getByRole("button", { name: "Next" }));
	await screen.findByRole("radio", { name: /^All projects/u });
}

function createButton() {
	return within(screen.getByRole("main")).getByRole<HTMLButtonElement>("button", {
		name: "Create workspace",
	});
}

describe("GitLab workspace wizard: groups to choose from", () => {
	const threeGroups = [...GROUPS, { id: 101, name: "Zeta", fullPath: "ls1intum/zeta" }];

	it("keeps a group of the second page chosen through other pages and a search", async () => {
		const user = userEvent.setup();
		const requests = serveGitLab({ groups: threeGroups });
		renderRouteAt("/workspaces/new/gitlab");
		await listGroups(user);

		expect(screen.queryByRole("radio", { name: /Zeta/u })).toBeNull();
		await user.click(screen.getByRole("button", { name: "Next page" }));
		await user.click(await screen.findByRole("radio", { name: /Zeta/u }));

		await user.click(screen.getByRole("button", { name: "Previous page" }));
		await screen.findByRole("radio", { name: /Hephaestus/u });
		expect(screen.getByText("Selected:").textContent).toBe("Selected: GitLab ls1intum/zeta");
		await user.type(screen.getByRole("searchbox", { name: "Search groups" }), "arte{Enter}");
		await waitFor(() => {
			expect(screen.queryByRole("radio", { name: /Hephaestus/u })).toBeNull();
		});
		await screen.findByRole("radio", { name: /Artemis/u });
		expect(screen.getByText("Selected:").textContent).toBe("Selected: GitLab ls1intum/zeta");

		await user.click(screen.getByRole("button", { name: "Next" }));
		await user.click(
			await within(screen.getByRole("main")).findByRole("button", { name: "Create workspace" }),
		);
		await screen.findByText("Workspace “Zeta” created");
		expect(requests.create.map((body) => body.accountLogin)).toStrictEqual(["ls1intum/zeta"]);
		expect(
			requests.groupUrls.map(({ searchParams }) => [
				searchParams.get("cursor"),
				searchParams.get("search"),
			]),
		).toStrictEqual([
			[null, null],
			["2", null],
			[null, null],
			[null, "arte"],
		]);
		expect(requests.groupUrls.some(({ href }) => href.includes("glpat"))).toBe(false);
	});

	it("finds a group of a later page with a search", async () => {
		const user = userEvent.setup();
		serveGitLab({ groups: threeGroups });
		renderRouteAt("/workspaces/new/gitlab");
		await listGroups(user);

		await user.type(screen.getByRole("searchbox", { name: "Search groups" }), "zeta{Enter}");

		await screen.findByRole("radio", { name: /Zeta/u });
	});

	it("says that a search matches nothing without blaming the token", async () => {
		const user = userEvent.setup();
		serveGitLab();
		renderRouteAt("/workspaces/new/gitlab");
		await listGroups(user);

		await user.type(screen.getByRole("searchbox", { name: "Search groups" }), "zzz{Enter}");

		await screen.findByText("No matching groups.");
		expect(screen.queryByText(/No groups found/u)).toBeNull();
		// The search stays, so it can be changed.
		screen.getByRole("searchbox", { name: "Search groups" });
	});

	it("keeps the answer to the last search when an earlier one answers after it", async () => {
		const user = userEvent.setup();
		serveGitLab();
		const earlierAnswer = deferred();
		renderRouteAt("/workspaces/new/gitlab");
		try {
			await listGroups(user);
			const earlierArrived = holdGroupSearch("heph", earlierAnswer.promise);
			const search = screen.getByRole("searchbox", { name: "Search groups" });
			await user.type(search, "heph{Enter}");
			await user.clear(search);
			await user.type(search, "arte{Enter}");
			await screen.findByRole("radio", { name: /Artemis/u });

			earlierAnswer.resolve();
			await earlierArrived;
			await nextFrame();

			screen.getByRole("radio", { name: /Artemis/u });
			expect(screen.queryByRole("radio", { name: /Hephaestus/u })).toBeNull();
		} finally {
			earlierAnswer.resolve();
			server.events.removeAllListeners("response:mocked");
		}
	});

	it("names the wait when GitLab limits a later page, and reads that page on retry", async () => {
		const user = userEvent.setup();
		serveGitLab({ groups: threeGroups });
		renderRouteAt("/workspaces/new/gitlab");
		await listGroups(user);
		await user.click(screen.getByRole("radio", { name: /Artemis/u }));
		const detail = "GitLab limits requests at the moment. Try again in 2 minutes.";
		server.use(
			http.post(
				"*/workspaces/gitlab/groups",
				() =>
					HttpResponse.json(
						{ title: "Service Unavailable", status: 503, detail },
						{
							status: 503,
							headers: { "Content-Type": "application/problem+json", "Retry-After": "90" },
						},
					),
				{ once: true },
			),
		);

		await user.click(screen.getByRole("button", { name: "Next page" }));

		await screen.findByText(detail);
		expect(screen.getByText("Selected:").textContent).toBe("Selected: GitLab ls1intum/artemis");
		await user.click(screen.getByRole("button", { name: "Retry" }));
		await screen.findByRole("radio", { name: /Zeta/u });
		screen.getByText("Page 2");
	});

	/** The second page of groups fails, and every later read of groups waits for `answers`. */
	async function retryAFailedPage(
		user: ReturnType<typeof userEvent.setup>,
		answers: Promise<void>,
	) {
		serveGitLab({ groups: threeGroups });
		renderRouteAt("/workspaces/new/gitlab");
		await listGroups(user);
		server.use(
			http.post("*/workspaces/gitlab/groups", () =>
				HttpResponse.json({ title: "Bad Gateway", status: 502 }, { status: 502 }),
			),
		);
		await user.click(screen.getByRole("button", { name: "Next page" }));
		await screen.findByText("We could not load your groups");
		server.use(
			http.post("*/workspaces/gitlab/groups", async ({ request }) => {
				await answers;
				return HttpResponse.json(
					pageOf(threeGroups, new URL(request.url)) satisfies CursorPageDtoGitLabGroup,
				);
			}),
		);
		await user.click(screen.getByRole("button", { name: "Retry" }));
	}

	it("shows no earlier error while a search that replaced the retry loads", async () => {
		const user = userEvent.setup();
		const answers = deferred();
		try {
			await retryAFailedPage(user, answers.promise);

			await user.type(screen.getByRole("searchbox", { name: "Search groups" }), "arte{Enter}");

			await screen.findByText("Loading groups…");
			expect(screen.queryByText("We could not load your groups")).toBeNull();
			answers.resolve();
			await screen.findByRole("radio", { name: /Artemis/u });
		} finally {
			answers.resolve();
		}
	});

	it("shows no earlier error while the groups load again after Back", async () => {
		const user = userEvent.setup();
		const answers = deferred();
		try {
			await retryAFailedPage(user, answers.promise);

			expect(
				screen.getByRole("link", { name: "Back to provider selection" }).getAttribute("href"),
			).toBe("/workspaces/new");
			await user.click(screen.getByRole("button", { name: "Previous step" }));
			expect(document.activeElement).toBe(
				screen.getByRole("heading", { name: "Connect to GitLab" }),
			);
			await user.click(await screen.findByRole("button", { name: "Next" }));

			expect(screen.queryByText("We could not load your groups")).toBeNull();
			answers.resolve();
			await screen.findByRole("radio", { name: /Hephaestus/u });
			screen.getByText("Page 1");
		} finally {
			answers.resolve();
		}
	});
});

describe("GitLab workspace wizard: projects to monitor", () => {
	it("creates a workspace for all projects without listing them or sending project IDs", async () => {
		const user = userEvent.setup();
		const requests = serveGitLab();
		renderRouteAt("/workspaces/new/gitlab");
		await configure(user);

		expect(screen.getByRole("radio", { name: /^All projects/u }).getAttribute("aria-checked")).toBe(
			"true",
		);
		await user.click(createButton());

		await screen.findByText("Workspace “Hephaestus” created");
		expect(requests.projects).toStrictEqual([]);
		expect(requests.create).toHaveLength(1);
		expect(requests.create[0]?.repositorySelection).toBe("ALL");
		expect(requests.create[0]).not.toHaveProperty("selectedProjectIds");
	});

	it("creates a workspace for projects chosen across pages and a search, with the token only in the body", async () => {
		const user = userEvent.setup();
		const requests = serveGitLab();
		renderRouteAt("/workspaces/new/gitlab");
		await configure(user);

		await user.click(screen.getByRole("radio", { name: /^Selected projects/u }));
		await user.click(await screen.findByRole("checkbox", { name: "API" }));
		await user.click(screen.getByRole("button", { name: "Next page" }));
		await user.click(await screen.findByRole("checkbox", { name: "Web" }));

		// A search reads its first page again, and what was chosen on other pages stays chosen.
		// Enter in the search searches and does not create the workspace.
		await user.type(screen.getByRole("searchbox", { name: "Search projects" }), "api{Enter}");
		await waitFor(() => {
			expect(screen.queryByRole("checkbox", { name: "Web" })).toBeNull();
		});
		expect(requests.create).toStrictEqual([]);
		const api = await screen.findByRole("checkbox", { name: "API" });
		expect(api.getAttribute("aria-checked")).toBe("true");
		screen.getByText("2 projects selected");

		await user.click(createButton());
		await screen.findByText("Workspace “Hephaestus” created");

		expect(requests.create[0]).toMatchObject({
			accountLogin: "ls1intum/hephaestus",
			accountId: 1,
			repositorySelection: "SELECTED",
			selectedProjectIds: [11, 13],
		});
		expect(
			requests.projects.map(({ body, url }) => ({
				token: body.accessToken,
				group: body.groupFullPath,
				cursor: url.searchParams.get("cursor"),
				search: url.searchParams.get("search"),
			})),
		).toStrictEqual([
			{ token: "glpat-secret", group: "ls1intum/hephaestus", cursor: null, search: null },
			{ token: "glpat-secret", group: "ls1intum/hephaestus", cursor: "2", search: null },
			{ token: "glpat-secret", group: "ls1intum/hephaestus", cursor: null, search: "api" },
		]);
		expect(requests.projects.some(({ url }) => url.href.includes("glpat"))).toBe(false);
	});

	it("asks for the page the server names next, not the one after the current page", async () => {
		const user = userEvent.setup();
		serveGitLab();
		const pages = serveNoncontiguousProjectPages();
		renderRouteAt("/workspaces/new/gitlab");
		await configure(user);

		await user.click(screen.getByRole("radio", { name: /^Selected projects/u }));
		await screen.findByRole("checkbox", { name: "API" });
		await user.click(screen.getByRole("button", { name: "Next page" }));

		await screen.findByRole("checkbox", { name: "Web" });
		expect(pages).toStrictEqual([null, "3"]);
		// The server named no page after this one.
		expect(screen.getByRole<HTMLButtonElement>("button", { name: "Next page" }).disabled).toBe(
			true,
		);

		// Back is the page it came from, not the number before this one.
		await user.click(screen.getByRole("button", { name: "Previous page" }));
		await screen.findByRole("checkbox", { name: "API" });
		expect(pages).toStrictEqual([null, "3", null]);
		screen.getByText("Page 1");
	});

	it("waits for a chosen project before it creates, and sends none once all projects is chosen again", async () => {
		const user = userEvent.setup();
		const requests = serveGitLab();
		renderRouteAt("/workspaces/new/gitlab");
		await configure(user);

		await user.click(screen.getByRole("radio", { name: /^Selected projects/u }));
		await screen.findByRole("checkbox", { name: "API" });
		screen.getByText("Choose at least one project, or monitor all projects.");
		expect(createButton().disabled).toBe(true);

		await user.click(screen.getByRole("checkbox", { name: "API" }));
		expect(createButton().disabled).toBe(false);

		// Back to all projects and to selected projects again: the choice and its list are still there.
		await user.click(screen.getByRole("radio", { name: /^All projects/u }));
		expect(screen.queryByRole("checkbox", { name: "API" })).toBeNull();
		await user.click(screen.getByRole("radio", { name: /^Selected projects/u }));
		expect(screen.getByRole("checkbox", { name: "API" }).getAttribute("aria-checked")).toBe("true");
		expect(requests.projects).toHaveLength(1);

		await user.click(screen.getByRole("radio", { name: /^All projects/u }));
		await user.click(createButton());
		await screen.findByText("Workspace “Hephaestus” created");
		expect(requests.create[0]?.repositorySelection).toBe("ALL");
		expect(requests.create[0]).not.toHaveProperty("selectedProjectIds");
	});

	it("shows no projects that answer for a group the user has left", async () => {
		const user = userEvent.setup();
		const hephaestusAnswer = deferred();
		const requests = serveGitLab({ firstProjectsHeld: hephaestusAnswer.promise });
		renderRouteAt("/workspaces/new/gitlab");
		try {
			await configure(user);
			await user.click(screen.getByRole("radio", { name: /^Selected projects/u }));
			await waitFor(() => expect(requests.projects).toHaveLength(1));

			await user.click(screen.getByRole("button", { name: "Previous step" }));
			await user.click(await screen.findByRole("radio", { name: /Artemis/u }));
			await user.click(screen.getByRole("button", { name: "Next" }));
			await user.click(await screen.findByRole("radio", { name: /^Selected projects/u }));
			// The left group's list answers first, then the current one.
			hephaestusAnswer.resolve();
			await screen.findByRole("checkbox", { name: "Server" });

			expect(screen.queryByRole("checkbox", { name: "API" })).toBeNull();
			expect(requests.projects.map(({ body }) => body.groupFullPath)).toStrictEqual([
				"ls1intum/hephaestus",
				"ls1intum/artemis",
			]);
		} finally {
			hephaestusAnswer.resolve();
		}
	});

	it("keeps selected projects on a failed list, says why, and lists them on retry", async () => {
		const user = userEvent.setup();
		const requests = serveGitLab();
		const detail = "GitLab did not answer. Try again in a moment.";
		server.use(
			http.post(
				"*/workspaces/gitlab/projects",
				() =>
					HttpResponse.json(
						{ title: "Bad Gateway", status: 502, detail },
						{ status: 502, headers: { "Content-Type": "application/problem+json" } },
					),
				{ once: true },
			),
		);
		renderRouteAt("/workspaces/new/gitlab");
		await configure(user);

		await user.click(screen.getByRole("radio", { name: /^Selected projects/u }));
		await screen.findByText("We could not load the group’s projects");
		screen.getByText(detail, { exact: false });
		// No quiet fallback to every project: the choice stays, and nothing can be created yet.
		expect(
			screen.getByRole("radio", { name: /^Selected projects/u }).getAttribute("aria-checked"),
		).toBe("true");
		expect(createButton().disabled).toBe(true);

		await user.click(screen.getByRole("button", { name: "Retry" }));
		await screen.findByRole("checkbox", { name: "API" });
		expect(requests.create).toStrictEqual([]);
	});

	it("says when no project matches a search, and still waits for a chosen project", async () => {
		const user = userEvent.setup();
		serveGitLab();
		renderRouteAt("/workspaces/new/gitlab");
		await configure(user);

		await user.click(screen.getByRole("radio", { name: /^Selected projects/u }));
		await screen.findByRole("checkbox", { name: "API" });
		await user.type(screen.getByRole("searchbox", { name: "Search projects" }), "zzz");
		await user.click(screen.getByRole("button", { name: "Search" }));

		await screen.findByText("No matching projects.");
		expect(createButton().disabled).toBe(true);
	});
});
