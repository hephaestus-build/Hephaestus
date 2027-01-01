import type { QueryClient, QueryKey } from "@tanstack/react-query";
import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it } from "vitest";
import {
	workspaceGetLlmSettingsQueryKey,
	workspaceListAvailableLlmModelsQueryKey,
	listModelAssignmentsQueryKey,
	workspaceListLlmConnectionsQueryKey,
	workspaceListLlmModelsQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { toast } from "@/lib/toast";
import { deferred } from "@/test/async";
import { dismissConfirmAccess } from "@/test/confirm-access";

import type {
	ModelAssignment,
	AvailableLlmModel,
	WorkspaceLlmConnection,
	WorkspaceLlmModel,
	WorkspaceOnboarding,
} from "@/api/types.gen";
import { servedAlone } from "@/areas/ai/admin/workspace-llm/fixtures";
import type { Wire } from "@/lib/dates";
import { currentUser } from "@/mocks/fixtures/auth";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import { ownMembership } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { OVERVIEW_FIXTURE } from "@/stories/practice-profile-story-mock-data";
import { ConversationFake } from "@/test/conversation-server";
import { expectPendingRetry, holdReadRetry } from "@/test/read-retry";
import {
	ROUTE_RENDER_WAIT,
	renderRouteAt,
	renderRouteAtWithRouter,
	loadRouteCode,
} from "@/test/router-harness";
import { failed, ok, serve, signInAgain } from "@/test/serve";

// Mounting the real route pulls in the whole admin layout and its lazy modules; the timeout is a
// deadlock backstop, not a budget these renders were meant to fit inside.
beforeAll(async () => loadRouteCode("/w/acme/admin/models"), ROUTE_RENDER_WAIT.timeout);

const MODELS: Wire<AvailableLlmModel>[] = [
	{
		id: 20,
		scope: "SHARED",
		displayName: "GPT Test",
		connectionDisplayName: "Shared OpenAI",
		pricingMode: "NO_CHARGE",
		dataHandlingTier: "IN_HOUSE",
	},
	{
		id: 21,
		scope: "SHARED",
		displayName: "GPT Other",
		connectionDisplayName: "Shared OpenAI",
		pricingMode: "NO_CHARGE",
		dataHandlingTier: "CLOUD",
	},
];

const WORKSPACE = {
	id: 1,
	slug: "acme",
	displayName: "Acme",
	practicesEnabled: true,
};

const USAGE = {
	month: "2026-07",
	instanceTotalCostUsd: 0,
	ownProviderTotalCostUsd: 0,
	instanceBudgetChoice: "NO_LIMIT",
	ownProviderBudgetChoice: "NO_LIMIT",
	instanceBudgetVerdict: "WITHIN",
	ownProviderBudgetVerdict: "WITHIN",
	instancePaused: false,
	ownProviderPaused: false,
	ownProviderInUse: false,
	unpricedEventCount: 0,
	byJobType: [],
	byDay: [],
};

const WORKSPACE_LIST_ITEM = {
	...WORKSPACE,
	workspaceSlug: "acme",
	accountLogin: "acme",
	sites: [],
	workSources: [],
	activitySources: [],
};
const ACME = { path: { workspaceSlug: "acme" } };
const MODEL_ASSIGNMENTS_QUERY_KEY = listModelAssignmentsQueryKey(ACME);

/** The undeclared row takes any model, so most cases bind there and read the row by its title. */
function binding(
	purpose: ModelAssignment["purpose"],
	instanceModelId: number,
	dataHandlingTier: ModelAssignment["dataHandlingTier"] = "UNDECLARED",
): ModelAssignment {
	return {
		dataHandlingTier,
		purpose,
		instanceModelId,
		enabled: true,
		ready: true,
		timeoutSeconds: 600,
		servedTiers: servedAlone(purpose, dataHandlingTier),
	};
}

const ASSIGNMENTS = "*/workspaces/acme/model-assignments";
const REVIEW_ASSIGNMENT = `${ASSIGNMENTS}/PRACTICE_REVIEW`;
const CONVERSATION_ASSIGNMENT = `${ASSIGNMENTS}/CONVERSATION`;

function mockModelsRoute(bindings: ModelAssignment[]) {
	server.use(
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("ADMIN")),
		),
		http.get("*/workspaces/:workspaceSlug/onboarding/me", () =>
			HttpResponse.json({ ...workspaceOnboarding(), aiChoice: "CLOUD" }),
		),
		http.get("*/workspaces/:workspaceSlug/llm/available-models", () => HttpResponse.json(MODELS)),
		http.get("*/workspaces/:workspaceSlug/llm/settings", () =>
			HttpResponse.json({ ownProviderAllowed: false }),
		),
		http.get("*/workspaces/:workspaceSlug/llm/connections", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/llm/usage", () => HttpResponse.json(USAGE)),
		http.get("*/workspaces/:workspaceSlug", () => HttpResponse.json(WORKSPACE)),
		http.get("*/workspaces", () => HttpResponse.json([WORKSPACE_LIST_ITEM])),
	);
	return serve("get", ASSIGNMENTS, ok(bindings));
}

async function renderModelsRoute(bindings: ModelAssignment[]) {
	const assignments = mockModelsRoute(bindings);
	const queryClient = renderRouteAt("/w/acme/admin/models");
	await screen.findByRole("heading", { name: "AI models" }, ROUTE_RENDER_WAIT);
	await screen.findByRole("button", { name: /Practice reviews/u }, ROUTE_RENDER_WAIT);
	return { assignments, queryClient };
}

/** Holds the next reads of the assignments, and answers them with `bindings` once released. */
function holdAssignments(assignments: ReturnType<typeof serve>, bindings: ModelAssignment[]) {
	const { promise, resolve } = deferred();
	const before = assignments.requests.length;
	assignments.answer = async () => {
		await promise;
		return HttpResponse.json(bindings);
	};
	return {
		asked: async () =>
			waitFor(() => expect(assignments.requests.length).toBeGreaterThan(before), ROUTE_RENDER_WAIT),
		release: resolve,
	};
}

/** The reads that a write started have answered. */
const readsSettled = async (queryClient: QueryClient) =>
	waitFor(() => expect(queryClient.isFetching()).toBe(0), ROUTE_RENDER_WAIT);

type PurposeTitle = "Practice reviews" | "Ask Hephaestus";
const UNDECLARED = "Not declared";

const rowName = (title: string) => new RegExp(`^${title}`, "u");

function purposeRegion(purpose: string): HTMLElement {
	const trigger = screen.getByRole("button", { name: rowName(purpose) });
	if (trigger.getAttribute("aria-expanded") !== "true") {
		fireEvent.click(trigger);
	}
	return screen.getByRole("region", { name: purpose });
}

function row(purpose: PurposeTitle, title: string = UNDECLARED): HTMLElement {
	return within(purposeRegion(purpose)).getByRole("group", { name: title });
}

const rowSummary = (purpose: PurposeTitle) =>
	screen.getByRole("button", { name: rowName(purpose) }).textContent;

/** One Save for the tiers of a purpose. It reads "Saving…" while a save of the purpose runs. */
const saveButton = (purpose: PurposeTitle) =>
	within(purposeRegion(purpose)).getByRole<HTMLButtonElement>("button", {
		name: /^(?:Save changes|Saving…)/u,
	});
const saveEnded = async (purpose: PurposeTitle) =>
	waitFor(() => expect(saveButton(purpose).textContent).toMatch(/^Save changes/u));
const clearButton = (scope: HTMLElement) =>
	within(scope).getByRole("button", { name: /^Clear assignment/u });
const advancedButton = (scope: HTMLElement) =>
	within(scope).getByRole("button", { name: /^Advanced/u });
const timeoutInput = (scope: HTMLElement) =>
	within(scope).getByLabelText<HTMLInputElement>(/^Timeout \(seconds\)/u);
const setTimeoutTo = (scope: HTMLElement, value: string) => {
	if (advancedButton(scope).getAttribute("aria-expanded") !== "true") {
		fireEvent.click(advancedButton(scope));
	}
	fireEvent.change(timeoutInput(scope), { target: { value } });
};
const waitsOn = (button: HTMLElement) => button.getAttribute("aria-disabled");
/** One picker per row, so the row is the disambiguation. */
const pickerOf = (scope: HTMLElement) => within(scope).getByRole("combobox");

describe("the assignments of the workspace", () => {
	it("save each purpose on its own, and show every tier as the server routes it once the save lands", async () => {
		const user = userEvent.setup();
		const slowSave = deferred();
		const reviewSaves = serve("put", REVIEW_ASSIGNMENT, async () => {
			await slowSave.promise;
			return HttpResponse.json(binding("PRACTICE_REVIEW", 20, "IN_HOUSE"));
		});
		const conversationSaves = serve(
			"put",
			CONVERSATION_ASSIGNMENT,
			ok(binding("CONVERSATION", 20, "IN_HOUSE")),
		);
		const { assignments, queryClient } = await renderModelsRoute([
			binding("PRACTICE_REVIEW", 20, "IN_HOUSE"),
			binding("PRACTICE_REVIEW", 21, "CLOUD"),
			{ ...binding("CONVERSATION", 20, "IN_HOUSE"), servedTiers: ["IN_HOUSE"] },
			binding("CONVERSATION", 21, "CLOUD"),
		]);

		// Nothing changed yet, so Save sends nothing.
		expect(waitsOn(saveButton("Practice reviews"))).toBe("true");
		fireEvent.click(saveButton("Practice reviews"));
		setTimeoutTo(row("Practice reviews", "In-house"), "700");
		fireEvent.click(saveButton("Practice reviews"));
		await waitFor(() => expect(reviewSaves.requests).toHaveLength(1));
		// Only the tier that changed is sent.
		expect(reviewSaves.requests[0]?.url.searchParams.get("dataHandlingTier")).toBe("IN_HOUSE");
		expect(saveButton("Practice reviews").textContent).toMatch(/^Saving…/u);
		expect(waitsOn(saveButton("Practice reviews"))).toBe("true");
		// The other tier of the same purpose stays editable.
		expect(pickerOf(row("Practice reviews", "Cloud")).hasAttribute("disabled")).toBe(false);
		setTimeoutTo(row("Ask Hephaestus", "In-house"), "450");
		fireEvent.click(saveButton("Ask Hephaestus"));
		await waitFor(() => expect(conversationSaves.requests).toHaveLength(1));
		await saveEnded("Ask Hephaestus");
		expect(saveButton("Practice reviews").textContent).toMatch(/^Saving…/u);
		slowSave.resolve();
		await saveEnded("Practice reviews");
		expect(reviewSaves.requests).toHaveLength(1);
		await readsSettled(queryClient);

		expect(rowSummary("Ask Hephaestus")).toContain("Cloud: GPT Other");
		const off = { ...binding("CONVERSATION", 21, "CLOUD"), enabled: false, servedTiers: [] };
		conversationSaves.answer = ok(off);
		const reload = holdAssignments(assignments, [binding("CONVERSATION", 20, "IN_HOUSE"), off]);
		const cloud = row("Ask Hephaestus", "Cloud");
		await user.click(within(cloud).getByRole("switch", { name: /^Use this model/u }));
		await user.click(saveButton("Ask Hephaestus"));
		await reload.asked();
		expect(rowSummary("Ask Hephaestus")).toContain("Cloud: GPT Other");
		reload.release();
		await waitFor(() => expect(rowSummary("Ask Hephaestus")).toContain("Cloud: GPT TestIn-house"));
	});

	it("save and clear only the chosen tier, and take the row from what is read after the write", async () => {
		const user = userEvent.setup();
		const inHouse = binding("PRACTICE_REVIEW", 20, "IN_HOUSE");
		const cloud = { ...binding("PRACTICE_REVIEW", 21, "CLOUD"), timeoutSeconds: 900 };
		const saves = serve("put", REVIEW_ASSIGNMENT, ok(cloud));
		const slowClear = deferred();
		const clears = serve("delete", REVIEW_ASSIGNMENT, async () => {
			await slowClear.promise;
			return new HttpResponse(null, { status: 204 });
		});
		const { assignments, queryClient } = await renderModelsRoute([inHouse, cloud]);

		await user.click(pickerOf(row("Practice reviews", "Cloud")));
		const compatible = await screen.findByRole("option", { name: /GPT Other/u });
		expect(screen.queryByRole("option", { name: /GPT Test/u })).toBeNull();
		await user.click(compatible);
		setTimeoutTo(row("Practice reviews", "Cloud"), "800");
		await user.click(saveButton("Practice reviews"));
		await waitFor(() => expect(saves.requests).toHaveLength(1));
		expect(saves.requests[0]?.url.searchParams.get("dataHandlingTier")).toBe("CLOUD");
		await saveEnded("Practice reviews");
		await readsSettled(queryClient);

		// The row shows what the server stored, not what the admin typed.
		const shown = row("Practice reviews", "Cloud");
		expect(timeoutInput(shown).value).toBe("900");
		const afterClear = holdAssignments(assignments, [inHouse]);
		await user.click(clearButton(shown));
		const clearing = await within(row("Practice reviews", "Cloud")).findByRole("button", {
			name: /^Clearing…/u,
		});
		expect(waitsOn(clearing)).toBe("true");
		expect(screen.queryByRole("button", { name: /^Saving…/u })).toBeNull();
		slowClear.resolve();
		await afterClear.asked();
		within(row("Practice reviews", "Cloud")).getByRole("button", { name: /^Clearing…/u });
		afterClear.release();
		await waitFor(() =>
			expect(
				within(row("Practice reviews", "Cloud")).queryByRole("button", { name: /^Clear/u }),
			).toBeNull(),
		);
		expect(
			clears.requests.map(({ url }) => url.searchParams.get("dataHandlingTier")),
		).toStrictEqual(["CLOUD"]);
		const cleared = row("Practice reviews", "Cloud");
		expect(pickerOf(cleared).textContent).toContain("Select a model");
		expect(timeoutInput(cleared).value).toBe("10,800");
		expect(pickerOf(row("Practice reviews", "In-house")).textContent).toContain("GPT Test");

		const stored = { ...inHouse, timeoutSeconds: 700, ready: false };
		saves.answer = ok(stored);
		const afterSave = holdAssignments(assignments, [stored]);
		setTimeoutTo(row("Practice reviews", "In-house"), "700");
		fireEvent.click(saveButton("Practice reviews"));
		await afterSave.asked();
		expect(saves.requests[1]?.body).toMatchObject({ instanceModelId: 20, timeoutSeconds: 700 });
		expect(saveButton("Practice reviews").textContent).toMatch(/^Saving…/u);
		expect(screen.queryByText("Not ready")).toBeNull();
		afterSave.release();
		await screen.findByText("Not ready");
		expect(timeoutInput(row("Practice reviews", "In-house")).value).toBe("700");
		// The fields show what the server stored, so nothing is left to save.
		expect(waitsOn(saveButton("Practice reviews"))).toBe("true");
	});

	it("keep the server's refusal on the row that sent it", async () => {
		const saves = serve(
			"put",
			REVIEW_ASSIGNMENT,
			failed(409, {
				detail: "This model is declared as a different tier. Assign it under that tier.",
				declaredTier: "CLOUD",
			}),
		);
		await renderModelsRoute([binding("PRACTICE_REVIEW", 20, "IN_HOUSE")]);
		const inHouse = () => row("Practice reviews", "In-house");

		setTimeoutTo(inHouse(), "700");
		fireEvent.click(saveButton("Practice reviews"));
		// A tier that the server names is said in the page's own words.
		await within(inHouse()).findByText("This model is declared as Cloud. Assign it under Cloud.");
		expect(pickerOf(inHouse()).getAttribute("aria-invalid")).toBe("true");
		expect(within(row("Practice reviews")).queryByRole("alert")).toBeNull();
		expect(within(screen.getByRole("main")).queryByRole("status")).toBeNull();

		for (const [status, detail] of [
			[409, "This model's data handling is not declared yet."],
			[400, "This model cannot run practice reviews. Choose another model."],
		] as const) {
			saves.answer = failed(status, { detail });
			fireEvent.click(saveButton("Practice reviews"));
			await within(inHouse()).findByText(detail);
			expect(pickerOf(inHouse()).getAttribute("aria-invalid")).toBe("true");
		}
	});

	it("keep unsaved changes through a failed refresh and another admin's change, and show nothing that was refused", async () => {
		const user = userEvent.setup();
		const saves = serve("put", REVIEW_ASSIGNMENT, ok(binding("PRACTICE_REVIEW", 21)));
		const { assignments, queryClient } = await renderModelsRoute([binding("PRACTICE_REVIEW", 20)]);
		const readAgain = async (...queryKeys: QueryKey[]) =>
			act(async () => {
				await Promise.all(
					queryKeys.map(async (queryKey) =>
						queryClient.invalidateQueries({ queryKey, exact: true }),
					),
				);
			});
		const models = serve("get", "*/workspaces/acme/llm/available-models", failed(503));
		const settings = serve("get", "*/workspaces/acme/llm/settings", failed(403));
		const refusal = /Ask a workspace admin or instance admin for access/u;

		await user.click(pickerOf(row("Practice reviews")));
		await user.click(await screen.findByRole("option", { name: /GPT Other/u }));
		setTimeoutTo(row("Practice reviews"), "900");
		await readAgain(workspaceListAvailableLlmModelsQueryKey(ACME));
		await screen.findByText("We could not refresh AI models");
		expect(timeoutInput(row("Practice reviews")).value).toBe("900");
		expect(pickerOf(row("Practice reviews")).textContent).toContain("GPT Other");
		const assignmentReads = assignments.requests.length;
		models.answer = ok(MODELS);
		await user.click(screen.getByRole("button", { name: "Retry" }));
		await waitFor(() => expect(screen.queryByRole("button", { name: /^Retry/u })).toBeNull());
		// Retry reads again only what failed.
		expect(assignments.requests).toHaveLength(assignmentReads);
		assignments.answer = ok([{ ...binding("PRACTICE_REVIEW", 21), timeoutSeconds: 900 }]);
		await user.click(saveButton("Practice reviews"));
		await waitFor(() => expect(saves.requests).toHaveLength(1));
		expect(saves.requests[0]?.body).toMatchObject({ instanceModelId: 21, timeoutSeconds: 900 });
		await saveEnded("Practice reviews");
		await readsSettled(queryClient);

		setTimeoutTo(row("Practice reviews"), "950");
		assignments.answer = ok([{ ...binding("PRACTICE_REVIEW", 20), ready: false }]);
		await readAgain(MODEL_ASSIGNMENTS_QUERY_KEY);
		await screen.findByText("Not ready");
		expect(timeoutInput(row("Practice reviews")).value).toBe("950");

		assignments.answer = failed(403);
		await readAgain(MODEL_ASSIGNMENTS_QUERY_KEY);
		await screen.findByText(refusal);
		expect(screen.queryByRole("button", { name: /Practice reviews/u })).toBeNull();
		assignments.answer = failed(503);
		await readAgain(MODEL_ASSIGNMENTS_QUERY_KEY);
		// The query settles before its observers hear of it; the screen has caught up once the refusal
		// it was showing is gone.
		await waitFor(() => expect(screen.queryByText(refusal)).toBeNull());
		expect(screen.queryByRole("button", { name: /Practice reviews/u })).toBeNull();
		assignments.answer = ok([{ ...binding("PRACTICE_REVIEW", 21), timeoutSeconds: 1200 }]);
		await readAgain(MODEL_ASSIGNMENTS_QUERY_KEY);
		await screen.findByRole("button", { name: /Practice reviews/u });
		expect(pickerOf(row("Practice reviews")).textContent).toContain("GPT Other");
		fireEvent.click(advancedButton(row("Practice reviews")));
		expect(timeoutInput(row("Practice reviews")).value).toBe("1,200");

		// One read is refused while another only fails: the refusal decides.
		assignments.answer = failed(503);
		await readAgain(MODEL_ASSIGNMENTS_QUERY_KEY, workspaceGetLlmSettingsQueryKey(ACME));
		expect(settings.requests).toHaveLength(1);
		await screen.findByText(refusal);
		expect(screen.queryByRole("button", { name: /Practice reviews/u })).toBeNull();
		expect(screen.queryByText("We could not refresh AI models")).toBeNull();
	});

	it("keep Retry focused while the first read runs again, and while another read is refused", async () => {
		mockModelsRoute([binding("PRACTICE_REVIEW", 20)]);
		const read = holdReadRetry("*/workspaces/acme/llm/available-models", () =>
			HttpResponse.json(MODELS),
		);
		const client = renderRouteAt("/w/acme/admin/models");
		const firstRetry = await screen.findByRole("button", { name: "Retry" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: /Practice reviews/u })).toBeNull();
		try {
			await expectPendingRetry(firstRetry, read.readCount);
		} finally {
			read.finish();
		}
		await screen.findByRole("button", { name: /Practice reviews/u });

		const assignments = holdReadRetry(ASSIGNMENTS, () =>
			HttpResponse.json({ status: 403 }, { status: 403 }),
		);
		const settings = holdReadRetry("*/workspaces/acme/llm/settings", () =>
			HttpResponse.json({ status: 503 }, { status: 503 }),
		);
		await act(async () => {
			await Promise.all([
				client.refetchQueries({ queryKey: MODEL_ASSIGNMENTS_QUERY_KEY, exact: true }),
				client.refetchQueries({ queryKey: workspaceGetLlmSettingsQueryKey(ACME), exact: true }),
			]);
		});
		const retry = await screen.findByRole("button", { name: "Retry" });
		try {
			retry.focus();
			await userEvent.keyboard("{Enter}");
			await waitFor(() => expect(assignments.readCount()).toBe(2));
			await waitFor(() => expect(settings.readCount()).toBe(2));
			assignments.finish();
			await screen.findByText("You do not have access to AI models");
			expect(retry.isConnected).toBe(true);
			expect(document.activeElement).toBe(retry);
			expect(retry.getAttribute("aria-disabled")).toBe("true");
			expect(screen.getByRole("button", { name: "Retrying…" })).toBe(retry);
		} finally {
			assignments.finish();
			settings.finish();
		}
		await waitFor(() => expect(retry.isConnected).toBe(false));
	});
});

/** A member's own setup, with what each AI choice can do here. */
function onboardingWith(
	aiChoice: WorkspaceOnboarding["aiChoice"],
	inHouseReady: boolean,
	cloudReady: boolean,
): WorkspaceOnboarding {
	return {
		...workspaceOnboarding(),
		aiChoice,
		aiOptions: [
			{
				choice: "IN_HOUSE_ONLY",
				conversationReady: inHouseReady,
				practiceReviewsReady: false,
				models: [],
			},
			{ choice: "CLOUD", conversationReady: cloudReady, practiceReviewsReady: false, models: [] },
		],
	};
}

const CONVERSATION = "/w/acme/conversation";
/** Without the conversation, Mentoring opens the person's feedback in a workspace that reviews practices. */
const FEEDBACK = "/w/acme/feedback";

/** Where Mentoring in the sidebar leads: the conversation only while the reader can ask. */
function mentoringAddress() {
	return screen.getByRole("link", { name: "Mentoring" }).getAttribute("href");
}

it("updates navigation and the conversation after adding and clearing an Ask Hephaestus assignment of each tier", async () => {
	const user = userEvent.setup();
	const assignments = mockModelsRoute([]);
	const onboarding = serve("get", "*/workspaces/acme/onboarding/me", ok(workspaceOnboarding()));
	const saves = serve("put", CONVERSATION_ASSIGNMENT, failed(503));
	const clears = serve("delete", CONVERSATION_ASSIGNMENT, failed(503));
	server.use(
		http.get("*/workspaces/acme/llm/available-models", () =>
			HttpResponse.json([
				...MODELS,
				{
					id: 22,
					scope: "SHARED",
					displayName: "Undeclared test",
					connectionDisplayName: "Test provider",
					pricingMode: "NO_CHARGE",
					dataHandlingTier: "UNDECLARED",
				} satisfies AvailableLlmModel,
			]),
		),
		...new ConversationFake().handlers(),
		// Get started beside the conversation reads it.
		http.get("*/workspaces/acme/practice-profile/overview", () =>
			HttpResponse.json(OVERVIEW_FIXTURE),
		),
	);
	const { router, queryClient } = renderRouteAtWithRouter("/w/acme/admin/models");
	await screen.findByRole("button", { name: /Ask Hephaestus/u }, ROUTE_RENDER_WAIT);

	for (const { tier, aiChoice, title, id, modelName, inHouseReady } of [
		{
			tier: "IN_HOUSE",
			aiChoice: "IN_HOUSE_ONLY",
			title: "In-house",
			id: 20,
			modelName: /GPT Test/u,
			inHouseReady: true,
		},
		{
			tier: "CLOUD",
			aiChoice: "CLOUD",
			title: "Cloud",
			id: 21,
			modelName: /GPT Other/u,
			inHouseReady: false,
		},
	] as const) {
		const unavailable = ok({
			...onboardingWith(aiChoice, false, false),
			conversationRefusal: "UNAVAILABLE",
		});
		onboarding.answer = unavailable;
		saves.answer = () => {
			const saved = binding("CONVERSATION", id, tier);
			assignments.answer = ok([saved]);
			onboarding.answer = ok(onboardingWith(aiChoice, inHouseReady, true));
			return HttpResponse.json(saved);
		};
		clears.answer = () => {
			assignments.answer = ok([]);
			onboarding.answer = unavailable;
			return new HttpResponse(null, { status: 204 });
		};
		await act(async () => {
			await router.navigate({ href: "/w/acme/admin/models" });
			await queryClient.invalidateQueries();
		});
		await screen.findByRole("button", { name: /Ask Hephaestus/u }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(mentoringAddress()).toBe(FEEDBACK), ROUTE_RENDER_WAIT);

		await user.click(pickerOf(row("Ask Hephaestus", title)));
		await user.click(await screen.findByRole("option", { name: modelName }));
		await user.click(saveButton("Ask Hephaestus"));
		await waitFor(() => expect(mentoringAddress()).toBe(CONVERSATION), ROUTE_RENDER_WAIT);
		await user.click(screen.getByRole("link", { name: "Mentoring" }));
		await screen.findByRole("textbox", { name: "Message Hephaestus" }, ROUTE_RENDER_WAIT);

		await act(async () => router.navigate({ href: "/w/acme/admin/models" }));
		await screen.findByRole("button", { name: /Ask Hephaestus/u }, ROUTE_RENDER_WAIT);
		await user.click(clearButton(row("Ask Hephaestus", title)));
		await waitFor(() => expect(mentoringAddress()).toBe(FEEDBACK), ROUTE_RENDER_WAIT);
		await act(async () => router.navigate({ href: "/w/acme/conversation" }));
		await screen.findByRole(
			"heading",
			{ name: "Ask Hephaestus is not set up for your AI choice yet" },
			ROUTE_RENDER_WAIT,
		);
		expect(screen.queryByRole("textbox", { name: "Message Hephaestus" })).toBeNull();
	}
});

it("resets model drafts on workspace navigation while a previous workspace save completes", async () => {
	mockModelsRoute([binding("PRACTICE_REVIEW", 20)]);
	let savedAcme = binding("PRACTICE_REVIEW", 20);
	const { promise: response, resolve: release } = deferred();
	let started = false;
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([
				WORKSPACE_LIST_ITEM,
				{
					...WORKSPACE_LIST_ITEM,
					id: 2,
					slug: "other",
					workspaceSlug: "other",
					displayName: "Other workspace",
				},
			]),
		),
		http.get("*/workspaces/acme/model-assignments", () => HttpResponse.json([savedAcme])),
		http.get("*/workspaces/other/model-assignments", () =>
			HttpResponse.json([{ ...binding("PRACTICE_REVIEW", 21), timeoutSeconds: 1200 }]),
		),
		http.put("*/workspaces/acme/model-assignments/PRACTICE_REVIEW", async () => {
			started = true;
			await response;
			savedAcme = { ...binding("PRACTICE_REVIEW", 20), timeoutSeconds: 900 };
			return HttpResponse.json(savedAcme);
		}),
	);
	const { router, queryClient } = renderRouteAtWithRouter("/w/acme/admin/models");
	await screen.findByRole("button", { name: /Practice reviews/u }, ROUTE_RENDER_WAIT);
	fireEvent.click(advancedButton(row("Practice reviews")));
	fireEvent.change(timeoutInput(row("Practice reviews")), { target: { value: "900" } });
	fireEvent.click(saveButton("Practice reviews"));
	await waitFor(() => expect(started).toBe(true));
	await act(async () => {
		await router.navigate({
			to: "/w/$workspaceSlug/admin/models",
			params: { workspaceSlug: "other" },
		});
	});
	await waitFor(() => expect(pickerOf(row("Practice reviews")).textContent).toContain("GPT Other"));
	fireEvent.click(advancedButton(row("Practice reviews")));
	expect(timeoutInput(row("Practice reviews")).value).toBe("1,200");
	await act(async () => {
		release();
	});
	await waitFor(() =>
		expect(queryClient.getQueryState(MODEL_ASSIGNMENTS_QUERY_KEY)?.isInvalidated).toBe(true),
	);
	expect(
		queryClient.getQueryData<ModelAssignment[]>(
			listModelAssignmentsQueryKey({ path: { workspaceSlug: "other" } }),
		)?.[0],
	).toMatchObject({ instanceModelId: 21, timeoutSeconds: 1200 });
	expect(timeoutInput(row("Practice reviews")).value).toBe("1,200");
});

it("opens the purpose a link names, and drops the name from the address when the reader closes it", async () => {
	mockModelsRoute([binding("PRACTICE_REVIEW", 20)]);
	const { router } = renderRouteAtWithRouter("/w/acme/admin/models?purpose=CONVERSATION");
	const conversations = await screen.findByRole(
		"button",
		{ name: /^Ask Hephaestus/u },
		ROUTE_RENDER_WAIT,
	);
	expect(conversations.getAttribute("aria-expanded")).toBe("true");
	expect(
		screen.getByRole("button", { name: /^Practice reviews/u }).getAttribute("aria-expanded"),
	).toBe("false");

	fireEvent.click(conversations);
	await waitFor(() => expect(router.state.location.searchStr).toBe(""));
	expect(conversations.getAttribute("aria-expanded")).toBe("false");
});

it("ignores a purpose the page does not have", async () => {
	mockModelsRoute([binding("PRACTICE_REVIEW", 20)]);
	const { router } = renderRouteAtWithRouter("/w/acme/admin/models?purpose=SOMETHING_ELSE");
	await screen.findByRole("button", { name: /^Ask Hephaestus/u }, ROUTE_RENDER_WAIT);
	expect(router.state.location.search.purpose).toBeUndefined();
	expect(
		within(screen.getByRole("main")).queryAllByRole("button", { expanded: true }),
	).toStrictEqual([]);
});

const OWN_CONNECTION = {
	id: 7,
	slug: "own",
	displayName: "Own OpenAI",
	authMode: "BEARER",
	apiProtocol: "openai-completions",

	baseUrl: "https://llm.example.test/v1",
	enabled: true,
	hasApiKey: true,
	createdAt: "2026-07-01T00:00:00Z",
} satisfies Wire<WorkspaceLlmConnection>;

function ownModel(id: number, displayName: string): Wire<WorkspaceLlmModel> {
	return {
		dataHandlingTier: "IN_HOUSE",
		id,
		connectionId: OWN_CONNECTION.id,
		connectionDisplayName: OWN_CONNECTION.displayName,
		slug: `own-${id}`,
		displayName,
		upstreamModelId: `upstream-${id}`,
		enabled: true,
		readiness: "READY",
		pricingMode: "NO_CHARGE",
		currency: "USD",
		limits: { contextWindow: 128_000, maxOutputTokens: 16_384, bounded: true },
		createdAt: "2026-07-01T00:00:00Z",
	};
}

const CONNECTIONS = "*/workspaces/acme/llm/connections";
const OWN_MODELS = "*/workspaces/acme/llm/models";
const SECOND_CONNECTION = { ...OWN_CONNECTION, id: 8, displayName: "Second provider" };

function mockOwnProviders(models: Wire<WorkspaceLlmModel>[]) {
	mockModelsRoute([binding("PRACTICE_REVIEW", 20)]);
	server.use(
		http.get("*/workspaces/:workspaceSlug/llm/settings", () =>
			HttpResponse.json({ ownProviderAllowed: true }),
		),
	);
	return {
		connections: serve("get", CONNECTIONS, ok([OWN_CONNECTION])),
		models: serve("get", OWN_MODELS, ok(models)),
	};
}

/** Opens a form, fills it and presses its last button. */
async function sendForm(
	open: string,
	title: string,
	fields: readonly (readonly [string, string])[],
	submit: string,
) {
	fireEvent.click(await screen.findByRole("button", { name: open }, ROUTE_RENDER_WAIT));
	const form = await screen.findByRole("dialog", { name: title });
	for (const [label, value] of fields) {
		fireEvent.change(within(form).getByLabelText(label), { target: { value } });
	}
	fireEvent.click(within(form).getByRole("button", { name: submit }));
}

describe("the workspace's own providers", () => {
	it("wait each on its own card, keep another provider's edit open, and keep Retry focused in the dialog", async () => {
		const user = userEvent.setup();
		const { connections } = mockOwnProviders([ownModel(40, "Own chat")]);
		connections.answer = ok([OWN_CONNECTION, SECOND_CONNECTION]);
		const slowProbe = deferred();
		serve("post", `${CONNECTIONS}/7/probe`, async () => {
			await slowProbe.promise;
			return HttpResponse.json({ reachable: true, modelCount: 3 });
		});
		serve("post", `${CONNECTIONS}/8/probe`, ok({ reachable: true, modelCount: 1 }));
		const slowUpdate = deferred();
		const firstUpdates = serve("patch", `${CONNECTIONS}/7`, async () => {
			await slowUpdate.promise;
			return HttpResponse.json(OWN_CONNECTION);
		});
		const secondUpdates = serve(
			"patch",
			`${CONNECTIONS}/8`,
			ok({ ...SECOND_CONNECTION, displayName: "Second provider renamed" }),
		);
		const client = renderRouteAt("/w/acme/admin/models");

		// A fast answer does not end the wait of the other card.
		const slowCard = within(
			await screen.findByRole("region", { name: "Own OpenAI" }, ROUTE_RENDER_WAIT),
		);
		const fastCard = within(screen.getByRole("region", { name: "Second provider" }));
		fireEvent.click(slowCard.getByRole("button", { name: "Test connection to Own OpenAI" }));
		fireEvent.click(fastCard.getByRole("button", { name: "Test connection to Second provider" }));
		await fastCard.findByText(/1 model available/u);
		expect(
			slowCard.getByRole<HTMLButtonElement>("button", { name: "Testing… Own OpenAI" }).disabled,
		).toBe(true);
		slowProbe.resolve();
		await slowCard.findByText(/3 models available/u);

		const editFirst = screen.getByRole<HTMLButtonElement>("button", { name: "Edit Own OpenAI" });
		await user.click(editFirst);
		const first = within(await screen.findByRole("dialog", { name: "Edit provider" }));
		await user.click(first.getByRole("button", { name: "Save changes" }));
		await waitFor(() => expect(firstUpdates.requests).toHaveLength(1));
		// The save has no timeout, so its dialog may still close; the provider it saves stays fenced.
		expect(editFirst.disabled).toBe(true);
		await user.click(first.getByRole("button", { name: "Cancel" }));
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());

		await user.click(screen.getByRole("button", { name: "Edit Second provider" }));
		const secondDialog = await screen.findByRole("dialog", { name: "Edit provider" });
		const name = within(secondDialog).getByLabelText<HTMLInputElement>("Display name");
		expect(name.value).toBe("Second provider");
		await user.clear(name);
		await user.type(name, "Second provider renamed");
		const save = within(secondDialog).getByRole<HTMLButtonElement>("button", {
			name: "Save changes",
		});
		expect(save.disabled).toBe(false);
		const reads = connections.requests.length;
		slowUpdate.resolve();
		// The first update's success reads the providers again; by then it has done all it does.
		await waitFor(() => expect(connections.requests.length).toBeGreaterThan(reads));
		expect(screen.getByRole("dialog", { name: "Edit provider" })).toBe(secondDialog);
		expect(name.value).toBe("Second provider renamed");
		await user.click(save);
		await waitFor(() => expect(secondUpdates.requests).toHaveLength(1));
		expect(firstUpdates.requests.map(({ body }) => body)).toStrictEqual([
			expect.objectContaining({ displayName: "Own OpenAI" }),
		]);
		expect(secondUpdates.requests[0]?.body).toMatchObject({
			displayName: "Second provider renamed",
		});
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		await readsSettled(client);

		// The models read still runs again when the providers are refused: Retry keeps the focus until it ends.
		await user.click(screen.getByRole("button", { name: "Edit Own OpenAI" }));
		const dialog = await screen.findByRole("dialog", { name: "Edit provider" });
		const heldConnections = holdReadRetry(CONNECTIONS, () =>
			HttpResponse.json({ status: 403 }, { status: 403 }),
		);
		const heldModels = holdReadRetry(OWN_MODELS, () =>
			HttpResponse.json({ status: 503 }, { status: 503 }),
		);
		const key = workspaceListLlmConnectionsQueryKey(ACME);
		await act(async () => {
			await Promise.all([
				client.refetchQueries({ queryKey: key, exact: true }),
				client.refetchQueries({ queryKey: workspaceListLlmModelsQueryKey(ACME), exact: true }),
			]);
		});
		const retry = await within(dialog).findByRole("button", { name: "Retry" });
		try {
			retry.focus();
			await userEvent.keyboard("{Enter}");
			await waitFor(() => expect(heldModels.readCount()).toBe(2));
			heldConnections.finish();
			await waitFor(() => expect(client.getQueryState(key)?.fetchStatus).toBe("idle"));
			await screen.findByText(/Ask a workspace admin or instance admin for access/u);
			expect(retry.isConnected).toBe(true);
			expect(document.activeElement).toBe(retry);
			expect(retry.getAttribute("aria-disabled")).toBe("true");
		} finally {
			heldConnections.finish();
			heldModels.finish();
		}
		await waitFor(() => expect(screen.queryByRole("dialog", { name: "Edit provider" })).toBeNull());
	});

	it("save nothing without a fresh sign-in, and say when registration is off", async () => {
		mockOwnProviders([]);
		const adds = serve("post", CONNECTIONS, signInAgain);
		serve("patch", `${CONNECTIONS}/7`, signInAgain);
		server.use(
			http.get("*/user", () =>
				HttpResponse.json({
					...currentUser,
					linkedProviders: [{ serverId: 12, type: "GITLAB", serverUrl: "https://gitlab.lrz.de" }],
				}),
			),
		);
		renderRouteAt("/w/acme/admin/models");
		const newProvider = [
			["Display name", "Second provider"],
			["Base URL", "https://second.example.test/v1"],
		] as const;

		for (const [open, title, fields, submit] of [
			["Add provider", "Add provider", newProvider, "Add provider"],
			["Edit Own OpenAI", "Edit provider", [], "Save changes"],
		] as const) {
			await sendForm(open, title, fields, submit);
			const ask = await screen.findByRole("dialog", { name: "Confirm access" });
			await within(ask).findByText(/within 5 minutes/u);
			await within(ask).findByRole("button", { name: "Continue with GitLab" });
			// The ask replaces the form it came from rather than stacking on top of it.
			expect(screen.queryByRole("dialog", { name: title })).toBeNull();
			await screen.findByText("Changes were not saved. Confirm access and try again.");
			// The refusal is about this session, not about the instance's registration switch.
			expect(screen.queryByText("New workspace providers and models are disabled")).toBeNull();
			await dismissConfirmAccess();
			toast.dismiss();
			await waitFor(() =>
				expect(
					screen.queryByText("Changes were not saved. Confirm access and try again."),
				).toBeNull(),
			);
		}

		// The server refuses a new provider for any other reason.
		adds.answer = failed(403);
		await sendForm("Add provider", "Add provider", newProvider, "Add provider");
		await screen.findByText("New workspace providers and models are disabled");
		expect(screen.queryByRole("dialog", { name: "Confirm access" })).toBeNull();
	});
});

const inHousePicker = () => pickerOf(row("Ask Hephaestus", "In-house"));

async function turnOffModel(name: string) {
	const user = userEvent.setup();
	await user.click(await screen.findByRole("button", { name: `Edit ${name}` }, ROUTE_RENDER_WAIT));
	const dialog = within(await screen.findByRole("dialog"));
	await user.click(dialog.getByRole("switch", { name: /^Active/u }));
	await user.click(dialog.getByRole("button", { name: "Save changes" }));
	await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
}

function mockOwnModelAssigned() {
	const own: Wire<WorkspaceLlmModel> = {
		...ownModel(40, "Own chat"),
		dataHandlingTier: "CLOUD",
		operatedBy: "PROVIDER",
		priceNote: "Covered by our provider contract.",
	};
	let modelEnabled = true;
	const ownBinding = (): ModelAssignment => ({
		...binding("CONVERSATION", 0, "CLOUD"),
		instanceModelId: undefined,
		workspaceModelId: own.id,
		ready: modelEnabled,
		servedTiers: modelEnabled ? ["CLOUD"] : [],
	});
	let usageReads = 0;
	const { models } = mockOwnProviders([own]);
	models.answer = () => HttpResponse.json([{ ...own, enabled: modelEnabled }]);
	server.use(
		http.get("*/workspaces/:workspaceSlug/model-assignments", () =>
			HttpResponse.json([
				{
					...binding("CONVERSATION", 20, "IN_HOUSE"),
					servedTiers: modelEnabled ? ["IN_HOUSE"] : ["IN_HOUSE", "CLOUD"],
				},
				ownBinding(),
			]),
		),
		http.get("*/workspaces/:workspaceSlug/llm/available-models", () =>
			HttpResponse.json([
				...MODELS,
				...(modelEnabled
					? [
							{
								id: own.id,
								scope: "WORKSPACE",
								displayName: own.displayName,
								connectionDisplayName: own.connectionDisplayName,
								pricingMode: own.pricingMode,
								dataHandlingTier: "CLOUD",
							},
						]
					: []),
			]),
		),
		http.get("*/workspaces/:workspaceSlug/llm/usage", () => {
			usageReads += 1;
			return HttpResponse.json(USAGE);
		}),
		http.patch("*/workspaces/acme/llm/models/40", () => {
			modelEnabled = false;
			return HttpResponse.json({ ...own, enabled: false });
		}),
	);
	return { usageReads: () => usageReads };
}

async function confirmDelete(name: string) {
	fireEvent.click(await screen.findByRole("button", { name: `Delete ${name}` }, ROUTE_RENDER_WAIT));
	const dialog = await screen.findByRole("alertdialog");
	fireEvent.click(within(dialog).getByRole("button", { name: "Delete model" }));
	await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
}

const deleteSlow = () =>
	screen.getByRole<HTMLButtonElement>("button", { name: "Delete Slow model" });

describe("the workspace's own models", () => {
	it("are offered in the pickers above once added, and say when their tool-choice test did not finish", async () => {
		const user = userEvent.setup();
		const tested = { ...ownModel(10, "Tested model"), forcedToolChoice: true };
		const { models } = mockOwnProviders([tested]);
		// Only a Cloud model is shared, so the In-house row has nothing to offer until one is added.
		const shared = MODELS.filter((model) => model.dataHandlingTier === "CLOUD");
		const available = serve("get", "*/workspaces/acme/llm/available-models", ok(shared));
		serve("post", `${CONNECTIONS}/7/models`, () => {
			const added = { ...ownModel(40, "Own chat"), enabled: false, readiness: "OFF" as const };
			models.answer = ok([tested, added]);
			available.answer = ok([
				...shared,
				{
					id: added.id,
					scope: "WORKSPACE",
					displayName: added.displayName,
					connectionDisplayName: added.connectionDisplayName,
					pricingMode: added.pricingMode,
					dataHandlingTier: added.dataHandlingTier,
				},
			]);
			return HttpResponse.json({ ...added, toolChoiceTestError: "AUTH" });
		});
		renderRouteAt("/w/acme/admin/models");
		const card = within(
			await screen.findByRole("region", { name: "Own OpenAI" }, ROUTE_RENDER_WAIT),
		);
		expect(inHousePicker().hasAttribute("disabled")).toBe(true);

		await user.click(card.getByRole("button", { name: "Add model to Own OpenAI" }));
		const dialog = within(await screen.findByRole("dialog", { name: "Add model" }));
		await user.type(dialog.getByLabelText("Display name"), "Own chat");
		await user.type(dialog.getByLabelText("Upstream model ID"), "own-chat");
		await user.click(dialog.getByRole("button", { name: "Add inactive model" }));

		await screen.findByText("Tool choice not tested");
		screen.getByText(
			"The provider did not accept the key. The model is saved and stays not tested.",
		);
		const added = await screen.findByRole("row", { name: /Own chat/u });
		within(added).getByText("Not tested");
		const other = screen.getByRole("row", { name: /Tested model/u });
		expect(within(other).queryByText("Not tested")).toBeNull();

		await waitFor(() => expect(inHousePicker().hasAttribute("disabled")).toBe(false));
		await user.click(inHousePicker());
		await screen.findByRole("option", { name: /Own chat/u });
	});

	it("change whom each assignment serves and this month's usage once one is turned off", async () => {
		const { usageReads } = mockOwnModelAssigned();
		renderRouteAt("/w/acme/admin/models");
		await screen.findByRole("region", { name: "Own OpenAI" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(rowSummary("Ask Hephaestus")).toContain("Cloud: Own chat"));
		await waitFor(() => expect(usageReads()).toBe(1));

		await turnOffModel("Own chat");
		await waitFor(() => expect(rowSummary("Ask Hephaestus")).toContain("Cloud: GPT TestIn-house"));
		await waitFor(() => expect(usageReads()).toBe(2));
	});

	it("no longer says that the key is refused after a model test succeeds", async () => {
		const { connections } = mockOwnProviders([ownModel(10, "Own chat")]);
		connections.answer = ok([{ ...OWN_CONNECTION, keyRefusedAt: "2026-07-02T00:00:00Z" }]);
		serve("put", `${OWN_MODELS}/10/capabilities`, () => {
			connections.answer = ok([OWN_CONNECTION]);
			return HttpResponse.json({ forcedToolChoice: true });
		});
		renderRouteAt("/w/acme/admin/models");
		await screen.findByText(/First refused/u, undefined, ROUTE_RENDER_WAIT);

		fireEvent.click(screen.getByRole("button", { name: "Edit Own chat" }));
		fireEvent.click(await screen.findByRole("button", { name: "Test tool choice" }));

		await waitFor(() => expect(screen.queryByText(/First refused/u)).toBeNull());
	});

	it("keep a model's edit open and savable while another write finishes, and wait each on its own row", async () => {
		const user = userEvent.setup();
		// A model without metered cost must say why, or its form refuses to save it unchanged.
		const priceNote = "Covered by our provider contract.";
		const slow = { ...ownModel(10, "Slow model"), priceNote };
		const draft = { ...ownModel(20, "Draft model"), priceNote };
		const { models } = mockOwnProviders([slow, draft]);
		const updates = serve("patch", `${OWN_MODELS}/10`, ok(slow));
		const adds = serve("post", `${CONNECTIONS}/7/models`, ok(ownModel(30, "Added model")));
		const saves = serve("patch", `${OWN_MODELS}/20`, ok(ownModel(20, "Draft model renamed")));
		renderRouteAt("/w/acme/admin/models");

		for (const { write, answer, open, title, fields, submit } of [
			{
				write: updates,
				answer: slow,
				open: "Edit Slow model",
				title: "Edit model",
				// The stored model saves as it is.
				fields: [],
				submit: "Save changes",
			},
			{
				write: adds,
				answer: ownModel(30, "Added model"),
				open: "Add model to Own OpenAI",
				title: "Add model",
				fields: [
					["Display name", "Added model"],
					["Upstream model ID", "added-model"],
				],
				submit: "Add inactive model",
			},
		] as const) {
			const held = deferred();
			write.answer = async () => {
				await held.promise;
				return HttpResponse.json(answer);
			};
			const saved = saves.requests.length;
			await user.click(await screen.findByRole("button", { name: open }, ROUTE_RENDER_WAIT));
			const form = within(await screen.findByRole("dialog", { name: title }));
			for (const [label, value] of fields) {
				await user.type(form.getByLabelText(label), value);
			}
			await user.click(form.getByRole("button", { name: submit }));
			await waitFor(() => expect(write.requests).toHaveLength(1));
			await user.click(form.getByRole("button", { name: "Cancel" }));
			await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());

			await user.click(screen.getByRole("button", { name: "Edit Draft model" }));
			const draftDialog = await screen.findByRole("dialog", { name: "Edit model" });
			const name = within(draftDialog).getByLabelText<HTMLInputElement>("Display name");
			expect(name.value).toBe("Draft model");
			await user.clear(name);
			await user.type(name, "Draft model renamed");
			const save = within(draftDialog).getByRole<HTMLButtonElement>("button", {
				name: "Save changes",
			});
			expect(save.disabled).toBe(false);
			const reads = models.requests.length;
			held.resolve();
			// The held write's success reads the models again; by then it has done all it does.
			await waitFor(() => expect(models.requests.length).toBeGreaterThan(reads));
			expect(screen.getByRole("dialog", { name: "Edit model" })).toBe(draftDialog);
			expect(name.value).toBe("Draft model renamed");
			await user.click(save);
			await waitFor(() => expect(saves.requests).toHaveLength(saved + 1));
			expect(saves.requests.at(-1)?.body).toMatchObject({ displayName: "Draft model renamed" });
			expect(write.requests).toHaveLength(1);
			await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		}

		// One settled delete does not end the wait of the other row.
		const slowDelete = deferred();
		const deletes = serve("delete", `${OWN_MODELS}/10`, async () => {
			await slowDelete.promise;
			return new HttpResponse(null, { status: 204 });
		});
		const fastDeletes = serve(
			"delete",
			`${OWN_MODELS}/20`,
			() => new HttpResponse(null, { status: 204 }),
		);
		await confirmDelete("Slow model");
		await waitFor(() => expect(deletes.requests).toHaveLength(1));
		const before = models.requests.length;
		await confirmDelete("Draft model");
		await waitFor(() => expect(fastDeletes.requests).toHaveLength(1));
		// The fast delete's success reads the models again; by then it has done all it does.
		await waitFor(() => expect(models.requests.length).toBeGreaterThan(before));
		expect(waitsOn(deleteSlow())).toBe("true");
		fireEvent.click(deleteSlow());
		expect(screen.queryByRole("alertdialog")).toBeNull();
		slowDelete.resolve();
		await waitFor(() => expect(waitsOn(deleteSlow())).toBeNull());
		expect(deletes.requests).toHaveLength(1);
	});
});
