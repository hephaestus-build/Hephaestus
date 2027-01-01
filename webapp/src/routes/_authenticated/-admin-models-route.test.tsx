import { act, cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http, type PathParams } from "msw";
import { beforeAll, afterEach, describe, expect, it } from "vitest";

import type {
	LlmConnection,
	LlmModel,
	NewWorkspaceBudget,
	PersonalAiSettings,
} from "@/api/types.gen";
import { problemType } from "@/lib/problem-detail";
import { currentUser } from "@/mocks/fixtures/auth";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/admin/models"), ROUTE_RENDER_WAIT.timeout);

const PERSONAL: PersonalAiSettings = {
	cloudModelId: 7,
	monthlyBudgetUsd: 200,
	personMonthlyBudgetUsd: 5,
	models: [{ id: 7, displayName: "Chosen model", tier: "CLOUD" }],
	etag: '"1"',
};

function mockPage(connections: LlmConnection[] = [], models: LlmModel[] = []) {
	server.use(
		http.get("*/admin/llm/connections", () => HttpResponse.json(connections)),
		http.get("*/admin/llm/models", () => HttpResponse.json(models)),
		http.get("*/admin/workspaces", () => HttpResponse.json([])),
		// Unmocked, the policy card's switch flips from controlled to uncontrolled mid-test.
		http.get("*/admin/llm/settings", () =>
			HttpResponse.json({ allowWorkspaceConnections: true, allowedEgressHosts: "" }),
		),
		http.get("*/admin/llm/personal", () => HttpResponse.json(PERSONAL)),
		http.get("*/admin/llm/new-workspace-budget", () =>
			HttpResponse.json({ choice: "NOT_CHOSEN" } satisfies NewWorkspaceBudget),
		),
	);
}

let queryClient: ReturnType<typeof renderRouteAt> | undefined;

afterEach(async () => {
	// Unmount observers before cancelling requests and release cache timers before jsdom closes.
	await act(async () => {
		cleanup();
		await queryClient?.cancelQueries();
		queryClient?.clear();
	});
	queryClient = undefined;
});

async function renderModelsRoute() {
	queryClient = renderRouteAt("/admin/models");
	return screen.findByRole("heading", { name: "AI models" }, ROUTE_RENDER_WAIT);
}

function saveButton() {
	const form = screen.getByRole("form", { name: "Questions outside a workspace" });
	return within(form).getByRole("button", { name: "Save settings" });
}

/** A connection with no models on it turns off without a confirm, so every fixture here has one. */
function model(id: number, connectionId: number, displayName: string) {
	return {
		id,
		connectionId,
		connectionDisplayName: `Connection ${connectionId}`,
		slug: `model-${id}`,
		displayName,
		upstreamModelId: `upstream-${id}`,
		dataHandlingTier: "UNDECLARED" as const,
		enabled: true,
		// No price is set on these fixtures, as the server would report it.
		readiness: "PRICE_MISSING" as const,
		visibility: "PUBLIC" as const,
		grantedWorkspaceIds: [],
		limits: { contextWindow: 128_000, maxOutputTokens: 16_384, bounded: true },
		createdAt: new Date("2026-07-01T00:00:00Z"),
	};
}

function connection(id: number, displayName: string): LlmConnection {
	return {
		id,
		slug: `connection-${id}`,
		displayName,
		authMode: "BEARER",
		apiProtocol: "openai-responses",

		baseUrl: `https://provider-${id}.example.test/v1`,
		enabled: true,
		hasApiKey: true,
		apiKeyLast4: "1111",
		createdAt: new Date("2026-07-01T00:00:00Z"),
	};
}

/** Every refusal that asks for a fresh sign-in says so without a dialog, whether or not the ask appears. */
const STEP_UP_NOTICE = "Changes were not saved. Confirm access and try again.";

async function confirmTurnOff(name: string) {
	fireEvent.click(await screen.findByRole("switch", { name }, ROUTE_RENDER_WAIT));
	const dialog = await screen.findByRole("alertdialog");
	fireEvent.click(within(dialog).getByRole("button", { name: "Turn off provider" }));
	await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
}

/** Answers the writes in turn with `answers`, the defaults that they choose. */
function recordWrites(answers: NewWorkspaceBudget[] = []) {
	const writes: unknown[] = [];
	server.use(
		http.put("*/admin/llm/new-workspace-budget", async ({ request }) => {
			writes.push(await request.json());
			return HttpResponse.json(answers[writes.length - 1]);
		}),
		http.delete("*/admin/llm/new-workspace-budget", () => {
			writes.push("DELETE");
			return HttpResponse.json({ choice: "NOT_CHOSEN" } satisfies NewWorkspaceBudget);
		}),
	);
	return writes;
}

async function openDialog(action: string) {
	fireEvent.click(await screen.findByRole("button", { name: action }, ROUTE_RENDER_WAIT));
	return within(await screen.findByRole("dialog"));
}

const refused = () => HttpResponse.json({ status: 500 }, { status: 500 });

describe("instance AI models route", () => {
	it("links the staged model setup in the admin guide", async () => {
		mockPage();
		renderRouteAt("/admin/models");

		const guide = await screen.findByRole(
			"link",
			{ name: /^Set up a model step by step\s*\(opens in a new tab\)$/u },
			ROUTE_RENDER_WAIT,
		);
		expect(guide.getAttribute("href")).toMatch(
			/\/admin\/ai-providers#1-the-staged-flow-and-why-it-is-staged$/u,
		);
	});

	it("draws the models table under its real headers while the first read of models is in flight", async () => {
		const modelsRead = deferred();
		let modelsRequested = false;
		mockPage([connection(1, "Shared OpenAI")]);
		server.use(
			http.get("*/admin/llm/models", async () => {
				modelsRequested = true;
				await modelsRead.promise;
				return HttpResponse.json([model(7, 1, "GPT Test")]);
			}),
		);

		// A failed assertion must still answer the held read, or cleanup waits on it.
		try {
			await renderModelsRoute();
			// The connection is on screen, so it is selected, and its models are still being read.
			await screen.findByRole("switch", { name: "Shared OpenAI" }, ROUTE_RENDER_WAIT);
			await waitFor(() => expect(modelsRequested).toBe(true));

			// The region keeps the shape it resolves to, rather than a fixed-height spinner standing in.
			const table = screen.getByRole("table", { name: "Models on Shared OpenAI" });
			expect(table.getAttribute("aria-busy")).toBe("true");
			for (const header of ["Model", "Data handling", "Price", "Workspace access", "Status"]) {
				within(table).getByRole("columnheader", { name: header });
			}
			expect(screen.queryByRole("status", { name: "Loading models" })).toBeNull();
			expect(within(table).queryByText("No models yet", { exact: false })).toBeNull();

			modelsRead.resolve();
			await screen.findByText("GPT Test", undefined, ROUTE_RENDER_WAIT);
			expect(
				screen.getByRole("table", { name: "Models on Shared OpenAI" }).getAttribute("aria-busy"),
			).toBeNull();
		} finally {
			modelsRead.resolve();
		}
	});

	it("shows the server's readiness for a model again after its connection turns off", async () => {
		// The server's state: turning the connection off changes the model's readiness with it.
		let provider = connection(1, "Main provider");
		let mainModel: LlmModel = { ...model(11, 1, "Main model"), readiness: "READY" };
		mockPage();
		server.use(
			http.get("*/admin/llm/connections", () => HttpResponse.json([provider])),
			http.get("*/admin/llm/models", () => HttpResponse.json([mainModel])),
			http.patch("*/admin/llm/connections/1", () => {
				provider = { ...provider, enabled: false };
				mainModel = { ...mainModel, readiness: "CONNECTION_OFF" };
				return HttpResponse.json(provider);
			}),
		);

		await renderModelsRoute();
		const row = await screen.findByRole("row", { name: /Main model/u }, ROUTE_RENDER_WAIT);
		expect(within(row).getByText("Ready").textContent).toBe("Ready");

		await confirmTurnOff("Main provider");

		await waitFor(() =>
			expect(
				within(screen.getByRole("row", { name: /Main model/u })).queryByText("Provider off"),
			).not.toBeNull(),
		);
	});

	it("no longer says that the key is refused after a model test succeeds", async () => {
		let provider: LlmConnection = {
			...connection(1, "Main provider"),
			keyRefusedAt: new Date("2026-07-02T00:00:00Z"),
		};
		mockPage([], [model(11, 1, "Main model")]);
		server.use(
			http.get("*/admin/llm/connections", () => HttpResponse.json([provider])),
			http.put("*/admin/llm/models/11/capabilities", () => {
				provider = { ...provider, keyRefusedAt: undefined };
				return HttpResponse.json({ forcedToolChoice: true });
			}),
		);
		await renderModelsRoute();
		await screen.findByText(/First refused/u, undefined, ROUTE_RENDER_WAIT);

		fireEvent.click(await screen.findByRole("button", { name: "Edit Main model" }));
		fireEvent.click(await screen.findByRole("button", { name: "Test tool choice" }));

		await waitFor(() => expect(screen.queryByText(/First refused/u)).toBeNull());
	});

	it("keeps each connection's toggle pending independently when two run at once", async () => {
		const slowToggle = deferred();
		let slowToggleCalls = 0;
		const connections = [connection(1, "Slow provider"), connection(2, "Fast provider")];
		const models = [model(11, 1, "Slow model"), model(12, 2, "Fast model")];
		mockPage(connections, models);
		server.use(
			http.patch("*/admin/llm/connections/1", async () => {
				slowToggleCalls += 1;
				await slowToggle.promise;
				return HttpResponse.json({ ...connections[0], enabled: false });
			}),
			http.patch("*/admin/llm/connections/2", () =>
				HttpResponse.json({ ...connections[1], enabled: false }),
			),
		);

		await renderModelsRoute();

		await confirmTurnOff("Slow provider");
		await waitFor(() => expect(slowToggleCalls).toBe(1));
		await confirmTurnOff("Fast provider");
		await waitFor(() =>
			expect(
				screen.getByRole("switch", { name: "Fast provider" }).getAttribute("aria-busy"),
			).toBeNull(),
		);

		expect(screen.getByRole("switch", { name: "Slow provider" }).getAttribute("aria-busy")).toBe(
			"true",
		);
		expect(
			screen.getByRole("button", { name: "Edit Slow provider" }).getAttribute("aria-disabled"),
		).toBe("true");
		expect(
			screen
				.getByRole("button", { name: "Edit Fast provider" })
				.matches(":disabled, [aria-disabled=true]"),
		).toBe(false);

		slowToggle.resolve();
		await waitFor(() =>
			expect(
				screen.getByRole("switch", { name: "Slow provider" }).getAttribute("aria-busy"),
			).toBeNull(),
		);
	});

	it("lets the access dialog be dismissed while its save is still in flight", async () => {
		// There is no request timeout, so a dialog that refuses to close while `isPending` traps focus
		// with nothing left to release it.
		const slowSharing = deferred();
		let sharingCalls = 0;
		const connections = [connection(1, "Shared OpenAI")];
		const sharedModel = model(7, 1, "GPT Test");
		mockPage(connections, [sharedModel]);
		server.use(
			http.put("*/admin/llm/models/7/sharing", async () => {
				sharingCalls += 1;
				await slowSharing.promise;
				return HttpResponse.json(sharedModel);
			}),
		);

		await renderModelsRoute();

		fireEvent.click(
			await screen.findByRole("button", { name: "Manage access for GPT Test" }, ROUTE_RENDER_WAIT),
		);
		const dialog = await screen.findByRole("dialog");
		fireEvent.click(within(dialog).getByRole("button", { name: "Save access" }));
		await waitFor(() => expect(sharingCalls).toBe(1));

		fireEvent.click(within(dialog).getByRole("button", { name: "Cancel" }));

		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		// The request was not cancelled, so the row stays disabled: no second save behind a dismissal.
		expect(
			screen.getByRole<HTMLButtonElement>("button", { name: "Manage access for GPT Test" })
				.disabled,
		).toBe(true);

		slowSharing.resolve();
		await waitFor(() =>
			expect(
				screen.getByRole<HTMLButtonElement>("button", { name: "Manage access for GPT Test" })
					.disabled,
			).toBe(false),
		);
	});

	it("fills the missing cache rate of a past price", async () => {
		const past = {
			id: 31,
			pricingMode: "PRICED",
			per1mInputUsd: 3,
			per1mOutputUsd: 15,
			per1mCacheReadUsd: 0.3,
			currency: "USD",
			effectiveFrom: "2026-05-01T10:00:00Z",
			effectiveTo: "2026-07-01T10:00:00Z",
		};
		let incomplete = [past];
		const saved: unknown[] = [];
		mockPage([connection(1, "Shared OpenAI")], [model(7, 1, "GPT Test")]);
		server.use(
			http.get("*/admin/llm/models/7/prices/incomplete", () =>
				HttpResponse.json({
					content: incomplete,
					page: 0,
					size: 100,
					totalElements: incomplete.length,
					totalPages: incomplete.length,
				}),
			),
			http.put("*/admin/llm/models/7/prices/31/cache-rates", async ({ request }) => {
				saved.push(await request.json());
				incomplete = [];
				return HttpResponse.json({ ...past, per1mCacheWriteUsd: 3.75 });
			}),
		);

		await renderModelsRoute();
		fireEvent.click(
			await screen.findByRole("button", { name: "Cache rates for GPT Test" }, ROUTE_RENDER_WAIT),
		);
		const dialog = await screen.findByRole("dialog", { name: "Missing cache rates for GPT Test" });
		const rate = await within(dialog).findByLabelText("Cache write (USD)");
		expect(within(dialog).queryByLabelText("Cache read (USD)")).toBeNull();
		fireEvent.change(rate, { target: { value: "3.75" } });
		fireEvent.click(within(dialog).getByRole("button", { name: "Save rates" }));

		await within(dialog).findByText("All prices include cache rates.");
		expect(saved).toStrictEqual([{ per1mCacheWriteUsd: 3.75 }]);
	});

	it("reads the prices again at each opening of the cache rates", async () => {
		let incomplete: object[] = [];
		mockPage([connection(1, "Shared OpenAI")], [model(7, 1, "GPT Test")]);
		server.use(
			http.get("*/admin/llm/models/7/prices/incomplete", () =>
				HttpResponse.json({
					content: incomplete,
					page: 0,
					size: 100,
					totalElements: incomplete.length,
					totalPages: incomplete.length,
				}),
			),
		);

		await renderModelsRoute();
		// The app keeps a read for a while; without this, the test client reads again by itself.
		queryClient?.setDefaultOptions({ queries: { retry: false, staleTime: 30_000 } });
		const open = await screen.findByRole(
			"button",
			{ name: "Cache rates for GPT Test" },
			ROUTE_RENDER_WAIT,
		);
		fireEvent.click(open);
		const first = await screen.findByRole("dialog");
		await within(first).findByText("All prices include cache rates.");
		fireEvent.click(within(first).getByRole("button", { name: "Close" }));
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());

		incomplete = [
			{
				id: 32,
				pricingMode: "PRICED",
				per1mInputUsd: 3,
				per1mOutputUsd: 15,
				currency: "USD",
				effectiveFrom: "2026-07-01T10:00:00Z",
			},
		];
		fireEvent.click(open);
		const second = await screen.findByRole("dialog");
		await within(second).findByLabelText("Cache read (USD)");
	});

	it("asks for a fresh sign-in and says the refused connection was not saved", async () => {
		mockPage();
		server.use(
			http.post("*/admin/llm/connections", () =>
				HttpResponse.json(
					{ status: 403, type: problemType("step-up-required"), maxAgeSeconds: 300 },
					{ status: 403 },
				),
			),
			// The instance also offers GitHub, but this account has only ever signed in with GitLab.
			http.get("*/user", () =>
				HttpResponse.json({
					...currentUser,
					linkedProviders: [{ serverId: 12, type: "GITLAB", serverUrl: "https://gitlab.lrz.de" }],
				}),
			),
		);

		await renderModelsRoute();

		fireEvent.click(await screen.findByRole("button", { name: "Add provider" }, ROUTE_RENDER_WAIT));
		const form = await screen.findByRole("dialog", { name: "Add provider" });
		fireEvent.change(within(form).getByLabelText("Display name"), {
			target: { value: "Production OpenAI" },
		});
		fireEvent.click(within(form).getByRole("button", { name: "Add provider" }));

		const ask = await screen.findByRole("dialog", { name: "Confirm access" });
		await within(ask).findByText(/within 5 minutes/u);
		expect(screen.getByRole("button", { name: "Continue with GitLab" })).not.toBeNull();
		// Signing in with GitHub here would resolve a different account and end this session.
		expect(screen.queryByRole("button", { name: "Continue with GitHub" })).toBeNull();
		// The ask replaces the form it came from rather than stacking on top of it.
		expect(screen.queryByRole("dialog", { name: "Add provider" })).toBeNull();
		await screen.findByText(STEP_UP_NOTICE);
	});

	it.each([
		{
			start: "an update of another connection",
			openHeld: "Edit First provider",
			heldTitle: "Edit provider",
			heldName: "First provider",
			submit: "Save changes",
		},
		{
			start: "a new connection",
			openHeld: "Add provider",
			heldTitle: "Add provider",
			heldName: "Production OpenAI",
			submit: "Add provider",
		},
	] as const)(
		"keeps a connection's edit open and savable while $start finishes",
		async ({ openHeld, heldTitle, heldName, submit }) => {
			const slowWrite = deferred();
			const writes: string[] = [];
			const updates: { id: number; displayName?: string }[] = [];
			let connectionReads = 0;
			const connections = [connection(1, "First provider"), connection(2, "Second provider")];
			mockPage(connections, [model(11, 1, "First model"), model(12, 2, "Second model")]);
			server.use(
				http.get("*/admin/llm/connections", () => {
					connectionReads += 1;
					return HttpResponse.json(connections);
				}),
				http.patch("*/admin/llm/connections/1", async () => {
					writes.push("PATCH 1");
					await slowWrite.promise;
					return HttpResponse.json(connections[0]);
				}),
				http.post("*/admin/llm/connections", async () => {
					writes.push("POST");
					await slowWrite.promise;
					return HttpResponse.json(connection(3, "Production OpenAI"));
				}),
				http.patch<PathParams, { displayName?: string }>(
					"*/admin/llm/connections/2",
					async ({ request }) => {
						const body = await request.json();
						updates.push({ id: 2, displayName: body.displayName });
						return HttpResponse.json(connection(2, "Second provider renamed"));
					},
				),
			);

			// A failed assertion must still answer the held write, or cleanup waits on it.
			try {
				await renderModelsRoute();
				fireEvent.click(await screen.findByRole("button", { name: openHeld }, ROUTE_RENDER_WAIT));
				const held = within(await screen.findByRole("dialog", { name: heldTitle }));
				// An edit keeps the stored name; a new connection needs one before it can be added.
				fireEvent.change(held.getByLabelText("Display name"), { target: { value: heldName } });
				fireEvent.click(held.getByRole("button", { name: submit }));
				await waitFor(() => expect(writes).toHaveLength(1));
				// The write has no timeout, so its dialog may still close while it runs.
				fireEvent.click(held.getByRole("button", { name: "Cancel" }));
				await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());

				fireEvent.click(screen.getByRole("button", { name: "Edit Second provider" }));
				const secondDialog = await screen.findByRole("dialog", { name: "Edit provider" });
				const name = within(secondDialog).getByLabelText<HTMLInputElement>("Display name");
				expect(name.value).toBe("Second provider");
				fireEvent.change(name, { target: { value: "Second provider renamed" } });
				const save = within(secondDialog).getByRole<HTMLButtonElement>("button", {
					name: "Save changes",
				});
				const savableWhileOtherSaves = !save.disabled;

				const readsBefore = connectionReads;
				await act(async () => {
					slowWrite.resolve();
				});
				// The held write's success reads the connections again; by then it has done all it does.
				await waitFor(() => expect(connectionReads).toBeGreaterThan(readsBefore));
				expect({
					savableWhileOtherSaves,
					stillOpen: screen.queryByRole("dialog", { name: "Edit provider" }) === secondDialog,
					draft: name.value,
				}).toStrictEqual({
					savableWhileOtherSaves: true,
					stillOpen: true,
					draft: "Second provider renamed",
				});

				fireEvent.click(save);
				await waitFor(() =>
					expect(updates).toStrictEqual([{ id: 2, displayName: "Second provider renamed" }]),
				);
				expect(writes).toHaveLength(1);
			} finally {
				slowWrite.resolve();
			}
		},
	);

	it("keeps a newer connection draft open when a dismissed save later requires fresh sign-in", async () => {
		const user = userEvent.setup();
		const slowSave = deferred();
		const writes: string[] = [];
		const updates: { id: number; displayName?: string }[] = [];
		const connections = [connection(1, "First provider"), connection(2, "Second provider")];
		mockPage(connections, [model(11, 1, "First model"), model(12, 2, "Second model")]);
		server.use(
			http.patch("*/admin/llm/connections/1", async () => {
				writes.push("PATCH 1");
				await slowSave.promise;
				return HttpResponse.json(
					{ status: 403, type: problemType("step-up-required"), maxAgeSeconds: 300 },
					{ status: 403 },
				);
			}),
			http.patch<PathParams, { displayName?: string }>(
				"*/admin/llm/connections/2",
				async ({ request }) => {
					const body = await request.json();
					updates.push({ id: 2, displayName: body.displayName });
					return HttpResponse.json(connection(2, "Second provider renamed"));
				},
			),
		);

		// A failed assertion must still answer the held save, or cleanup waits on it.
		try {
			await renderModelsRoute();
			const editFirst = await screen.findByRole<HTMLButtonElement>(
				"button",
				{ name: "Edit First provider" },
				ROUTE_RENDER_WAIT,
			);
			await user.click(editFirst);
			const first = within(await screen.findByRole("dialog", { name: "Edit provider" }));
			await user.click(first.getByRole("button", { name: "Save changes" }));
			await waitFor(() => expect(writes).toStrictEqual(["PATCH 1"]));
			// The save has no timeout, so its form may close while it runs; its row stays fenced.
			expect(editFirst.getAttribute("aria-disabled")).toBe("true");
			await user.click(first.getByRole("button", { name: "Cancel" }));
			await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());

			await user.click(screen.getByRole("button", { name: "Edit Second provider" }));
			const secondDialog = await screen.findByRole("dialog", { name: "Edit provider" });
			const name = within(secondDialog).getByLabelText<HTMLInputElement>("Display name");
			await user.clear(name);
			await user.type(name, "Second provider renamed");
			const save = within(secondDialog).getByRole<HTMLButtonElement>("button", {
				name: "Save changes",
			});

			// The dismissed save now asks for a fresh sign-in.
			await act(async () => {
				slowSave.resolve();
			});
			// Its row unlocks only once the refusal has settled and every handler of it has run.
			await waitFor(() => expect(editFirst.matches(":disabled, [aria-disabled=true]")).toBe(false));
			expect({
				signInAsked: screen.queryByRole("dialog", { name: "Confirm access" }) !== null,
				dialogs: screen.queryAllByRole("dialog").length,
				alertDialogs: screen.queryAllByRole("alertdialog").length,
				stillOpen: screen.queryByRole("dialog", { name: "Edit provider" }) === secondDialog,
				focused: document.activeElement === name,
				draft: name.value,
				savable: !save.disabled,
			}).toStrictEqual({
				signInAsked: false,
				dialogs: 1,
				alertDialogs: 0,
				stillOpen: true,
				focused: true,
				draft: "Second provider renamed",
				savable: true,
			});
			await screen.findByText(STEP_UP_NOTICE);

			await user.click(save);
			await waitFor(() =>
				expect(updates).toStrictEqual([{ id: 2, displayName: "Second provider renamed" }]),
			);
			expect(writes).toStrictEqual(["PATCH 1"]);
		} finally {
			slowSave.resolve();
		}
	});

	it("keeps a newer access draft open and savable after a dismissed model access save", async () => {
		const user = userEvent.setup();
		const slowSharing = deferred();
		const sharingSaves: { id: number; body: unknown }[] = [];
		const first = model(7, 1, "GPT Test");
		const second = model(8, 1, "GPT Other");
		mockPage([connection(1, "Shared OpenAI")], [first, second]);
		server.use(
			http.put("*/admin/llm/models/7/sharing", async ({ request }) => {
				sharingSaves.push({ id: 7, body: await request.json() });
				await slowSharing.promise;
				return HttpResponse.json(first);
			}),
			http.put("*/admin/llm/models/8/sharing", async ({ request }) => {
				sharingSaves.push({ id: 8, body: await request.json() });
				return HttpResponse.json({ ...second, visibility: "GRANTED" });
			}),
		);

		// A failed assertion must still answer the held save, or cleanup waits on it.
		try {
			await renderModelsRoute();
			const manageFirst = await screen.findByRole<HTMLButtonElement>(
				"button",
				{ name: "Manage access for GPT Test" },
				ROUTE_RENDER_WAIT,
			);
			await user.click(manageFirst);
			const firstDialog = await screen.findByRole("dialog", {
				name: "Manage access to GPT Test",
			});
			await user.click(within(firstDialog).getByRole("button", { name: "Save access" }));
			await waitFor(() => expect(sharingSaves).toHaveLength(1));
			await user.click(within(firstDialog).getByRole("button", { name: "Cancel" }));
			await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());

			await user.click(screen.getByRole("button", { name: "Manage access for GPT Other" }));
			const secondDialog = await screen.findByRole("dialog", {
				name: "Manage access to GPT Other",
			});
			const selected = within(secondDialog).getByRole("radio", {
				name: /^Selected workspaces/u,
			});
			await user.click(selected);
			// Found by either label, so a save wrongly shown as running still yields a check.
			const save = within(secondDialog).getByRole<HTMLButtonElement>("button", {
				name: /^(?:Save access|Saving…)$/u,
			});
			const whileFirstSaves = {
				firstRowFenced: manageFirst.disabled,
				savable: !save.disabled,
				label: save.textContent,
			};

			await act(async () => {
				slowSharing.resolve();
			});
			// The first row unlocks only once its save has settled and every handler of it has run.
			await waitFor(() => expect(manageFirst.disabled).toBe(false));
			expect({
				whileFirstSaves,
				stillOpen:
					screen.queryByRole("dialog", { name: "Manage access to GPT Other" }) === secondDialog,
				draft: selected.getAttribute("aria-checked"),
				savableAfter: !save.disabled,
			}).toStrictEqual({
				whileFirstSaves: { firstRowFenced: true, savable: true, label: "Save access" },
				stillOpen: true,
				draft: "true",
				savableAfter: true,
			});

			await user.click(save);
			await waitFor(() => expect(sharingSaves).toHaveLength(2));
			expect(sharingSaves).toStrictEqual([
				{ id: 7, body: { visibility: "PUBLIC" } },
				{ id: 8, body: { visibility: "GRANTED", workspaceIds: [] } },
			]);
		} finally {
			slowSharing.resolve();
		}
	});

	it("keeps a model draft open when an earlier connection row action requires fresh sign-in", async () => {
		const user = userEvent.setup();
		const slowToggle = deferred();
		const toggles: { enabled?: boolean }[] = [];
		mockPage([connection(1, "Shared OpenAI")], [model(7, 1, "GPT Test")]);
		server.use(
			http.patch<PathParams, { enabled?: boolean }>(
				"*/admin/llm/connections/1",
				async ({ request }) => {
					const body = await request.json();
					toggles.push(body);
					await slowToggle.promise;
					return HttpResponse.json(
						{ status: 403, type: problemType("step-up-required"), maxAgeSeconds: 300 },
						{ status: 403 },
					);
				},
			),
		);

		// A failed assertion must still answer the held toggle, or cleanup waits on it.
		try {
			await renderModelsRoute();
			await confirmTurnOff("Shared OpenAI");
			await waitFor(() => expect(toggles).toStrictEqual([{ enabled: false }]));
			const toggle = screen.getByRole("switch", { name: "Shared OpenAI" });
			expect(toggle.getAttribute("aria-busy")).toBe("true");

			await user.click(screen.getByRole("button", { name: "Edit GPT Test" }));
			const modelDialog = await screen.findByRole("dialog", { name: "Edit model" });
			const name = within(modelDialog).getByLabelText<HTMLInputElement>("Display name");
			await user.clear(name);
			await user.type(name, "GPT Test renamed");
			const save = within(modelDialog).getByRole<HTMLButtonElement>("button", {
				name: "Save changes",
			});

			// The earlier toggle now asks for a fresh sign-in.
			await act(async () => {
				slowToggle.resolve();
			});
			// The switch stops being busy only once the refusal has settled and every handler of it has run.
			await waitFor(() => expect(toggle.getAttribute("aria-busy")).toBeNull());
			expect({
				signInAsked: screen.queryByRole("dialog", { name: "Confirm access" }) !== null,
				dialogs: screen.queryAllByRole("dialog").length,
				alertDialogs: screen.queryAllByRole("alertdialog").length,
				stillOpen: screen.queryByRole("dialog", { name: "Edit model" }) === modelDialog,
				focused: document.activeElement === name,
				draft: name.value,
				savable: !save.disabled,
			}).toStrictEqual({
				signInAsked: false,
				dialogs: 1,
				alertDialogs: 0,
				stillOpen: true,
				focused: true,
				draft: "GPT Test renamed",
				savable: true,
			});
			await screen.findByText(STEP_UP_NOTICE);
			expect(toggles).toStrictEqual([{ enabled: false }]);
		} finally {
			slowToggle.resolve();
		}
	});

	it("does not revive a connection challenge after a newer model dialog was opened and closed", async () => {
		const user = userEvent.setup();
		const slowToggle = deferred();
		const toggles: { enabled?: boolean }[] = [];
		mockPage([connection(1, "Shared OpenAI")], [model(7, 1, "GPT Test")]);
		server.use(
			http.patch<PathParams, { enabled?: boolean }>(
				"*/admin/llm/connections/1",
				async ({ request }) => {
					const body = await request.json();
					toggles.push(body);
					await slowToggle.promise;
					return HttpResponse.json(
						{ status: 403, type: problemType("step-up-required"), maxAgeSeconds: 300 },
						{ status: 403 },
					);
				},
			),
		);

		// A failed assertion must still answer the held toggle, or cleanup waits on it.
		try {
			await renderModelsRoute();
			await confirmTurnOff("Shared OpenAI");
			await waitFor(() => expect(toggles).toStrictEqual([{ enabled: false }]));
			const toggle = screen.getByRole("switch", { name: "Shared OpenAI" });
			expect(toggle.getAttribute("aria-busy")).toBe("true");

			// A newer dialog opens and is dismissed while the toggle is still out.
			await user.click(screen.getByRole("button", { name: "Edit GPT Test" }));
			const modelDialog = await screen.findByRole("dialog", { name: "Edit model" });
			await user.click(within(modelDialog).getByRole("button", { name: "Cancel" }));
			await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());

			// The earlier toggle now asks for a fresh sign-in.
			await act(async () => {
				slowToggle.resolve();
			});
			// The switch stops being busy only once the refusal has settled and every handler of it has run.
			await waitFor(() => expect(toggle.getAttribute("aria-busy")).toBeNull());
			expect({
				signInAsked: screen.queryByRole("dialog", { name: "Confirm access" }) !== null,
				dialogs: screen.queryAllByRole("dialog").length,
				alertDialogs: screen.queryAllByRole("alertdialog").length,
				toggles,
			}).toStrictEqual({
				signInAsked: false,
				dialogs: 0,
				alertDialogs: 0,
				toggles: [{ enabled: false }],
			});
			await screen.findByText(STEP_UP_NOTICE);
		} finally {
			slowToggle.resolve();
		}
	});

	it.each([
		[200, "Provider deleted"],
		[500, "We could not delete the provider"],
	])("says after a delete of a provider what happened (%s)", async (status, notice) => {
		mockPage([connection(1, "Spare provider")]);
		server.use(http.delete("*/admin/llm/connections/1", () => new HttpResponse(null, { status })));
		await renderModelsRoute();

		await userEvent.click(
			await screen.findByRole("button", { name: "Delete Spare provider" }, ROUTE_RENDER_WAIT),
		);
		await userEvent.click(screen.getByRole("button", { name: "Delete provider" }));

		await screen.findByText(notice);
	});

	it.each([
		[200, "Model deleted"],
		[500, "We could not delete the model"],
	])("says after a delete of a model what happened (%s)", async (status, notice) => {
		mockPage([connection(1, "Main provider")], [model(11, 1, "Main model")]);
		server.use(http.delete("*/admin/llm/models/11", () => new HttpResponse(null, { status })));
		await renderModelsRoute();

		await userEvent.click(
			await screen.findByRole("button", { name: "Delete Main model" }, ROUTE_RENDER_WAIT),
		);
		await userEvent.click(screen.getByRole("button", { name: "Delete model" }));

		await screen.findByText(notice);
	});

	it("keeps the access dialog open when its save is refused", async () => {
		mockPage([connection(1, "Main provider")], [model(11, 1, "Main model")]);
		server.use(http.put("*/admin/llm/models/11/sharing", refused));
		await renderModelsRoute();

		const dialog = await openDialog("Manage access for Main model");
		await userEvent.click(dialog.getByRole("button", { name: "Save access" }));

		await screen.findByText("We could not update workspace access");
		screen.getByRole("dialog");
	});

	it.each([
		["models", "We could not load models"],
		["settings", "We could not load AI settings"],
	])("says when the %s cannot be read", async (path, title) => {
		mockPage([connection(1, "Main provider")]);
		server.use(http.get(`*/admin/llm/${path}`, refused));
		await renderModelsRoute();

		await screen.findByText(title, undefined, ROUTE_RENDER_WAIT);
	});

	describe("budget for new workspaces", () => {
		it("sends an amount, then No limit as unlimited, and shows what was saved", async () => {
			mockPage();
			const writes = recordWrites([
				{ choice: "LIMIT", monthlyBudgetUsd: 40 },
				{ choice: "NO_LIMIT" },
			]);
			await renderModelsRoute();

			const dialog = await openDialog("Set default");
			fireEvent.change(dialog.getByLabelText(/Monthly budget/iu), { target: { value: "40" } });
			fireEvent.click(dialog.getByRole("button", { name: "Save default" }));
			await screen.findByText("$40 each month");
			await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());

			const again = await openDialog("Change default");
			fireEvent.click(again.getByRole("button", { name: "No limit" }));
			await screen.findByText("A new workspace starts with no limit on shared models.");

			expect(writes).toStrictEqual([{ monthlyBudgetUsd: 40 }, { unlimited: true }]);
		});

		it("clears the default with a DELETE and offers to set it again", async () => {
			mockPage();
			server.use(
				http.get("*/admin/llm/new-workspace-budget", () =>
					HttpResponse.json({ choice: "LIMIT", monthlyBudgetUsd: 40 } satisfies NewWorkspaceBudget),
				),
			);
			const writes = recordWrites();
			await renderModelsRoute();

			fireEvent.click(
				await screen.findByRole("button", { name: "Clear default" }, ROUTE_RENDER_WAIT),
			);

			await screen.findByRole("button", { name: "Set default" });
			screen.getByText("Not set");
			expect(writes).toStrictEqual(["DELETE"]);
		});

		it("keeps a refused amount in the dialog and says why", async () => {
			mockPage();
			server.use(
				http.put("*/admin/llm/new-workspace-budget", () =>
					HttpResponse.json(
						{ status: 400, detail: "Monthly budget must not exceed 99999999.99." },
						{ status: 400, headers: { "Content-Type": "application/problem+json" } },
					),
				),
			);
			await renderModelsRoute();

			const dialog = await openDialog("Set default");
			fireEvent.change(dialog.getByLabelText(/Monthly budget/iu), { target: { value: "40" } });
			fireEvent.click(dialog.getByRole("button", { name: "Save default" }));

			await dialog.findByText("Monthly budget must not exceed 99999999.99.");
			screen.getByText("Not set");
		});
	});

	describe("questions outside a workspace", () => {
		beforeAll(async () => loadRouteCode("/admin/personal-ai"), ROUTE_RENDER_WAIT.timeout);
		async function renderPersonalAiRoute() {
			queryClient = renderRouteAt("/admin/personal-ai");
			return screen.findByRole(
				"heading",
				{ name: "Questions outside a workspace" },
				ROUTE_RENDER_WAIT,
			);
		}

		const PERSON_BUDGET = "Monthly budget for each person (USD)";

		async function clearPersonBudgetAndSave(user: ReturnType<typeof userEvent.setup>) {
			const form = await screen.findByRole(
				"form",
				{ name: "Questions outside a workspace" },
				ROUTE_RENDER_WAIT,
			);
			await user.clear(within(form).getByRole("textbox", { name: PERSON_BUDGET }));
			await user.click(within(form).getByRole("button", { name: "Save settings" }));
		}

		const personBudget = () =>
			screen.getByRole<HTMLInputElement>("textbox", { name: PERSON_BUDGET });

		it("sends a cleared budget as null from the version it loaded, and keeps focus on Save", async () => {
			const user = userEvent.setup();
			const saves: unknown[] = [];
			mockPage();
			server.use(
				http.put("*/admin/llm/personal", async ({ request }) => {
					saves.push({ from: request.headers.get("If-Match"), body: await request.json() });
					return HttpResponse.json({ ...PERSONAL, personMonthlyBudgetUsd: undefined, etag: '"2"' });
				}),
			);
			await renderPersonalAiRoute();

			await clearPersonBudgetAndSave(user);

			await screen.findByText("Set both monthly budgets to finish setup.");
			expect(saves).toStrictEqual([
				{
					from: '"1"',
					body: {
						inHouseModelId: null,
						cloudModelId: 7,
						monthlyBudgetUsd: 200,
						personMonthlyBudgetUsd: null,
					},
				},
			]);
			expect(document.activeElement).toBe(saveButton());
		});

		it("keeps an edit through a refetch that brings nothing new", async () => {
			const user = userEvent.setup();
			let reads = 0;
			mockPage();
			server.use(
				http.get("*/admin/llm/personal", () => {
					reads += 1;
					return HttpResponse.json({
						...PERSONAL,
						models: [...PERSONAL.models, { id: 8, displayName: `Read ${reads}`, tier: "CLOUD" }],
					});
				}),
			);
			await renderPersonalAiRoute();
			await user.clear(
				await screen.findByRole("textbox", { name: PERSON_BUDGET }, ROUTE_RENDER_WAIT),
			);

			await act(async () => queryClient?.refetchQueries());

			expect(reads).toBe(2);
			expect(personBudget().value).toBe("");
			expect(screen.queryByText("These settings changed elsewhere")).toBeNull();
		});

		it("removes the form when the person loses organization access", async () => {
			mockPage();
			await renderPersonalAiRoute();
			await screen.findByRole("textbox", { name: PERSON_BUDGET }, ROUTE_RENDER_WAIT);
			server.use(
				http.get("*/admin/llm/personal", () =>
					HttpResponse.json({ status: 403, title: "Forbidden" }, { status: 403 }),
				),
			);
			await act(async () => queryClient?.refetchQueries());
			await waitFor(() =>
				expect(screen.queryByRole("form", { name: "Questions outside a workspace" })).toBeNull(),
			);
		});

		it("keeps the form and its edit when a later read fails temporarily", async () => {
			const user = userEvent.setup();
			mockPage();
			await renderPersonalAiRoute();
			await user.clear(
				await screen.findByRole("textbox", { name: PERSON_BUDGET }, ROUTE_RENDER_WAIT),
			);
			server.use(
				http.get("*/admin/llm/personal", () =>
					HttpResponse.json({ status: 503, title: "Unavailable" }, { status: 503 }),
				),
			);

			await act(async () => queryClient?.refetchQueries());

			await screen.findByText("These settings may be out of date");
			expect(personBudget().value).toBe("");
		});

		it("shows another admin's pause beside the edit, and keeps the pause when the edit is saved", async () => {
			const user = userEvent.setup();
			const paused = { ...PERSONAL, monthlyBudgetUsd: 0, etag: '"2"' };
			const from: (string | null)[] = [];
			const bodies: unknown[] = [];
			mockPage();
			server.use(
				http.put(
					"*/admin/llm/personal",
					({ request }) => {
						from.push(request.headers.get("If-Match"));
						server.use(http.get("*/admin/llm/personal", () => HttpResponse.json(paused)));
						return HttpResponse.json(
							{ status: 412, title: "Precondition Failed" },
							{ status: 412 },
						);
					},
					{ once: true },
				),
				http.put("*/admin/llm/personal", async ({ request }) => {
					from.push(request.headers.get("If-Match"));
					bodies.push(await request.json());
					return HttpResponse.json({ ...paused, personMonthlyBudgetUsd: undefined, etag: '"3"' });
				}),
			);
			await renderPersonalAiRoute();

			await clearPersonBudgetAndSave(user);

			await screen.findByText("These settings changed elsewhere");
			screen.getByText("They changed since you opened them. Your changes are still in the form.");
			screen.getByText("Questions are paused because a budget is $0.");
			expect(personBudget().value).toBe("");
			await user.click(saveButton());
			expect(from).toStrictEqual(['"1"']);

			await user.click(screen.getByRole("button", { name: "Keep editing my changes" }));
			await user.click(saveButton());

			await screen.findByText("Set both monthly budgets to finish setup.");
			expect(from).toStrictEqual(['"1"', '"2"']);
			expect(bodies).toStrictEqual([
				{
					inHouseModelId: null,
					cloudModelId: 7,
					monthlyBudgetUsd: 0,
					personMonthlyBudgetUsd: null,
				},
			]);
		});

		it("keeps an edit made while the save runs, and saves it from the version that the save stored", async () => {
			const user = userEvent.setup();
			const slowSave = deferred();
			const from: (string | null)[] = [];
			mockPage();
			server.use(
				http.put("*/admin/llm/personal", async ({ request }) => {
					from.push(request.headers.get("If-Match"));
					await slowSave.promise;
					return HttpResponse.json({ ...PERSONAL, personMonthlyBudgetUsd: undefined, etag: '"2"' });
				}),
			);

			// A failed assertion must still answer the held save, or cleanup waits on it.
			try {
				await renderPersonalAiRoute();
				await clearPersonBudgetAndSave(user);
				await waitFor(() => expect(from).toStrictEqual(['"1"']));
				await user.type(personBudget(), "9");
				await act(async () => {
					slowSave.resolve();
				});

				await screen.findByText("Set both monthly budgets to finish setup.");
				expect(screen.queryByText("These settings changed elsewhere")).toBeNull();
				expect(personBudget().value).toBe("9");
				await user.click(saveButton());
				await waitFor(() => expect(from).toStrictEqual(['"1"', '"2"']));
			} finally {
				slowSave.resolve();
			}
		});

		it("shows the saved settings when a read that ran beside the save comes back after it", async () => {
			const user = userEvent.setup();
			const slowSave = deferred();
			const slowRead = deferred();
			const from: (string | null)[] = [];
			mockPage();
			server.use(
				http.put("*/admin/llm/personal", async ({ request }) => {
					from.push(request.headers.get("If-Match"));
					await slowSave.promise;
					return HttpResponse.json({ ...PERSONAL, personMonthlyBudgetUsd: undefined, etag: '"2"' });
				}),
			);

			// A failed assertion must still answer the held requests, or cleanup waits on them.
			try {
				await renderPersonalAiRoute();
				await clearPersonBudgetAndSave(user);
				await waitFor(() => expect(from).toStrictEqual(['"1"']));
				// This read starts before the save commits, so it brings back the settings from before it.
				server.use(
					http.get("*/admin/llm/personal", async () => {
						await slowRead.promise;
						return HttpResponse.json(PERSONAL);
					}),
				);
				act(() => {
					void queryClient?.refetchQueries();
				});
				await act(async () => {
					slowSave.resolve();
				});
				await screen.findByText("Set both monthly budgets to finish setup.");

				act(() => {
					slowRead.resolve();
				});
				await waitFor(() => expect(queryClient?.isFetching()).toBe(0));

				screen.getByText("Set both monthly budgets to finish setup.");
				expect(personBudget().value).toBe("");
			} finally {
				slowSave.resolve();
				slowRead.resolve();
			}
		});

		it("keeps a refused edit on screen and says why the server refused it", async () => {
			const user = userEvent.setup();
			mockPage();
			server.use(
				http.put("*/admin/llm/personal", () =>
					HttpResponse.json(
						{ status: 409, detail: "This model has no complete price." },
						{ status: 409 },
					),
				),
			);
			await renderPersonalAiRoute();

			await clearPersonBudgetAndSave(user);

			await screen.findByText("This model has no complete price.");
			expect(screen.getByRole<HTMLInputElement>("textbox", { name: PERSON_BUDGET }).value).toBe("");
			screen.getByText(/^Only people who allow cloud models have a working model/u);
		});
	});
});
