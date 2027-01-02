import type { QueryClient, QueryKey } from "@tanstack/react-query";
import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { addHours } from "date-fns";
import { HttpResponse, http, type JsonBodyType } from "msw";
import { beforeAll, beforeEach, describe, expect, it, onTestFinished, vi } from "vitest";
import { modelBindings } from "@/modules/ai/models/assignments/use-model-bindings";
import { exampleWireReference } from "@/stories/integrations/test-data";

import { listPeopleInfiniteQueryKey } from "@/api/@tanstack/react-query.gen";
import type { ConnectionProgress, Workspace, WorkspaceListItem } from "@/api/types.gen";
import { SETUP_SYNC_POLL_MS } from "@/areas/context/connections/hooks/use-source-setup";
import type { Wire } from "@/lib/dates";
import { toast } from "@/lib/toast";
import { currentUser } from "@/mocks/fixtures/auth";
import { mentoringSettings, ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import {
	ownMembershipOptions,
	workspaceDetailsOptions,
	workspaceListOptions,
	supportResourcesOptions,
} from "@/modules/organizations/workspaces/workspace-cache";
import { apiPathOf } from "@/test/api-path";
import { deferred } from "@/test/async";
import { dismissConfirmAccess } from "@/test/confirm-access";
import { expectPendingRetry } from "@/test/read-retry";
import {
	loadRouteCode,
	ROUTE_RENDER_WAIT,
	renderRouteAt,
	renderRouteAtWithRouter,
	testQueryClient,
} from "@/test/router-harness";
import { signInAgain } from "@/test/serve";
import { switchWorkspace } from "@/test/workspace-switcher";

beforeAll(
	async () =>
		loadRouteCode(
			"/w/acme/admin/settings",
			"/w/acme/admin/practices/review",
			"/w/acme/admin/practices",
			"/admin/workspaces",
		),
	ROUTE_RENDER_WAIT.timeout,
);

/** The settings page for an admin of acme, with the integrations the catalog lists. */
// Installed before each test, not at render, so the connections that a test serves answer instead.
beforeEach(() => {
	server.use(
		http.get("*/workspaces/:workspaceSlug/connections", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/mentoring-settings", () =>
			HttpResponse.json(mentoringSettings),
		),
	);
});

function renderSettingsRoute(
	practicesEnabled: boolean,
	catalog: JsonBodyType = [],
	queryClient = testQueryClient(),
) {
	// The list of marked accounts reads the same address. These tests are about the hidden people.
	server.use(
		http.get("*/workspaces/acme/people", ({ request }) =>
			new URL(request.url).searchParams.has("automated")
				? HttpResponse.json(peoplePage([]))
				: undefined,
		),
	);
	server.use(
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("ADMIN")),
		),
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme", { practicesEnabled })]),
		),
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () => HttpResponse.json(catalog)),
	);
	return renderRouteAt("/w/acme/admin/settings", queryClient);
}

const ACME = { path: { workspaceSlug: "acme" } };
const hiddenPeopleKey = listPeopleInfiniteQueryKey({
	...ACME,
	query: { hidden: true, member: false, size: 50 },
});

type ReadAnswer<TBody> = { status: 200; body: TBody } | { status: 403 | 503 };

/** Answers one GET with the answer the test last chose, held until `hold` settles, counting each read. */
function serveRead<TBody extends JsonBodyType>(url: string, initial: ReadAnswer<TBody>) {
	const read: { count: number; answer: ReadAnswer<TBody>; hold: Promise<unknown> } = {
		count: 0,
		answer: initial,
		hold: Promise.resolve(),
	};
	server.use(
		http.get(url, async () => {
			read.count += 1;
			await read.hold;
			const { answer } = read;
			return answer.status === 200
				? HttpResponse.json(answer.body)
				: HttpResponse.json(
						{ status: answer.status, title: "Request failed" },
						{ status: answer.status },
					);
		}),
	);
	return read;
}

/** Reads one query again through its own generated key, as a write or a returning admin does. */
async function reread(queryClient: QueryClient, queryKey: QueryKey) {
	await act(async () => {
		await queryClient.invalidateQueries({ queryKey });
	});
}

/** Every Show again the server receives. */
function recordShowAgain() {
	const shown: string[] = [];
	server.use(
		http.patch("*/workspaces/acme/people/:personKey", ({ params }) => {
			shown.push(String(params.personKey));
			return new HttpResponse(null, { status: 204 });
		}),
	);
	return shown;
}

describe("workspace settings route", () => {
	it("links an open notice to the integrations of this workspace", async () => {
		server.use(
			http.get("*/workspaces/acme/notices", () =>
				HttpResponse.json([
					{
						tool: "GITHUB",
						cause: "PROVIDER_SUSPENDED",
						action: "RESTORE_AT_PROVIDER",
						openedAt: "2026-01-02T03:04:05Z",
					},
				]),
			),
		);
		renderSettingsRoute(true);

		const link = await screen.findByRole(
			"link",
			{ name: "The app is suspended in GitHub" },
			ROUTE_RENDER_WAIT,
		);
		expect(link.getAttribute("href")).toBe("/w/acme/admin/integrations");
	});

	it("says practice reviews are on from the workspace list and offers no feature switches", async () => {
		renderSettingsRoute(true);

		await screen.findByRole("heading", { name: "Capabilities" }, ROUTE_RENDER_WAIT);
		screen.getByText("On");
		expect(
			within(screen.getByRole("region", { name: "Capabilities" })).queryByRole("switch"),
		).toBeNull();
		expect(capabilityLink(/Review settings/u).getAttribute("href")).toBe(
			"/w/acme/admin/practices/review",
		);
	});

	it("saves one conversation switch and keeps the other, while the organization has Mentoring off", async () => {
		const writes: unknown[] = [];
		const stored = {
			sharedConversations: true,
			privateConversations: true,
			offForOrganization: true,
		};
		server.use(
			http.get("*/workspaces/acme/mentoring-settings", () => HttpResponse.json(stored)),
			http.patch("*/workspaces/acme/mentoring-settings", async ({ request }) => {
				writes.push(await request.json());
				stored.privateConversations = false;
				return HttpResponse.json(stored);
			}),
		);
		renderSettingsRoute(true);

		const user = userEvent.setup();
		const control = await screen.findByRole(
			"switch",
			{ name: "Private conversations" },
			ROUTE_RENDER_WAIT,
		);
		expect(screen.getAllByText("Off for the organization")).toHaveLength(2);
		await user.click(control);

		await waitFor(() => expect(control.getAttribute("aria-checked")).toBe("false"));
		expect(
			screen.getByRole("switch", { name: "Shared conversations" }).getAttribute("aria-checked"),
		).toBe("true");
		expect(writes).toStrictEqual([{ privateConversations: false }]);
	});

	it("saves either value of the board reviews setting and waits for the server", async () => {
		const saving = deferred();
		const writes: unknown[] = [];
		let enabled = false;
		const workspace = () => ({ ...workspaceListItem("acme"), boardReviewsEnabled: enabled });
		server.use(
			http.get("*/workspaces/acme", () => HttpResponse.json(workspace())),
			http.patch("*/workspaces/acme/features", async ({ request }) => {
				writes.push(await request.json());
				await saving.promise;
				enabled = !enabled;
				return HttpResponse.json(workspace());
			}),
		);
		renderSettingsRoute(true);

		const user = userEvent.setup();
		const control = await screen.findByRole(
			"switch",
			{ name: "Enable board reviews" },
			ROUTE_RENDER_WAIT,
		);
		expect(control.getAttribute("aria-checked")).toBe("false");

		await user.click(control);
		await waitFor(() => expect(writes).toStrictEqual([{ boardReviewsEnabled: true }]));
		expect(control.getAttribute("aria-busy")).toBe("true");
		expect(control.getAttribute("aria-checked")).toBe("false");
		await user.click(control);
		expect(writes).toHaveLength(1);
		saving.resolve();
		await waitFor(() => expect(control.getAttribute("aria-checked")).toBe("true"));

		await user.click(control);
		await waitFor(() => expect(control.getAttribute("aria-checked")).toBe("false"));
		expect(writes).toStrictEqual([{ boardReviewsEnabled: true }, { boardReviewsEnabled: false }]);
	});

	it("keeps the saved board reviews setting when the server refuses a change", async () => {
		const saveError = vi.spyOn(toast, "error");
		onTestFinished(() => saveError.mockRestore());
		server.use(
			http.get("*/workspaces/acme", () =>
				HttpResponse.json({ ...workspaceListItem("acme"), boardReviewsEnabled: false }),
			),
			http.patch("*/workspaces/acme/features", () =>
				HttpResponse.json({ status: 403, title: "Forbidden" }, { status: 403 }),
			),
		);
		renderSettingsRoute(true);

		const control = await screen.findByRole(
			"switch",
			{ name: "Enable board reviews" },
			ROUTE_RENDER_WAIT,
		);
		await userEvent.setup().click(control);

		await waitFor(() =>
			expect(saveError).toHaveBeenCalledWith(
				"We could not save the board reviews setting.",
				expect.anything(),
			),
		);
		expect(control.getAttribute("aria-checked")).toBe("false");
	});

	it("says practice reviews are off when the workspace has not turned them on", async () => {
		renderSettingsRoute(false);

		await screen.findByText("Off", undefined, ROUTE_RENDER_WAIT);
	});
});

/** The admin reads the setup summary is composed of, for a fresh GitHub workspace. */
function serveSetupReads(workspaceSlug: string) {
	const reads: string[] = [];
	const record = (request: Request) => {
		reads.push(apiPathOf(request.url));
	};
	server.use(
		http.get(`*/workspaces/${workspaceSlug}/connections`, ({ request }) => {
			record(request);
			return HttpResponse.json([]);
		}),
		http.get(`*/workspaces/${workspaceSlug}/connections/catalog`, ({ request }) => {
			record(request);
			return HttpResponse.json([]);
		}),
		http.get(`*/workspaces/${workspaceSlug}/practices`, ({ request }) => {
			record(request);
			return HttpResponse.json([]);
		}),
		http.get(`*/workspaces/${workspaceSlug}/model-assignments`, ({ request }) => {
			record(request);
			return HttpResponse.json({ status: 503, title: "Unavailable" }, { status: 503 });
		}),
		http.get(`*/workspaces/${workspaceSlug}/onboarding/settings`, ({ request }) => {
			record(request);
			return HttpResponse.json({
				enabled: false,
				requiredConnectionIds: [],
				revision: 1,
			});
		}),
		http.get(`*/workspaces/${workspaceSlug}/practices/feedback-modes`, ({ request }) => {
			record(request);
			return HttpResponse.json({
				off: 0,
				onRequest: 0,
				automatic: 0,
				automaticWorkCopyOff: 0,
				defaultMode: "AUTOMATIC",
				defaultModeChosen: false,
				defaultWorkCopyEnabled: false,
			});
		}),
		http.get(`*/workspaces/${workspaceSlug}/practices/reviews`, ({ request }) => {
			record(request);
			const url = new URL(request.url);
			// Only a finished review of work counts as the first review.
			expect(url.searchParams.get("kind")).toBe("ITEM");
			expect(url.searchParams.getAll("status")).toStrictEqual(["COMPLETE", "PARTIAL"]);
			return HttpResponse.json({ content: [], totalElements: 0, totalPages: 0 });
		}),
	);
	return reads;
}

/** A link of the Capabilities section. The setup summary names some of the same pages. */
function capabilityLink(name: RegExp) {
	return within(screen.getByRole("region", { name: "Capabilities" })).getByRole("link", { name });
}

/** The row of the setup summary whose title this is. A row starts with its title. */
function setupRow(title: string) {
	const summary = screen.getByRole("list", { name: "Setup summary" });
	const row = within(summary)
		.getAllByRole("listitem")
		.find((candidate) => candidate.textContent.startsWith(title));
	if (row === undefined) {
		throw new Error(`No setup row for ${title}`);
	}
	return row;
}

/** The workspace read that supplies the review switches. */
function serveAcmeWorkspace() {
	server.use(
		http.get("*/workspaces/acme", () =>
			HttpResponse.json({
				...workspaceListItem("acme"),
				hasRoster: true,
				hasScmIdentity: true,
				ownActivitySources: [],
				practicesEnabled: false,
				practiceReviewEventEnabled: true,
				practiceReviewRequestEnabled: true,
			}),
		),
	);
}

/** Acme, suspended, for its owner. Its resume makes the next list read say it is active. */
function serveSuspended() {
	const list = { status: "SUSPENDED" as WorkspaceListItem["status"] };
	const resumed: unknown[] = [];
	server.use(
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("OWNER")),
		),
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme", { displayName: "Acme", status: list.status })]),
		),
		http.get("*/workspaces/:workspaceSlug/connections", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () => HttpResponse.json([])),
		http.patch("*/workspaces/acme/status", async ({ request }) => {
			resumed.push(await request.json());
			list.status = "ACTIVE";
			return HttpResponse.json(workspaceListItem("acme", { status: "ACTIVE" }));
		}),
	);
	return resumed;
}

describe("a suspended workspace", () => {
	it("sends its admin from any page to its settings, which offer only resume and deletion", async () => {
		serveSuspended();
		const { router } = renderRouteAtWithRouter("/w/acme/practices?view=yours");
		await screen.findByText("Acme is suspended", { exact: false }, ROUTE_RENDER_WAIT);
		expect(router.state.location.pathname).toBe("/w/acme/admin/settings");
		screen.getByRole("button", { name: "Delete workspace" });
		// Every other tab of Settings would lead back here.
		expect(screen.queryByRole("navigation", { name: "Settings" })).toBeNull();
		expect(screen.queryByRole("heading", { name: "Capabilities" })).toBeNull();
	});

	it("tells the owner of a closed workspace that a new installation does not reopen it, and offers no resume", async () => {
		serveSuspended();
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([
					workspaceListItem("acme", {
						displayName: "Acme",
						status: "SUSPENDED",
						closingAt: new Date("2026-12-01T00:00:00Z"),
					}),
				]),
			),
		);
		renderRouteAt("/w/acme/admin/settings");
		await screen.findByText("Acme is closed", { exact: false }, ROUTE_RENDER_WAIT);
		screen.getByText(/Installing the app again does not reopen it\./u);
		screen.getByRole("button", { name: "Delete workspace" });
		expect(screen.queryByRole("button", { name: "Resume workspace" })).toBeNull();
	});

	it("offers its owner nothing while Hephaestus deletes it", async () => {
		serveSuspended();
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([
					workspaceListItem("acme", {
						displayName: "Acme",
						status: "SUSPENDED",
						deletionRequestedAt: new Date("2026-12-01T00:00:00Z"),
					}),
				]),
			),
		);
		renderRouteAt("/w/acme/admin/settings");
		await screen.findByText("Hephaestus is deleting Acme", {}, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: "Resume workspace" })).toBeNull();
		expect(screen.queryByRole("button", { name: "Delete workspace" })).toBeNull();
	});

	it("lets the owner of a closed workspace set its erasure date and keep it after all", async () => {
		serveSuspended();
		let eraseAfter: Date | undefined;
		const changes: string[] = [];
		const closed = () =>
			workspaceListItem("acme", {
				displayName: "Acme",
				status: "SUSPENDED",
				closingAt: new Date("2026-12-01T00:00:00Z"),
				eraseAfter,
			});
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([closed()])),
			http.put("*/workspaces/acme/status/erasure", () => {
				changes.push("set");
				eraseAfter = new Date("2027-01-20T10:00:00Z");
				return HttpResponse.json(closed());
			}),
			http.delete("*/workspaces/acme/status/erasure", () => {
				changes.push("cancel");
				eraseAfter = undefined;
				return HttpResponse.json(closed());
			}),
		);
		renderRouteAt("/w/acme/admin/settings");

		await userEvent.click(
			await screen.findByRole("button", { name: "Erase in 30 days" }, ROUTE_RENDER_WAIT),
		);
		await userEvent.click(
			within(await screen.findByRole("alertdialog")).getByRole("button", {
				name: "Erase in 30 days",
			}),
		);
		await screen.findByText(
			/erases this workspace on or soon after 20 January 2027/iu,
			{},
			ROUTE_RENDER_WAIT,
		);

		await userEvent.click(screen.getByRole("button", { name: "Keep workspace" }));
		await screen.findByRole("button", { name: "Erase in 30 days" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByText(/erases this workspace on/iu)).toBeNull();
		expect(changes).toStrictEqual(["set", "cancel"]);
	});

	it("asks for a recent sign-in when the server refuses the erasure date without one", async () => {
		serveSuspended();
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([
					workspaceListItem("acme", {
						displayName: "Acme",
						status: "SUSPENDED",
						closingAt: new Date("2026-12-01T00:00:00Z"),
					}),
				]),
			),
			http.put("*/workspaces/acme/status/erasure", async ({ request }) => signInAgain(request)),
		);
		renderRouteAt("/w/acme/admin/settings");
		await userEvent.click(
			await screen.findByRole("button", { name: "Erase in 30 days" }, ROUTE_RENDER_WAIT),
		);
		await userEvent.click(
			within(await screen.findByRole("alertdialog")).getByRole("button", {
				name: "Erase in 30 days",
			}),
		);
		await dismissConfirmAccess();
	});

	it("asks for a recent sign-in when the server refuses to delete it without one", async () => {
		serveSuspended();
		server.use(
			http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("OWNER"))),
			http.delete("*/workspaces/acme", async ({ request }) => signInAgain(request)),
		);
		renderRouteAt("/w/acme/admin/settings");
		await userEvent.click(
			await screen.findByRole("button", { name: "Delete workspace" }, ROUTE_RENDER_WAIT),
		);
		const dialog = within(await screen.findByRole("alertdialog"));
		await userEvent.type(dialog.getByLabelText(/to confirm/iu), "acme");
		await userEvent.click(dialog.getByRole("button", { name: "Delete workspace" }));
		await dismissConfirmAccess();
	});

	it("shows the settings again once the admin resumes it", async () => {
		const resumed = serveSuspended();
		renderRouteAt("/w/acme/admin/settings");
		await userEvent.click(
			await screen.findByRole("button", { name: "Resume workspace" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByRole("heading", { name: "Capabilities" }, ROUTE_RENDER_WAIT);
		expect(resumed).toStrictEqual([{ status: "ACTIVE" }]);
		expect(screen.queryByText("Acme is suspended", { exact: false })).toBeNull();
	});

	it("leaves a suspended workspace that the list still names once the reader no longer administers it", async () => {
		server.use(
			http.get("*/user", () => HttpResponse.json({ ...currentUser, appRole: "USER" })),
			http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("MEMBER"))),
			// The first list is older than the role; the server no longer lists the workspace.
			http.get(
				"*/workspaces",
				() =>
					HttpResponse.json([
						workspaceListItem("acme", { displayName: "Acme", status: "SUSPENDED" }),
					]),
				{ once: true },
			),
			http.get("*/workspaces", () => HttpResponse.json([])),
		);
		const { router } = renderRouteAtWithRouter("/w/acme/admin/settings");
		await waitFor(() => {
			expect(router.state.location.pathname).toBe("/");
		}, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("Acme is suspended", { exact: false })).toBeNull();
	});

	it("says why a resume failed and keeps the workspace suspended", async () => {
		serveSuspended();
		server.use(
			http.patch("*/workspaces/acme/status", () =>
				HttpResponse.json(
					{ status: 409, title: "Conflict", detail: "This workspace is being deleted." },
					{ status: 409 },
				),
			),
		);
		renderRouteAt("/w/acme/admin/settings");
		await userEvent.click(
			await screen.findByRole("button", { name: "Resume workspace" }, ROUTE_RENDER_WAIT),
		);
		const alert = await within(
			await screen.findByRole("main", undefined, ROUTE_RENDER_WAIT),
		).findByRole("alert", undefined, ROUTE_RENDER_WAIT);
		within(alert).getByText("This workspace is being deleted.");
		screen.getByText("Acme is suspended", { exact: false });
	});
});

describe("the setup summary", () => {
	it("states each fact from the admin reads, and a fact that could not be read as Unknown", async () => {
		serveSetupReads("acme");
		serveAcmeWorkspace();
		serveRead("*/workspaces/acme/setup", { status: 200, body: { open: true, sources: [] } });
		renderSettingsRoute(false);

		await screen.findByRole("list", { name: "Setup summary" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(setupRow("Review model").textContent).toContain("Unknown"));
		expect(setupRow("Tools").textContent).toContain("Connect a tool");
		expect(setupRow("Practice reviews").textContent).toContain("Off");
		expect(setupRow("Practices").textContent).toContain("None yet");
		expect(setupRow("First review").textContent).toContain("None yet");
		expect(screen.getByRole("link", { name: "Review recent work" }).getAttribute("href")).toBe(
			"/w/acme/admin/practices/review?section=past-work",
		);
	});

	it("says Unknown for a fact whose refresh failed, and the fact again once it reads", async () => {
		serveSetupReads("acme");
		serveAcmeWorkspace();
		const assignments = serveRead("*/workspaces/acme/model-assignments", {
			status: 200,
			body: [
				{
					purpose: "PRACTICE_REVIEW",
					dataHandlingTier: "IN_HOUSE",
					enabled: true,
					ready: true,
					servedTiers: ["IN_HOUSE", "CLOUD", "UNDECLARED"],
				},
			],
		});
		const queryClient = renderSettingsRoute(false);

		await screen.findByRole("list", { name: "Setup summary" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(setupRow("Review model").textContent).toContain("Done"));

		// The cache still holds the ready model; the failed read must not keep claiming it.
		assignments.answer = { status: 503 };
		await reread(queryClient, modelBindings(ACME.path.workspaceSlug).queryKey);
		await waitFor(() => expect(setupRow("Review model").textContent).toContain("Unknown"));
		expect(setupRow("Review model").textContent).not.toContain("Ready for every AI choice");

		assignments.answer = { status: 200, body: [] };
		await reread(queryClient, modelBindings(ACME.path.workspaceSlug).queryKey);
		await waitFor(() =>
			expect(setupRow("Review model").textContent).toContain(
				"Choose a review model so Hephaestus can answer questions in shared threads. Until then, only practices that need no model can run.",
			),
		);
	});

	it("follows the first sync from waiting to running to finished without navigation", async () => {
		vi.useFakeTimers({
			shouldAdvanceTime: true,
			toFake: ["setTimeout", "clearTimeout", "setInterval", "clearInterval"],
		});
		try {
			serveSetupReads("acme");
			serveAcmeWorkspace();
			const reference = exampleWireReference({
				provider: "GITHUB",
				kind: "tool",
				id: "3",
				title: "GitHub",
				sourceKey: "github/3",
			});
			const source = {
				reference,
				active: true,
				failed: false,
				selected: true,
				usable: true,
				ready: false,
			};
			const setup = serveRead("*/workspaces/acme/setup", {
				status: 200,
				body: { open: true, sources: [source] },
			});
			const connection = (progress: Wire<ConnectionProgress>) => ({
				status: 200 as const,
				body: [{ id: 3, kind: "GITHUB", state: "ACTIVE", reference, progress }],
			});
			const included = { total: 4, pending: 4, errored: 0, stale: 0 };
			const job = { id: 1, type: "RECONCILIATION" } as const;
			const connections = serveRead<JsonBodyType>(
				"*/workspaces/acme/connections",
				connection({ included, activeJob: { ...job, status: "PENDING" } }),
			);
			renderSettingsRoute(false, [
				{
					kind: "GITHUB",
					displayName: "GitHub",
					reference,
					scope: { one: "repository", many: "repositories" },
					nextAction: "SYNC",
					managedAtProvider: false,
					credentialsStored: true,
					connectionId: 3,
					connectionState: "ACTIVE",
				},
			]);

			await screen.findByRole("list", { name: "Setup summary" }, ROUTE_RENDER_WAIT);
			await waitFor(() =>
				expect(setupRow("GitHub repositories").textContent).toContain("Waiting for the first sync"),
			);

			connections.answer = connection({
				included,
				activeJob: { ...job, status: "RUNNING", itemsProcessed: 2, itemsTotal: 5 },
			});
			await act(async () => {
				await vi.advanceTimersByTimeAsync(SETUP_SYNC_POLL_MS);
			});
			await waitFor(() =>
				expect(setupRow("GitHub repositories").textContent).toContain("Syncing · 40%"),
			);

			setup.answer = { status: 200, body: { open: true, sources: [{ ...source, ready: true }] } };
			connections.answer = connection({
				included: { ...included, pending: 0 },
				lastSuccessfulSyncAt: "2026-10-01T01:00:00Z",
			});
			await act(async () => {
				await vi.advanceTimersByTimeAsync(SETUP_SYNC_POLL_MS);
			});
			await waitFor(() =>
				expect(setupRow("GitHub repositories").textContent).toContain("4 repositories synced."),
			);

			// Settled: the summary stops asking.
			const reads = connections.count;
			await act(async () => {
				await vi.advanceTimersByTimeAsync(SETUP_SYNC_POLL_MS * 3);
			});
			expect(connections.count).toBe(reads);
		} finally {
			vi.useRealTimers();
		}
	});

	it("reads the administered workspace's facts for an instance admin who is not a member", async () => {
		serveTarget();
		const reads = serveSetupReads("tutors");
		renderRouteAtWithRouter("/w/tutors/admin/settings");

		await screen.findByRole("list", { name: "Setup summary" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(reads).toContain("/workspaces/tutors/practices/reviews"));
		expect(
			within(setupRow("Practices"))
				.getByRole("link", { name: "Practice setup" })
				.getAttribute("href"),
		).toBe("/w/tutors/admin/practices");
	});
});

describe("hidden people", () => {
	it("waits for hidden people without saying there are none, and reads them again on retry", async () => {
		const user = userEvent.setup();
		const first = deferred<Response>();
		const retry = deferred<Response>();
		let reads = 0;
		server.use(
			http.get("*/workspaces/acme/people", async () => {
				reads += 1;
				return first.promise;
			}),
		);
		renderSettingsRoute(false);
		const page = await screen.findByRole("region", { name: "Hidden people" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(reads).toBe(1));
		expect(page.querySelector("[data-slot='skeleton']")).not.toBeNull();
		expect(within(page).queryByRole("button", { name: /^Show again/u })).toBeNull();
		expect(within(page).queryByText("No hidden nonmembers.")).toBeNull();

		first.resolve(HttpResponse.json({ status: 500 }, { status: 500 }));
		await within(page).findByText("We could not load hidden people");
		server.use(
			http.get("*/workspaces/acme/people", async () => {
				reads += 1;
				return retry.promise;
			}),
		);
		const button = within(page).getByRole("button", { name: "Retry" });
		try {
			await user.click(button);
			await waitFor(() => expect(reads).toBe(2));
			await expect(within(page).findByRole("button", { name: "Retrying…" })).resolves.toBe(button);
			expect(button.getAttribute("aria-disabled")).toBe("true");
			expect(document.activeElement).toBe(button);
		} finally {
			retry.resolve(HttpResponse.json(peoplePage([HIDDEN_ADA])));
		}
		await within(page).findByRole("button", { name: /^Show again/u });
		expect(within(page).queryByText("We could not load hidden people")).toBeNull();
		expect(reads).toBe(2);
	});

	it("shows a person an admin hid without a membership again, which no other screen can", async () => {
		const user = userEvent.setup();
		const shown: unknown[] = [];
		const asked: string[] = [];
		server.use(
			http.get("*/workspaces/acme/people", ({ request }) => {
				asked.push(new URL(request.url).search);
				return HttpResponse.json(peoplePage([HIDDEN_ADA]));
			}),
			http.patch("*/workspaces/acme/people/github.account.11", async ({ request }) => {
				shown.push(await request.json());
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderSettingsRoute(false);

		await user.click(
			await screen.findByRole("button", { name: /^Show again/u }, ROUTE_RENDER_WAIT),
		);

		await waitFor(() => expect(shown).toStrictEqual([{ hidden: false }]));
		// Without a membership only: a hidden member is shown again under Members.
		expect(asked[0]).toBe("?hidden=true&member=false&size=50");
	});

	it("says that a person is shown again when another admin was first", async () => {
		const user = userEvent.setup();
		let content = [HIDDEN_ADA];
		server.use(
			http.get("*/workspaces/acme/people", () => HttpResponse.json(peoplePage(content))),
			http.patch("*/workspaces/acme/people/github.account.11", () => {
				content = [];
				return HttpResponse.json({ status: 404 }, { status: 404 });
			}),
		);
		renderSettingsRoute(false);

		await user.click(
			await screen.findByRole("button", { name: /^Show again/u }, ROUTE_RENDER_WAIT),
		);

		await screen.findByText("Shown in activity again");
		await screen.findByText("No hidden nonmembers.");
	});

	it("hides refused hidden people, keeps them hidden through an outage, and shows only a fresh read", async () => {
		const contributors = serveRead("*/workspaces/acme/people", {
			status: 200,
			body: peoplePage([HIDDEN_ADA]),
		});
		const shown = recordShowAgain();
		const user = userEvent.setup();
		const queryClient = renderSettingsRoute(false);
		const page = within(
			await screen.findByRole("region", { name: "Hidden people" }, ROUTE_RENDER_WAIT),
		);
		await page.findByText("Ada Lovelace");

		contributors.answer = { status: 403 };
		await reread(queryClient, hiddenPeopleKey);
		expect(contributors.count).toBe(2);
		await page.findByText("You do not have access to hidden people");
		expect(page.queryByText("Ada Lovelace")).toBeNull();
		expect(page.queryByRole("button", { name: /^Show again/u })).toBeNull();
		expect(page.queryByRole("button", { name: "Retry" })).toBeNull();

		contributors.answer = { status: 503 };
		await reread(queryClient, hiddenPeopleKey);
		expect(contributors.count).toBe(3);
		await page.findByText("We could not load hidden people");
		expect(page.queryByText("Ada Lovelace")).toBeNull();
		expect(page.queryByText("Hidden people may be out of date")).toBeNull();

		contributors.answer = { status: 200, body: peoplePage([HIDDEN_GRACE]) };
		await user.click(page.getByRole("button", { name: "Retry" }));
		await page.findByText("Grace Hopper");
		expect(contributors.count).toBe(4);
		expect(page.queryByText("Ada Lovelace")).toBeNull();
		expect(shown).toStrictEqual([]);
	});

	it("keeps hidden people through an outage with a notice, and reads them again", async () => {
		const contributors = serveRead("*/workspaces/acme/people", {
			status: 200,
			body: peoplePage([HIDDEN_ADA]),
		});
		const user = userEvent.setup();
		const queryClient = renderSettingsRoute(false);
		const page = within(
			await screen.findByRole("region", { name: "Hidden people" }, ROUTE_RENDER_WAIT),
		);
		await page.findByText("Ada Lovelace");

		contributors.answer = { status: 503 };
		await reread(queryClient, hiddenPeopleKey);
		expect(contributors.count).toBe(2);
		await page.findByText("Hidden people may be out of date");
		page.getByText("Ada Lovelace");
		page.getByRole("button", { name: /^Show again/u });

		const fresh = deferred();
		contributors.answer = { status: 200, body: peoplePage([HIDDEN_ADA, HIDDEN_GRACE]) };
		contributors.hold = fresh.promise;
		try {
			await user.click(page.getByRole("button", { name: "Retry" }));
			const retrying = await page.findByRole("button", { name: "Retrying…" });
			expect(retrying.getAttribute("aria-disabled")).toBe("true");
		} finally {
			fresh.resolve();
		}
		await page.findByText("Grace Hopper");
		expect(contributors.count).toBe(3);
		expect(page.queryByText("Hidden people may be out of date")).toBeNull();
	});
});

const hiddenPerson = (id: string, title: string) => ({
	key: `github.account.${id}`,
	name: title,
	accounts: [
		{
			key: `github.account.${id}`,
			automated: false,
			reference: exampleWireReference({ provider: "GITHUB", kind: "person", id, title }),
		},
	],
});
const HIDDEN_GRACE = hiddenPerson("12", "Grace Hopper");
const HIDDEN_ADA = hiddenPerson("11", "Ada Lovelace");
const peoplePage = (content: ReturnType<typeof hiddenPerson>[]) => ({ content });

/**
 * Two workspaces, acme and beta, that an admin moves between with the switcher. Each case adds the
 * reads and writes it holds.
 */
function renderTwoWorkspaces() {
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme"), workspaceListItem("beta", { id: 2 })]),
		),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("ADMIN")),
		),
		http.get("*/workspaces/:workspaceSlug/connections", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () => HttpResponse.json([])),
	);
	return renderRouteAtWithRouter("/w/acme/admin/settings");
}

describe("workspace settings lifetime", () => {
	it.each([
		{
			outcome: "succeeds",
			reply: () => new HttpResponse(null, { status: 204 }),
			notification: "Shown in activity again",
			acmeHiddenAfter: [],
		},
		{
			outcome: "fails",
			reply: () => HttpResponse.json({ status: 500 }, { status: 500 }),
			notification: "We could not show this person again. Try again.",
			acmeHiddenAfter: [HIDDEN_ADA],
		},
	])(
		"keeps Show again with the workspace it was asked for when it $outcome",
		async ({ reply, notification, acmeHiddenAfter }) => {
			const user = userEvent.setup();
			const response = deferred<Response>();
			const shown: string[] = [];
			let acmeHidden = [HIDDEN_ADA];
			server.use(
				http.get("*/workspaces/acme/people", () => HttpResponse.json(peoplePage(acmeHidden))),
				http.get("*/workspaces/beta/people", () => HttpResponse.json(peoplePage([HIDDEN_ADA]))),
				http.patch("*/workspaces/:workspaceSlug/people/github.account.11", async ({ request }) => {
					shown.push(apiPathOf(request.url));
					return response.promise;
				}),
			);
			const { router } = renderTwoWorkspaces();
			try {
				await user.click(
					await screen.findByRole("button", { name: /^Show again/u }, ROUTE_RENDER_WAIT),
				);
				await waitFor(() =>
					expect(shown).toStrictEqual(["/workspaces/acme/people/github.account.11"]),
				);
				// Focusable while it waits, so the press is refused through aria-disabled.
				await waitFor(() =>
					expect(
						screen.getByRole("button", { name: /^Show again/u }).getAttribute("aria-disabled"),
					).toBe("true"),
				);

				await switchWorkspace(user, "acme", "beta");
				await waitFor(() => expect(router.state.location.pathname).toBe("/w/beta/admin/settings"));
				const betaShowAgain = await screen.findByRole(
					"button",
					{ name: /^Show again/u },
					ROUTE_RENDER_WAIT,
				);
				expect(betaShowAgain.getAttribute("aria-disabled")).not.toBe("true");

				acmeHidden = acmeHiddenAfter;
				await act(async () => {
					response.resolve(reply());
				});
				await screen.findByText(notification);
				screen.getByText("In workspace acme.");
				expect(screen.queryByText(/In workspace beta/u)).toBeNull();
				expect(
					screen.getByRole("button", { name: /^Show again/u }).getAttribute("aria-disabled"),
				).not.toBe("true");

				await switchWorkspace(user, "beta", "acme");
				await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/admin/settings"));
				await waitFor(() =>
					expect(screen.queryAllByRole("button", { name: /^Show again/u })).toHaveLength(
						acmeHiddenAfter.length,
					),
				);
				for (const button of screen.queryAllByRole("button", { name: /^Show again/u })) {
					expect(button.getAttribute("aria-disabled")).not.toBe("true");
				}
				expect(shown).toStrictEqual(["/workspaces/acme/people/github.account.11"]);
			} finally {
				response.resolve(reply());
			}
		},
	);
});

function serveTarget(status: WorkspaceListItem["status"] = "ACTIVE") {
	const target: Workspace = {
		...workspaceListItem("tutors", { displayName: "Tutors", practicesEnabled: true, status }),
		hasRoster: true,
		hasScmIdentity: true,
		ownActivitySources: [],
		practiceReviewEventEnabled: false,
		practiceReviewRequestEnabled: false,
		boardReviewsEnabled: false,
		updatedAt: new Date("2026-01-01T00:00:00Z"),
	};
	server.use(
		http.get("*/user", () => HttpResponse.json(currentUser)),
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/tutors", () => HttpResponse.json(target)),
		http.get("*/workspaces/tutors/members/me", () =>
			HttpResponse.json({ status: 403 }, { status: 403 }),
		),
		http.get("*/workspaces/tutors/connections/catalog", () => HttpResponse.json([])),
	);
	return target;
}

describe("instance administrator workspace settings", () => {
	it("keeps the emergency address on links and ends only the current grant", async () => {
		const user = userEvent.setup();
		const target = serveTarget();
		serveSetupReads("~52");
		const stops: string[] = [];
		server.use(
			http.get("*/workspaces/~52", () =>
				HttpResponse.json({
					...target,
					id: 52,
					workspaceSlug: "~52",
					emergencyAccess: {
						grantId: 14,
						organizationId: 7,
						organizationName: "North College",
						expiresAt: addHours(new Date(), 1).toISOString(),
					},
				}),
			),
			http.get("*/workspaces/~52/connections/catalog", () => HttpResponse.json([])),
			http.delete("*/admin/organizations/7/emergency-access/52/14", ({ request }) => {
				stops.push(request.url);
				return HttpResponse.json({ status: 503, detail: "Please try again." }, { status: 503 });
			}),
		);
		renderRouteAtWithRouter("/w/~52/admin/settings");
		const bar = await screen.findByRole("region", { name: "Emergency access" }, ROUTE_RENDER_WAIT);
		within(bar).getByText("North College · Tutors");
		await screen.findByRole("heading", { name: "Capabilities" });
		expect(capabilityLink(/Review settings/u).getAttribute("href")).toBe(
			"/w/~52/admin/practices/review",
		);
		await user.click(within(bar).getByRole("button", { name: "End emergency access" }));
		await within(bar).findByRole("alert");
		expect(stops).toHaveLength(1);
	});

	it("keeps Retry focused while the administration workspace loads again", async () => {
		const target = serveTarget();
		const { queryClient } = renderRouteAtWithRouter("/w/tutors/admin/settings");
		await screen.findByRole("heading", { name: "Capabilities" }, ROUTE_RENDER_WAIT);

		const read = serveRead("*/workspaces/tutors", { status: 503 });
		await act(async () => {
			await queryClient.resetQueries({
				queryKey: workspaceDetailsOptions("tutors").queryKey,
			});
		});
		const main = screen.getByRole("main");
		const retry = await within(main).findByRole("button", { name: "Retry" });
		const release = deferred();
		read.hold = release.promise;
		read.answer = { status: 200, body: target };
		try {
			await expectPendingRetry(retry, () => read.count);
			expect(screen.getAllByRole("button", { name: "Retrying…" })).toHaveLength(2);
		} finally {
			release.resolve();
		}
		await screen.findByRole("heading", { name: "Capabilities" });
	});

	it("renders verified nonmember settings and observes native workspace cache updates without a membership", async () => {
		const target = serveTarget();
		const { queryClient } = renderRouteAtWithRouter("/w/tutors/admin/settings");
		await screen.findByRole("heading", { name: "Capabilities" }, ROUTE_RENDER_WAIT);
		expect(capabilityLink(/Review settings/u).getAttribute("href")).toBe(
			"/w/tutors/admin/practices/review",
		);
		expect(screen.queryByRole("button", { name: "Delete workspace" })).toBeNull();
		await act(async () => {
			queryClient.setQueryData(workspaceDetailsOptions("tutors").queryKey, {
				...target,
				displayName: "Tutors updated",
				practicesEnabled: false,
			});
		});
		await screen.findByText("Tutors updated administration");
		within(screen.getByRole("region", { name: "Capabilities" })).getByText("Off");
		expect(queryClient.getQueryData(workspaceListOptions().queryKey)).toStrictEqual([
			workspaceListItem("acme"),
		]);
	});

	it("opens a nonmember workspace's administration from Workspaces on its settings", async () => {
		serveTarget();
		server.use(
			http.get("*/admin/workspaces", () =>
				HttpResponse.json([
					{
						id: 2,
						workspaceSlug: "tutors",
						displayName: "Tutors",
						status: "ACTIVE",
						accountLogin: "tutors",
						providerType: "GITHUB",
						memberCount: 3,
						createdAt: "2026-01-15T00:00:00Z",
					},
				]),
			),
		);
		const { router } = renderRouteAtWithRouter("/admin/workspaces");
		await userEvent.click(
			await screen.findByRole("link", { name: "Open administration of Tutors" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByRole("heading", { name: "Capabilities" }, ROUTE_RENDER_WAIT);
		expect(router.state.location.pathname).toBe("/w/tutors/admin/settings");
	});

	it("opens a suspended workspace's administration on its resume, from any address in it", async () => {
		const target = serveTarget("SUSPENDED");
		const resumed: unknown[] = [];
		server.use(
			http.patch("*/workspaces/tutors/status", async ({ request }) => {
				resumed.push(await request.json());
				const active = { ...target, status: "ACTIVE" };
				server.use(http.get("*/workspaces/tutors", () => HttpResponse.json(active)));
				return HttpResponse.json(active);
			}),
		);
		const { router } = renderRouteAtWithRouter("/w/tutors/admin/members");
		await screen.findByText("Tutors is suspended", { exact: false }, ROUTE_RENDER_WAIT);
		expect(router.state.location.pathname).toBe("/w/tutors/admin/settings");
		await userEvent.click(screen.getByRole("button", { name: "Resume workspace" }));
		await screen.findByRole("heading", { name: "Capabilities" }, ROUTE_RENDER_WAIT);
		expect(resumed).toStrictEqual([{ status: "ACTIVE" }]);
	});

	it("offers nothing for a workspace that Hephaestus is deleting", async () => {
		const target = serveTarget("SUSPENDED");
		const deleting = { ...target, deletionRequestedAt: new Date("2026-12-01T00:00:00Z") };
		server.use(http.get("*/workspaces/tutors", () => HttpResponse.json(deleting)));
		renderRouteAt("/w/tutors/admin/settings");
		await screen.findByText("Hephaestus is deleting Tutors", {}, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: "Resume workspace" })).toBeNull();
	});

	it("keeps a refused administration target separate from a failed member-list refresh", async () => {
		serveTarget();
		const { queryClient } = renderRouteAtWithRouter("/w/tutors/admin/settings");
		await screen.findByRole("heading", { name: "Capabilities" }, ROUTE_RENDER_WAIT);
		const otherRequests: string[] = [];
		server.use(
			http.get("*/workspaces", () => HttpResponse.json({ status: 503 }, { status: 503 })),
			http.get("*/workspaces/tutors", () => HttpResponse.json({ status: 403 }, { status: 403 })),
			http.all("*/workspaces/acme/*", ({ request }) => {
				otherRequests.push(apiPathOf(request.url));
				return HttpResponse.json({ status: 503 }, { status: 503 });
			}),
		);
		await act(async () => {
			await Promise.all([
				queryClient.invalidateQueries({ queryKey: workspaceListOptions().queryKey }),
				queryClient.invalidateQueries({
					queryKey: workspaceDetailsOptions("tutors").queryKey,
				}),
			]);
		});
		await screen.findByText("You do not have access to workspace settings");
		screen.getByRole("link", { name: /: back to instance workspaces$/u });
		expect(screen.queryByRole("heading", { name: "Capabilities" })).toBeNull();
		expect(screen.queryByRole("link", { name: /Review settings/u })).toBeNull();
		expect(screen.queryByRole("link", { name: "Mentoring" })).toBeNull();
		expect(otherRequests).toStrictEqual([]);
		expect(queryClient.getQueryData(workspaceListOptions().queryKey)).toStrictEqual([
			workspaceListItem("acme"),
		]);
	});
});

it("reads again only the failed membership when Retry is pressed", async () => {
	server.use(
		http.get("*/user", () =>
			HttpResponse.json({ ...currentUser, appRole: "APP_USER", roles: ["ROLE_USER"] }),
		),
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
	);
	const membership = serveRead("*/workspaces/acme/members/me", {
		status: 200,
		body: ownMembership("ADMIN"),
	});
	const client = renderRouteAt("/w/acme/admin/settings", testQueryClient({ retryOnMount: false }));
	await screen.findByRole("heading", { name: "Capabilities" }, ROUTE_RENDER_WAIT);

	// The route guard passed; the page's own membership read now fails, so the page offers Retry.
	membership.answer = { status: 503 };
	await act(async () => {
		await client.resetQueries({ queryKey: ownMembershipOptions("acme").queryKey });
	});
	const retry = await within(screen.getByRole("main")).findByRole("button", { name: "Retry" });

	const requested: string[] = [];
	const record = ({ request }: { request: Request }) => {
		requested.push(new URL(request.url).pathname);
	};
	server.events.on("request:start", record);
	onTestFinished(() => {
		server.events.removeListener("request:start", record);
	});
	const release = deferred();
	membership.hold = release.promise;
	membership.answer = { status: 200, body: ownMembership("ADMIN") };
	try {
		await expectPendingRetry(retry, () => membership.count);
	} finally {
		release.resolve();
	}
	// A healthy workspace list that failed now would take the error over and re-enable Retry.
	expect(requested).not.toContain("/api/workspaces");
	await screen.findByRole("heading", { name: "Capabilities" });
});

it("keeps Retry focused while the member workspace list loads again", async () => {
	server.use(
		http.get("*/user", () =>
			HttpResponse.json({ ...currentUser, appRole: "APP_USER", roles: ["ROLE_USER"] }),
		),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("ADMIN"))),
	);
	const read = serveRead("*/workspaces", { status: 503 });
	const client = renderRouteAt("/w/acme/admin/settings", testQueryClient({ retryOnMount: false }));
	const listKey = workspaceListOptions().queryKey;
	await waitFor(() => {
		expect(read.count).toBe(2);
		expect(client.getQueryState(listKey)).toMatchObject({ status: "error", fetchStatus: "idle" });
		screen.getByRole("button", { name: "Retry" });
	}, ROUTE_RENDER_WAIT);
	const retry = screen.getByRole("button", { name: "Retry" });

	const release = deferred();
	read.hold = release.promise;
	read.answer = { status: 200, body: [workspaceListItem("acme")] };
	try {
		await expectPendingRetry(retry, () => read.count);
	} finally {
		release.resolve();
	}
	await screen.findByRole("heading", { name: "Capabilities" });
});

describe("the connected MCP clients", () => {
	it("leaves the section out while the instance has MCP clients turned off", async () => {
		renderSettingsRoute(true);
		await screen.findByRole("heading", { name: "Capabilities" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("heading", { name: "Connected MCP clients" })).toBeNull();
	});

	it("names each client by its host and who allowed it, and disconnects it", async () => {
		const revoked: string[] = [];
		let grants = [
			{
				id: "8a1f6c3e-2b47-4d55-9f0e-1c2d3e4f5a6b",
				clientHost: "claude.ai",
				clientName: "Claude Code",
				approvedBy: {
					id: "7",
					status: "ACTIVE",
					displayName: "Octo Cat",
					identities: [],
				},
				scopes: ["practices:read"],
				approvedAt: "2026-11-15T09:30:00Z",
				passkeyBacked: true,
				lastUsedAt: "2026-11-16T10:00:00Z",
				expiresAt: "2027-02-14T10:00:00Z",
			},
		];
		server.use(
			http.get("*/workspaces/acme/mcp-grants", () => HttpResponse.json(grants)),
			http.delete("*/workspaces/acme/mcp-grants/:grantId", ({ params }) => {
				revoked.push(String(params.grantId));
				grants = [];
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderSettingsRoute(true);
		const section = await screen.findByRole(
			"region",
			{ name: "Connected MCP clients" },
			ROUTE_RENDER_WAIT,
		);
		within(section).getByText("claude.ai");
		within(section).getByText("Claude Code");
		within(section).getByText("Octo Cat");
		within(section).getByText(/on 15 November 2026/u);
		within(section).getByText("Read practices and reviews");
		await userEvent.click(within(section).getByRole("button", { name: "Disconnect claude.ai" }));
		await within(section).findByText("No connected clients");
		expect(revoked).toStrictEqual(["8a1f6c3e-2b47-4d55-9f0e-1c2d3e4f5a6b"]);
	});
});

describe("the support resources that a workspace saved", () => {
	const SUPPORT = "*/workspaces/acme/support-resources";
	const instanceText = { source: "INSTANCE", text: "Ask the student counselling service." };

	it("shows no section while only the instance has a text", async () => {
		server.use(http.get(SUPPORT, () => HttpResponse.json(instanceText)));
		const queryClient = testQueryClient();
		renderSettingsRoute(true, [], queryClient);
		await screen.findByRole("heading", { name: "Capabilities" }, ROUTE_RENDER_WAIT);
		await waitFor(() =>
			expect(
				queryClient.getQueryData(supportResourcesOptions(ACME.path.workspaceSlug).queryKey),
			).toStrictEqual(instanceText),
		);
		expect(screen.queryByRole("heading", { name: "Support resources" })).toBeNull();
	});

	it("lets an admin remove the text, after which the section leaves and the page title has focus", async () => {
		const user = userEvent.setup();
		const saved: unknown[] = [];
		server.use(
			http.get(SUPPORT, () =>
				HttpResponse.json({ source: "WORKSPACE", text: "Ask Dana, phone 123." }),
			),
			http.put(SUPPORT, async ({ request }) => {
				saved.push(await request.json());
				return HttpResponse.json(instanceText);
			}),
		);
		renderSettingsRoute(true);
		const section = await screen.findByRole(
			"region",
			{ name: "Support resources" },
			ROUTE_RENDER_WAIT,
		);
		within(section).getByText("Ask Dana, phone 123.");

		await user.click(within(section).getByRole("button", { name: "Remove text" }));
		const dialog = await screen.findByRole("alertdialog");
		expect(saved).toStrictEqual([]);
		await user.click(within(dialog).getByRole("button", { name: "Remove text" }));

		await waitFor(() =>
			expect(screen.queryByRole("heading", { name: "Support resources" })).toBeNull(),
		);
		expect(saved).toStrictEqual([{ text: null }]);
		expect(screen.queryByText("Ask Dana, phone 123.")).toBeNull();
		await waitFor(() =>
			expect(document.activeElement).toBe(
				screen.getByRole("heading", { level: 1, name: "Settings" }),
			),
		);
	});

	it("keeps the text and offers the removal again when it fails", async () => {
		const user = userEvent.setup();
		server.use(
			http.get(SUPPORT, () =>
				HttpResponse.json({ source: "WORKSPACE", text: "Ask Dana, phone 123." }),
			),
			http.put(SUPPORT, () => new HttpResponse(null, { status: 503 })),
		);
		renderSettingsRoute(true);
		await user.click(await screen.findByRole("button", { name: "Remove text" }, ROUTE_RENDER_WAIT));
		await user.click(
			within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Remove text" }),
		);
		await screen.findByText("We could not remove the support resources. Try again.");
		screen.getByText("Ask Dana, phone 123.");
		screen.getByRole("button", { name: "Remove text" });
	});
});
