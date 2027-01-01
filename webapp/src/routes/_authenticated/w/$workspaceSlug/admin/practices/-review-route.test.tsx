import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http, type PathParams } from "msw";
import { assert, beforeAll, describe, expect, it, onTestFinished, vi } from "vitest";
import { exampleReference, exampleWireReference } from "@/stories/integrations/test-data";

import { listWorkspacesQueryKey } from "@/api/@tanstack/react-query.gen";
import type {
	FeedbackSettings,
	PracticeGroup,
	ReviewSettings,
	PracticeSettings,
	ReviewSchedule,
	SetFeedbackModeRequest,
	SetReviewScheduleEnabledRequest,
	UpdateFeedbackSettingsRequest,
	UpdateReviewSettingsRequest,
	UpdatePracticeSettingsRequest,
	UpdateWorkspaceFeaturesRequest,
	WorkspaceMembership,
	WorkspaceReviewScope,
} from "@/api/types.gen";
import { buildFeedbackModeFixture } from "@/areas/learning/catalog/adoption/admin/practice-feedback-mode/fixtures";
import {
	adaAccount,
	feedbackSettings,
	practiceSettings,
	reviewBatch,
	reviewSchedule,
	reviewSettings,
} from "@/areas/learning/catalog/adoption/admin/review/fixtures";
import { currentUser } from "@/mocks/fixtures/auth";
import { workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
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

const fixture = buildFeedbackModeFixture({
	workspaceDefault: "AUTOMATIC",
	groups: [
		{
			slug: "hygiene",
			name: "Hygiene",
			practices: [{ name: "States the motivation" }, { name: "Links the issue", override: "OFF" }],
		},
	],
});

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
		http.get("*/workspaces/:workspaceSlug/feedback-settings", () =>
			HttpResponse.json(fixture.feedbackSettings),
		),
		http.get("*/workspaces/:workspaceSlug/practice-settings", () =>
			HttpResponse.json(fixture.practiceSettings),
		),
		http.get("*/workspaces/:workspaceSlug/practices/feedback-modes", () =>
			HttpResponse.json(fixture.rollup),
		),
		http.get("*/workspaces/:workspaceSlug/practice-groups", () =>
			HttpResponse.json(fixture.groups),
		),
		http.get("*/workspaces/:workspaceSlug/practices", () => HttpResponse.json(fixture.practices)),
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

function stubSending(initial: FeedbackSettings) {
	let settings = initial;
	const patches: { body: UpdateFeedbackSettingsRequest; etag: string | null }[] = [];
	const handlers = [
		http.get("*/workspaces/:workspaceSlug/feedback-settings", () => HttpResponse.json(settings)),
		http.patch<PathParams, UpdateFeedbackSettingsRequest>(
			"*/workspaces/:workspaceSlug/feedback-settings",
			async ({ request }) => {
				const body = await request.json();
				patches.push({ body, etag: request.headers.get("If-Match") });
				settings = {
					etag: `"${patches.length}"`,
					deliveryStatus: body.deliveryStatus ?? settings.deliveryStatus,
				};
				return HttpResponse.json(settings);
			},
		),
	];
	return { patches, handlers };
}

async function openPractice(name: string): Promise<HTMLElement> {
	const group = await screen.findByRole("button", { name: /^Hygiene/u }, ROUTE_RENDER_WAIT);
	if (group.getAttribute("aria-expanded") !== "true") {
		await userEvent.click(group);
	}
	const label = await screen.findByText(name);
	const row = label.closest("li");
	assert(row instanceof HTMLElement, "Practice row not rendered");
	return row;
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
		expect(queryClient.getQueryData(listWorkspacesQueryKey())).toStrictEqual([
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

	it("answers 'what is this workspace doing' from the rollup rather than from the rows", async () => {
		stubWorkspace([]);

		renderRouteAt("/w/acme/admin/practices/review");

		await screen.findByRole("heading", { name: "Reviews" }, ROUTE_RENDER_WAIT);
		await screen.findByRole("button", { name: /^Hygiene/u }, ROUTE_RENDER_WAIT);

		screen.getByText("2 practices: 1 set to off and 1 set to automatic. 1 practice set by hand.");
		expect(screen.queryByText("States the motivation")).toBeNull();
	});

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
			recorded("*/workspaces/:workspaceSlug/practices/feedback-modes", fixture.rollup),
			recorded("*/workspaces/:workspaceSlug/practices/review-batches", { content: [] }),
		]);

		renderRouteAt("/w/acme/admin/practices/review?section=past-work");

		await waitFor(
			() => expect(requested.some((path) => path.endsWith("/review-batches"))).toBe(true),
			ROUTE_RENDER_WAIT,
		);
		expect(requested.some((path) => path.endsWith("/feedback-modes"))).toBe(false);

		await userEvent.click(screen.getByRole("tab", { name: "Feedback mode" }));

		await waitFor(
			() => expect(requested.some((path) => path.endsWith("/feedback-modes"))).toBe(true),
			ROUTE_RENDER_WAIT,
		);
	});

	it("opens the section a deep link names", async () => {
		stubWorkspace([]);

		renderRouteAt("/w/acme/admin/practices/review?section=past-work");

		const tab = await screen.findByRole("tab", { name: "Past work" }, ROUTE_RENDER_WAIT);
		expect(tab.getAttribute("aria-selected")).toBe("true");
		expect(screen.queryByRole("tabpanel", { name: "Feedback mode" })).toBeNull();
	});

	it("opens sending feedback in the Feedback mode section that a link names, and saves it there", async () => {
		const sending = stubSending(feedbackSettings());
		stubWorkspace(sending.handlers);

		renderRouteAt("/w/acme/admin/practices/review?section=feedback-mode#feedback-delivery-heading");

		const panel = await screen.findByRole("tabpanel", { name: "Feedback mode" }, ROUTE_RENDER_WAIT);
		await within(panel).findByRole("heading", { name: "Sending feedback" }, ROUTE_RENDER_WAIT);
		await userEvent.click(within(panel).getByRole("switch", { name: "Send feedback" }));
		await waitFor(() =>
			expect(sending.patches).toStrictEqual([{ body: { deliveryStatus: "PAUSED" }, etag: '"0"' }]),
		);
	});

	it.each([
		{ status: 200, mode: "OFF", selected: "Off", notice: "Review settings updated" },
		{
			status: 500,
			mode: "AUTOMATIC",
			selected: "Automatic",
			notice: "We could not update the workspace default",
		},
	] as const)(
		"keeps the workspace feedback mode selected until the new mode is saved ($status)",
		async ({ status, mode, selected, notice }) => {
			vi.useFakeTimers({ shouldAdvanceTime: true });
			onTestFinished(() => {
				vi.useRealTimers();
			});
			const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
			let settings = practiceSettings();
			const response = deferred();
			const writes: unknown[] = [];
			stubWorkspace([
				http.get("*/workspaces/:workspaceSlug/practice-settings", () =>
					HttpResponse.json(settings),
				),
				http.patch("*/workspaces/:workspaceSlug/practice-settings", async ({ request }) => {
					writes.push(await request.json());
					await response.promise;
					settings = { ...settings, defaultFeedbackMode: mode, defaultFeedbackModeOverride: mode };
					return HttpResponse.json(settings, { status });
				}),
			]);
			renderRouteAt("/w/acme/admin/practices/review");
			const radios = within(
				await screen.findByRole(
					"radiogroup",
					{ name: "Workspace feedback mode" },
					ROUTE_RENDER_WAIT,
				),
			);
			const off = radios.getByRole("radio", { name: "Off" });
			try {
				await user.click(off);
				await waitFor(() => expect(writes).toStrictEqual([{ defaultFeedbackMode: "OFF" }]));
				await vi.advanceTimersByTimeAsync(1000);
				expect(radios.getByRole("radio", { name: "Automatic", checked: true })).not.toBeNull();
				expect(off.getAttribute("aria-disabled")).toBe("true");
				await user.click(off);
			} finally {
				response.resolve();
			}
			await screen.findByText(notice);
			await radios.findByRole("radio", { name: selected, checked: true });
			expect(writes).toHaveLength(1);
		},
	);

	it.each([
		{ status: 200, deliveryStatus: "PAUSED", notice: "Review settings updated" },
		{
			status: 500,
			deliveryStatus: "ACTIVE",
			notice: "We could not update the settings for sending feedback",
		},
	] as const)(
		"keeps sending feedback on until the pause is saved ($status)",
		async ({ status, deliveryStatus, notice }) => {
			let settings = feedbackSettings();
			const response = deferred();
			const save = vi.fn();
			stubWorkspace([
				http.get("*/workspaces/:workspaceSlug/feedback-settings", () =>
					HttpResponse.json(settings),
				),
				http.patch("*/workspaces/:workspaceSlug/feedback-settings", async ({ request }) => {
					save(await request.json());
					await response.promise;
					settings = { ...settings, deliveryStatus };
					return HttpResponse.json(settings, { status });
				}),
			]);
			renderRouteAt("/w/acme/admin/practices/review");
			const toggle = await screen.findByRole(
				"switch",
				{ name: "Send feedback" },
				ROUTE_RENDER_WAIT,
			);
			try {
				await userEvent.click(toggle);
				await waitFor(() => expect(save).toHaveBeenCalledWith({ deliveryStatus: "PAUSED" }));
				expect(toggle.getAttribute("aria-checked")).toBe("true");
			} finally {
				response.resolve();
			}
			await screen.findByText(notice);
			await waitFor(() =>
				expect(toggle.getAttribute("aria-checked")).toBe(String(deliveryStatus === "ACTIVE")),
			);
		},
	);

	it.each([
		["fails", () => HttpResponse.json({ status: 500 }, { status: 500 })],
		["is still loading", async () => deferred<Response>().promise],
	])("pauses and resumes sending while the practice list %s", async (_, rollup) => {
		const sending = stubSending(feedbackSettings());
		stubWorkspace([
			...sending.handlers,
			http.get("*/workspaces/:workspaceSlug/practices/feedback-modes", rollup),
		]);

		renderRouteAt("/w/acme/admin/practices/review");

		const send = await screen.findByRole("switch", { name: "Send feedback" }, ROUTE_RENDER_WAIT);
		await userEvent.click(send);
		await waitFor(() => expect(send.getAttribute("aria-checked")).toBe("false"));
		await waitFor(() => expect(send.getAttribute("aria-disabled")).not.toBe("true"));
		await userEvent.click(send);
		await waitFor(() =>
			expect(sending.patches).toStrictEqual([
				{ body: { deliveryStatus: "PAUSED" }, etag: '"0"' },
				{ body: { deliveryStatus: "ACTIVE" }, etag: '"1"' },
			]),
		);
		expect(screen.queryByRole("radiogroup", { name: "Feedback mode for Hygiene" })).toBeNull();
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

	it("keeps sending feedback out of the Automated review section", async () => {
		stubWorkspace([]);

		renderRouteAt("/w/acme/admin/practices/review?section=automated-review");

		await screen.findByRole("heading", { name: "Review scope" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("heading", { name: "Sending feedback" })).toBeNull();
		expect(screen.queryByRole("switch", { name: "Send feedback" })).toBeNull();
	});

	it.each([
		["the workspace default", "*/workspaces/:workspaceSlug/practice-settings"],
		["the setting for sending", "*/workspaces/:workspaceSlug/feedback-settings"],
	])("says that the review settings did not load when %s fails", async (_, path) => {
		stubWorkspace([http.get(path, () => HttpResponse.json({ status: 500 }, { status: 500 }))]);

		renderRouteAt("/w/acme/admin/practices/review");

		await screen.findByText("We could not load the review settings", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("radiogroup", { name: "Workspace feedback mode" })).toBeNull();
	});

	// Null restores inheritance; Off is an explicit choice and cannot serve as reset.
	it("overrides a practice's feedback mode and makes it inherit again with an explicit null", async () => {
		const bodies: SetFeedbackModeRequest[] = [];
		stubWorkspace([
			http.patch<PathParams, SetFeedbackModeRequest>(
				"*/workspaces/:workspaceSlug/practices/:practiceSlug/feedback-mode",
				async ({ request, params }) => {
					bodies.push(await request.json());
					const practice = fixture.practices.find(
						(candidate) => candidate.slug === params.practiceSlug,
					);
					return HttpResponse.json(practice);
				},
			),
		]);

		renderRouteAt("/w/acme/admin/practices/review");

		const inherited = await openPractice("States the motivation");
		await userEvent.click(within(inherited).getByRole("radio", { name: "Off" }));
		await waitFor(() =>
			expect(bodies).toStrictEqual([{ feedbackMode: "OFF", workCopyEnabled: null }]),
		);

		const overridden = await openPractice("Links the issue");
		await userEvent.click(
			within(overridden).getByRole("button", {
				name: "Use the default feedback mode for Links the issue",
			}),
		);
		await waitFor(() =>
			expect(bodies[1]).toStrictEqual({ feedbackMode: null, workCopyEnabled: true }),
		);
	});

	it("overrides a group's feedback mode and makes it inherit again", async () => {
		const bodies: SetFeedbackModeRequest[] = [];
		const [hygiene] = fixture.groups;
		assert(hygiene);
		const answers: PracticeGroup[] = [
			{
				...hygiene,
				feedbackMode: {
					effective: "OFF",
					override: "OFF",
					source: "GROUP",
					workCopyEnabled: true,
					workCopyInEffect: true,
				},
			},
			hygiene,
		];
		let group = hygiene;
		stubWorkspace([
			http.patch<PathParams, SetFeedbackModeRequest>(
				"*/workspaces/:workspaceSlug/practice-groups/:groupSlug/feedback-mode",
				async ({ request }) => {
					bodies.push(await request.json());
					const answer = answers[bodies.length - 1];
					assert(answer, "No answer for this write");
					group = answer;
					return HttpResponse.json(group);
				},
			),
			http.get("*/workspaces/:workspaceSlug/practice-groups", () => HttpResponse.json([group])),
		]);

		renderRouteAt("/w/acme/admin/practices/review");

		const ladder = await screen.findByRole(
			"radiogroup",
			{ name: "Feedback mode for Hygiene" },
			ROUTE_RENDER_WAIT,
		);
		await userEvent.click(within(ladder).getByRole("radio", { name: "Off" }));
		await waitFor(() =>
			expect(bodies).toStrictEqual([{ feedbackMode: "OFF", workCopyEnabled: null }]),
		);

		await userEvent.click(
			await screen.findByRole(
				"button",
				{ name: "Use the default feedback mode for Hygiene" },
				ROUTE_RENDER_WAIT,
			),
		);
		await waitFor(() =>
			expect(bodies[1]).toStrictEqual({ feedbackMode: null, workCopyEnabled: true }),
		);
	});

	it("turns posting on the work on for the workspace", async () => {
		const bodies: UpdatePracticeSettingsRequest[] = [];
		let settings: PracticeSettings = practiceSettings({ workCopyEnabled: false });
		stubWorkspace([
			http.get("*/workspaces/:workspaceSlug/practice-settings", () => HttpResponse.json(settings)),
			http.patch<PathParams, UpdatePracticeSettingsRequest>(
				"*/workspaces/:workspaceSlug/practice-settings",
				async ({ request }) => {
					bodies.push(await request.json());
					settings = { ...settings, workCopyEnabled: true };
					return HttpResponse.json(settings);
				},
			),
		]);

		renderRouteAt("/w/acme/admin/practices/review?section=feedback-mode");

		const control = await screen.findByRole(
			"switch",
			{ name: "Post on the work for the workspace" },
			ROUTE_RENDER_WAIT,
		);
		expect(control.getAttribute("aria-checked")).toBe("false");
		await userEvent.click(control);
		await waitFor(() => expect(control.getAttribute("aria-checked")).toBe("true"));
		expect(bodies).toStrictEqual([{ workCopyEnabled: true }]);
	});

	it.each([
		{
			refused: "the workspace default",
			modeStatus: 412,
			// Another admin chose Automatic after this page loaded.
			storedMode: "AUTOMATIC",
			mode: "Automatic",
			sendingStatus: 200,
			storedStatus: "PAUSED",
			sending: "false",
			notice: "The workspace default changed elsewhere",
		},
		{
			refused: "sending feedback",
			modeStatus: 200,
			storedMode: "OFF",
			mode: "Off",
			sendingStatus: 412,
			storedStatus: "ACTIVE",
			sending: "true",
			notice: "The settings for sending feedback changed elsewhere",
		},
	] as const)(
		"says that only $refused was refused, and keeps the other save",
		async ({ modeStatus, storedMode, mode, sendingStatus, storedStatus, sending, notice }) => {
			let practice = practiceSettings();
			let feedback = feedbackSettings();
			const modeSent = deferred();
			const sendingSent = deferred();
			stubWorkspace([
				http.get("*/workspaces/:workspaceSlug/practice-settings", () =>
					HttpResponse.json(practice),
				),
				http.get("*/workspaces/:workspaceSlug/feedback-settings", () =>
					HttpResponse.json(feedback),
				),
				// Neither save is answered before the other one is sent.
				http.patch("*/workspaces/:workspaceSlug/practice-settings", async () => {
					modeSent.resolve();
					await sendingSent.promise;
					practice = practiceSettings({
						etag: '"1"',
						defaultFeedbackMode: storedMode,
						defaultFeedbackModeOverride: storedMode,
					});
					return HttpResponse.json({ ...practice, status: modeStatus }, { status: modeStatus });
				}),
				http.patch("*/workspaces/:workspaceSlug/feedback-settings", async () => {
					sendingSent.resolve();
					await modeSent.promise;
					feedback = feedbackSettings({ deliveryStatus: storedStatus });
					return HttpResponse.json(
						{ ...feedback, status: sendingStatus },
						{ status: sendingStatus },
					);
				}),
			]);
			renderRouteAt("/w/acme/admin/practices/review");
			const ladder = await screen.findByRole(
				"radiogroup",
				{ name: "Workspace feedback mode" },
				ROUTE_RENDER_WAIT,
			);
			const send = screen.getByRole("switch", { name: "Send feedback" });

			await userEvent.click(within(ladder).getByRole("radio", { name: "Off" }));
			await userEvent.click(send);

			await screen.findByText(notice);
			await screen.findByText("Review settings updated");
			await waitFor(() =>
				expect(screen.queryByText("Not chosen yet, so Automatic applies.")).toBeNull(),
			);
			await within(ladder).findByRole("radio", { name: mode, checked: true });
			await waitFor(() => expect(send.getAttribute("aria-checked")).toBe(sending));
		},
	);

	it("saves a practice's choice about posting on the work with the mode it shows", async () => {
		const bodies: SetFeedbackModeRequest[] = [];
		stubWorkspace([
			http.patch<PathParams, SetFeedbackModeRequest>(
				"*/workspaces/:workspaceSlug/practices/:practiceSlug/feedback-mode",
				async ({ request, params }) => {
					bodies.push(await request.json());
					return HttpResponse.json(
						fixture.practices.find((candidate) => candidate.slug === params.practiceSlug),
					);
				},
			),
		]);

		renderRouteAt("/w/acme/admin/practices/review");

		const row = await openPractice("States the motivation");
		const control = within(row).getByRole("switch", {
			name: "Post on the work for States the motivation",
		});
		expect(control.getAttribute("aria-checked")).toBe("true");
		await userEvent.click(control);
		await waitFor(() =>
			expect(bodies).toStrictEqual([{ feedbackMode: "AUTOMATIC", workCopyEnabled: false }]),
		);
	});

	it("saves a group's choice about posting on the work with the mode it shows", async () => {
		const bodies: SetFeedbackModeRequest[] = [];
		const [hygiene] = fixture.groups;
		assert(hygiene);
		stubWorkspace([
			http.patch<PathParams, SetFeedbackModeRequest>(
				"*/workspaces/:workspaceSlug/practice-groups/:groupSlug/feedback-mode",
				async ({ request }) => {
					bodies.push(await request.json());
					return HttpResponse.json(hygiene);
				},
			),
		]);

		renderRouteAt("/w/acme/admin/practices/review");

		await userEvent.click(
			await screen.findByRole(
				"switch",
				{ name: "Post on the work for Hygiene" },
				ROUTE_RENDER_WAIT,
			),
		);
		await waitFor(() =>
			expect(bodies).toStrictEqual([{ feedbackMode: "AUTOMATIC", workCopyEnabled: false }]),
		);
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

		renderRouteAt("/w/acme/admin/practices/review?section=automated-review");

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

it("starts with fresh choices when switching between cached workspaces", async () => {
	stubWorkspace([]);
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme"), workspaceListItem("other")]),
		),
	);
	const { router } = renderRouteAtWithRouter("/w/other/admin/practices/review");
	const change = async (workspaceSlug: string) => {
		await act(async () => {
			await router.navigate({
				to: "/w/$workspaceSlug/admin/practices/review",
				params: { workspaceSlug },
			});
		});
	};
	await screen.findByRole("button", { name: /^Hygiene/u }, ROUTE_RENDER_WAIT);
	await change("acme");
	await screen.findByRole("button", { name: /^Hygiene/u }, ROUTE_RENDER_WAIT);
	await openPractice("States the motivation");
	await userEvent.click(screen.getByRole("checkbox", { name: "Select States the motivation" }));
	await screen.findByText("1 practice selected");
	await change("other");
	expect(screen.queryByText("1 practice selected")).toBeNull();
});

const selectHygiene = async () => {
	await userEvent.click(
		await screen.findByRole("button", { name: /^Hygiene/u }, ROUTE_RENDER_WAIT),
	);
	await userEvent.click(screen.getByRole("button", { name: "Select all 2 practices in Hygiene" }));
};

const change = async (item: string) => {
	await userEvent.click(screen.getByRole("button", { name: "Change selected practices" }));
	await userEvent.click(await screen.findByRole("menuitem", { name: item }));
	return screen.findByRole("alertdialog");
};

const openPastWork = () => renderRouteAt("/w/acme/admin/practices/review?section=past-work");

describe("feedback mode, changes to many at once", () => {
	it("saves nothing when the reader cancels Automatic for the workspace or a group", async () => {
		const writes: string[] = [];
		stubWorkspace([
			http.patch("*/workspaces/:workspaceSlug/*", ({ request }) => {
				writes.push(request.url);
				return HttpResponse.json({ status: 503 }, { status: 503 });
			}),
			http.get("*/workspaces/:workspaceSlug/practice-settings", () =>
				HttpResponse.json({ ...fixture.practiceSettings, defaultFeedbackMode: "OFF" }),
			),
		]);
		renderRouteAt("/w/acme/admin/practices/review");
		const ladder = await screen.findByRole(
			"radiogroup",
			{ name: "Workspace feedback mode" },
			ROUTE_RENDER_WAIT,
		);

		await userEvent.click(within(ladder).getByRole("radio", { name: "Automatic" }));
		const dialog = await screen.findByRole("alertdialog");
		await userEvent.click(within(dialog).getByRole("button", { name: "Cancel" }));

		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
		expect(writes).toStrictEqual([]);
	});

	it("keeps sending feedback usable when the practices cannot be read", async () => {
		const sending = stubSending(feedbackSettings());
		stubWorkspace([
			...sending.handlers,
			http.get("*/workspaces/:workspaceSlug/practices", () =>
				HttpResponse.json({ status: 500 }, { status: 500 }),
			),
		]);
		renderRouteAt("/w/acme/admin/practices/review");

		await screen.findByText("We could not load the practices", {}, ROUTE_RENDER_WAIT);
		await userEvent.click(screen.getByRole("switch", { name: "Send feedback" }));

		await waitFor(() => expect(sending.patches).toHaveLength(1));
	});

	it("asks once for all selected practices before they send by themselves", async () => {
		const writes: unknown[] = [];
		stubWorkspace([
			http.patch(
				"*/workspaces/:workspaceSlug/practices/:practiceSlug/feedback-mode",
				async ({ request }) => {
					writes.push(await request.json());
					return HttpResponse.json(fixture.practices[0]);
				},
			),
		]);
		renderRouteAt("/w/acme/admin/practices/review");
		await selectHygiene();

		const dialog = await change("Automatic");
		expect(writes).toStrictEqual([]);
		await userEvent.click(within(dialog).getByRole("button", { name: "Send automatically" }));

		await waitFor(() => expect(writes).toHaveLength(2), ROUTE_RENDER_WAIT);
	});

	it("needs a reason before it leaves practices to people", async () => {
		stubWorkspace([]);
		renderRouteAt("/w/acme/admin/practices/review");
		await selectHygiene();

		const dialog = await change("People");
		const confirm = within(dialog).getByRole("button", { name: "Let people review them" });
		expect(confirm.hasAttribute("disabled")).toBe(true);
		await userEvent.type(within(dialog).getByRole("textbox"), "Taught in class.");

		expect(confirm.hasAttribute("disabled")).toBe(false);
	});
});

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
