import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http, type PathParams } from "msw";
import { beforeAll, describe, expect, it } from "vitest";
import {
	workspaceGetLlmSettingsQueryKey,
	workspaceListAvailableLlmModelsQueryKey,
	getMemberOnboardingQueryKey,
	listModelAssignmentsQueryKey,
	workspaceListLlmConnectionsQueryKey,
	workspaceListLlmModelsQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { problemType } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { deferred } from "@/test/async";

import type {
	ModelAssignment,
	ModelAssignmentRequest,
	AvailableLlmModel,
	WorkspaceLlmConnection,
	WorkspaceLlmModel,
	WorkspaceOnboarding,
} from "@/api/types.gen";
import { servedAlone } from "@/areas/ai-models/admin/workspace-llm/fixtures";
import type { Wire } from "@/lib/dates";
import { currentUser } from "@/mocks/fixtures/auth";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import { ownMembership } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { ConversationFake } from "@/test/conversation-server";
import { expectPendingRetry, holdReadRetry } from "@/test/read-retry";
import {
	ROUTE_RENDER_WAIT,
	renderRouteAt,
	renderRouteAtWithRouter,
	loadRouteCode,
} from "@/test/router-harness";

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
		purposes: ["PRACTICE_REVIEW", "CONVERSATION"],
	},
	{
		id: 21,
		scope: "SHARED",
		displayName: "GPT Other",
		connectionDisplayName: "Shared OpenAI",
		pricingMode: "NO_CHARGE",
		dataHandlingTier: "CLOUD",
		purposes: ["PRACTICE_REVIEW", "CONVERSATION"],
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

const WORKSPACE_LIST_ITEM = { ...WORKSPACE, workspaceSlug: "acme", accountLogin: "acme" };
const MODEL_ASSIGNMENTS_QUERY_KEY = listModelAssignmentsQueryKey({
	path: { workspaceSlug: "acme" },
});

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

function mockModelsRoute(bindings: () => ModelAssignment[]) {
	server.use(
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("ADMIN")),
		),
		http.get("*/workspaces/:workspaceSlug/onboarding/me", () =>
			HttpResponse.json({ ...workspaceOnboarding(), aiChoice: "CLOUD" }),
		),
		http.get("*/workspaces/:workspaceSlug/model-assignments", () => HttpResponse.json(bindings())),
		http.get("*/workspaces/:workspaceSlug/llm/available-models", () => HttpResponse.json(MODELS)),
		http.get("*/workspaces/:workspaceSlug/llm/settings", () =>
			HttpResponse.json({ ownProviderAllowed: false }),
		),
		http.get("*/workspaces/:workspaceSlug/llm/connections", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/llm/usage", () => HttpResponse.json(USAGE)),
		http.get("*/workspaces/:workspaceSlug", () => HttpResponse.json(WORKSPACE)),
		http.get("*/workspaces", () => HttpResponse.json([WORKSPACE_LIST_ITEM])),
	);
}

function deferredBindingsRefetch(bindings: () => ModelAssignment[]) {
	const { promise: pending, resolve: release } = deferred();
	let asked = false;
	return {
		handler: http.get("*/workspaces/:workspaceSlug/model-assignments", async () => {
			asked = true;
			await pending;
			return HttpResponse.json(bindings());
		}),
		asked: () => asked,
		release,
	};
}

async function renderModelsRoute(bindings: () => ModelAssignment[]) {
	mockModelsRoute(bindings);
	const queryClient = renderRouteAt("/w/acme/admin/models");
	await screen.findByRole("heading", { name: "AI models" }, ROUTE_RENDER_WAIT);
	await screen.findByRole("button", { name: /Practice reviews/u }, ROUTE_RENDER_WAIT);
	return queryClient;
}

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

const saveButton = (purpose: PurposeTitle, title: string = UNDECLARED) =>
	within(row(purpose, title)).getByRole<HTMLButtonElement>("button", {
		name: /^(?:Save assignment|Saving…)/u,
	});
const clearButton = (scope: HTMLElement) =>
	within(scope).getByRole("button", { name: /^Clear assignment/u });
const advancedButton = (scope: HTMLElement) =>
	within(scope).getByRole("button", { name: /^Advanced/u });
const timeoutInput = (scope: HTMLElement) =>
	within(scope).getByLabelText<HTMLInputElement>(/^Timeout \(seconds\)/u);
/** One picker per row, so the row is the disambiguation. */
const pickerOf = (scope: HTMLElement) => within(scope).getByRole("combobox");

describe("workspace AI models route", () => {
	it("keeps each purpose's row pending independently when two saves run at once", async () => {
		const { promise: slowSave, resolve: releaseSlowSave } = deferred();
		let detectionSaves = 0;
		server.use(
			http.put("*/workspaces/:workspaceSlug/model-assignments/PRACTICE_REVIEW", async () => {
				detectionSaves += 1;
				await slowSave;
				return HttpResponse.json(binding("PRACTICE_REVIEW", 20));
			}),
			http.put("*/workspaces/:workspaceSlug/model-assignments/CONVERSATION", () =>
				HttpResponse.json(binding("CONVERSATION", 20)),
			),
		);

		await renderModelsRoute(() => [binding("PRACTICE_REVIEW", 20), binding("CONVERSATION", 20)]);

		fireEvent.click(saveButton("Practice reviews"));
		await waitFor(() => expect(detectionSaves).toBe(1));
		fireEvent.click(saveButton("Ask Hephaestus"));

		await waitFor(() =>
			expect(saveButton("Ask Hephaestus").getAttribute("aria-disabled")).toBeNull(),
		);
		expect(saveButton("Practice reviews").getAttribute("aria-disabled")).toBe("true");

		releaseSlowSave();
		await waitFor(() =>
			expect(saveButton("Practice reviews").getAttribute("aria-disabled")).toBeNull(),
		);
		expect(detectionSaves).toBe(1);
	});

	it("keeps unsaved run limits when another admin repoints the same row", async () => {
		let bindings = [binding("PRACTICE_REVIEW", 20)];
		const queryClient = await renderModelsRoute(() => bindings);

		const detection = row("Practice reviews");
		fireEvent.click(advancedButton(detection));
		const timeout = timeoutInput(detection);
		fireEvent.change(timeout, { target: { value: "900" } });
		expect(timeout.value).toBe("900");

		bindings = [{ ...binding("PRACTICE_REVIEW", 21), ready: false }];
		await queryClient.invalidateQueries({
			queryKey: listModelAssignmentsQueryKey({ path: { workspaceSlug: "acme" } }),
		});
		await screen.findByText("Not ready");

		expect(timeoutInput(row("Practice reviews")).value).toBe("900");
	});

	it("reseeds a saved row from the bindings read back after the save, not before", async () => {
		let bindings = [binding("PRACTICE_REVIEW", 20)];
		await renderModelsRoute(() => bindings);
		const refetch = deferredBindingsRefetch(() => bindings);
		server.use(
			refetch.handler,
			http.put<PathParams, { instanceModelId: number; timeoutSeconds: number }>(
				"*/workspaces/:workspaceSlug/model-assignments/PRACTICE_REVIEW",
				async ({ request }) => {
					const body = await request.json();
					const saved: ModelAssignment = {
						...binding("PRACTICE_REVIEW", body.instanceModelId),
						timeoutSeconds: body.timeoutSeconds,
						ready: false,
					};
					bindings = [saved];
					return HttpResponse.json(saved);
				},
			),
		);

		const detection = row("Practice reviews");
		fireEvent.click(advancedButton(detection));
		fireEvent.change(timeoutInput(detection), { target: { value: "900" } });

		fireEvent.click(saveButton("Practice reviews"));
		await waitFor(() => expect(refetch.asked()).toBe(true));
		expect(saveButton("Practice reviews").textContent).toMatch(/^Saving…/u);
		expect(screen.queryByText("Not ready")).toBeNull();

		refetch.release();
		await screen.findByText("Not ready");
		const saved = row("Practice reviews");
		fireEvent.click(advancedButton(saved));
		expect(timeoutInput(saved).value).toBe("900");
	});

	it("reseeds the row to its defaults when the assignment is cleared", async () => {
		let bindings = [{ ...binding("PRACTICE_REVIEW", 20), timeoutSeconds: 900 }];
		await renderModelsRoute(() => bindings);
		const refetch = deferredBindingsRefetch(() => bindings);
		server.use(
			refetch.handler,
			http.delete("*/workspaces/:workspaceSlug/model-assignments/PRACTICE_REVIEW", () => {
				bindings = [];
				return new HttpResponse(null, { status: 204 });
			}),
		);

		const detection = row("Practice reviews");
		fireEvent.click(advancedButton(detection));
		expect(timeoutInput(detection).value).toBe("900");

		fireEvent.click(clearButton(detection));
		await waitFor(() => expect(refetch.asked()).toBe(true));
		within(row("Practice reviews")).getByRole("button", { name: /^Clearing…/u });

		refetch.release();
		await waitFor(() =>
			expect(
				within(row("Practice reviews")).queryByRole("button", { name: /^Clear assignment/u }),
			).toBeNull(),
		);
		const reset = row("Practice reviews");
		fireEvent.click(advancedButton(reset));
		expect(timeoutInput(reset).value).toBe("10,800");
	});

	it("shows every tier of a purpose as the server routes it once a save lands", async () => {
		const user = userEvent.setup();
		let bindings: ModelAssignment[] = [
			{ ...binding("CONVERSATION", 20, "IN_HOUSE"), servedTiers: ["IN_HOUSE"] },
			binding("CONVERSATION", 21, "CLOUD"),
		];
		await renderModelsRoute(() => bindings);
		expect(rowSummary("Ask Hephaestus")).toContain("Cloud: GPT Other");
		const refetch = deferredBindingsRefetch(() => bindings);
		server.use(
			refetch.handler,
			http.put("*/workspaces/acme/model-assignments/CONVERSATION", () => {
				const cloud = {
					...binding("CONVERSATION", 21, "CLOUD"),
					enabled: false,
					servedTiers: [],
				};
				bindings = [binding("CONVERSATION", 20, "IN_HOUSE"), cloud];
				return HttpResponse.json(cloud);
			}),
		);

		const cloud = row("Ask Hephaestus", "Cloud");
		await user.click(within(cloud).getByRole("switch", { name: /^Use this model/u }));
		await user.click(saveButton("Ask Hephaestus", "Cloud"));
		await waitFor(() => expect(refetch.asked()).toBe(true));
		expect(rowSummary("Ask Hephaestus")).toContain("Cloud: GPT Other");

		refetch.release();
		await waitFor(() => expect(rowSummary("Ask Hephaestus")).toContain("Cloud: GPT TestIn-house"));
	});

	it("keeps one row pending while its sibling of the same purpose stays editable", async () => {
		const { promise: slowSave, resolve: releaseSlowSave } = deferred();
		server.use(
			http.put("*/workspaces/:workspaceSlug/model-assignments/PRACTICE_REVIEW", async () => {
				await slowSave;
				return HttpResponse.json(binding("PRACTICE_REVIEW", 20, "IN_HOUSE"));
			}),
		);
		await renderModelsRoute(() => [
			binding("PRACTICE_REVIEW", 20, "IN_HOUSE"),
			binding("PRACTICE_REVIEW", 21, "CLOUD"),
		]);

		fireEvent.click(saveButton("Practice reviews", "In-house"));

		await waitFor(() =>
			expect(saveButton("Practice reviews", "In-house").getAttribute("aria-disabled")).toBe("true"),
		);
		expect(saveButton("Practice reviews", "Cloud").disabled).toBe(false);
		expect(pickerOf(row("Practice reviews", "Cloud")).hasAttribute("disabled")).toBe(false);

		releaseSlowSave();
		await waitFor(() => expect(saveButton("Practice reviews", "In-house").disabled).toBe(false));
	});

	it("names the write a row waits on: a clear reads Clearing…, never Saving…", async () => {
		const { promise: slowClear, resolve: releaseSlowClear } = deferred();
		server.use(
			http.delete("*/workspaces/:workspaceSlug/model-assignments/PRACTICE_REVIEW", async () => {
				await slowClear;
				return new HttpResponse(null, { status: 204 });
			}),
		);
		await renderModelsRoute(() => [binding("PRACTICE_REVIEW", 20)]);

		fireEvent.click(clearButton(row("Practice reviews")));

		const clearing = await within(row("Practice reviews")).findByRole("button", {
			name: /^Clearing…/u,
		});
		expect(clearing.getAttribute("aria-disabled")).toBe("true");
		expect(within(row("Practice reviews")).queryByRole("button", { name: /^Saving…/u })).toBeNull();

		releaseSlowClear();
		await waitFor(() =>
			expect(
				within(row("Practice reviews")).queryByRole("button", { name: /^Clearing…/u }),
			).toBeNull(),
		);
	});

	it("words the server's slot refusal from the registry and keeps it on the row that sent it", async () => {
		server.use(
			http.put("*/workspaces/acme/model-assignments/PRACTICE_REVIEW", () =>
				HttpResponse.json(
					{
						type: "about:blank",
						title: "Conflict",
						status: 409,
						detail: "This model is declared as a different tier. Assign it under that tier.",
						declaredTier: "CLOUD",
					},
					{ status: 409 },
				),
			),
		);
		await renderModelsRoute(() => [binding("PRACTICE_REVIEW", 20, "IN_HOUSE")]);

		fireEvent.click(saveButton("Practice reviews", "In-house"));

		const inHouse = row("Practice reviews", "In-house");
		await within(inHouse).findByText("This model is declared as Cloud. Assign it under Cloud.");
		expect(pickerOf(inHouse).getAttribute("aria-invalid")).toBe("true");
		expect(within(row("Practice reviews")).queryByRole("alert")).toBeNull();
		expect(within(screen.getByRole("main")).queryByRole("status")).toBeNull();
	});

	it("keeps an unsaved assignment through a failed refresh and its retry, and saves it", async () => {
		const user = userEvent.setup();
		let assignmentReads = 0;
		const saved: ModelAssignmentRequest[] = [];
		const queryClient = await renderModelsRoute(() => {
			assignmentReads += 1;
			return [binding("PRACTICE_REVIEW", 20)];
		});
		server.use(
			http.put<PathParams, ModelAssignmentRequest>(
				"*/workspaces/acme/model-assignments/PRACTICE_REVIEW",
				async ({ request }) => {
					saved.push(await request.json());
					return HttpResponse.json(binding("PRACTICE_REVIEW", 21));
				},
			),
		);
		await user.click(pickerOf(row("Practice reviews")));
		await user.click(await screen.findByRole("option", { name: /GPT Other/u }));
		fireEvent.click(advancedButton(row("Practice reviews")));
		fireEvent.change(timeoutInput(row("Practice reviews")), { target: { value: "900" } });

		server.use(
			http.get(
				"*/workspaces/acme/llm/available-models",
				() => HttpResponse.json({ status: 503, title: "Unavailable" }, { status: 503 }),
				{ once: true },
			),
		);
		await act(async () => {
			await queryClient.invalidateQueries({
				queryKey: workspaceListAvailableLlmModelsQueryKey({ path: { workspaceSlug: "acme" } }),
				exact: true,
			});
		});
		await screen.findByText("We could not refresh AI models");
		expect(timeoutInput(row("Practice reviews")).value).toBe("900");
		expect(pickerOf(row("Practice reviews")).textContent).toContain("GPT Other");
		const assignmentReadsBeforeRetry = assignmentReads;
		await user.click(screen.getByRole("button", { name: "Retry" }));
		await waitFor(() => expect(screen.queryByRole("button", { name: /^Retry/u })).toBeNull());
		const assignmentReadsAfterRetry = assignmentReads;

		await user.click(saveButton("Practice reviews"));
		await waitFor(() => expect(saved).toHaveLength(1));
		expect(saved[0]).toMatchObject({ instanceModelId: 21, timeoutSeconds: 900 });
		expect(assignmentReadsAfterRetry).toBe(assignmentReadsBeforeRetry);
	});

	it("hides refused assignments through a later failure, then seeds the next authorized read", async () => {
		const queryClient = await renderModelsRoute(() => [binding("PRACTICE_REVIEW", 20)]);
		fireEvent.click(advancedButton(row("Practice reviews")));
		fireEvent.change(timeoutInput(row("Practice reviews")), { target: { value: "900" } });
		const served: number[] = [];
		server.use(
			http.get(
				"*/workspaces/acme/model-assignments",
				() => {
					served.push(403);
					return HttpResponse.json({ status: 403, title: "Forbidden" }, { status: 403 });
				},
				{ once: true },
			),
			http.get(
				"*/workspaces/acme/model-assignments",
				() => {
					served.push(503);
					return HttpResponse.json({ status: 503, title: "Unavailable" }, { status: 503 });
				},
				{ once: true },
			),
			http.get("*/workspaces/acme/model-assignments", () => {
				served.push(200);
				return HttpResponse.json([{ ...binding("PRACTICE_REVIEW", 21), timeoutSeconds: 1200 }]);
			}),
		);
		const refreshAssignments = async () => {
			await act(async () => {
				await queryClient.invalidateQueries({ queryKey: MODEL_ASSIGNMENTS_QUERY_KEY, exact: true });
			});
		};
		const refusal = /Ask a workspace admin or instance admin for access/u;

		await refreshAssignments();
		expect(served).toStrictEqual([403]);
		await screen.findByText(refusal);
		expect(screen.queryByRole("button", { name: /Practice reviews/u })).toBeNull();

		await refreshAssignments();
		expect(served).toStrictEqual([403, 503]);
		// The query settles before its observers hear of it; the screen has caught up once the refusal
		// it was showing is gone.
		await waitFor(() => expect(screen.queryByText(refusal)).toBeNull());
		expect(screen.queryByRole("button", { name: /Practice reviews/u })).toBeNull();

		await refreshAssignments();
		expect(served).toStrictEqual([403, 503, 200]);
		await screen.findByRole("button", { name: /Practice reviews/u });
		expect(pickerOf(row("Practice reviews")).textContent).toContain("GPT Other");
		fireEvent.click(advancedButton(row("Practice reviews")));
		expect(timeoutInput(row("Practice reviews")).value).toBe("1,200");
	});

	it("hides the assignments when one read is refused, even while another only failed", async () => {
		const queryClient = await renderModelsRoute(() => [binding("PRACTICE_REVIEW", 20)]);
		server.use(
			http.get(
				"*/workspaces/acme/model-assignments",
				() => HttpResponse.json({ status: 503, title: "Unavailable" }, { status: 503 }),
				{ once: true },
			),
			http.get(
				"*/workspaces/acme/llm/settings",
				() => HttpResponse.json({ status: 403, title: "Forbidden" }, { status: 403 }),
				{ once: true },
			),
		);
		await act(async () => {
			await Promise.all([
				queryClient.invalidateQueries({ queryKey: MODEL_ASSIGNMENTS_QUERY_KEY, exact: true }),
				queryClient.invalidateQueries({
					queryKey: workspaceGetLlmSettingsQueryKey({ path: { workspaceSlug: "acme" } }),
					exact: true,
				}),
			]);
		});

		await screen.findByText(/Ask a workspace admin or instance admin for access/u);
		expect(screen.queryByRole("button", { name: /Practice reviews/u })).toBeNull();
		expect(screen.queryByText("We could not refresh AI models")).toBeNull();
	});

	it("keeps Retry focused while the first AI models read runs again", async () => {
		mockModelsRoute(() => [binding("PRACTICE_REVIEW", 20)]);
		const read = holdReadRetry("*/workspaces/acme/llm/available-models", () =>
			HttpResponse.json(MODELS),
		);
		renderRouteAt("/w/acme/admin/models");

		const retry = await screen.findByRole("button", { name: "Retry" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: /Practice reviews/u })).toBeNull();
		try {
			await expectPendingRetry(retry, read.readCount);
		} finally {
			read.finish();
		}
		await screen.findByRole("button", { name: /Practice reviews/u });
	});

	it("keeps the AI models refresh Retry focused when another read is refused", async () => {
		const client = await renderModelsRoute(() => [binding("PRACTICE_REVIEW", 20)]);
		const assignments = holdReadRetry("*/workspaces/acme/model-assignments", () =>
			HttpResponse.json({ status: 403 }, { status: 403 }),
		);
		const settings = holdReadRetry("*/workspaces/acme/llm/settings", () =>
			HttpResponse.json({ status: 503 }, { status: 503 }),
		);
		const key = workspaceGetLlmSettingsQueryKey({ path: { workspaceSlug: "acme" } });
		await act(async () => {
			await Promise.all([
				client.refetchQueries({ queryKey: MODEL_ASSIGNMENTS_QUERY_KEY, exact: true }),
				client.refetchQueries({ queryKey: key, exact: true }),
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

it("shows a slot refusal that names no tier as the server phrased it", async () => {
	server.use(
		http.put("*/workspaces/acme/model-assignments/PRACTICE_REVIEW", () =>
			HttpResponse.json(
				{
					type: "about:blank",
					title: "Conflict",
					status: 409,
					detail: "This model's data handling is not declared yet.",
				},
				{ status: 409 },
			),
		),
	);
	await renderModelsRoute(() => [binding("PRACTICE_REVIEW", 20, "IN_HOUSE")]);

	fireEvent.click(saveButton("Practice reviews", "In-house"));

	await within(row("Practice reviews", "In-house")).findByText(
		"This model's data handling is not declared yet.",
	);
});

it("saves and clears only the selected tier and lists only that tier's models", async () => {
	const user = userEvent.setup();
	let bindings: ModelAssignment[] = [
		binding("PRACTICE_REVIEW", 20, "IN_HOUSE"),
		binding("PRACTICE_REVIEW", 21, "CLOUD"),
	];
	mockModelsRoute(() => bindings);
	let savedTier: string | null = null;
	let deletedTier: string | null = null;
	server.use(
		http.put("*/workspaces/acme/model-assignments/PRACTICE_REVIEW", ({ request }) => {
			savedTier = new URL(request.url).searchParams.get("dataHandlingTier");
			return HttpResponse.json(binding("PRACTICE_REVIEW", 21, "CLOUD"));
		}),
		http.delete("*/workspaces/acme/model-assignments/PRACTICE_REVIEW", ({ request }) => {
			deletedTier = new URL(request.url).searchParams.get("dataHandlingTier");
			bindings = bindings.filter((entry) => entry.dataHandlingTier !== deletedTier);
			return new HttpResponse(null, { status: 204 });
		}),
	);
	const queryClient = renderRouteAt("/w/acme/admin/models");
	await screen.findByRole("button", { name: /Practice reviews/u }, ROUTE_RENDER_WAIT);
	const reviews = within(purposeRegion("Practice reviews"));

	await user.click(reviews.getByRole("combobox", { name: /Cloud/u }));
	const compatible = await screen.findByRole("option", { name: /GPT Other/u });
	expect(screen.queryByRole("option", { name: /GPT Test/u })).toBeNull();
	await user.click(compatible);
	await user.click(saveButton("Practice reviews", "Cloud"));
	await waitFor(() => expect(savedTier).toBe("CLOUD"));
	await waitFor(() => expect(saveButton("Practice reviews", "Cloud").disabled).toBe(false));

	await user.click(clearButton(row("Practice reviews", "Cloud")));
	await waitFor(() => expect(deletedTier).toBe("CLOUD"));
	await waitFor(() =>
		expect(queryClient.getQueryData<ModelAssignment[]>(MODEL_ASSIGNMENTS_QUERY_KEY)).toStrictEqual([
			binding("PRACTICE_REVIEW", 20, "IN_HOUSE"),
		]),
	);
	expect(pickerOf(row("Practice reviews", "In-house")).textContent).toContain("GPT Test");
	expect(pickerOf(row("Practice reviews", "Cloud")).textContent).toContain("Select a model");
});

it.each([
	{
		tier: "IN_HOUSE",
		memberChoice: { aiChoice: "IN_HOUSE_ONLY" },
		title: "In-house",
		id: 20,
		modelName: "GPT Test",
		inHouseReady: true,
		cloudReady: true,
		unavailableHeading: "Ask Hephaestus is not set up for your AI choice yet",
	},
	{
		tier: "CLOUD",
		memberChoice: { aiChoice: "CLOUD" },
		title: "Cloud",
		id: 21,
		modelName: "GPT Other",
		inHouseReady: false,
		cloudReady: true,
		unavailableHeading: "Ask Hephaestus is not set up for your AI choice yet",
	},
] as const)(
	"updates navigation and the conversation after adding and clearing a $tier Hephaestus assignment in the same workspace",
	async ({
		tier,
		memberChoice,
		title,
		id,
		modelName,
		inHouseReady,
		cloudReady,
		unavailableHeading,
	}) => {
		const user = userEvent.setup();
		let assignments: ModelAssignment[] = [];
		const unavailable: WorkspaceOnboarding = {
			...workspaceOnboarding(),
			...memberChoice,
			conversationRefusal: "UNAVAILABLE",
			aiOptions: [
				{
					choice: "IN_HOUSE_ONLY",
					conversationReady: false,
					practiceReviewsReady: false,
					models: [],
				},
				{ choice: "CLOUD", conversationReady: false, practiceReviewsReady: false, models: [] },
			],
		};
		const ready: WorkspaceOnboarding = {
			...workspaceOnboarding(),
			...memberChoice,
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
		let onboarding = unavailable;
		mockModelsRoute(() => assignments);
		server.use(
			http.get("*/workspaces/acme/onboarding/me", () => HttpResponse.json(onboarding)),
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
						purposes: ["CONVERSATION"],
					} satisfies AvailableLlmModel,
				]),
			),
			http.put("*/workspaces/acme/model-assignments/CONVERSATION", () => {
				const saved = binding("CONVERSATION", id, tier);
				assignments = [saved];
				onboarding = ready;
				return HttpResponse.json(saved);
			}),
			http.delete("*/workspaces/acme/model-assignments/CONVERSATION", () => {
				assignments = [];
				onboarding = unavailable;
				return new HttpResponse(null, { status: 204 });
			}),
			...new ConversationFake().handlers(),
		);
		const { router, queryClient } = renderRouteAtWithRouter("/w/acme/admin/models");
		await screen.findByRole("button", { name: /Ask Hephaestus/u }, ROUTE_RENDER_WAIT);
		await waitFor(() =>
			expect(
				queryClient.getQueryState(getMemberOnboardingQueryKey({ path: { workspaceSlug: "acme" } }))
					?.status,
			).toBe("success"),
		);
		expect(screen.queryByRole("link", { name: /Ask Hephaestus/u })).toBeNull();

		await user.click(pickerOf(row("Ask Hephaestus", title)));
		await user.click(await screen.findByRole("option", { name: new RegExp(modelName, "u") }));
		await user.click(saveButton("Ask Hephaestus", title));
		await user.click(
			await screen.findByRole("link", { name: /Ask Hephaestus/u }, ROUTE_RENDER_WAIT),
		);
		await screen.findByRole("textbox", { name: "Message Hephaestus" }, ROUTE_RENDER_WAIT);

		await act(async () => {
			await router.navigate({
				to: "/w/$workspaceSlug/admin/models",
				params: { workspaceSlug: "acme" },
			});
		});
		await screen.findByRole("button", { name: /Ask Hephaestus/u }, ROUTE_RENDER_WAIT);
		await user.click(clearButton(row("Ask Hephaestus", title)));
		await waitFor(
			() => expect(screen.queryByRole("link", { name: /Ask Hephaestus/u })).toBeNull(),
			ROUTE_RENDER_WAIT,
		);
		await act(async () => {
			await router.navigate({
				to: "/w/$workspaceSlug/conversation",
				params: { workspaceSlug: "acme" },
			});
		});
		await screen.findByRole("heading", { name: unavailableHeading }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("textbox", { name: "Message Hephaestus" })).toBeNull();
	},
);

it("resets model drafts on workspace navigation while a previous workspace save completes", async () => {
	mockModelsRoute(() => [binding("PRACTICE_REVIEW", 20)]);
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
	mockModelsRoute(() => [binding("PRACTICE_REVIEW", 20)]);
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
	mockModelsRoute(() => [binding("PRACTICE_REVIEW", 20)]);
	const { router } = renderRouteAtWithRouter("/w/acme/admin/models?purpose=SOMETHING_ELSE");
	await screen.findByRole("button", { name: /^Ask Hephaestus/u }, ROUTE_RENDER_WAIT);
	expect(router.state.location.search.purpose).toBeUndefined();
	expect(
		within(screen.getByRole("main")).queryAllByRole("button", { expanded: true }),
	).toStrictEqual([]);
});

it("keeps a refusal of the chosen model's kind on the row that sent it", async () => {
	server.use(
		http.put("*/workspaces/acme/model-assignments/PRACTICE_REVIEW", () =>
			HttpResponse.json(
				{
					type: "about:blank",
					title: "Bad Request",
					status: 400,
					detail: "This model cannot run practice reviews. Choose another model.",
				},
				{ status: 400 },
			),
		),
	);
	await renderModelsRoute(() => [binding("PRACTICE_REVIEW", 20, "IN_HOUSE")]);

	fireEvent.click(saveButton("Practice reviews", "In-house"));

	const inHouse = row("Practice reviews", "In-house");
	await within(inHouse).findByText("This model cannot run practice reviews. Choose another model.");
	expect(pickerOf(inHouse).getAttribute("aria-invalid")).toBe("true");
});

const OWN_CONNECTION = {
	id: 7,
	slug: "own",
	displayName: "Own OpenAI",
	authMode: "BEARER",
	apiProtocol: "openai-completions",
	purposes: ["PRACTICE_REVIEW", "CONVERSATION"],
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

function mockOwnProviders(models: () => Wire<WorkspaceLlmModel>[]) {
	mockModelsRoute(() => [binding("PRACTICE_REVIEW", 20)]);
	server.use(
		http.get("*/workspaces/:workspaceSlug/llm/settings", () =>
			HttpResponse.json({ ownProviderAllowed: true }),
		),
		http.get("*/workspaces/:workspaceSlug/llm/connections", () =>
			HttpResponse.json([OWN_CONNECTION]),
		),
		http.get("*/workspaces/:workspaceSlug/llm/models", () => HttpResponse.json(models())),
	);
}

it("keeps the provider dialog Retry focused while the models read finishes", async () => {
	mockOwnProviders(() => [ownModel(40, "Own chat")]);
	const client = renderRouteAt("/w/acme/admin/models");
	await userEvent.click(
		await screen.findByRole("button", { name: "Edit Own OpenAI" }, ROUTE_RENDER_WAIT),
	);
	const dialog = await screen.findByRole("dialog", { name: "Edit provider" });
	const connections = holdReadRetry("*/workspaces/acme/llm/connections", () =>
		HttpResponse.json({ status: 403 }, { status: 403 }),
	);
	const models = holdReadRetry("*/workspaces/acme/llm/models", () =>
		HttpResponse.json({ status: 503 }, { status: 503 }),
	);
	const scope = { path: { workspaceSlug: "acme" } };
	const key = workspaceListLlmConnectionsQueryKey(scope);
	await act(async () => {
		await Promise.all([
			client.refetchQueries({ queryKey: key, exact: true }),
			client.refetchQueries({ queryKey: workspaceListLlmModelsQueryKey(scope), exact: true }),
		]);
	});
	const retry = await within(dialog).findByRole("button", { name: "Retry" });
	try {
		retry.focus();
		await userEvent.keyboard("{Enter}");
		await waitFor(() => expect(models.readCount()).toBe(2));
		connections.finish();
		await waitFor(() => expect(client.getQueryState(key)?.fetchStatus).toBe("idle"));
		await screen.findByText(/Ask a workspace admin or instance admin for access/u);
		expect(retry.isConnected).toBe(true);
		expect(document.activeElement).toBe(retry);
		expect(retry.getAttribute("aria-disabled")).toBe("true");
	} finally {
		connections.finish();
		models.finish();
	}
	await waitFor(() => expect(screen.queryByRole("dialog", { name: "Edit provider" })).toBeNull());
});

const inHousePicker = () =>
	within(
		within(purposeRegion("Ask Hephaestus")).getByRole("group", { name: "In-house" }),
	).getByRole("combobox");

it("offers a model added under the workspace's own provider in the pickers above, without a reload", async () => {
	const user = userEvent.setup();
	let added: Wire<WorkspaceLlmModel>[] = [];
	mockOwnProviders(() => added);
	server.use(
		http.get("*/workspaces/:workspaceSlug/llm/available-models", () =>
			// Only a Cloud model is shared, so the In-house row has nothing to offer until one is added.
			HttpResponse.json([
				...MODELS.filter((model) => model.dataHandlingTier === "CLOUD"),
				...added.map((model) => ({
					id: model.id,
					scope: "WORKSPACE",
					displayName: model.displayName,
					connectionDisplayName: model.connectionDisplayName,
					pricingMode: model.pricingMode,
					dataHandlingTier: model.dataHandlingTier,
					purposes: ["PRACTICE_REVIEW", "CONVERSATION"],
				})),
			]),
		),
		http.post("*/workspaces/acme/llm/connections/7/models", () => {
			added = [ownModel(40, "Own chat")];
			return HttpResponse.json(added[0]);
		}),
	);
	renderRouteAt("/w/acme/admin/models");
	const card = within(await screen.findByRole("region", { name: "Own OpenAI" }, ROUTE_RENDER_WAIT));
	expect(inHousePicker().hasAttribute("disabled")).toBe(true);

	await user.click(card.getByRole("button", { name: "Add model to Own OpenAI" }));
	const dialog = within(await screen.findByRole("dialog"));
	await user.type(dialog.getByLabelText("Display name"), "Own chat");
	await user.type(dialog.getByLabelText("Upstream model ID"), "own-chat");
	await user.click(dialog.getByRole("button", { name: "Add inactive model" }));

	await waitFor(() => expect(inHousePicker().hasAttribute("disabled")).toBe(false));
	await user.click(inHousePicker());
	await screen.findByRole("option", { name: /Own chat/u });
});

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
	mockOwnProviders(() => [{ ...own, enabled: modelEnabled }]);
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
								purposes: ["CONVERSATION"],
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

it("shows whom each assignment serves again after a write to the workspace's own models", async () => {
	mockOwnModelAssigned();
	renderRouteAt("/w/acme/admin/models");
	await screen.findByRole("region", { name: "Own OpenAI" }, ROUTE_RENDER_WAIT);
	await waitFor(() => expect(rowSummary("Ask Hephaestus")).toContain("Cloud: Own chat"));

	await turnOffModel("Own chat");

	await waitFor(() => expect(rowSummary("Ask Hephaestus")).toContain("Cloud: GPT TestIn-house"));
});

it("reads this month's usage again after a write to the workspace's own models", async () => {
	const { usageReads } = mockOwnModelAssigned();
	renderRouteAt("/w/acme/admin/models");
	await screen.findByRole("region", { name: "Own OpenAI" }, ROUTE_RENDER_WAIT);
	await waitFor(() => expect(usageReads()).toBe(1));

	await turnOffModel("Own chat");

	await waitFor(() => expect(usageReads()).toBe(2));
});

it("no longer says that the key is refused after a model test succeeds", async () => {
	let provider: Wire<WorkspaceLlmConnection> = {
		...OWN_CONNECTION,
		keyRefusedAt: "2026-07-02T00:00:00Z",
	};
	mockOwnProviders(() => [ownModel(10, "Own chat")]);
	server.use(
		http.get("*/workspaces/:workspaceSlug/llm/connections", () => HttpResponse.json([provider])),
		http.put("*/workspaces/acme/llm/models/10/capabilities", () => {
			provider = OWN_CONNECTION;
			return HttpResponse.json({ forcedToolChoice: true });
		}),
	);
	renderRouteAt("/w/acme/admin/models");
	await screen.findByText(/First refused/u, undefined, ROUTE_RENDER_WAIT);

	fireEvent.click(screen.getByRole("button", { name: "Edit Own chat" }));
	fireEvent.click(await screen.findByRole("button", { name: "Test tool choice" }));

	await waitFor(() => expect(screen.queryByText(/First refused/u)).toBeNull());
});

it("keeps each provider's test pending on its own card when two run at once", async () => {
	// Track each concurrent provider probe so a fast answer cannot clear another provider's pending state.
	const slowProbe = deferred();
	const second = { ...OWN_CONNECTION, id: 8, displayName: "Second provider" };
	mockOwnProviders(() => []);
	server.use(
		http.get("*/workspaces/:workspaceSlug/llm/connections", () =>
			HttpResponse.json([OWN_CONNECTION, second]),
		),
		http.post("*/workspaces/acme/llm/connections/7/probe", async () => {
			await slowProbe.promise;
			return HttpResponse.json({ reachable: true, modelCount: 3 });
		}),
		http.post("*/workspaces/acme/llm/connections/8/probe", () =>
			HttpResponse.json({ reachable: true, modelCount: 1 }),
		),
	);
	renderRouteAt("/w/acme/admin/models");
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
});

async function confirmDelete(name: string) {
	fireEvent.click(await screen.findByRole("button", { name: `Delete ${name}` }, ROUTE_RENDER_WAIT));
	const dialog = await screen.findByRole("alertdialog");
	fireEvent.click(within(dialog).getByRole("button", { name: "Delete model" }));
	await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
}

it("keeps each model's delete pending on its own row when two run at once", async () => {
	// Track each model write so one settled request cannot re-enable another model's pending delete.
	const slowDelete = deferred();
	let slowDeleteCalls = 0;
	mockOwnProviders(() => [ownModel(10, "Slow model"), ownModel(20, "Fast model")]);
	server.use(
		http.delete("*/workspaces/acme/llm/models/10", async () => {
			slowDeleteCalls += 1;
			await slowDelete.promise;
			return new HttpResponse(null, { status: 204 });
		}),
		http.delete("*/workspaces/acme/llm/models/20", () => new HttpResponse(null, { status: 204 })),
	);
	renderRouteAt("/w/acme/admin/models");

	await confirmDelete("Slow model");
	await waitFor(() => expect(slowDeleteCalls).toBe(1));
	await confirmDelete("Fast model");

	expect(
		screen.getByRole<HTMLButtonElement>("button", { name: "Delete Slow model" }).disabled,
	).toBe(true);
	slowDelete.resolve();
	await waitFor(() =>
		expect(
			screen.getByRole<HTMLButtonElement>("button", { name: "Delete Slow model" }).disabled,
		).toBe(false),
	);
	expect(slowDeleteCalls).toBe(1);
});

it("keeps another provider's edit open and savable while an earlier provider's update finishes", async () => {
	const user = userEvent.setup();
	const second = { ...OWN_CONNECTION, id: 8, displayName: "Second provider" };
	const slowUpdate = deferred();
	const updates: { id: number; displayName?: string }[] = [];
	let connectionReads = 0;
	mockOwnProviders(() => []);
	server.use(
		http.get("*/workspaces/:workspaceSlug/llm/connections", () => {
			connectionReads += 1;
			return HttpResponse.json([OWN_CONNECTION, second]);
		}),
		http.patch<PathParams, { displayName?: string }>(
			"*/workspaces/acme/llm/connections/7",
			async ({ request }) => {
				const body = await request.json();
				updates.push({ id: 7, displayName: body.displayName });
				await slowUpdate.promise;
				return HttpResponse.json(OWN_CONNECTION);
			},
		),
		http.patch<PathParams, { displayName?: string }>(
			"*/workspaces/acme/llm/connections/8",
			async ({ request }) => {
				const body = await request.json();
				updates.push({ id: 8, displayName: body.displayName });
				return HttpResponse.json({ ...second, displayName: "Second provider renamed" });
			},
		),
	);
	renderRouteAt("/w/acme/admin/models");
	// A failed assertion must still answer the held update, or the test leaves it open.
	try {
		const editFirst = await screen.findByRole<HTMLButtonElement>(
			"button",
			{ name: "Edit Own OpenAI" },
			ROUTE_RENDER_WAIT,
		);
		await user.click(editFirst);
		const first = within(await screen.findByRole("dialog", { name: "Edit provider" }));
		await user.click(first.getByRole("button", { name: "Save changes" }));
		await waitFor(() => expect(updates).toStrictEqual([{ id: 7, displayName: "Own OpenAI" }]));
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
		const savableWhileFirstSaves = !save.disabled;

		const readsBefore = connectionReads;
		await act(async () => {
			slowUpdate.resolve();
		});
		// The first update's success reads the providers again; by then it has done all it does.
		await waitFor(() => expect(connectionReads).toBeGreaterThan(readsBefore));
		expect({
			savableWhileFirstSaves,
			stillOpen: screen.queryByRole("dialog", { name: "Edit provider" }) === secondDialog,
			draft: name.value,
		}).toStrictEqual({
			savableWhileFirstSaves: true,
			stillOpen: true,
			draft: "Second provider renamed",
		});

		await user.click(save);
		await waitFor(() =>
			expect(updates).toStrictEqual([
				{ id: 7, displayName: "Own OpenAI" },
				{ id: 8, displayName: "Second provider renamed" },
			]),
		);
	} finally {
		slowUpdate.resolve();
	}
});

it.each([
	{
		start: "an update of another model",
		openHeld: "Edit Slow model",
		heldTitle: "Edit model",
		// The stored model saves as it is.
		heldFields: [],
		submit: "Save changes",
	},
	{
		start: "a new model",
		openHeld: "Add model to Own OpenAI",
		heldTitle: "Add model",
		heldFields: [
			["Display name", "Added model"],
			["Upstream model ID", "added-model"],
		],
		submit: "Add inactive model",
	},
] as const)(
	"keeps a model's edit open and savable while $start finishes",
	async ({ openHeld, heldTitle, heldFields, submit }) => {
		const user = userEvent.setup();
		const slowWrite = deferred();
		const writes: string[] = [];
		const updates: { id: number; displayName?: string }[] = [];
		let modelReads = 0;
		// A model without metered cost must say why, or its form refuses to save it unchanged.
		const priceNote = "Covered by our provider contract.";
		const models = [
			{ ...ownModel(10, "Slow model"), priceNote },
			{ ...ownModel(20, "Draft model"), priceNote },
		];
		mockOwnProviders(() => models);
		server.use(
			http.get("*/workspaces/:workspaceSlug/llm/models", () => {
				modelReads += 1;
				return HttpResponse.json(models);
			}),
			http.patch("*/workspaces/acme/llm/models/10", async () => {
				writes.push("PATCH 10");
				await slowWrite.promise;
				return HttpResponse.json(models[0]);
			}),
			http.post("*/workspaces/acme/llm/connections/7/models", async () => {
				writes.push("POST");
				await slowWrite.promise;
				return HttpResponse.json(ownModel(30, "Added model"));
			}),
			http.patch<PathParams, { displayName?: string }>(
				"*/workspaces/acme/llm/models/20",
				async ({ request }) => {
					const body = await request.json();
					updates.push({ id: 20, displayName: body.displayName });
					return HttpResponse.json(ownModel(20, "Draft model renamed"));
				},
			),
		);
		renderRouteAt("/w/acme/admin/models");
		// A failed assertion must still answer the held write, or the test leaves it open.
		try {
			await user.click(await screen.findByRole("button", { name: openHeld }, ROUTE_RENDER_WAIT));
			const held = within(await screen.findByRole("dialog", { name: heldTitle }));
			for (const [label, value] of heldFields) {
				await user.type(held.getByLabelText(label), value);
			}
			await user.click(held.getByRole("button", { name: submit }));
			await waitFor(() => expect(writes).toHaveLength(1));
			await user.click(held.getByRole("button", { name: "Cancel" }));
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
			const savableWhileOtherSaves = !save.disabled;

			const readsBefore = modelReads;
			await act(async () => {
				slowWrite.resolve();
			});
			// The held write's success reads the models again; by then it has done all it does.
			await waitFor(() => expect(modelReads).toBeGreaterThan(readsBefore));
			expect({
				savableWhileOtherSaves,
				stillOpen: screen.queryByRole("dialog", { name: "Edit model" }) === draftDialog,
				draft: name.value,
			}).toStrictEqual({
				savableWhileOtherSaves: true,
				stillOpen: true,
				draft: "Draft model renamed",
			});

			await user.click(save);
			await waitFor(() =>
				expect(updates).toStrictEqual([{ id: 20, displayName: "Draft model renamed" }]),
			);
			expect(writes).toHaveLength(1);
		} finally {
			slowWrite.resolve();
		}
	},
);

it("warns when the tool-choice test of a new model does not finish, and marks the model not tested", async () => {
	const user = userEvent.setup();
	const models: Wire<WorkspaceLlmModel>[] = [
		{ ...ownModel(10, "Tested model"), forcedToolChoice: true },
	];
	mockOwnProviders(() => models);
	server.use(
		http.post("*/workspaces/acme/llm/connections/7/models", () => {
			const created = { ...ownModel(30, "Added model"), enabled: false, readiness: "OFF" as const };
			models.push(created);
			return HttpResponse.json({ ...created, toolChoiceTestError: "AUTH" });
		}),
	);
	renderRouteAt("/w/acme/admin/models");
	try {
		await user.click(
			await screen.findByRole("button", { name: "Add model to Own OpenAI" }, ROUTE_RENDER_WAIT),
		);
		const dialog = within(await screen.findByRole("dialog", { name: "Add model" }));
		await user.type(dialog.getByLabelText("Display name"), "Added model");
		await user.type(dialog.getByLabelText("Upstream model ID"), "added-model");
		await user.click(dialog.getByRole("button", { name: "Add inactive model" }));

		await screen.findByText("Tool choice not tested");
		screen.getByText(
			"The provider did not accept the key. The model is saved and stays not tested.",
		);
		const added = await screen.findByRole("row", { name: /Added model/u });
		within(added).getByText("Not tested");
		const tested = screen.getByRole("row", { name: /Tested model/u });
		expect(within(tested).queryByText("Not tested")).toBeNull();
	} finally {
		toast.dismiss();
	}
});

it.each([
	{
		save: "a new provider",
		method: "post",
		path: "*/workspaces/acme/llm/connections",
		open: "Add provider",
		title: "Add provider",
		fields: [
			["Display name", "Second provider"],
			["Base URL", "https://second.example.test/v1"],
		],
		submit: "Add provider",
	},
	{
		save: "a provider edit",
		method: "patch",
		path: "*/workspaces/acme/llm/connections/7",
		open: "Edit Own OpenAI",
		title: "Edit provider",
		fields: [],
		submit: "Save changes",
	},
] as const)(
	"asks for a fresh sign-in in place of $save and says it was not saved",
	async ({ method, path, open, title, fields, submit }) => {
		mockOwnProviders(() => []);
		server.use(
			http[method](path, () =>
				HttpResponse.json(
					{ status: 403, type: problemType("step-up-required"), maxAgeSeconds: 300 },
					{ status: 403 },
				),
			),
			http.get("*/user", () =>
				HttpResponse.json({
					...currentUser,
					linkedProviders: [{ type: "GITLAB", serverUrl: "https://gitlab.lrz.de" }],
				}),
			),
		);
		renderRouteAt("/w/acme/admin/models");
		try {
			fireEvent.click(await screen.findByRole("button", { name: open }, ROUTE_RENDER_WAIT));
			const form = await screen.findByRole("dialog", { name: title });
			for (const [label, value] of fields) {
				fireEvent.change(within(form).getByLabelText(label), { target: { value } });
			}
			fireEvent.click(within(form).getByRole("button", { name: submit }));

			const ask = await screen.findByRole("dialog", { name: "Confirm access" });
			expect(ask.textContent).toContain("sign-in from the last 5 minutes");
			expect(within(ask).getByRole("button", { name: "Continue with GitLab" })).not.toBeNull();
			// The ask replaces the form it came from rather than stacking on top of it.
			expect(screen.queryByRole("dialog", { name: title })).toBeNull();
			await screen.findByText("Changes were not saved. Confirm access and try again.");
			// The refusal is about this session, not about the instance's registration switch.
			expect(screen.queryByText("New workspace providers and models are disabled")).toBeNull();
		} finally {
			toast.dismiss();
		}
	},
);

it("shows that registration is off when the server refuses a new provider for any other reason", async () => {
	mockOwnProviders(() => []);
	server.use(
		http.post("*/workspaces/acme/llm/connections", () =>
			HttpResponse.json({ status: 403 }, { status: 403 }),
		),
	);
	renderRouteAt("/w/acme/admin/models");
	try {
		fireEvent.click(await screen.findByRole("button", { name: "Add provider" }, ROUTE_RENDER_WAIT));
		const form = await screen.findByRole("dialog", { name: "Add provider" });
		fireEvent.change(within(form).getByLabelText("Display name"), {
			target: { value: "Second provider" },
		});
		fireEvent.change(within(form).getByLabelText("Base URL"), {
			target: { value: "https://second.example.test/v1" },
		});
		fireEvent.click(within(form).getByRole("button", { name: "Add provider" }));

		await screen.findByText("New workspace providers and models are disabled");
		expect(screen.queryByRole("dialog", { name: "Confirm access" })).toBeNull();
	} finally {
		toast.dismiss();
	}
});
