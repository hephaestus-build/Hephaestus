import type { QueryClient, QueryKey } from "@tanstack/react-query";
import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http, type JsonBodyType, type PathParams } from "msw";
import { assert, beforeAll, beforeEach, describe, expect, it, onTestFinished, vi } from "vitest";
import { exampleWireReference } from "@/stories/integrations/test-data";

import {
	getWorkspaceQueryKey,
	getPublicActivityPolicyQueryKey,
	listWorkspacesQueryKey,
	getWorkspacePublicActivitySettingsQueryKey,
	listModelAssignmentsQueryKey,
	listHiddenContributorsQueryKey,
	getWorkspaceSupportResourcesQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type {
	ConnectionSyncStatus,
	SyncJob,
	UpdateWorkspacePublicActivityRequest,
	WorkspaceListItem,
} from "@/api/types.gen";
import { SETUP_SYNC_POLL_MS } from "@/areas/workspaces/hooks/use-workspace-setup";
import type { Wire } from "@/lib/dates";
import { toast } from "@/lib/toast";
import { currentUser } from "@/mocks/fixtures/auth";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { workspaceMembershipQueryOptions } from "@/runtime/auth/guard";
import { apiPathOf } from "@/test/api-path";
import { deferred, nextFrame } from "@/test/async";
import { expectPendingRetry } from "@/test/read-retry";
import {
	loadRouteCode,
	ROUTE_RENDER_WAIT,
	renderRouteAt,
	renderRouteAtWithRouter,
	testQueryClient,
} from "@/test/router-harness";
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
function renderSettingsRoute(
	practicesEnabled: boolean,
	catalog: JsonBodyType = [],
	queryClient = testQueryClient(),
) {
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
		http.patch("*/workspaces/acme/activity/people/:userId/public-visibility", ({ params }) => {
			shown.push(String(params.userId));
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
		expect(link.getAttribute("href")).toBe("/w/acme/admin/integrations/scm");
	});

	it("says practice reviews are on from the workspace list and offers no feature switches", async () => {
		let policyReads = 0;
		server.use(
			http.get("*/admin/settings/public-activity", () => {
				policyReads += 1;
				return HttpResponse.json({ allowed: true });
			}),
		);
		renderSettingsRoute(true);

		await screen.findByRole("heading", { name: "Capabilities" }, ROUTE_RENDER_WAIT);
		screen.getByText("On");
		expect(
			within(screen.getByRole("region", { name: "Capabilities" })).queryByRole("switch"),
		).toBeNull();
		expect(screen.getByRole("link", { name: /Review settings/u }).getAttribute("href")).toBe(
			"/w/acme/admin/practices/review",
		);
		expect(policyReads).toBe(0);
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

/** The row of the setup summary that a title link opens from. */
function setupRow(title: string) {
	const summary = screen.getByRole("list", { name: "Setup summary" });
	const row = within(summary).getByRole("link", { name: title }).closest("li");
	if (row === null) {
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

/** The connection's first sync job, as the server reports it. */
const initialSyncJob = (status: SyncJob["status"]): Wire<SyncJob> => ({
	id: 1,
	status,
	type: "INITIAL",
	trigger: "LIFECYCLE",
	cancelRequested: false,
	createdAt: "2026-10-01T00:00:00Z",
});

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

	it("tells the owner of a closed workspace to install the app again and offers no resume", async () => {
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
		screen.getByText(/install the app again/iu);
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
		expect(setupRow("Work sources").textContent).toContain("Connect a source");
		expect(setupRow("Practice reviews").textContent).toContain("Off");
		expect(setupRow("Practices").textContent).toContain("None chosen");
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
		await reread(queryClient, listModelAssignmentsQueryKey(ACME));
		await waitFor(() => expect(setupRow("Review model").textContent).toContain("Unknown"));
		expect(setupRow("Review model").textContent).not.toContain("Ready for every AI choice");

		assignments.answer = { status: 200, body: [] };
		await reread(queryClient, listModelAssignmentsQueryKey(ACME));
		await waitFor(() =>
			expect(setupRow("Review model").textContent).toContain(
				"Only practices that need no model can run until a review model is ready.",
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
			const status: Wire<ConnectionSyncStatus> = {
				reference,
				connectionId: 3,
				kind: "GITHUB",
				connectionState: "ACTIVE",
				health: "HEALTHY",
				freshness: "NEVER",
				backfillSupported: true,
				resourceCounts: { total: 4, pending: 4, errored: 0, stale: 0 },
			};
			const sync = serveRead<Wire<ConnectionSyncStatus>>("*/workspaces/acme/connections/3/sync", {
				status: 200,
				body: { ...status, activeJob: initialSyncJob("PENDING") },
			});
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

			sync.answer = {
				status: 200,
				body: {
					...status,
					activeJob: initialSyncJob("RUNNING"),
					backfill: { state: "RUNNING", percent: 40 },
				},
			};
			await act(async () => {
				await vi.advanceTimersByTimeAsync(SETUP_SYNC_POLL_MS);
			});
			await waitFor(() =>
				expect(setupRow("GitHub repositories").textContent).toContain("Syncing · 40%"),
			);

			setup.answer = { status: 200, body: { open: true, sources: [{ ...source, ready: true }] } };
			sync.answer = {
				status: 200,
				body: {
					...status,
					health: "HEALTHY",
					lastSuccessfulSyncAt: "2026-10-01T01:00:00Z",
					freshness: "FRESH",
					resourceCounts: { total: 4, pending: 0, errored: 0, stale: 0 },
				},
			};
			await act(async () => {
				await vi.advanceTimersByTimeAsync(SETUP_SYNC_POLL_MS);
			});
			await waitFor(() =>
				expect(setupRow("GitHub repositories").textContent).toContain("4 repositories synced."),
			);

			// Settled: the summary stops asking.
			const reads = sync.count;
			await act(async () => {
				await vi.advanceTimersByTimeAsync(SETUP_SYNC_POLL_MS * 3);
			});
			expect(sync.count).toBe(reads);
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
			within(setupRow("Practices")).getByRole("link", { name: "Practices" }).getAttribute("href"),
		).toBe("/w/tutors/admin/practices");
	});
});

describe("the public activity page setting", () => {
	let settings = { enabled: false, allowSearchEngines: false, contributorsWithoutAccount: false };
	let changes: unknown[] = [];

	function savePublicActivity(body: UpdateWorkspacePublicActivityRequest) {
		settings = {
			enabled: body.publicActivityEnabled ?? settings.enabled,
			allowSearchEngines: body.allowSearchEngines ?? settings.allowSearchEngines,
			contributorsWithoutAccount:
				body.contributorsWithoutAccount ?? settings.contributorsWithoutAccount,
		};
		if (!settings.enabled) {
			settings.allowSearchEngines = false;
			settings.contributorsWithoutAccount = false;
		}
	}

	beforeEach(() => {
		settings = { enabled: false, allowSearchEngines: false, contributorsWithoutAccount: false };
		changes = [];
		server.use(
			http.get("*/workspaces/acme/public-activity", () => HttpResponse.json(settings)),
			http.patch<PathParams, UpdateWorkspacePublicActivityRequest>(
				"*/workspaces/acme/public-activity",
				async ({ request }) => {
					const body = await request.json();
					changes.push(body);
					savePublicActivity(body);
					return HttpResponse.json(settings);
				},
			),
		);
	});

	it("asks first, and turns the page on only once the admin has read what becomes public", async () => {
		const user = userEvent.setup();
		const listed = deferred<Response>();
		renderSettingsRoute(false);

		await user.click(
			await screen.findByRole("switch", { name: "Publish the page" }, ROUTE_RENDER_WAIT),
		);
		const dialog = await screen.findByRole("alertdialog");
		within(dialog).getByText(/^When the page is public, anyone can see it without signing in\./u);
		expect(changes).toStrictEqual([]);
		// The workspace list, which says whether the page is public, is read again after the save.
		server.use(http.get("*/workspaces", async () => listed.promise));
		await user.click(within(dialog).getByRole("button", { name: "Make public" }));

		await waitFor(() => expect(changes).toStrictEqual([{ publicActivityEnabled: true }]));
		try {
			// The save is acknowledged at once; the address waits for the list to confirm the page.
			await screen.findByText("Public activity settings saved");
			screen.getByText("In workspace acme.");
			const page = within(screen.getByRole("region", { name: "Public activity page" }));
			page.getByText("On for this workspace.");
			expect(page.queryByText(/Anyone can see it/u)).toBeNull();
			// Search engines stay off until the admin turns them on.
			await screen.findByRole("switch", { name: "Allow search engines" });

			listed.resolve(
				HttpResponse.json([workspaceListItem("acme", { publishesPublicActivity: true })]),
			);
			await page.findByText("On. Anyone can see it at https://hephaestus.build/w/acme.");
			expect(page.queryByText(/Public availability is not confirmed/u)).toBeNull();
		} finally {
			listed.resolve(HttpResponse.json([workspaceListItem("acme")]));
		}
	});

	it("turns the page off at once, and publishing again starts with search engines and contributors without an account off", async () => {
		const user = userEvent.setup();
		settings = { enabled: true, allowSearchEngines: true, contributorsWithoutAccount: true };
		renderSettingsRoute(false);

		await user.click(
			await screen.findByRole("switch", { name: "Publish the page" }, ROUTE_RENDER_WAIT),
		);
		await waitFor(() => expect(changes).toStrictEqual([{ publicActivityEnabled: false }]));
		expect(screen.queryByRole("alertdialog")).toBeNull();

		await user.click(screen.getByRole("switch", { name: "Publish the page" }));
		const dialog = await screen.findByRole("alertdialog");
		within(dialog).getByText(/Search engines are asked not to list it until you allow that/u);
		await user.click(within(dialog).getByRole("button", { name: "Make public" }));

		await waitFor(() => expect(changes).toHaveLength(2));
		expect(changes[1]).toStrictEqual({ publicActivityEnabled: true });
		const searchEngines = await screen.findByRole("switch", { name: "Allow search engines" });
		expect(searchEngines.getAttribute("aria-checked")).toBe("false");
		expect(
			screen
				.getByRole("switch", { name: "Show contributors without an account" })
				.getAttribute("aria-checked"),
		).toBe("false");
	});

	it("lets search engines in without turning the page off", async () => {
		const user = userEvent.setup();
		settings = { enabled: true, allowSearchEngines: false, contributorsWithoutAccount: false };
		renderSettingsRoute(false);

		await user.click(
			await screen.findByRole("switch", { name: "Allow search engines" }, ROUTE_RENDER_WAIT),
		);

		await waitFor(() => expect(changes).toStrictEqual([{ allowSearchEngines: true }]));
	});

	it("names contributors without an account, and counts them again when turned off", async () => {
		const user = userEvent.setup();
		settings = { enabled: true, allowSearchEngines: true, contributorsWithoutAccount: false };
		renderSettingsRoute(false);
		const name = "Show contributors without an account";

		await user.click(await screen.findByRole("switch", { name }, ROUTE_RENDER_WAIT));
		const confirmation = await screen.findByRole("alertdialog");
		within(confirmation).getByText(/These people have not chosen to be named here/u);
		expect(changes).toStrictEqual([]);
		await user.click(within(confirmation).getByRole("button", { name: "Cancel" }));
		expect(screen.getByRole("switch", { name }).getAttribute("aria-checked")).toBe("false");
		expect(changes).toStrictEqual([]);
		await user.click(screen.getByRole("switch", { name }));
		await user.click(
			within(await screen.findByRole("alertdialog")).getByRole("button", {
				name: "Show contributors",
			}),
		);
		await waitFor(() => expect(changes).toStrictEqual([{ contributorsWithoutAccount: true }]));
		await screen.findByText(
			"On. People without an account are named on the page until they object.",
		);

		await user.click(screen.getByRole("switch", { name }));
		await waitFor(() => expect(changes).toHaveLength(2));
		expect(changes[1]).toStrictEqual({ contributorsWithoutAccount: false });
		await screen.findByText("Off. People without an account are counted on the page, not named.");
	});

	it("keeps contributor names off when search indexing changes before the first save replies", async () => {
		const user = userEvent.setup();
		const queryClient = testQueryClient();
		const firstArrived = deferred();
		const secondArrived = deferred();
		const firstReply = deferred();
		const secondReply = deferred();
		const flights = [
			{ arrived: firstArrived, reply: firstReply },
			{ arrived: secondArrived, reply: secondReply },
		];
		settings = { enabled: true, allowSearchEngines: false, contributorsWithoutAccount: true };
		server.use(
			http.patch<PathParams, UpdateWorkspacePublicActivityRequest>(
				"*/workspaces/acme/public-activity",
				async ({ request }) => {
					const body = await request.json();
					const flight = flights.shift();
					assert(flight, "Unexpected settings write");
					changes.push(body);
					savePublicActivity(body);
					const saved = { ...settings };
					flight.arrived.resolve();
					await flight.reply.promise;
					return HttpResponse.json(saved);
				},
			),
		);
		renderSettingsRoute(false, [], queryClient);
		const name = "Show contributors without an account";
		try {
			await user.click(await screen.findByRole("switch", { name }, ROUTE_RENDER_WAIT));
			await firstArrived.promise;
			await user.click(screen.getByRole("switch", { name: "Allow search engines" }));
			await secondArrived.promise;
			expect(changes).toStrictEqual([
				{ contributorsWithoutAccount: false },
				{ allowSearchEngines: true },
			]);
			secondReply.resolve();
			await screen.findByText("Off. People without an account are counted on the page, not named.");
			firstReply.resolve();
			await waitFor(() => expect(queryClient.isMutating()).toBe(0));
			expect(settings.contributorsWithoutAccount).toBe(false);
			expect(screen.queryAllByText("The public activity page is off")).toHaveLength(0);
			expect(screen.getByRole("switch", { name }).getAttribute("aria-checked")).toBe("false");
			expect(
				screen.getByRole("switch", { name: "Allow search engines" }).getAttribute("aria-checked"),
			).toBe("true");
		} finally {
			firstReply.resolve();
			secondReply.resolve();
		}
	});

	it("keeps the changed switch pending when a fresh read already contains its new value", async () => {
		const user = userEvent.setup();
		const response = deferred<Response>();
		const queryClient = testQueryClient();
		settings = { enabled: true, allowSearchEngines: false, contributorsWithoutAccount: false };
		server.use(http.patch("*/workspaces/acme/public-activity", async () => response.promise));
		renderSettingsRoute(false, [], queryClient);
		const name = "Show contributors without an account";
		try {
			await user.click(await screen.findByRole("switch", { name }, ROUTE_RENDER_WAIT));
			await user.click(
				within(await screen.findByRole("alertdialog")).getByRole("button", {
					name: "Show contributors",
				}),
			);
			await waitFor(() =>
				expect(screen.getByRole("switch", { name }).getAttribute("aria-readonly")).toBe("true"),
			);
			settings = { ...settings, contributorsWithoutAccount: true };
			act(() => {
				queryClient.setQueryData(getWorkspacePublicActivitySettingsQueryKey(ACME), settings);
			});
			await waitFor(() =>
				expect(screen.getByRole("switch", { name }).getAttribute("aria-checked")).toBe("true"),
			);
			expect(screen.getByRole("switch", { name }).getAttribute("aria-readonly")).toBe("true");
			expect(
				screen.getByRole("switch", { name: "Allow search engines" }).getAttribute("aria-readonly"),
			).not.toBe("true");
		} finally {
			await act(async () => response.resolve(HttpResponse.json(settings)));
		}
		await waitFor(() =>
			expect(screen.getByRole("switch", { name }).getAttribute("aria-readonly")).not.toBe("true"),
		);
	});

	it.each([false, true])(
		"does not claim public availability from a saved On preference (search allowed: %s)",
		async (allowSearchEngines) => {
			settings = { enabled: true, allowSearchEngines, contributorsWithoutAccount: false };
			renderSettingsRoute(false);
			const page = within(
				await screen.findByRole("region", { name: "Public activity page" }, ROUTE_RENDER_WAIT),
			);
			const publish = await page.findByRole("switch", { name: "Publish the page" });
			await waitFor(() => expect(publish.getAttribute("aria-checked")).toBe("true"));
			expect(page.queryByText(/^On\. Anyone can see it at/u)).toBeNull();
			expect(page.queryByText(/An instance administrator has not allowed/u)).toBeNull();
			await page.findByText(/Public availability is not confirmed/u);
			expect(
				page.getByRole("switch", { name: "Allow search engines" }).getAttribute("aria-checked"),
			).toBe(String(allowSearchEngines));
		},
	);

	it("waits for hidden people without saying there are none, and reads them again on retry", async () => {
		const user = userEvent.setup();
		settings = { enabled: true, allowSearchEngines: false, contributorsWithoutAccount: false };
		const first = deferred<Response>();
		const retry = deferred<Response>();
		let reads = 0;
		server.use(
			http.get("*/workspaces/acme/activity/hidden-contributors", async () => {
				reads += 1;
				return first.promise;
			}),
		);
		renderSettingsRoute(false);
		const control = await screen.findByRole(
			"switch",
			{ name: "Publish the page" },
			ROUTE_RENDER_WAIT,
		);
		const page = screen.getByRole("region", { name: "Hidden people" });
		await waitFor(() => expect(reads).toBe(1));
		expect(page.querySelector("[data-slot='skeleton']")).not.toBeNull();
		expect(within(page).queryByRole("button", { name: /^Show again/u })).toBeNull();
		expect(within(page).queryByText("No hidden nonmembers.")).toBeNull();

		first.resolve(HttpResponse.json({ status: 500 }, { status: 500 }));
		await within(page).findByText("We could not load hidden people");
		expect(control.getAttribute("aria-checked")).toBe("true");
		await user.click(screen.getByRole("switch", { name: "Allow search engines" }));
		await waitFor(() => expect(changes).toStrictEqual([{ allowSearchEngines: true }]));
		within(page).getByText("We could not load hidden people");
		server.use(
			http.get("*/workspaces/acme/activity/hidden-contributors", async () => {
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
			retry.resolve(HttpResponse.json([HIDDEN_ADA]));
		}
		await within(page).findByRole("button", { name: /^Show again/u });
		expect(within(page).queryByText("We could not load hidden people")).toBeNull();
		expect(reads).toBe(2);
	});

	it("shows a person an admin hid without a membership again, which no other screen can", async () => {
		const user = userEvent.setup();
		const shown: string[] = [];
		server.use(
			http.get("*/workspaces/acme/activity/hidden-contributors", () =>
				HttpResponse.json([HIDDEN_ADA]),
			),
			http.patch("*/workspaces/acme/activity/people/11/public-visibility", ({ request }) => {
				shown.push(new URL(request.url).search);
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderSettingsRoute(false);

		await user.click(
			await screen.findByRole("button", { name: /^Show again/u }, ROUTE_RENDER_WAIT),
		);

		await waitFor(() => expect(shown).toStrictEqual(["?hidden=false"]));
	});

	it("hides refused hidden people, keeps them hidden through an outage, and shows only a fresh read", async () => {
		settings = { enabled: true, allowSearchEngines: false, contributorsWithoutAccount: false };
		const contributors = serveRead("*/workspaces/acme/activity/hidden-contributors", {
			status: 200,
			body: [HIDDEN_ADA],
		});
		const shown = recordShowAgain();
		const user = userEvent.setup();
		const queryClient = renderSettingsRoute(false);
		const page = within(
			await screen.findByRole("region", { name: "Hidden people" }, ROUTE_RENDER_WAIT),
		);
		await page.findByText("Ada Lovelace");

		contributors.answer = { status: 403 };
		await reread(queryClient, listHiddenContributorsQueryKey(ACME));
		expect(contributors.count).toBe(2);
		await page.findByText("You do not have access to hidden people");
		expect(page.queryByText("Ada Lovelace")).toBeNull();
		expect(page.queryByRole("button", { name: /^Show again/u })).toBeNull();
		expect(page.queryByRole("button", { name: "Retry" })).toBeNull();
		screen.getByRole("switch", { name: "Publish the page" });

		contributors.answer = { status: 503 };
		await reread(queryClient, listHiddenContributorsQueryKey(ACME));
		expect(contributors.count).toBe(3);
		await page.findByText("We could not load hidden people");
		expect(page.queryByText("Ada Lovelace")).toBeNull();
		expect(page.queryByText("Hidden people may be out of date")).toBeNull();

		contributors.answer = { status: 200, body: [HIDDEN_GRACE] };
		await user.click(page.getByRole("button", { name: "Retry" }));
		await page.findByText("Grace Hopper");
		expect(contributors.count).toBe(4);
		expect(page.queryByText("Ada Lovelace")).toBeNull();
		expect(shown).toStrictEqual([]);
	});

	it("keeps hidden people through an outage with a notice, and reads them again", async () => {
		settings = { enabled: true, allowSearchEngines: false, contributorsWithoutAccount: false };
		const contributors = serveRead("*/workspaces/acme/activity/hidden-contributors", {
			status: 200,
			body: [HIDDEN_ADA],
		});
		const user = userEvent.setup();
		const queryClient = renderSettingsRoute(false);
		const page = within(
			await screen.findByRole("region", { name: "Hidden people" }, ROUTE_RENDER_WAIT),
		);
		await page.findByText("Ada Lovelace");

		contributors.answer = { status: 503 };
		await reread(queryClient, listHiddenContributorsQueryKey(ACME));
		expect(contributors.count).toBe(2);
		await page.findByText("Hidden people may be out of date");
		page.getByText("Ada Lovelace");
		page.getByRole("button", { name: /^Show again/u });

		const fresh = deferred();
		contributors.answer = { status: 200, body: [HIDDEN_ADA, HIDDEN_GRACE] };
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

	it("closes a refused page's publishing confirmation and does not reopen it once the settings read again", async () => {
		const settingsRead = serveRead("*/workspaces/acme/public-activity", {
			status: 200,
			body: { enabled: false, allowSearchEngines: false, contributorsWithoutAccount: false },
		});
		const user = userEvent.setup();
		const queryClient = renderSettingsRoute(false);
		await user.click(
			await screen.findByRole("switch", { name: "Publish the page" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByRole("alertdialog");

		settingsRead.answer = { status: 403 };
		await reread(queryClient, getWorkspacePublicActivitySettingsQueryKey(ACME));
		expect(settingsRead.count).toBe(2);
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
		const page = within(screen.getByRole("region", { name: "Public activity page" }));
		await page.findByText("You do not have access to the public activity page settings");
		expect(page.queryByRole("switch")).toBeNull();
		expect(page.queryByRole("button", { name: "Retry" })).toBeNull();

		settingsRead.answer = { status: 503 };
		await reread(queryClient, getWorkspacePublicActivitySettingsQueryKey(ACME));
		expect(settingsRead.count).toBe(3);
		await page.findByText("We could not load the public activity page settings");
		expect(page.queryByRole("switch")).toBeNull();
		expect(screen.queryByRole("alertdialog")).toBeNull();

		settingsRead.answer = {
			status: 200,
			body: { enabled: false, allowSearchEngines: false, contributorsWithoutAccount: false },
		};
		await user.click(page.getByRole("button", { name: "Retry" }));
		await page.findByRole("switch", { name: "Publish the page" });
		expect(settingsRead.count).toBe(4);
		expect(screen.queryByRole("alertdialog")).toBeNull();
		expect(changes).toStrictEqual([]);
	});

	it("keeps refused settings refused when an earlier change is accepted, and shows only a fresh read", async () => {
		const settingsRead = serveRead("*/workspaces/acme/public-activity", {
			status: 200,
			body: { enabled: true, allowSearchEngines: false, contributorsWithoutAccount: false },
		});
		const accepted = deferred();
		const writes: unknown[] = [];
		server.use(
			http.patch("*/workspaces/acme/public-activity", async ({ request }) => {
				writes.push(await request.json());
				await accepted.promise;
				return HttpResponse.json({
					enabled: true,
					allowSearchEngines: true,
					contributorsWithoutAccount: false,
				});
			}),
		);
		const user = userEvent.setup();
		const queryClient = renderSettingsRoute(false);
		try {
			await user.click(
				await screen.findByRole("switch", { name: "Allow search engines" }, ROUTE_RENDER_WAIT),
			);
			await waitFor(() => expect(writes).toStrictEqual([{ allowSearchEngines: true }]));

			settingsRead.answer = { status: 403 };
			await reread(queryClient, getWorkspacePublicActivitySettingsQueryKey(ACME));
			const page = within(screen.getByRole("region", { name: "Public activity page" }));
			await page.findByText("You do not have access to the public activity page settings");

			accepted.resolve();
			await waitFor(() => expect(queryClient.isMutating()).toBe(0));
			settingsRead.answer = { status: 503 };
			await reread(queryClient, getWorkspacePublicActivitySettingsQueryKey(ACME));
			await page.findByText("We could not load the public activity page settings");
			expect(page.queryByRole("switch")).toBeNull();
			expect(page.queryByText("These settings may be out of date")).toBeNull();

			settingsRead.answer = {
				status: 200,
				body: { enabled: true, allowSearchEngines: true, contributorsWithoutAccount: false },
			};
			await user.click(page.getByRole("button", { name: "Retry" }));
			const searchEngines = await page.findByRole("switch", { name: "Allow search engines" });
			expect(searchEngines.getAttribute("aria-checked")).toBe("true");
			expect(settingsRead.count).toBe(5);
			expect(writes).toHaveLength(1);
			expect(screen.queryByRole("alertdialog")).toBeNull();
		} finally {
			accepted.resolve();
		}
	});
});

const HIDDEN_GRACE = {
	id: 12,
	login: "grace",
	reference: exampleWireReference({
		provider: "GITHUB",
		kind: "person",
		id: "12",
		title: "Grace Hopper",
	}),
	email: "",
};

/** One hidden contributor, as the settings list them. */
const HIDDEN_ADA = {
	id: 11,
	login: "ada",
	reference: exampleWireReference({
		provider: "GITHUB",
		kind: "person",
		id: "11",
		title: "Ada Lovelace",
	}),
	email: "",
};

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
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () => HttpResponse.json([])),
	);
	return renderRouteAtWithRouter("/w/acme/admin/settings");
}

function publishSwitch(): HTMLElement {
	return screen.getByRole("switch", { name: "Publish the page" });
}

describe("workspace settings lifetime", () => {
	it("keeps a completed public-page write with its workspace after switching to another", async () => {
		const user = userEvent.setup();
		const response = deferred<Response>();
		const requests: string[] = [];
		const betaSettings = {
			enabled: true,
			allowSearchEngines: true,
			contributorsWithoutAccount: false,
		};
		let acmeSettings = {
			enabled: true,
			allowSearchEngines: false,
			contributorsWithoutAccount: false,
		};
		server.use(
			http.get("*/workspaces/acme/public-activity", () => HttpResponse.json(acmeSettings)),
			http.get("*/workspaces/beta/public-activity", () => HttpResponse.json(betaSettings)),
			http.get("*/workspaces/:workspaceSlug/activity/hidden-contributors", () =>
				HttpResponse.json([]),
			),
			http.patch("*/workspaces/acme/public-activity", async ({ request }) => {
				requests.push(apiPathOf(request.url));
				return response.promise;
			}),
		);
		const { router, queryClient } = renderTwoWorkspaces();
		try {
			await user.click(
				await screen.findByRole("switch", { name: "Publish the page" }, ROUTE_RENDER_WAIT),
			);
			await waitFor(() => expect(requests).toStrictEqual(["/workspaces/acme/public-activity"]));
			// The workspace switcher keeps this portable settings route.
			await switchWorkspace(user, "acme", "beta");
			await waitFor(() => expect(router.state.location.pathname).toBe("/w/beta/admin/settings"));
			await screen.findByRole("switch", { name: "Allow search engines" }, ROUTE_RENDER_WAIT);
			expect(publishSwitch().getAttribute("aria-checked")).toBe("true");
			// The server accepts acme's change, so acme reads it from now on.
			acmeSettings = {
				enabled: false,
				allowSearchEngines: false,
				contributorsWithoutAccount: false,
			};
			await act(async () => {
				response.resolve(HttpResponse.json(acmeSettings));
			});
			await waitFor(() => expect(queryClient.isMutating()).toBe(0));
			// Seen on beta, the notification names the workspace whose page it turned off.
			await screen.findByText("The public activity page is off");
			screen.getByText("In workspace acme. Visitors see the change when they load the page again.");
			expect(screen.queryByText(/In workspace beta/u)).toBeNull();
			expect(router.state.location.pathname).toBe("/w/beta/admin/settings");
			expect(publishSwitch().getAttribute("aria-checked")).toBe("true");
			expect(
				queryClient.getQueryData(
					getWorkspacePublicActivitySettingsQueryKey({ path: { workspaceSlug: "beta" } }),
				),
			).toStrictEqual(betaSettings);
			await switchWorkspace(user, "beta", "acme");
			await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/admin/settings"));
			await waitFor(() => expect(publishSwitch().getAttribute("aria-checked")).toBe("false"));
			expect(requests).toStrictEqual(["/workspaces/acme/public-activity"]);
		} finally {
			response.resolve(
				HttpResponse.json({
					enabled: false,
					allowSearchEngines: false,
					contributorsWithoutAccount: false,
				}),
			);
		}
	});

	it("says a failed public-page write once, and leaves the next workspace's switches free", async () => {
		const user = userEvent.setup();
		const response = deferred<Response>();
		const betaSettings = {
			enabled: false,
			allowSearchEngines: false,
			contributorsWithoutAccount: false,
		};
		server.use(
			http.get("*/workspaces/acme/public-activity", () =>
				HttpResponse.json({
					enabled: true,
					allowSearchEngines: false,
					contributorsWithoutAccount: false,
				}),
			),
			http.get("*/workspaces/beta/public-activity", () => HttpResponse.json(betaSettings)),
			http.get("*/workspaces/:workspaceSlug/activity/hidden-contributors", () =>
				HttpResponse.json([]),
			),
			http.patch("*/workspaces/acme/public-activity", async () => response.promise),
		);
		const { router, queryClient } = renderTwoWorkspaces();
		try {
			await user.click(
				await screen.findByRole("switch", { name: "Allow search engines" }, ROUTE_RENDER_WAIT),
			);
			await waitFor(() =>
				expect(
					screen
						.getByRole("switch", { name: "Allow search engines" })
						.getAttribute("aria-readonly"),
				).toBe("true"),
			);

			await switchWorkspace(user, "acme", "beta");
			await waitFor(() => expect(router.state.location.pathname).toBe("/w/beta/admin/settings"));
			await waitFor(() => expect(publishSwitch().getAttribute("aria-checked")).toBe("false"));
			expect(publishSwitch().getAttribute("aria-readonly")).not.toBe("true");

			await act(async () => {
				response.resolve(HttpResponse.json({ status: 500 }, { status: 500 }));
			});
			await screen.findByText("We could not change the public activity page. Try again.");
			screen.getByText("In workspace acme.");
			await waitFor(() => expect(queryClient.isMutating()).toBe(0));
			expect(publishSwitch().getAttribute("aria-checked")).toBe("false");
			expect(
				queryClient.getQueryData(
					getWorkspacePublicActivitySettingsQueryKey({ path: { workspaceSlug: "beta" } }),
				),
			).toStrictEqual(betaSettings);

			await switchWorkspace(user, "beta", "acme");
			await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/admin/settings"));
			const searchEngines = await screen.findByRole("switch", { name: "Allow search engines" });
			expect(searchEngines.getAttribute("aria-checked")).toBe("false");
			expect(publishSwitch().getAttribute("aria-checked")).toBe("true");
		} finally {
			response.resolve(HttpResponse.json({ status: 500 }, { status: 500 }));
		}
	});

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
				http.get("*/workspaces/:workspaceSlug/public-activity", () =>
					HttpResponse.json({
						enabled: true,
						allowSearchEngines: false,
						contributorsWithoutAccount: false,
					}),
				),
				http.get("*/workspaces/acme/activity/hidden-contributors", () =>
					HttpResponse.json(acmeHidden),
				),
				http.get("*/workspaces/beta/activity/hidden-contributors", () =>
					HttpResponse.json([HIDDEN_ADA]),
				),
				http.patch(
					"*/workspaces/:workspaceSlug/activity/people/11/public-visibility",
					async ({ request }) => {
						shown.push(apiPathOf(request.url));
						return response.promise;
					},
				),
			);
			const { router } = renderTwoWorkspaces();
			try {
				await user.click(
					await screen.findByRole("button", { name: /^Show again/u }, ROUTE_RENDER_WAIT),
				);
				await waitFor(() =>
					expect(shown).toStrictEqual(["/workspaces/acme/activity/people/11/public-visibility"]),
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
				expect(shown).toStrictEqual(["/workspaces/acme/activity/people/11/public-visibility"]);
			} finally {
				response.resolve(reply());
			}
		},
	);

	it("does not carry an open publishing confirmation to the next workspace", async () => {
		const user = userEvent.setup();
		const changes: string[] = [];
		server.use(
			http.get("*/workspaces/:workspaceSlug/public-activity", () =>
				HttpResponse.json({
					enabled: false,
					allowSearchEngines: false,
					contributorsWithoutAccount: false,
				}),
			),
			http.get("*/workspaces/:workspaceSlug/activity/hidden-contributors", () =>
				HttpResponse.json([]),
			),
			http.patch("*/workspaces/:workspaceSlug/public-activity", ({ request }) => {
				changes.push(apiPathOf(request.url));
				return HttpResponse.json({
					enabled: true,
					allowSearchEngines: false,
					contributorsWithoutAccount: false,
				});
			}),
		);
		const { router } = renderTwoWorkspaces();

		await user.click(
			await screen.findByRole("switch", { name: "Publish the page" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByRole("alertdialog");
		// The dialog covers the switcher, so the other workspace's address arrives some other way, such
		// as from the browser's history.
		await act(async () => {
			await router.navigate({
				to: "/w/$workspaceSlug/admin/settings",
				params: { workspaceSlug: "beta" },
			});
		});
		await waitFor(() => expect(router.state.location.pathname).toBe("/w/beta/admin/settings"));
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
		await screen.findByRole("switch", { name: "Publish the page" }, ROUTE_RENDER_WAIT);
		expect(changes).toStrictEqual([]);
	});
});

function serveTarget(status: WorkspaceListItem["status"] = "ACTIVE") {
	const target = {
		...workspaceListItem("tutors", { displayName: "Tutors", practicesEnabled: true, status }),
		publicActivityEnabled: true,
	};
	server.use(
		http.get("*/user", () => HttpResponse.json(currentUser)),
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/tutors", () => HttpResponse.json(target)),
		http.get("*/workspaces/tutors/members/me", () =>
			HttpResponse.json({ status: 403 }, { status: 403 }),
		),
		http.get("*/workspaces/tutors/connections/catalog", () => HttpResponse.json([])),
		http.get("*/workspaces/tutors/public-activity", () =>
			HttpResponse.json({
				enabled: true,
				allowSearchEngines: false,
				contributorsWithoutAccount: false,
			}),
		),
		http.get("*/admin/settings/public-activity", () => HttpResponse.json({ allowed: true })),
	);
	return target;
}

describe("instance administrator workspace settings", () => {
	it("keeps Retry focused while the administration workspace loads again", async () => {
		const target = serveTarget();
		const { queryClient } = renderRouteAtWithRouter("/w/tutors/admin/settings");
		await screen.findByRole("heading", { name: "Capabilities" }, ROUTE_RENDER_WAIT);

		const read = serveRead("*/workspaces/tutors", { status: 503 });
		await act(async () => {
			await queryClient.resetQueries({
				queryKey: getWorkspaceQueryKey({ path: { workspaceSlug: "tutors" } }),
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
		await screen.findByText("On. Anyone can see it at", { exact: false }, ROUTE_RENDER_WAIT);
		expect(screen.getByRole("link", { name: /Review settings/u }).getAttribute("href")).toBe(
			"/w/tutors/admin/practices/review",
		);
		expect(screen.queryByRole("button", { name: "Delete workspace" })).toBeNull();
		await act(async () => {
			queryClient.setQueryData(getWorkspaceQueryKey({ path: { workspaceSlug: "tutors" } }), {
				...target,
				displayName: "Tutors updated",
				practicesEnabled: false,
			});
		});
		await screen.findByText("Tutors updated administration");
		within(screen.getByRole("region", { name: "Capabilities" })).getByText("Off");
		expect(queryClient.getQueryData(listWorkspacesQueryKey())).toStrictEqual([
			workspaceListItem("acme"),
		]);
	});

	it("opens a nonmember workspace's administration from Workspaces on its settings", async () => {
		serveTarget();
		server.use(
			http.get("*/admin/settings/silent-mode", () =>
				HttpResponse.json({ etag: "1", engaged: false }),
			),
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

	it("does not claim public publication when the instance does not allow it", async () => {
		serveTarget();
		server.use(
			http.get("*/admin/settings/public-activity", () => HttpResponse.json({ allowed: false })),
		);
		renderRouteAt("/w/tutors/admin/settings");
		await screen.findByText("On for this workspace.", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("On. Anyone can see it at", { exact: false })).toBeNull();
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

	it("keeps the publication settings Retry in place until both reads settle", async () => {
		serveTarget();
		const policy = serveRead<{ allowed: boolean }>("*/admin/settings/public-activity", {
			status: 503,
		});
		const body = { enabled: true, allowSearchEngines: false, contributorsWithoutAccount: false };
		const settings = serveRead("*/workspaces/tutors/public-activity", { status: 200, body });
		const { queryClient } = renderRouteAtWithRouter("/w/tutors/admin/settings");
		const section = within(
			await screen.findByRole("region", { name: "Public activity page" }, ROUTE_RENDER_WAIT),
		);
		await section.findByText("We could not load the public activity page settings");

		const settingsKey = getWorkspacePublicActivitySettingsQueryKey({
			path: { workspaceSlug: "tutors" },
		});
		const policyKey = getPublicActivityPolicyQueryKey();
		settings.answer = { status: 503 };
		await reread(queryClient, settingsKey);
		const retry = section.getByRole("button", { name: "Retry" });
		const held = deferred();
		const recovered = deferred();
		policy.answer = { status: 200, body: { allowed: true } };
		policy.hold = recovered.promise;
		settings.answer = { status: 200, body };
		settings.hold = held.promise;
		const user = userEvent.setup();
		retry.focus();
		try {
			await user.keyboard("{Enter}");
			await waitFor(() => {
				expect(queryClient.getQueryState(policyKey)?.fetchStatus).toBe("fetching");
				expect(queryClient.getQueryState(settingsKey)?.fetchStatus).toBe("fetching");
			});
			await act(async () => {
				const read = queryClient.refetchQueries({ queryKey: policyKey }, { cancelRefetch: false });
				recovered.resolve();
				await read;
			});
			await act(nextFrame);
			expect(retry.isConnected).toBe(true);
			expect(section.getByRole("button", { name: "Retrying…" })).toBe(retry);
			expect(document.activeElement).toBe(retry);
			expect(retry.getAttribute("aria-disabled")).toBe("true");
			section.getByRole("switch", { name: "Publish the page" });
			section.getByText("These settings may be out of date");
		} finally {
			recovered.resolve();
			held.resolve();
		}

		await section.findByRole("switch", { name: "Publish the page" });
		await waitFor(() => expect(retry.isConnected).toBe(false));
		expect(section.queryByRole("button", { name: /Retry/u })).toBeNull();
	});

	it("keeps the refresh Retry in place when the policy read is refused", async () => {
		serveTarget();
		const policy = serveRead("*/admin/settings/public-activity", {
			status: 200,
			body: { allowed: true },
		});
		const body = { enabled: true, allowSearchEngines: false, contributorsWithoutAccount: false };
		const settings = serveRead("*/workspaces/tutors/public-activity", { status: 200, body });
		const { queryClient } = renderRouteAtWithRouter("/w/tutors/admin/settings");
		const section = within(
			await screen.findByRole("region", { name: "Public activity page" }, ROUTE_RENDER_WAIT),
		);
		await section.findByText("On. Anyone can see it at", { exact: false }, ROUTE_RENDER_WAIT);

		const settingsKey = getWorkspacePublicActivitySettingsQueryKey({
			path: { workspaceSlug: "tutors" },
		});
		const policyKey = getPublicActivityPolicyQueryKey();
		settings.answer = { status: 503 };
		await reread(queryClient, settingsKey);
		await section.findByText("These settings may be out of date");
		const retry = section.getByRole("button", { name: "Retry" });
		const held = deferred();
		settings.hold = held.promise;
		const expectedReads = { settings: settings.count + 1, policy: policy.count };
		const user = userEvent.setup();
		retry.focus();
		try {
			await user.keyboard("{Enter}");
			await waitFor(() => expect(settings.count).toBe(expectedReads.settings));
			expect({ settings: settings.count, policy: policy.count }).toStrictEqual(expectedReads);

			policy.answer = { status: 403 };
			await reread(queryClient, policyKey);
			await waitFor(() => expect(queryClient.getQueryData(policyKey)).toBeUndefined());
			expect(queryClient.getQueryState(settingsKey)?.fetchStatus).toBe("fetching");
			expect(retry.isConnected).toBe(true);
			expect(section.getByRole("button", { name: "Retrying…" })).toBe(retry);
			expect(document.activeElement).toBe(retry);
			expect(retry.getAttribute("aria-disabled")).toBe("true");
			expect(section.queryByRole("switch", { name: "Publish the page" })).toBeNull();
		} finally {
			held.resolve();
		}

		section.getByText("You do not have access to the public activity page settings");
		await waitFor(() => expect(retry.isConnected).toBe(false));
		expect(section.queryByRole("switch", { name: "Publish the page" })).toBeNull();
	});

	it("keeps a save pending while the settings refresh", async () => {
		serveTarget();
		serveRead("*/admin/settings/public-activity", { status: 200, body: { allowed: true } });
		const body = { enabled: true, allowSearchEngines: false, contributorsWithoutAccount: false };
		const settings = serveRead("*/workspaces/tutors/public-activity", { status: 200, body });
		const writes: UpdateWorkspacePublicActivityRequest[] = [];
		const saved = deferred();
		server.use(
			http.patch<PathParams, UpdateWorkspacePublicActivityRequest>(
				"*/workspaces/tutors/public-activity",
				async ({ request }) => {
					writes.push(await request.json());
					await saved.promise;
					return HttpResponse.json({ ...body, allowSearchEngines: true });
				},
			),
		);
		const { queryClient } = renderRouteAtWithRouter("/w/tutors/admin/settings");
		const section = within(
			await screen.findByRole("region", { name: "Public activity page" }, ROUTE_RENDER_WAIT),
		);
		await section.findByText("On. Anyone can see it at", { exact: false }, ROUTE_RENDER_WAIT);

		settings.answer = { status: 503 };
		await reread(
			queryClient,
			getWorkspacePublicActivitySettingsQueryKey({ path: { workspaceSlug: "tutors" } }),
		);
		await section.findByText("These settings may be out of date");
		const held = deferred();
		settings.hold = held.promise;
		const user = userEvent.setup();
		try {
			await user.click(section.getByRole("button", { name: "Retry" }));
			await section.findByRole("button", { name: "Retrying…" });

			const searchEngines = section.getByRole("switch", { name: "Allow search engines" });
			await user.click(searchEngines);
			await waitFor(() => expect(writes).toHaveLength(1));
			await user.click(searchEngines);
			// A second press cannot repeat the save in flight.
			expect(writes).toStrictEqual([{ allowSearchEngines: true }]);
		} finally {
			saved.resolve();
			held.resolve();
		}
	});

	it("withdraws refused instance publication policy instead of showing cached public status", async () => {
		serveTarget();
		const policy = serveRead("*/admin/settings/public-activity", {
			status: 200,
			body: { allowed: true },
		});
		const { queryClient } = renderRouteAtWithRouter("/w/tutors/admin/settings");
		await screen.findByText("On. Anyone can see it at", { exact: false }, ROUTE_RENDER_WAIT);
		policy.answer = { status: 403 };
		await act(async () => {
			await queryClient.invalidateQueries({ queryKey: getPublicActivityPolicyQueryKey() });
		});
		await screen.findByText("You do not have access to the public activity page settings");
		expect(screen.queryByText("On. Anyone can see it at", { exact: false })).toBeNull();
		policy.answer = { status: 503 };
		await reread(queryClient, getPublicActivityPolicyQueryKey());
		expect(screen.queryByText("On. Anyone can see it at", { exact: false })).toBeNull();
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
				queryClient.invalidateQueries({ queryKey: listWorkspacesQueryKey() }),
				queryClient.invalidateQueries({
					queryKey: getWorkspaceQueryKey({ path: { workspaceSlug: "tutors" } }),
				}),
			]);
		});
		await screen.findByText("You do not have access to workspace settings");
		screen.getByRole("link", { name: /: back to instance workspaces$/u });
		expect(screen.queryByRole("heading", { name: "Capabilities" })).toBeNull();
		expect(screen.queryByRole("link", { name: /Review settings/u })).toBeNull();
		expect(screen.queryByRole("link", { name: "Ask Hephaestus" })).toBeNull();
		expect(otherRequests).toStrictEqual([]);
		expect(queryClient.getQueryData(listWorkspacesQueryKey())).toStrictEqual([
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
		await client.resetQueries({ queryKey: workspaceMembershipQueryOptions("acme").queryKey });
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
	const listKey = listWorkspacesQueryKey();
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
			expect(queryClient.getQueryData(getWorkspaceSupportResourcesQueryKey(ACME))).toStrictEqual(
				instanceText,
			),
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
