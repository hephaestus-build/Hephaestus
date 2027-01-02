import { notifyManager, type QueryClient, type QueryKey } from "@tanstack/react-query";
import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse } from "msw";
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

import {
	adminGetPublicAddressQueryKey,
	adminGetSilentModeQueryKey,
	getPublicUsagePolicyQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { PublicAddress, PublicUsagePolicy, RestoreHoldRaised } from "@/api/types.gen";
import { publicUsageOptions } from "@/areas/operations/hooks/use-public-usage-published";
import type { Wire } from "@/lib/dates";
import { toast } from "@/lib/toast";
import { deferred } from "@/test/async";
import { dismissConfirmAccess } from "@/test/confirm-access";
import { ObserverStub } from "@/test/observers";
import {
	ROUTE_RENDER_WAIT,
	renderRouteAt,
	renderRouteAtWithRouter,
	loadRouteCode,
} from "@/test/router-harness";
import { type Answer, failed, never, ok, serve, signInAgain } from "@/test/serve";

beforeAll(async () => loadRouteCode("/admin/settings", "/admin/users"), ROUTE_RENDER_WAIT.timeout);

afterEach(() => {
	vi.restoreAllMocks();
});

type User = ReturnType<typeof userEvent.setup>;

/** Reads again through the generated key, as a returning admin does. */
async function reread(queryClient: QueryClient, queryKey: QueryKey) {
	await act(async () => {
		await queryClient.invalidateQueries({ queryKey });
	});
}

/** The reads that a change started have answered, so the page holds the newest revisions. */
async function readsSettled(queryClient: QueryClient) {
	await waitFor(() => expect(queryClient.isFetching()).toBe(0));
}

/** Each state of silent mode has a tag of its own. Only the time tells which one is newer. */
const changedAt = (change: number) => `2026-08-03T08:00:0${change}Z`;

function engaged(change: number) {
	return {
		engaged: true,
		etag: `"${change}"`,
		reason: "incident",
		changedAt: changedAt(change),
		changedByAccountId: 42,
	};
}

const off = (change: number, accountId = 7) => ({
	engaged: false,
	etag: `"${change}"`,
	changedAt: changedAt(change),
	changedByAccountId: accountId,
});

const SILENT_MODE = "*/admin/settings/silent-mode";
const BANNER = "Silent mode is on: workspace delivery is blocked";
const TURN_ON = "Turn on silent mode…";
const TURN_OFF = "Turn off silent mode…";

const rereadSilentMode = async (queryClient: QueryClient) =>
	reread(queryClient, adminGetSilentModeQueryKey());

async function confirmTurnOff(user: User) {
	await user.click(await screen.findByRole("button", { name: TURN_OFF }, ROUTE_RENDER_WAIT));
	const dialog = await screen.findByRole("alertdialog");
	await user.type(within(dialog).getByLabelText(/Enter turn off to confirm/u), "turn off");
	const confirm = within(dialog).getByRole("button", { name: "Turn off silent mode" });
	await user.click(confirm);
	return { dialog, confirm };
}

/** Opens the dialog and types the reason, without the last press. */
async function draftTurnOn(user: User, reason: string) {
	await user.click(await screen.findByRole("button", { name: TURN_ON }, ROUTE_RENDER_WAIT));
	const dialog = await screen.findByRole("dialog", { name: "Turn on silent mode" });
	const draft = within(dialog).getByLabelText<HTMLTextAreaElement>(
		"Why are you silencing the instance?",
	);
	await user.type(draft, reason);
	return { draft, confirm: within(dialog).getByRole("button", { name: "Turn on silent mode" }) };
}

/** Nothing the refused `engaged(…)` read said stays on screen, and no open dialog. */
function expectSettingsNotShown() {
	expect(screen.queryByText(BANNER)).toBeNull();
	expect(screen.queryAllByText(/incident/u)).toStrictEqual([]);
	expect(screen.queryAllByText(/turned on by/iu)).toStrictEqual([]);
	expect(screen.queryByRole("alertdialog")).toBeNull();
	expect(screen.queryByRole("dialog")).toBeNull();
}

/** Nothing the refused `engaged(…)` read said, and no control that acts on it, stays on screen. */
function expectSettingsWithdrawn() {
	expectSettingsNotShown();
	expect(screen.queryByRole("button", { name: /silent mode…/u })).toBeNull();
}

describe("the switches of the organization", () => {
	it("turns Mentoring off, and asks for a fresh sign-in before it turns Mentoring on", async () => {
		const user = userEvent.setup();
		serve("get", "*/admin/settings/reviews", ok({ enabled: true }));
		const reads = serve("get", "*/admin/settings/mentoring", ok({ enabled: true }));
		const changes = serve("put", "*/admin/settings/mentoring", () => {
			reads.answer = ok({ enabled: false });
			return HttpResponse.json({ enabled: false });
		});
		renderRouteAt("/admin/settings");

		const mentoring = await screen.findByRole("switch", { name: "Mentoring" }, ROUTE_RENDER_WAIT);
		expect(mentoring.getAttribute("aria-checked")).toBe("true");
		await user.click(mentoring);
		await waitFor(() => expect(mentoring.getAttribute("aria-checked")).toBe("false"));
		await waitFor(() => expect(mentoring.getAttribute("aria-busy")).not.toBe("true"));

		changes.answer = signInAgain;
		await user.click(mentoring);
		await screen.findByRole("dialog", { name: "Confirm access" });

		expect(changes.requests.map(({ body }) => body)).toStrictEqual([
			{ enabled: false },
			{ enabled: true },
		]);
		expect(mentoring.getAttribute("aria-checked")).toBe("false");
	});
});

describe("silent mode", () => {
	it("turns off only from a state that was read, and asks for a fresh sign-in", async () => {
		const user = userEvent.setup();
		const reads = serve("get", SILENT_MODE, ok(engaged(1)));
		const changes = serve("patch", SILENT_MODE, () => {
			reads.answer = ok(engaged(2));
			return HttpResponse.json({ status: 412, title: "Changed" }, { status: 412 });
		});
		const queryClient = renderRouteAt("/admin/settings");

		await confirmTurnOff(user);
		await screen.findByText(/Check the current state, then try again/u);
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
		expect(reads.requests).toHaveLength(2);

		// This time the read after the refusal fails too, so nobody knows the current state.
		changes.answer = failed(412);
		reads.answer = failed(503);
		const { dialog, confirm } = await confirmTurnOff(user);
		await screen.findByText("We could not verify the current instance settings");
		await within(dialog).findByText(/We could not verify the current settings/u);
		expect(confirm).toHaveProperty("disabled", true);

		reads.answer = ok(engaged(2));
		await rereadSilentMode(queryClient);
		await waitFor(() => expect(confirm).toHaveProperty("disabled", false));
		changes.answer = signInAgain;
		await user.click(confirm);
		await screen.findByRole("dialog", { name: "Confirm access" });
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());

		expect(changes.requests.map(({ ifMatch, body }) => [ifMatch, body])).toStrictEqual([
			['"1"', { engaged: false }],
			['"2"', { engaged: false }],
			['"2"', { engaged: false }],
		]);
	});

	it("turns on without a read of the settings, and keeps the typed reason until it is on", async () => {
		const user = userEvent.setup();
		const firstRead = deferred();
		const reads = serve("get", SILENT_MODE, async () => {
			await firstRead.promise;
			return HttpResponse.json({ status: 503 }, { status: 503 });
		});
		const changes = serve(
			"patch",
			SILENT_MODE,
			failed(503, { title: "The change did not arrive." }),
		);
		const queryClient = renderRouteAt("/admin/settings");

		await screen.findByText("Checking…", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: TURN_OFF })).toBeNull();
		const { draft, confirm } = await draftTurnOn(user, "bad feedback");

		firstRead.resolve();
		await screen.findByText("We could not load instance settings");
		expect(draft).toHaveProperty("isConnected", true);

		reads.answer = never;
		await act(async () => {
			void queryClient.refetchQueries({ queryKey: adminGetSilentModeQueryKey() });
			// TanStack Query tells React about a started read later, in the order of this queue.
			const told = deferred();
			notifyManager.schedule(() => told.resolve());
			await told.promise;
		});
		await waitFor(() =>
			expect(queryClient.isFetching({ queryKey: adminGetSilentModeQueryKey() })).toBe(1),
		);
		expect(draft).toHaveProperty("isConnected", true);

		await user.click(confirm);
		await screen.findByText("The change did not arrive.");
		expect(draft).toHaveProperty("isConnected", true);
		expect(draft.value).toBe("bad feedback");

		await waitFor(() => expect(confirm).toHaveProperty("disabled", false));
		changes.answer = ok(engaged(2));
		await user.click(confirm);
		await screen.findByText(/Silent mode is on\. Workspace/u);
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		const release = await screen.findByRole("button", { name: TURN_OFF });
		await waitFor(() => expect(release).toHaveProperty("disabled", false));
		expect(changes.requests.map(({ body }) => body)).toStrictEqual([
			{ engaged: true, reason: "bad feedback" },
			{ engaged: true, reason: "bad feedback" },
		]);
	});

	it("turns on while the first read of the settings never answers", async () => {
		const user = userEvent.setup();
		serve("get", SILENT_MODE, never);
		const changes = serve("patch", SILENT_MODE, ok(engaged(2)));
		renderRouteAt("/admin/settings");
		const { confirm } = await draftTurnOn(user, "incident");
		await user.click(confirm);
		await screen.findByRole("button", { name: TURN_OFF });
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		expect(changes.requests.map(({ body }) => body)).toStrictEqual([
			{ engaged: true, reason: "incident" },
		]);
	});

	it("turns on beside a failed refresh, and keeps a newer read when the answer comes late", async () => {
		const user = userEvent.setup();
		const reads = serve("get", SILENT_MODE, ok(off(1)));
		const changes = serve("patch", SILENT_MODE, () => {
			reads.answer = ok(engaged(3));
			return HttpResponse.json(engaged(3));
		});
		const queryClient = renderRouteAt("/admin/settings");
		const { draft, confirm } = await draftTurnOn(user, "outage");

		reads.answer = ok(off(2, 8));
		await rereadSilentMode(queryClient);
		await screen.findByText(/last changed by another instance admin/u);
		reads.answer = failed(503);
		await rereadSilentMode(queryClient);
		await screen.findByText("We could not verify the current instance settings");
		// The open modal dialog sets aria-hidden on the page behind it, which includes its Retry.
		screen.getByRole("button", { name: "Retry (instance settings)", hidden: true });
		screen.getByText(/last changed by another instance admin/u);
		expect(draft).toHaveProperty("isConnected", true);
		expect(draft.value).toBe("outage");

		await user.click(confirm);
		await screen.findByText(BANNER);
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());

		// Another admin turns it off, on and off again, and this page reads that before its own answer comes.
		reads.answer = ok(off(4));
		await rereadSilentMode(queryClient);
		const answer = deferred();
		changes.answer = async () => {
			await answer.promise;
			return HttpResponse.json(engaged(5));
		};
		const later = await draftTurnOn(user, "again");
		await user.click(later.confirm);
		await waitFor(() => expect(changes.requests).toHaveLength(2));
		reads.answer = ok(off(6));
		await rereadSilentMode(queryClient);
		reads.answer = never;
		answer.resolve();

		await screen.findByText(/Silent mode changed again after you saved it/u);
		expect(screen.queryByText(BANNER)).toBeNull();
		await screen.findByRole("button", { name: TURN_ON });
		expect(screen.queryByRole("button", { name: TURN_OFF })).toBeNull();
		expect(changes.requests.map(({ body }) => body)).toStrictEqual([
			{ engaged: true, reason: "outage" },
			{ engaged: true, reason: "again" },
		]);
	});

	it("withdraws refused settings from the page and the banner, also through a later outage and an accepted change, and shows only a fresh read", async () => {
		const user = userEvent.setup();
		const reads = serve("get", SILENT_MODE, ok(engaged(1)));
		const accepted = deferred();
		const changes = serve("patch", SILENT_MODE, async () => {
			await accepted.promise;
			return HttpResponse.json(engaged(3));
		});
		const queryClient = renderRouteAt("/admin/settings");
		await user.click(await screen.findByRole("button", { name: TURN_OFF }, ROUTE_RENDER_WAIT));
		await screen.findByRole("alertdialog");
		screen.getByText(BANNER);

		reads.answer = failed(403);
		await rereadSilentMode(queryClient);
		expect(reads.requests).toHaveLength(2);
		await screen.findByText("You do not have access to instance settings");
		expectSettingsWithdrawn();
		expect(screen.queryByRole("button", { name: "Retry (instance settings)" })).toBeNull();
		screen.getByRole("button", { name: "Send test email" });
		await screen.findByRole("switch", { name: "Publish statistics" });

		reads.answer = failed(503);
		await rereadSilentMode(queryClient);
		expect(reads.requests).toHaveLength(3);
		await screen.findByText("We could not load instance settings");
		// An outage tells nothing about access, so the brake is there again, without what was refused.
		expectSettingsNotShown();
		screen.getByRole("button", { name: TURN_ON });
		expect(screen.queryByText("We could not verify the current instance settings")).toBeNull();

		reads.answer = ok(off(2));
		await user.click(screen.getByRole("button", { name: "Retry (instance settings)" }));
		await screen.findByText(/last changed by another instance admin/u);
		screen.getByRole("button", { name: TURN_ON });
		expect(screen.queryByText(BANNER)).toBeNull();
		expect(reads.requests).toHaveLength(4);

		// Access ends while a change waits for its answer: the answer brings nothing back.
		const { confirm } = await draftTurnOn(user, "incident");
		await user.click(confirm);
		await waitFor(() => expect(changes.requests).toHaveLength(1));
		reads.answer = failed(403);
		await rereadSilentMode(queryClient);
		await screen.findByText("You do not have access to instance settings");
		expectSettingsWithdrawn();
		// The read after the change stays open, so it cannot take back what the answer would show.
		const fresh = deferred();
		reads.answer = async () => {
			await fresh.promise;
			return HttpResponse.json(engaged(4));
		};
		accepted.resolve();
		await screen.findByText(/Silent mode is on\. Workspace/u);
		await waitFor(() => expect(reads.requests).toHaveLength(6));
		expectSettingsNotShown();

		fresh.resolve();
		await screen.findByText(BANNER);
		await screen.findByRole("button", { name: TURN_OFF });
		expect(changes.requests.map(({ body }) => body)).toStrictEqual([
			{ engaged: true, reason: "incident" },
		]);
	});

	it("withdraws a refused banner on another admin page, also through a later outage", async () => {
		const user = userEvent.setup();
		const reads = serve("get", SILENT_MODE, ok(engaged(1)));
		const queryClient = renderRouteAt("/admin/users");
		await screen.findByText(BANNER, undefined, ROUTE_RENDER_WAIT);

		reads.answer = failed(403);
		await rereadSilentMode(queryClient);
		await screen.findByText("You do not have access to the instance delivery state");
		expectSettingsWithdrawn();
		expect(screen.queryByRole("button", { name: "Retry" })).toBeNull();

		reads.answer = failed(503);
		await rereadSilentMode(queryClient);
		await screen.findByText("We could not load the instance delivery state");
		expectSettingsWithdrawn();

		reads.answer = ok(engaged(2));
		await user.click(screen.getByRole("button", { name: "Retry" }));
		await screen.findByText(BANNER);
		expect(reads.requests).toHaveLength(4);
	});
});

const EMERGENCY_STOP = "*/admin/settings/emergency-stop";
const STOPPED_BANNER = "Hephaestus is stopped: no reviews run and nothing is sent";
const RESUME = "Resume Hephaestus…";

const stopState = (change: number, isEngaged: boolean) => ({
	engaged: isEngaged,
	etag: `"stop-${change}"`,
	stoppedAt: changedAt(change),
});

async function confirmResume(user: User) {
	await user.click(await screen.findByRole("button", { name: RESUME }, ROUTE_RENDER_WAIT));
	const dialog = await screen.findByRole("alertdialog", { name: "Resume Hephaestus?" });
	await user.click(within(dialog).getByRole("button", { name: "Resume Hephaestus" }));
}

describe("the emergency stop", () => {
	it("stops without a read of the state, and shows the stop when the reads after it fail", async () => {
		const user = userEvent.setup();
		serve("get", SILENT_MODE, never);
		serve("get", EMERGENCY_STOP, never);
		const stops = serve("put", EMERGENCY_STOP, failed(503, { title: "The stop did not arrive." }));
		renderRouteAt("/admin/settings");
		await user.click(
			await screen.findByRole("button", { name: "Stop Hephaestus…" }, ROUTE_RENDER_WAIT),
		);
		const dialog = await screen.findByRole("alertdialog", { name: "Stop Hephaestus?" });
		const confirm = within(dialog).getByRole("button", { name: "Stop Hephaestus" });
		await user.click(confirm);
		await screen.findByText("The stop did not arrive.");
		expect(dialog).toHaveProperty("isConnected", true);

		await waitFor(() => expect(confirm).toHaveProperty("disabled", false));
		stops.answer = ok(stopState(1, true));
		await user.click(confirm);
		await screen.findByText(STOPPED_BANNER);
		await screen.findByText("Stopped");
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
		expect(stops.requests.map(({ ifMatch, body }) => [ifMatch, body])).toStrictEqual([
			[null, undefined],
			[null, undefined],
		]);
	});

	it("resumes only from the state that was read, and leaves silent mode on", async () => {
		const user = userEvent.setup();
		serve("get", SILENT_MODE, ok(engaged(1)));
		const reads = serve("get", EMERGENCY_STOP, ok(stopState(1, true)));
		const releases = serve("delete", EMERGENCY_STOP, () => {
			reads.answer = ok(stopState(2, true));
			return HttpResponse.json({ status: 412, title: "Changed" }, { status: 412 });
		});
		renderRouteAt("/admin/settings");

		await screen.findByText(STOPPED_BANNER, undefined, ROUTE_RENDER_WAIT);
		// The stop covers silent mode: one banner, and no way to turn silent mode off.
		expect(screen.queryByText(BANNER)).toBeNull();
		expect(screen.queryByRole("button", { name: TURN_OFF })).toBeNull();

		await confirmResume(user);
		await screen.findByText(/The emergency stop changed/u);
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());

		releases.answer = signInAgain;
		await confirmResume(user);
		await dismissConfirmAccess();
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());

		releases.answer = () => {
			reads.answer = ok(stopState(3, false));
			return HttpResponse.json(stopState(3, false));
		};
		await confirmResume(user);
		await screen.findByText(/Silent mode is still on, so nothing is sent/u);
		await screen.findByText(BANNER);
		expect(screen.queryByText(STOPPED_BANNER)).toBeNull();
		await screen.findByRole("button", { name: TURN_OFF });
		expect(releases.requests.map(({ ifMatch }) => ifMatch)).toStrictEqual([
			'"stop-1"',
			'"stop-2"',
			'"stop-2"',
		]);
	});

	it("stays visible on another admin page", async () => {
		serve("get", SILENT_MODE, ok(engaged(1)));
		serve("get", EMERGENCY_STOP, ok(stopState(1, true)));
		renderRouteAt("/admin/users");
		await screen.findByText(STOPPED_BANNER, undefined, ROUTE_RENDER_WAIT);
	});

	it("claims neither live nor silent while the stop could not be read", async () => {
		serve("get", SILENT_MODE, ok(engaged(1)));
		serve("get", EMERGENCY_STOP, failed(503));
		renderRouteAt("/admin/settings");
		await screen.findByText("We could not load instance settings", undefined, ROUTE_RENDER_WAIT);
		await screen.findByText("Unknown");
		expect(screen.queryByRole("button", { name: TURN_OFF })).toBeNull();
	});
});

const USAGE = "*/admin/settings/public-usage";
const USAGE_SWITCH = "Publish statistics";

/** The public usage policy. */
function usagePolicy(allowed: boolean): PublicUsagePolicy {
	return { allowed, chosen: true };
}

/** Reads the switch anew: a change of what is read can mount another one. */
const isOn = (name: string) => screen.getByRole("switch", { name }).getAttribute("aria-checked");

describe("the operator statement", () => {
	it("saves the whole statement with the newest revision and keeps the edit, also after another setting changes", async () => {
		const user = userEvent.setup();
		// The public usage switch is stored apart from the statement, so it does not change its revision.
		let version = 1;
		let usageAllowed = true;
		serve("get", USAGE, () => HttpResponse.json(usagePolicy(usageAllowed)));
		serve("put", USAGE, () => {
			usageAllowed = false;
			return HttpResponse.json(usagePolicy(usageAllowed));
		});
		const saved = { name: "Example University" };
		const reads = serve("get", "*/admin/settings/operator", () =>
			HttpResponse.json({ ...saved, etag: `"${version}"` }),
		);
		const saves = serve("put", "*/admin/settings/operator", () => {
			version += 1;
			return HttpResponse.json({ status: 412, title: "Changed" }, { status: 412 });
		});
		const queryClient = renderRouteAt("/admin/settings");
		const save = async () => user.click(screen.getByRole("button", { name: "Save" }));

		const name = await screen.findByRole("textbox", { name: "Name" }, ROUTE_RENDER_WAIT);
		await user.type(name, " Lab");
		await save();
		await screen.findByText(/Someone changed the instance settings after you loaded this page/u);
		expect(reads.requests).toHaveLength(2);
		// The saved statement has not changed, so the admin's edit stays.
		expect(name).toHaveProperty("value", "Example University Lab");

		await user.click(await screen.findByRole("switch", { name: USAGE_SWITCH }));
		await waitFor(() => expect(isOn(USAGE_SWITCH)).toBe("false"));
		await readsSettled(queryClient);
		expect(name).toHaveProperty("value", "Example University Lab");
		saves.answer = failed(503, { title: "The statement did not arrive." });
		await save();
		await screen.findByText("The statement did not arrive.");

		saves.answer = ok({ name: "Example University Lab", etag: '"3"' });
		await save();
		await screen.findByText(/Statement saved/u);

		const statement = {
			name: "Example University Lab",
			statementUrl: null,
			supportResources: null,
		};
		expect(saves.requests.map(({ ifMatch, body }) => [ifMatch, body])).toStrictEqual([
			['"1"', statement],
			['"2"', statement],
			['"2"', statement],
		]);
	});
});

describe("Statistics", () => {
	it("keeps the switch busy across a remount until the first save settles", async () => {
		const user = userEvent.setup();
		serve("get", SILENT_MODE, ok(engaged(1)));
		const reads = serve("get", USAGE, ok(usagePolicy(false)));
		const delayed = deferred<Response>();
		const changes = serve("put", USAGE, async () => delayed.promise);
		const figures = serve("get", "*/public/usage", failed(503));
		const { queryClient, router } = renderRouteAtWithRouter("/admin/settings");
		const control = { name: USAGE_SWITCH };
		await user.click(await screen.findByRole("switch", control, ROUTE_RENDER_WAIT));
		await user.click(await screen.findByRole("button", { name: "Publish figures" }));
		await waitFor(() => expect(changes.requests).toHaveLength(1));
		await act(async () => router.navigate({ to: "/about" }));
		reads.answer = ok(usagePolicy(true));
		await act(async () => router.navigate({ to: "/admin/settings" }));
		await waitFor(() => expect(isOn(USAGE_SWITCH)).toBe("true"));
		const toggle = screen.getByRole("switch", control);
		await user.click(toggle);
		expect(toggle.getAttribute("aria-busy")).toBe("true");
		expect(changes.requests).toHaveLength(1);
		reads.answer = failed(503);
		delayed.resolve(HttpResponse.json(usagePolicy(true)));
		await screen.findByText("This setting may be out of date");
		await waitFor(() => expect(queryClient.isMutating()).toBe(0));
		expect(isOn(USAGE_SWITCH)).toBe("true");
		changes.answer = ok(usagePolicy(false));
		await user.click(screen.getByRole("switch", control));
		await waitFor(() => expect(isOn(USAGE_SWITCH)).toBe("false"));
		await readsSettled(queryClient);
		await act(async () => router.navigate({ to: "/about" }));
		await screen.findByText("Who makes Hephaestus");
		expect(screen.queryByRole("link", { name: "Statistics" })).toBeNull();
		expect(changes.requests.map(({ body }) => body)).toStrictEqual([
			{ allowed: true },
			{ allowed: false },
		]);
		expect(reads.requests).toHaveLength(4);
		expect(figures.requests).toHaveLength(0);
	});

	it("keeps a public success when a cached policy remounts and the refresh fails", async () => {
		serve("get", SILENT_MODE, ok(engaged(1)));
		const reads = serve("get", USAGE, ok(usagePolicy(false)));
		const figures = serve("get", "*/public/usage", ok({}));
		const { queryClient, router } = renderRouteAtWithRouter("/admin/settings");
		await screen.findByRole("switch", { name: USAGE_SWITCH }, ROUTE_RENDER_WAIT);
		await act(async () => router.navigate({ to: "/about" }));
		await act(async () => {
			await queryClient.query(publicUsageOptions());
		});
		reads.answer = failed(503);
		await act(async () => router.navigate({ to: "/admin/settings" }));
		await screen.findByText("This setting may be out of date");
		await act(async () => router.navigate({ to: "/about" }));
		await screen.findByRole("link", { name: "Statistics" });
		expect(reads.requests).toHaveLength(2);
		expect(figures.requests).toHaveLength(1);
	});

	it("publishes only after a question, turns off while the read after the change is open, and links the page in About without reading the figures", async () => {
		const user = userEvent.setup();
		serve("get", SILENT_MODE, ok(engaged(1)));
		const reads = serve("get", USAGE, ok(usagePolicy(false)));
		const changes = serve("put", USAGE, ok(usagePolicy(true)));
		const figures = serve("get", "*/public/usage", ok({}));
		const { queryClient, router } = renderRouteAtWithRouter("/admin/settings");
		const name = USAGE_SWITCH;
		const delayed = deferred();
		const pending: Request[] = [];

		await user.click(await screen.findByRole("switch", { name }, ROUTE_RENDER_WAIT));
		const publish = await screen.findByRole("button", { name: "Publish figures" });
		expect(changes.requests).toStrictEqual([]);
		reads.answer = async (request) => {
			pending.push(request);
			await delayed.promise;
			return HttpResponse.json(usagePolicy(true));
		};
		await act(async () => {
			void queryClient.refetchQueries({ queryKey: getPublicUsagePolicyQueryKey() });
		});
		await waitFor(() => expect(pending).toHaveLength(1));
		await user.click(publish);
		await waitFor(() => expect(isOn(name)).toBe("true"));

		// The read after the change is still open while the admin turns it off again.
		await waitFor(() => expect(pending).toHaveLength(2));
		changes.answer = () => {
			reads.answer = failed(503);
			return HttpResponse.json(usagePolicy(false));
		};
		await user.click(screen.getByRole("switch", { name }));
		await waitFor(() => expect(isOn(name)).toBe("false"));
		await screen.findByText("This setting may be out of date");
		expect(pending.map(({ signal }) => signal.aborted)).toStrictEqual([true, true]);
		delayed.resolve();
		await readsSettled(queryClient);
		expect(isOn(name)).toBe("false");
		expect(reads.requests).toHaveLength(4);

		// The next save also stands when the read after it fails.
		changes.answer = ok(usagePolicy(true));
		reads.answer = failed(503);
		await user.click(screen.getByRole("switch", { name }));
		await user.click(await screen.findByRole("button", { name: "Publish figures" }));
		await screen.findByText("This setting may be out of date");
		expect(isOn(name)).toBe("true");
		expect(changes.requests.map(({ body }) => body)).toStrictEqual([
			{ allowed: true },
			{ allowed: false },
			{ allowed: true },
		]);

		// Neither a failed save nor a failed refresh changes the last confirmed choice.
		vi.spyOn(toast, "error").mockReturnValue("toast");
		changes.answer = failed(503);
		await user.click(screen.getByRole("switch", { name }));
		await waitFor(() => expect(reads.requests).toHaveLength(6));
		await readsSettled(queryClient);
		expect(isOn(name)).toBe("true");
		expect(changes.requests).toHaveLength(4);
		await act(async () => queryClient.invalidateQueries());
		await act(async () => router.navigate({ to: "/about" }));
		const link = await screen.findByRole("link", { name: "Statistics" });
		expect(link.getAttribute("href")).toBe("/usage");
		expect(figures.requests).toStrictEqual([]);
		expect(reads.requests).toHaveLength(7);
	});

	it("returns to the setting of the installation", async () => {
		serve("get", SILENT_MODE, ok(engaged(1)));
		const user = userEvent.setup();
		const reads = serve("get", USAGE, ok(usagePolicy(false)));
		const resets = serve("delete", USAGE, ok({ allowed: true, chosen: false }));
		renderRouteAt("/admin/settings");
		const reset = await screen.findByRole(
			"button",
			{ name: "Use the installation’s setting" },
			ROUTE_RENDER_WAIT,
		);

		reads.answer = ok({ allowed: true, chosen: false });
		await user.click(reset);

		await screen.findByText(/The installation sets this/u);
		expect(isOn(USAGE_SWITCH)).toBe("true");
		expect(resets.requests).toHaveLength(1);
	});
});

describe("test email", () => {
	it("goes to the typed or the own address, also without the instance settings, and the card shows only the last outcome", async () => {
		const user = userEvent.setup();
		const success = vi.spyOn(toast, "success");
		const warning = vi.spyOn(toast, "warning");
		const at = "2026-12-21T10:00:00Z";
		serve("get", SILENT_MODE, failed(503));
		const status = serve(
			"get",
			"*/admin/email/status",
			ok({ configured: true, lastEmail: { result: "NOT_SENT", at }, waitingForRetry: 2 }),
		);
		const sent = {
			outcome: "SENT",
			to: "ops@example.org",
			messageId: "<abc@hephaestus.example>",
		};
		const sends = serve("post", "*/admin/email/test", () => {
			status.answer = ok({
				configured: true,
				lastEmail: { result: "SENT", at },
				waitingForRetry: 0,
			});
			return HttpResponse.json(sent);
		});
		renderRouteAt("/admin/settings");
		const send = async () => user.click(screen.getByRole("button", { name: "Send test email" }));

		await screen.findByText("Not sent", undefined, ROUTE_RENDER_WAIT);
		screen.getByText("2 emails wait for another try.");
		await screen.findByText("We could not load instance settings");
		expect(screen.queryByRole("button", { name: TURN_OFF })).toBeNull();
		const recipient = screen.getByRole("textbox", { name: "Recipient" });
		await user.type(recipient, "  ops@example.org ");
		await send();
		await screen.findByText("Handed to mail server");
		screen.getByText("<abc@hephaestus.example>");
		// The test email is the newest email too.
		await screen.findByText("Sent");
		expect(screen.queryByText("Not sent")).toBeNull();
		expect(screen.queryByText("2 emails wait for another try.")).toBeNull();

		await user.clear(recipient);
		await user.type(recipient, " ");
		sends.answer = ok({ outcome: "SILENT_MODE" });
		await send();
		await screen.findByText("Withheld by silent mode");
		expect(screen.queryByText("Handed to mail server")).toBeNull();

		sends.answer = ok(sent);
		await send();
		await screen.findByText("Handed to mail server");
		sends.answer = failed(503, { title: "The request did not arrive." });
		await send();
		await screen.findByText("The request did not arrive.");
		expect(screen.queryByText("Handed to mail server")).toBeNull();

		expect(sends.requests.map(({ body }) => body)).toStrictEqual([
			{ to: "ops@example.org" },
			{},
			{},
			{},
		]);
		// The card reports each outcome, and no toast repeats it.
		expect(success).not.toHaveBeenCalled();
		expect(warning).not.toHaveBeenCalled();
	});
});

/** The server keeps microseconds: a stop names the barrier by this string, exactly as read. */
const HELD_SINCE = "2026-12-21T08:00:00.123456Z";

const LIFTED_AT = "2026-12-21T08:18:00.654321Z";

function heldSend(id: string, kind: string) {
	return {
		id,
		kind,
		outcome: "PENDING",
		createdAt: "2026-12-21T07:59:00Z",
		workspaceSlug: "course-team",
	};
}

function heldBarrier(content: ReturnType<typeof heldSend>[], nextCursor?: string) {
	return {
		state: "UP",
		heldSince: HELD_SINCE,
		counts: [
			{ outcome: "PENDING", sends: 1 },
			{ outcome: "REPEATS", sends: 1 },
		],
		someNotListed: false,
		sends: { content, ...(nextCursor !== undefined && { nextCursor }) },
	};
}

/** Opens the question of the card, and confirms it. */
async function confirmChange(user: User, open: string, title: string, confirm: string) {
	await user.click(await screen.findByRole("button", { name: open }, ROUTE_RENDER_WAIT));
	const dialog = await screen.findByRole("alertdialog", { name: title });
	await user.click(within(dialog).getByRole("button", { name: confirm }));
}

describe("sends held after a restore", () => {
	// JSDOM has no viewport observer; the end of the list loads the next page only on a press here.
	beforeEach(() => {
		vi.stubGlobal("IntersectionObserver", ObserverStub);
	});

	const BARRIER = "*/admin/restore-barrier";
	const first = heldSend("00000000-0000-4000-8000-000000000001", "WORK_COMMENT");
	const second = {
		...heldSend("00000000-0000-4000-8000-000000000002", "SLACK_REMOVE"),
		outcome: "REPEATS",
	};

	const twoPages: Answer = ({ url }) =>
		HttpResponse.json(
			new URL(url).searchParams.has("cursor")
				? heldBarrier([second])
				: heldBarrier([first], "next-page"),
		);

	it("are held again by both timestamps exactly as read, and a refused hold can be tried again", async () => {
		const user = userEvent.setup();
		const lifted = { ...heldBarrier([]), state: "LIFTED", liftedAt: LIFTED_AT, counts: [] };
		const reads = serve("get", BARRIER, ok(lifted));
		const holds = serve("post", `${BARRIER}/hold`, failed(409));
		const queryClient = renderRouteAt("/admin/settings");
		const hold = async () =>
			confirmChange(user, "Hold sends again…", "Hold sends again?", "Hold sends again");

		await hold();
		await screen.findByText("The held sends changed");
		screen.getByText(/^No new hold started\. Review the list/u);
		await readsSettled(queryClient);
		expect(reads.requests).toHaveLength(2);

		holds.answer = failed(503);
		await hold();
		await screen.findByText("No new hold started");

		holds.answer = signInAgain;
		await hold();
		await dismissConfirmAccess();
		expect(screen.queryByText("New hold started")).toBeNull();

		const heldSince = "2026-12-21T09:00:00.333333Z";
		holds.answer = () => {
			reads.answer = ok({ ...heldBarrier([first, second]), heldSince });
			return HttpResponse.json({ heldSince, marked: 2 } satisfies RestoreHoldRaised);
		};
		await hold();
		await screen.findByText("Hephaestus held 2 sends.");
		await screen.findByRole("button", { name: "Stop the checks…" });
		expect(reads.requests).toHaveLength(3);
		expect(holds.requests.map(({ body }) => body)).toStrictEqual(
			Array.from({ length: 4 }, () => ({ heldSince: HELD_SINCE, liftedAt: LIFTED_AT })),
		);
	});

	it("stay held after the last check until an admin releases that exact hold", async () => {
		const user = userEvent.setup();
		const checked = { ...heldBarrier([]), counts: [] };
		const reads = serve("get", BARRIER, ok(checked));
		const releases = serve("post", `${BARRIER}/confirm`, failed(409));
		const queryClient = renderRouteAt("/admin/settings");
		const release = async () =>
			confirmChange(user, "Release the hold…", "Release the hold?", "Release the hold");
		await screen.findByRole("button", { name: "Release the hold…" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: "Stop the checks…" })).toBeNull();
		expect(releases.requests).toHaveLength(0);
		await release();
		await screen.findByText("The held sends changed");
		await readsSettled(queryClient);
		releases.answer = failed(503);
		await release();
		await screen.findByText("The hold could not be released");
		releases.answer = signInAgain;
		await release();
		await dismissConfirmAccess();
		releases.answer = () => {
			reads.answer = ok({ ...checked, state: "LIFTED", liftedAt: LIFTED_AT });
			return new HttpResponse(null, { status: 204 });
		};
		await release();
		await screen.findByRole("button", { name: "Hold sends again…" });
		expect(releases.requests.map(({ body }) => body)).toStrictEqual(
			Array.from({ length: 4 }, () => ({ heldSince: HELD_SINCE })),
		);
	});

	it("are listed page by page, and the checks of the barrier that was read can be stopped", async () => {
		const user = userEvent.setup();
		const reads = serve("get", BARRIER, twoPages);
		const stops = serve("post", `${BARRIER}/stop-checks`, failed(409));
		const queryClient = renderRouteAt("/admin/settings");
		const stop = async () =>
			confirmChange(user, "Stop the checks…", "Stop the checks?", "Stop the checks");

		await screen.findByRole("cell", { name: "Feedback on the work" }, ROUTE_RENDER_WAIT);
		await user.click(screen.getByRole("button", { name: "Show more sends" }));
		await screen.findByRole("cell", { name: "Removal of a Slack reply" });
		expect(
			reads.requests.map(({ url }) => [
				url.searchParams.get("cursor"),
				url.searchParams.get("size"),
			]),
		).toStrictEqual([
			[null, "50"],
			["next-page", "50"],
		]);
		expect(screen.queryByRole("button", { name: "Show more sends" })).toBeNull();

		// Each new read of the barrier reads both pages.
		await stop();
		await screen.findByText("The held sends changed");
		await readsSettled(queryClient);
		expect(reads.requests).toHaveLength(4);

		stops.answer = failed(503);
		await stop();
		await screen.findByText("Nothing was stopped");

		stops.answer = signInAgain;
		await stop();
		await dismissConfirmAccess();
		expect(screen.queryByText("Checks stopped")).toBeNull();

		stops.answer = ok({ stopped: 0, stillPending: 1 });
		await stop();
		await screen.findByText("1 send still waits for a check");
		await readsSettled(queryClient);
		expect(reads.requests).toHaveLength(6);

		stops.answer = ok({ stopped: 1, stillPending: 0 });
		await stop();
		await screen.findByText("Checks stopped");
		await readsSettled(queryClient);
		expect(reads.requests).toHaveLength(8);
		expect(stops.requests.map(({ body }) => body)).toStrictEqual(
			Array.from({ length: 5 }, () => ({ heldSince: HELD_SINCE })),
		);
	});
});

describe("public address of this server", () => {
	const ADDRESS = "*/admin/settings/public-address";
	const moved: Wire<PublicAddress> = {
		configuredAddress: "https://hephaestus.example.org",
		storedAddress: "https://old.example.org",
		state: "ADDRESS_CHANGED",
		etag: '"7"',
	};
	const allowed: Wire<PublicAddress> = {
		...moved,
		storedAddress: "https://hephaestus.example.org",
		confirmedAt: "2026-12-22T10:00:00Z",
		state: "ALLOWED",
		etag: '"10"',
	};

	it("is confirmed with the address and the revision that were read, and changes can be held again", async () => {
		const user = userEvent.setup();
		const policy = serve("get", USAGE, failed(503));
		const settings = serve("get", SILENT_MODE, ok(engaged(1)));
		const reads = serve("get", ADDRESS, failed(503));
		const confirms = serve("put", ADDRESS, failed(503));
		const holds = serve("post", `${ADDRESS}/hold`, failed(503));
		const queryClient = renderRouteAt("/admin/settings");
		const confirmMove = async () =>
			confirmChange(
				user,
				"This server moved here…",
				"Did this server move here?",
				"Confirm the move",
			);

		// Two reads fail, and each Retry names and starts only its own.
		const retryPolicy = { name: "Retry (Statistics setting)" };
		await screen.findByRole("button", retryPolicy, ROUTE_RENDER_WAIT);
		screen.getByText("We could not load the Statistics setting");
		expect(screen.queryByRole("switch", { name: USAGE_SWITCH })).toBeNull();
		const retryAddress = await screen.findByRole("button", { name: "Retry (public address)" });
		reads.answer = ok(moved);
		await user.click(retryAddress);
		await screen.findByRole("button", { name: "This server moved here…" });
		screen.getByRole("button", retryPolicy);
		expect(policy.requests).toHaveLength(1);

		// Someone else changed the settings: the page reads them again, and confirms nothing by itself.
		for (const [status, etag] of [
			[409, '"8"'],
			[412, '"9"'],
		] as const) {
			const before = reads.requests.length;
			confirms.answer = () => {
				reads.answer = ok({ ...moved, state: "HELD", etag });
				return HttpResponse.json({ status, title: "Changed" }, { status });
			};
			await confirmMove();
			await screen.findByText("The public address settings changed");
			await screen.findByText("Changes are held");
			await readsSettled(queryClient);
			expect(reads.requests).toHaveLength(before + 1);
		}

		confirms.answer = failed(503);
		await confirmMove();
		await screen.findByText("Nothing was confirmed");

		confirms.answer = signInAgain;
		await confirmMove();
		await dismissConfirmAccess();
		expect(screen.queryByText("Changes are allowed")).toBeNull();

		// A background read of the hold returns after the confirmation has saved revision 10.
		const queryKey = adminGetPublicAddressQueryKey();
		const readsBeforeRefresh = reads.requests.length;
		const heldRead = deferred<Response>();
		reads.answer = async () => heldRead.promise;
		const refresh = queryClient.refetchQueries({ queryKey });
		try {
			await waitFor(() => expect(reads.requests).toHaveLength(readsBeforeRefresh + 1));
			reads.answer = ok(allowed);
			confirms.answer = ok(allowed);
			await confirmMove();
			await screen.findByText("Changes are allowed");
		} finally {
			await act(async () => {
				heldRead.resolve(HttpResponse.json({ ...moved, state: "HELD", etag: '"9"' }));
				await refresh;
			});
		}
		expect(queryClient.getQueryData(queryKey)).toMatchObject({ state: "ALLOWED", etag: '"10"' });
		screen.getByText("Changes are allowed");
		const body = { address: "https://hephaestus.example.org" };
		expect(confirms.requests.map((request) => [request.ifMatch, request.body])).toStrictEqual([
			['"7"', body],
			['"8"', body],
			['"9"', body],
			['"9"', body],
			['"9"', body],
		]);

		holds.answer = () => {
			reads.answer = ok({ ...allowed, state: "HELD", etag: '"11"' });
			return HttpResponse.json({ ...allowed, state: "HELD", etag: '"11"' });
		};
		await confirmChange(user, "Hold changes again…", "Hold changes again?", "Hold changes");
		await screen.findByText("New hold started");
		await screen.findByRole("button", { name: "Allow changes again…" });
		expect(holds.requests).toHaveLength(1);
		await readsSettled(queryClient);
		expect(settings.requests).toHaveLength(1);
	});
});

describe("organization enrollment", () => {
	it("uses the chosen organization and workspace IDs when requesting emergency access", async () => {
		const user = userEvent.setup();
		serve(
			"get",
			"*/admin/organizations",
			ok({
				content: [
					{
						id: 7,
						name: "North",
						host: "north.example.org",
						state: "ACTIVE",
						first: false,
						version: 4,
					},
				],
				page: 0,
				size: 50,
				totalPages: 1,
				totalElements: 1,
			}),
		);
		serve(
			"get",
			"*/admin/organizations/7/emergency-access",
			ok([{ id: 52, name: "Research", slug: "team" }]),
		);
		const start = serve("post", "*/admin/organizations/7/emergency-access/52", signInAgain);
		renderRouteAt("/admin/settings");
		await user.click(
			await screen.findByRole("button", { name: "Emergency access · North" }, ROUTE_RENDER_WAIT),
		);
		await user.click(await screen.findByRole("combobox", { name: "Workspace" }));
		await user.click(await screen.findByRole("option", { name: /Research/u }));
		await user.type(screen.getByLabelText("Reason for access"), "Restore the team owner");
		await user.click(screen.getByRole("button", { name: "Start emergency access" }));
		await dismissConfirmAccess();
		expect(start.requests).toHaveLength(1);
		expect(start.requests[0]?.body).toStrictEqual({ reason: "Restore the team owner" });
	});
	it("checks the organization version when suspending it", async () => {
		const user = userEvent.setup();
		serve(
			"get",
			"*/admin/organizations",
			ok({
				content: [
					{
						id: 7,
						name: "North",
						host: "north.example.org",
						state: "ACTIVE",
						first: false,
						version: 4,
					},
				],
				page: 0,
				size: 50,
				totalPages: 1,
				totalElements: 1,
			}),
		);
		const change = serve("put", "*/admin/organizations/7", signInAgain);
		renderRouteAt("/admin/settings");
		await user.click(
			await screen.findByRole("button", { name: "Suspend · North" }, ROUTE_RENDER_WAIT),
		);
		await user.click(screen.getByRole("button", { name: "Suspend" }));
		await dismissConfirmAccess();
		expect(change.requests[0]?.body).toStrictEqual({ version: 4, action: "SUSPEND" });
	});
	it("confirms the provider subject and sends the secret only when creating the organization", async () => {
		const user = userEvent.setup();
		const lookup = serve(
			"get",
			"*/admin/organizations/first-admin/lookup",
			ok({ username: "ada", name: "Ada Lovelace", subject: "631" }),
		);
		const create = serve(
			"post",
			"*/admin/organizations",
			ok({ id: 3, name: "North", host: "north.example.org", state: "ACTIVE", first: false }),
		);
		renderRouteAt("/admin/settings");
		await user.click(
			await screen.findByRole("button", { name: "Add organization" }, ROUTE_RENDER_WAIT),
		);
		await user.type(screen.getByLabelText("Organization name"), "North");
		await user.type(screen.getByLabelText("Host name"), "north.example.org");
		await user.type(screen.getByLabelText("Client ID"), "example");
		await user.type(screen.getByLabelText("Client secret"), "test-secret");
		await user.type(screen.getByLabelText("Username"), "ada");
		await user.click(screen.getByRole("button", { name: "Find account" }));
		await screen.findByText("Ada Lovelace");
		expect(lookup.requests[0]?.url.href).not.toContain("test-secret");
		expect(create.requests).toHaveLength(0);
		await user.click(screen.getByRole("button", { name: "Create organization" }));
		await screen.findByRole("button", { name: "Add organization" });
		expect(create.requests[0]?.body).toMatchObject({
			name: "North",
			host: "north.example.org",
			firstAdminSubject: "631",
			signIn: { type: "GITHUB", clientId: "example", clientSecret: "test-secret" },
		});
	});
	it("changes the pending administrator only on the server that the organization uses", async () => {
		const user = userEvent.setup();
		serve(
			"get",
			"*/admin/organizations",
			ok({
				content: [
					{ id: 7, name: "North", host: "north.example.org", state: "ACTIVE", first: false },
				],
				page: 0,
				size: 50,
				totalPages: 1,
				totalElements: 1,
			}),
		);
		serve(
			"get",
			"*/admin/organizations/7/first-admin",
			ok({ type: "GITLAB", baseUrl: "https://gitlab.example.org" }),
		);
		const lookup = serve(
			"get",
			"*/admin/organizations/first-admin/lookup",
			ok({ username: "ada", name: "Ada Lovelace", subject: "63" }),
		);
		const assign = serve("put", "*/admin/organizations/7/first-admin", signInAgain);
		renderRouteAt("/admin/settings");
		await user.click(
			await screen.findByRole(
				"button",
				{ name: "First administrator for North" },
				ROUTE_RENDER_WAIT,
			),
		);
		await user.type(await screen.findByLabelText("Username"), "ada");
		await user.click(screen.getByRole("button", { name: "Find account" }));
		await screen.findByText("Ada Lovelace");
		expect(lookup.requests[0]?.url.searchParams.get("baseUrl")).toBe("https://gitlab.example.org");
		await user.click(screen.getByRole("button", { name: "Change administrator" }));
		await dismissConfirmAccess();
		expect(assign.requests).toHaveLength(1);
		assign.answer = () => new HttpResponse(null, { status: 204 });
		await user.click(screen.getByRole("button", { name: "Change administrator" }));
		await screen.findByRole("button", { name: "Add organization" });
		expect(assign.requests[1]?.body).toStrictEqual({ subject: "63" });
	});
});
