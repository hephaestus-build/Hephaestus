import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http, type PathParams } from "msw";
import { assert, beforeAll, describe, expect, it, onTestFinished, vi } from "vitest";
import { exampleReference, exampleWireReference } from "@/stories/integrations/test-data";

import type {
	ReviewSettings,
	ReviewSchedule,
	SetReviewScheduleEnabledRequest,
	UpdateReviewSettingsRequest,
	UpdateWorkspaceFeaturesRequest,
	WorkspaceMembership,
	WorkspaceReviewScope,
} from "@/api/types.gen";
import { workspaceSetup } from "@/areas/context/connections/hooks/setup-cache";
import { currentUser } from "@/mocks/fixtures/auth";
import { workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { workspaceListOptions } from "@/modules/organizations/workspaces/workspace-cache";
import {
	adaAccount,
	reviewBatch,
	reviewSchedule,
	reviewSettings,
} from "@/modules/reviews/triggers/review-settings-fixtures";
import { deferred } from "@/test/async";
import {
	ROUTE_RENDER_WAIT,
	renderRouteAt,
	renderRouteAtWithRouter,
	loadRouteCode,
} from "@/test/router-harness";

beforeAll(
	async () => loadRouteCode("/w/acme/admin/practices/review", "/w/acme/admin/models"),
	ROUTE_RENDER_WAIT.timeout,
);

const membership = (overrides: Partial<WorkspaceMembership>): WorkspaceMembership => ({
	account: adaAccount,
	role: "ADMIN",
	joinedAt: new Date("2026-01-01T00:00:00Z"),
	leftAt: null,
	hidden: false,
	inReviewScope: true,
	eligibleForPracticeReview: true,
	roleSource: "PROVIDER",
	...overrides,
});

const unclaimed = membership({
	role: "MEMBER",
	account: {
		id: "9",
		status: "UNCLAIMED",
		identities: [
			{
				reference: exampleReference({
					kind: "identity",
					provider: "GITLAB",
					id: "2",
					nativeLabel: "grace",
				}),
			},
		],
	},
});

/** `extra` goes first: MSW answers with the first handler that matches, so a test can override one. */
function stubWorkspace(extra: Parameters<typeof server.use>) {
	server.use(
		...extra,
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme", { practicesEnabled: true })]),
		),
		http.get("*/workspaces/:workspaceSlug/members/me", () => HttpResponse.json(membership({}))),
		http.get("*/workspaces/:workspaceSlug", () =>
			HttpResponse.json({
				id: 1,
				slug: "acme",
				displayName: "Acme",
				practicesEnabled: true,
				practiceReviewEventEnabled: true,
				practiceReviewRequestEnabled: true,
			}),
		),
		http.get("*/workspaces/:workspaceSlug/model-assignments", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/members", () =>
			HttpResponse.json({
				content: [membership({}), unclaimed],
				page: 0,
				size: 100,
				totalElements: 2,
				totalPages: 1,
			}),
		),
		http.get("*/workspaces/:workspaceSlug/practices/items", () =>
			HttpResponse.json({
				content: [
					{
						id: "101",
						kind: "github.repository",
						reference: exampleWireReference({
							kind: "github.repository",
							provider: "GITHUB",
							id: "101",
							title: "owner/repo",
						}),
					},
				],
			}),
		),
		http.get("*/workspaces/:workspaceSlug/practices/review-schedules", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/practices/review-batches", () =>
			HttpResponse.json({ content: [] }),
		),
		http.get("*/workspaces/:workspaceSlug/admin/review-settings", () =>
			HttpResponse.json(reviewSettings()),
		),
	);
}

function stubSettings(initial: ReviewSettings) {
	let settings = initial;
	const previews: WorkspaceReviewScope[] = [];
	const patches: { body: UpdateReviewSettingsRequest; etag: string | null }[] = [];
	const handlers = (widens: boolean) => [
		http.get("*/workspaces/:workspaceSlug/admin/review-settings", () =>
			HttpResponse.json(settings),
		),
		http.post<PathParams, WorkspaceReviewScope>(
			"*/workspaces/:workspaceSlug/admin/review-settings/scope-preview",
			async ({ request }) => {
				previews.push(await request.json());
				return HttpResponse.json({
					current: settings.scopeSummary,
					proposed: { ...settings.scopeSummary, selectedRepositories: 3 },
					widens,
				});
			},
		),
		http.patch<PathParams, UpdateReviewSettingsRequest>(
			"*/workspaces/:workspaceSlug/admin/review-settings",
			async ({ request }) => {
				const body = await request.json();
				patches.push({ body, etag: request.headers.get("If-Match") });
				settings = {
					...settings,
					etag: `"${patches.length}"`,
					reviewScope: body.reviewScope ?? settings.reviewScope,
					generatedPaths: { ...settings.generatedPaths, ...body.generatedPaths },
				};
				return HttpResponse.json(settings);
			},
		),
	];
	return { previews, patches, handlers };
}

/** A reader whose role in `acme` the chrome can resolve: it reads the role through the workspace list. */
function stubReaderWithRole(role: WorkspaceMembership["role"]) {
	stubWorkspace([
		http.get("*/user", () => HttpResponse.json({ ...currentUser, appRole: "APP_USER" })),
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme", { practicesEnabled: true })]),
		),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(membership({ role })),
		),
	]);
}

describe("review route", () => {
	it("keeps an instance administrator's target chrome and review origin changes scoped to that workspace", async () => {
		const changes: { slug: string; body: unknown }[] = [];
		let target = {
			workspaceSlug: "tutors",
			displayName: "Tutors",
			practicesEnabled: true,
			practiceReviewEventEnabled: true,
			practiceReviewRequestEnabled: true,
		};
		stubWorkspace([
			http.get("*/user", () => HttpResponse.json(currentUser)),
			http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
			http.get("*/workspaces/tutors/members/me", () =>
				HttpResponse.json({ status: 403 }, { status: 403 }),
			),
			http.get("*/workspaces/tutors", () => HttpResponse.json(target)),
			http.patch<PathParams, UpdateWorkspaceFeaturesRequest>(
				"*/workspaces/:workspaceSlug/features",
				async ({ params, request }) => {
					const body = await request.json();
					changes.push({ slug: String(params.workspaceSlug), body });
					target = { ...target, ...body };
					return HttpResponse.json(target);
				},
			),
		]);
		const { router, queryClient } = renderRouteAtWithRouter(
			"/w/tutors/admin/practices/review?section=automated-review",
		);
		await router.load();
		expect(router.state.location.pathname).toBe("/w/tutors/admin/practices/review");
		await screen.findByRole("heading", { name: "Reviews" }, ROUTE_RENDER_WAIT);
		await screen.findByRole("link", { name: /: back to instance workspaces$/u }, ROUTE_RENDER_WAIT);
		screen.getByText("Tutors administration");
		expect(screen.queryByRole("link", { name: "Hephaestus" })).toBeNull();
		expect(
			screen.getAllByRole("link", { name: "Settings" }).map((link) => link.getAttribute("href")),
		).toContain("/w/tutors/admin/settings");
		const automatic = await screen.findByRole(
			"switch",
			{ name: "Start from work activity" },
			ROUTE_RENDER_WAIT,
		);
		await userEvent.click(automatic);
		await waitFor(() => expect(changes).toHaveLength(1));
		expect(changes[0]).toStrictEqual({
			slug: "tutors",
			body: { practiceReviewEventEnabled: false },
		});
		await userEvent.click(screen.getByRole("switch", { name: "Start requested reviews" }));
		await waitFor(() => expect(changes).toHaveLength(2));
		expect(changes[1]).toStrictEqual({
			slug: "tutors",
			body: { practiceReviewRequestEnabled: false },
		});
		expect(target.practicesEnabled).toBe(true);
		expect(queryClient.getQueryData(workspaceListOptions().queryKey)).toStrictEqual([
			workspaceListItem("acme"),
		]);
	});

	it.each(["OWNER", "ADMIN"] as const)(
		"links a workspace %s to the missing review model",
		async (role) => {
			stubReaderWithRole(role);
			renderRouteAt("/w/acme/admin/practices/review");
			const link = await screen.findByRole("link", { name: "Open AI models" }, ROUTE_RENDER_WAIT);
			expect(link.getAttribute("href")).toBe("/w/acme/admin/models?purpose=PRACTICE_REVIEW");
		},
	);

	it("retries a lost estimate with the original dates and key and starts a fresh estimate after success", async () => {
		const sent: { key: string | null; body: string }[] = [];
		const path = "*/workspaces/:workspaceSlug/practices/review-batches";
		const record = async (request: Request) => {
			sent.push({ key: request.headers.get("Idempotency-Key"), body: await request.text() });
		};
		stubWorkspace([
			http.post(
				path,
				async ({ request }) => {
					await record(request);
					return HttpResponse.json({ status: 503 }, { status: 503 });
				},
				{ once: true },
			),
			http.post(path, async ({ request }) => {
				await record(request);
				return HttpResponse.json(reviewBatch(), { status: 201 });
			}),
		]);
		renderRouteAt("/w/acme/admin/practices/review?section=past-work");
		const estimate = await screen.findByRole(
			"button",
			{ name: "Estimate this review" },
			ROUTE_RENDER_WAIT,
		);
		for (const count of [1, 2, 3]) {
			await waitFor(() => expect(estimate.hasAttribute("disabled")).toBe(false), ROUTE_RENDER_WAIT);
			await userEvent.click(estimate);
			await waitFor(() => expect(sent).toHaveLength(count), ROUTE_RENDER_WAIT);
		}
		expect(sent[0]?.key).toMatch(/^[a-f0-9-]{36}$/u);
		expect(sent[1]).toStrictEqual(sent[0]);
		expect(sent[2]?.key).not.toBe(sent[0]?.key);
	});

	// Unmounted section elements run no hooks; a closed section must not fetch its data.
	it("asks for a section's data only once its tab is opened", async () => {
		const requested: string[] = [];
		const recorded = (path: string, body: Parameters<typeof HttpResponse.json>[0]) =>
			http.get(path, ({ request }) => {
				requested.push(new URL(request.url).pathname);
				return HttpResponse.json(body);
			});
		stubWorkspace([
			recorded("*/workspaces/:workspaceSlug/practices/review-schedules", []),
			recorded("*/workspaces/:workspaceSlug/practices/review-batches", { content: [] }),
		]);

		renderRouteAt("/w/acme/admin/practices/review?section=past-work");

		await waitFor(
			() => expect(requested.some((path) => path.endsWith("/review-batches"))).toBe(true),
			ROUTE_RENDER_WAIT,
		);
		expect(requested.some((path) => path.endsWith("/review-schedules"))).toBe(false);

		await userEvent.click(screen.getByRole("tab", { name: "Automated review" }));

		await waitFor(
			() => expect(requested.some((path) => path.endsWith("/review-schedules"))).toBe(true),
			ROUTE_RENDER_WAIT,
		);
	});

	it("opens the section a deep link names", async () => {
		stubWorkspace([]);

		renderRouteAt("/w/acme/admin/practices/review?section=past-work");

		const tab = await screen.findByRole("tab", { name: "Past work" }, ROUTE_RENDER_WAIT);
		expect(tab.getAttribute("aria-selected")).toBe("true");
		expect(screen.queryByRole("tabpanel", { name: "Automated review" })).toBeNull();
	});

	// The router scrolls to the hash once, on the first render, and never again.
	it("scrolls a cold link to the review scope heading after its settings arrive", async () => {
		const settingsArrive = deferred();
		let asked = false;
		const scrolledTo: string[] = [];
		const scroll = vi.spyOn(Element.prototype, "scrollIntoView").mockImplementation(function (
			this: Element,
		) {
			scrolledTo.push(this.id);
		});
		onTestFinished(() => scroll.mockRestore());
		stubWorkspace([
			http.get("*/workspaces/:workspaceSlug/admin/review-settings", async () => {
				asked = true;
				await settingsArrive.promise;
				return HttpResponse.json(reviewSettings());
			}),
		]);

		renderRouteAt("/w/acme/admin/practices/review?section=automated-review#review-scope-heading");
		await waitFor(() => expect(asked).toBe(true), ROUTE_RENDER_WAIT);
		settingsArrive.resolve();

		await screen.findByRole("heading", { name: "Review scope" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(scrolledTo).toContain("review-scope-heading"), ROUTE_RENDER_WAIT);
	});

	it("says that the organization turned Reviews off, and keeps the switch of the workspace", async () => {
		stubWorkspace([
			http.get("*/workspaces/:workspaceSlug/admin/review-settings", () =>
				HttpResponse.json(reviewSettings({ offForOrganization: true })),
			),
		]);
		renderRouteAt("/w/acme/admin/practices/review?section=automated-review");

		await screen.findByText("Off for the organization", undefined, ROUTE_RENDER_WAIT);
		expect(
			screen.getByRole("switch", { name: "Start practice reviews" }).getAttribute("aria-checked"),
		).toBe("true");
	});

	it("saves a selected scope with nobody in it as nobody, never as everyone", async () => {
		const settings = stubSettings(reviewSettings());
		stubWorkspace(settings.handlers(false));

		renderRouteAt("/w/acme/admin/practices/review?section=automated-review");

		await userEvent.click(
			await screen.findByRole("radio", { name: "Selected people" }, ROUTE_RENDER_WAIT),
		);
		screen.getByText("No people are selected");
		await userEvent.click(screen.getByRole("button", { name: "Review changes" }));

		const nobody = {
			people: "SELECTED",
			repositories: "ALL",
			accountIds: [],
			selectedRepositories: [],
		} satisfies WorkspaceReviewScope;
		await waitFor(() =>
			expect(settings.patches).toStrictEqual([{ body: { reviewScope: nobody }, etag: '"0"' }]),
		);
		expect(settings.previews).toStrictEqual([nobody]);
		expect(screen.queryByRole("alertdialog")).toBeNull();
	});

	it("keeps every selected repository listed and counted, saying only what its record shows", async () => {
		const settings = stubSettings(
			reviewSettings({
				reviewScope: {
					people: "ALL",
					repositories: "SELECTED",
					accountIds: [],
					selectedRepositories: [
						{ repositoryItemId: "101", baseBranches: ["main"] },
						{ repositoryItemId: "999", baseBranches: [] },
					],
				},
			}),
		);
		stubWorkspace([
			...settings.handlers(false),
			http.get("*/workspaces/:workspaceSlug/practices/items", () =>
				HttpResponse.json(
					repositoryPage(
						[repositoryItem("101", { label: "owner/retired", removedAt: "2026-09-01T00:00:00Z" })],
						{ page: 0, totalPages: 1, totalElements: 1 },
					),
				),
			),
		]);
		renderRouteAt("/w/acme/admin/practices/review?section=automated-review");

		const heading = await screen.findByRole("heading", { name: "Review scope" }, ROUTE_RENDER_WAIT);
		const scope = heading.closest("section");
		assert(scope);
		// A removed repository and one no record has are still selected, shown and counted.
		await within(scope).findByText(
			"2 selected · 3 monitored repositories",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		const removed = within(scope).getByText("owner/retired").closest('[role="listitem"]');
		const unlisted = within(scope).getByText("Repository 999").closest('[role="listitem"]');
		expect(removed?.textContent).toContain("Removed");
		expect(unlisted?.textContent).toContain("Source unavailable");
		expect(within(scope).queryByText("Not monitored")).toBeNull();
		expect(within(scope).queryByText(/no longer syncs/u)).toBeNull();
	});

	it("counts a chosen person who is past the first page of members", async () => {
		const later = membership({
			account: { ...membership({}).account, id: "101", displayName: "Later Member" },
		});
		const persisted = reviewSettings({
			reviewScope: {
				people: "SELECTED",
				repositories: "ALL",
				accountIds: ["101"],
				selectedRepositories: [],
			},
		});
		const settings = stubSettings(persisted);
		stubWorkspace([
			...settings.handlers(true),
			http.get("*/workspaces/:workspaceSlug/members", ({ request }) =>
				HttpResponse.json(twoMemberPages(pageOf(request), later)),
			),
		]);

		renderRouteAt("/w/acme/admin/practices/review?section=automated-review");

		// While members load, every chosen id counts: the name from the second page shows they all arrived.
		await screen.findByRole(
			"button",
			{ name: "Remove Later Member from the review scope" },
			ROUTE_RENDER_WAIT,
		);
		expect(screen.queryByText(/^1 of 8 eligible people/u)).not.toBeNull();
	});

	it("shows the member error with a retry when a later page of members fails", async () => {
		const persisted = reviewSettings({
			reviewScope: {
				people: "SELECTED",
				repositories: "ALL",
				accountIds: ["101"],
				selectedRepositories: [],
			},
		});
		const settings = stubSettings(persisted);
		stubWorkspace([
			...settings.handlers(true),
			http.get("*/workspaces/:workspaceSlug/members", ({ request }) =>
				secondMemberPageFails(pageOf(request)),
			),
		]);

		renderRouteAt("/w/acme/admin/practices/review?section=automated-review");

		await screen.findByText("We could not load eligible members", {}, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: /retry/iu })).not.toBeNull();
	});

	it("widens the review scope only after the preview is confirmed, with the read ETag", async () => {
		const persisted = reviewSettings({
			etag: '"7"',
			reviewScope: {
				people: "SELECTED",
				repositories: "SELECTED",
				accountIds: ["9"],
				selectedRepositories: [{ repositoryItemId: "101", baseBranches: ["main"] }],
			},
		});
		const settings = stubSettings(persisted);
		stubWorkspace(settings.handlers(true));

		const { queryClient } = renderRouteAtWithRouter(
			"/w/acme/admin/practices/review?section=automated-review",
		);
		const invalidate = vi.spyOn(queryClient, "invalidateQueries");

		await screen.findByRole(
			"button",
			{ name: "Remove grace from the review scope" },
			ROUTE_RENDER_WAIT,
		);
		await screen.findAllByText("owner/repo");

		await userEvent.click(screen.getByRole("radio", { name: "All monitored repositories" }));
		await userEvent.click(screen.getByRole("button", { name: "Review changes" }));

		const dialog = await screen.findByRole("alertdialog", {}, ROUTE_RENDER_WAIT);
		expect(settings.patches).toStrictEqual([]);
		await userEvent.click(within(dialog).getByRole("button", { name: "Widen review scope" }));

		const widened = {
			...persisted.reviewScope,
			repositories: "ALL",
		} satisfies WorkspaceReviewScope;
		await waitFor(() =>
			expect(settings.patches).toStrictEqual([{ body: { reviewScope: widened }, etag: '"7"' }]),
		);
		expect(settings.previews).toStrictEqual([widened]);
		await waitFor(() =>
			expect(invalidate).toHaveBeenCalledWith({
				queryKey: workspaceSetup("acme").queryKey,
			}),
		);
	});

	it("pauses and resumes a recurring check with the schedule's version as its ETag", async () => {
		let schedule: ReviewSchedule = reviewSchedule({ version: "3" });
		const writes: { body: SetReviewScheduleEnabledRequest; etag: string | null }[] = [];
		stubWorkspace([
			http.get("*/workspaces/:workspaceSlug/practices/review-schedules", () =>
				HttpResponse.json([schedule]),
			),
			http.patch<PathParams, SetReviewScheduleEnabledRequest>(
				"*/workspaces/:workspaceSlug/practices/review-schedules/:scheduleId",
				async ({ request }) => {
					const body = await request.json();
					writes.push({ body, etag: request.headers.get("If-Match") });
					schedule = {
						...schedule,
						enabled: body.enabled === true,
						version: String(Number(schedule.version) + 1),
					};
					return HttpResponse.json(schedule);
				},
			),
		]);

		renderRouteAt("/w/acme/admin/practices/review?section=automated-review");

		await userEvent.click(
			await screen.findByRole("button", { name: "Pause checking code changes" }, ROUTE_RENDER_WAIT),
		);
		await userEvent.click(
			await screen.findByRole(
				"button",
				{ name: "Resume checking code changes" },
				ROUTE_RENDER_WAIT,
			),
		);

		await waitFor(() =>
			expect(writes).toStrictEqual([
				{ body: { enabled: false }, etag: '"3"' },
				{ body: { enabled: true }, etag: '"4"' },
			]),
		);
	});

	it("deletes a recurring check only after the reader confirms, with its version as the ETag", async () => {
		let schedules: ReviewSchedule[] = [reviewSchedule({ version: "5" })];
		const deletes: (string | null)[] = [];
		stubWorkspace([
			http.get("*/workspaces/:workspaceSlug/practices/review-schedules", () =>
				HttpResponse.json(schedules),
			),
			http.delete(
				"*/workspaces/:workspaceSlug/practices/review-schedules/:scheduleId",
				({ request }) => {
					deletes.push(request.headers.get("If-Match"));
					schedules = [];
					return new HttpResponse(null, { status: 204 });
				},
			),
		]);
		renderRouteAt("/w/acme/admin/practices/review?section=automated-review");
		const user = userEvent.setup();

		await user.click(
			await screen.findByRole(
				"button",
				{ name: "Delete the recurring check on code changes" },
				ROUTE_RENDER_WAIT,
			),
		);
		const dialog = await screen.findByRole("alertdialog", {
			name: "Delete the recurring check on code changes?",
		});
		expect(deletes).toStrictEqual([]);

		await user.click(within(dialog).getByRole("button", { name: "Delete recurring check" }));

		await waitFor(() => expect(deletes).toStrictEqual(['"5"']));
		await screen.findByText("Nothing is checked on a schedule", undefined, ROUTE_RENDER_WAIT);
	});

	it("saves and clears generated patterns through the settings API with its ETag", async () => {
		const settings = stubSettings(reviewSettings({ generatedPaths: { "101": ["old/**"] } }));
		stubWorkspace(settings.handlers(false));

		renderRouteAt("/w/acme/admin/practices/review?section=automated-review");
		const input = await screen.findByRole("textbox", { name: "owner/repo" }, ROUTE_RENDER_WAIT);
		expect(input).toHaveProperty("value", "old/**");
		await userEvent.clear(input);
		await userEvent.type(input, "generated/**");
		await userEvent.click(
			screen.getByRole("button", { name: "Save generated paths for owner/repo" }),
		);
		await waitFor(
			() =>
				expect(settings.patches).toStrictEqual([
					{ body: { generatedPaths: { "101": ["generated/**"] } }, etag: '"0"' },
				]),
			ROUTE_RENDER_WAIT,
		);
		await waitFor(() =>
			expect(
				screen.getByRole("button", { name: "Save generated paths for owner/repo" }),
			).toHaveProperty("disabled", true),
		);
		await userEvent.clear(input);
		await userEvent.click(
			screen.getByRole("button", { name: "Save generated paths for owner/repo" }),
		);
		await waitFor(() =>
			expect(settings.patches[1]).toStrictEqual({
				body: { generatedPaths: { "101": [] } },
				etag: '"1"',
			}),
		);
	});
	it("keeps same-label repository patterns separate through item-ID writes, reset and a refused save", async () => {
		const settings = stubSettings(
			reviewSettings({ generatedPaths: { "101": ["first/**"], "102": ["second/**"] } }),
		);
		stubWorkspace([
			...settings.handlers(false),
			http.get("*/workspaces/:workspaceSlug/practices/items", () =>
				HttpResponse.json(
					repositoryPage(
						["101", "102"].map((id) => repositoryItem(id, { label: "Repository", unnamed: true })),
						{ page: 0, totalPages: 1, totalElements: 2 },
					),
				),
			),
		]);
		renderRouteAt("/w/acme/admin/practices/review?section=automated-review");
		// No repository record names either item, so each is named by its item ID, not "Repository" twice.
		const first = await screen.findByRole("textbox", { name: "Repository 101" }, ROUTE_RENDER_WAIT);
		const second = screen.getByRole("textbox", { name: "Repository 102" });
		expect(first).toHaveProperty("value", "first/**");
		expect(second).toHaveProperty("value", "second/**");
		await userEvent.clear(first);
		await userEvent.type(first, "updated/**");
		const saveFirst = screen.getByRole("button", {
			name: "Save generated paths for Repository 101",
		});
		await userEvent.click(saveFirst);
		await waitFor(() =>
			expect(settings.patches).toStrictEqual([
				{ body: { generatedPaths: { "101": ["updated/**"] } }, etag: '"0"' },
			]),
		);
		await waitFor(() => expect(saveFirst).toHaveProperty("disabled", true));
		expect(second).toHaveProperty("value", "second/**");
		await userEvent.clear(first);
		await userEvent.click(saveFirst);
		await waitFor(() =>
			expect(settings.patches[1]).toStrictEqual({
				body: { generatedPaths: { "101": [] } },
				etag: '"1"',
			}),
		);
		await waitFor(() => expect(saveFirst).toHaveProperty("disabled", true));
		expect(first).toHaveProperty("value", "");
		expect(second).toHaveProperty("value", "second/**");
		server.use(
			http.patch("*/workspaces/:workspaceSlug/admin/review-settings", () =>
				HttpResponse.json(
					{ status: 400, detail: "Select a repository this workspace monitors." },
					{ status: 400 },
				),
			),
		);
		await userEvent.type(first, "unsaved/**");
		await userEvent.click(saveFirst);
		await screen.findByText("We could not save generated paths. Check the patterns and try again.");
		expect(first).toHaveProperty("value", "unsaved/**");
		expect(second).toHaveProperty("value", "second/**");
		expect(saveFirst).toHaveProperty("disabled", false);
	});

	it("loads the next page of repositories on request and marks a removed one", async () => {
		const settings = stubSettings(reviewSettings({ generatedPaths: {} }));
		const pages: string[] = [];
		stubWorkspace([
			...settings.handlers(false),
			http.get("*/workspaces/:workspaceSlug/practices/items", ({ request }) => {
				const page = pageOf(request);
				pages.push(page);
				return HttpResponse.json(twoRepositoryPages(page));
			}),
		]);
		renderRouteAt("/w/acme/admin/practices/review?section=automated-review");
		await screen.findByText("1 of 2 repositories loaded", { exact: false }, ROUTE_RENDER_WAIT);
		await userEvent.click(screen.getByRole("button", { name: "Show more repositories" }));

		await screen.findByRole(
			"button",
			{ name: /Generated paths for owner\/retired.*Removed/u },
			ROUTE_RENDER_WAIT,
		);
		expect(pages).toStrictEqual(["0", "1"]);
		screen.getByRole("button", { name: "Generated paths for owner/current" });
		screen.getByText(/Removed/u);
		expect(screen.queryByRole("button", { name: "Show more repositories" })).toBeNull();
	});
});

function repositoryItem(id: string, fields: { label: string; unnamed?: true; removedAt?: string }) {
	return {
		id,
		kind: "github.repository",
		reference: fields.unnamed
			? { availability: "UNAVAILABLE" }
			: exampleWireReference({
					provider: "GITHUB",
					kind: "github.repository",
					id,
					title: fields.label,
					availability: fields.removedAt == null ? "AVAILABLE" : "REMOVED",
				}),
		removedAt: fields.removedAt,
	};
}

function repositoryPage(
	content: readonly ReturnType<typeof repositoryItem>[],
	page: { page: number; totalPages: number; totalElements: number },
) {
	return { content, ...page, size: 100 };
}

/** A current repository on the first page and a removed one on the second. */
function twoRepositoryPages(page: string) {
	return page === "0"
		? repositoryPage([repositoryItem("101", { label: "owner/current" })], {
				page: 0,
				totalPages: 2,
				totalElements: 2,
			})
		: repositoryPage(
				[repositoryItem("102", { label: "owner/retired", removedAt: "2026-09-01T00:00:00Z" })],
				{ page: 1, totalPages: 2, totalElements: 2 },
			);
}

/** Two pages of one member each: the chosen person is on the second. */
function twoMemberPages(page: string, later: WorkspaceMembership) {
	const first = page === "0";
	return {
		content: [first ? unclaimed : later],
		page: first ? 0 : 1,
		size: 1,
		totalElements: 2,
		totalPages: 2,
	};
}

/** The first page of members loads and names a second; the second fails. */
function secondMemberPageFails(page: string) {
	return page === "0"
		? HttpResponse.json(twoMemberPages("0", membership({})))
		: HttpResponse.json({ status: 500 }, { status: 500 });
}

/** The page a list read asks for; the first when it names none. */
function pageOf(request: Request): string {
	return new URL(request.url).searchParams.get("page") ?? "0";
}

const openPastWork = () => renderRouteAt("/w/acme/admin/practices/review?section=past-work");

describe("reviews of past work", () => {
	const batches = "*/workspaces/:workspaceSlug/practices/review-batches";
	const listing = (...content: ReturnType<typeof reviewBatch>[]) =>
		http.get(batches, ({ request }) =>
			HttpResponse.json(
				new URL(request.url).searchParams.get("origin") === "BACKFILL"
					? { content, totalElements: content.length + 1 }
					: { content: [] },
			),
		);

	it("claims no history and starts nothing while the first read fails", async () => {
		stubWorkspace([http.get(batches, () => HttpResponse.json({ status: 500 }, { status: 500 }))]);
		openPastWork();

		await screen.findByText("We could not load reviews of past work", {}, ROUTE_RENDER_WAIT);

		const estimate = screen.getByRole("button", { name: "Estimate this review" });
		expect(estimate.hasAttribute("disabled")).toBe(true);
		expect(screen.queryByText("No past work reviewed yet")).toBeNull();
	});

	it("lets an estimate that matched no work only be discarded", async () => {
		const batch = reviewBatch({ estimatedItems: 0, estimatedCostUsd: null });
		const writes: unknown[] = [];
		stubWorkspace([
			listing(batch),
			http.all(`${batches}/:batchId/*`, async ({ request }) => {
				writes.push([await request.json(), request.headers.get("If-Match")]);
				return HttpResponse.json({ ...batch, status: "CANCELLED" });
			}),
		]);
		openPastWork();

		const discard = await screen.findByRole(
			"button",
			{ name: "Discard estimate" },
			ROUTE_RENDER_WAIT,
		);
		screen.getByText("Unknown");
		expect(screen.getByRole("button", { name: "Nothing to review" }).hasAttribute("disabled")).toBe(
			true,
		);
		await userEvent.click(discard);

		await screen.findByText("Review of past work stopped", {}, ROUTE_RENDER_WAIT);
		expect(writes).toStrictEqual([[{ status: "CANCELLED" }, batch.etag]]);
	});

	it.each([
		["PAUSED_BY_ADMIN", /A workspace admin paused this review/u],
		["BUDGET_EXHAUSTED", /monthly AI budget/u],
		["REVIEW_MODEL_UNBOUND", /no review model that can run/u],
		["WORKSPACE_UNAVAILABLE", /Practice reviews are off/u],
	] as const)("says why a review paused for %s waits", async (pauseReason, why) => {
		stubWorkspace([listing(reviewBatch({ status: "PAUSED", pauseReason }))]);
		openPastWork();

		await screen.findByText(why, {}, ROUTE_RENDER_WAIT);
		screen.getByRole("button", { name: "Resume" });
	});

	it("counts what a running review could not read, and says when a pause was refused", async () => {
		const batch = reviewBatch({
			status: "RUNNING",
			submittedCount: 40,
			failedCount: 2,
			skippedCount: 3,
		});
		stubWorkspace([
			listing(batch),
			http.all(`${batches}/:batchId/*`, () => HttpResponse.json({ status: 412 }, { status: 412 })),
		]);
		openPastWork();

		await userEvent.click(await screen.findByRole("button", { name: "Pause" }, ROUTE_RENDER_WAIT));

		screen.getByText(/2 could not be read, so were not reviewed/u);
		screen.getByText("3 skipped. 3 with no recorded reason.");
		await screen.findByText("We could not update this review of past work");
	});

	it("separates a stopped review from a finished one and names what it leaves out", async () => {
		stubWorkspace([
			listing(
				reviewBatch({ status: "COMPLETED", submittedCount: 5, failedCount: 1 }),
				reviewBatch({ id: "b", status: "CANCELLED", submittedCount: 1 }),
			),
		]);
		openPastWork();

		await screen.findByText(
			/^Reviewed 5 code changes\. 1 could not be read/u,
			{},
			ROUTE_RENDER_WAIT,
		);
		screen.getByText("Stopped after reviewing 1 code change.");
		screen.getByText(/1 older review is not listed/u);
	});
});
