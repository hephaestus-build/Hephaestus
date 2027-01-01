import type { QueryClient } from "@tanstack/react-query";
import { screen, waitFor, within } from "@testing-library/react";
import userEvent, { type UserEvent } from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, afterEach, assert, describe, expect, it } from "vitest";
import { exampleWireReference } from "@/stories/integrations/test-data";

import type {
	IdentityProviderView,
	IdentityView,
	WorkspaceSlackPreferences,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { identityProviders, linkedIdentities } from "@/mocks/fixtures/auth";
import { server } from "@/mocks/server";
import { type Deferred, deferred } from "@/test/async";
import { captureNavigation, restoreNavigation } from "@/test/navigation";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/settings/privacy"), ROUTE_RENDER_WAIT.timeout);

afterEach(restoreNavigation);

const slackProvider: IdentityProviderView = {
	registrationId: "slack",
	displayName: "Slack",
	serverId: 14,
	providerType: "SLACK",
	use: "LINK_ONLY",
};

const slackIdentity: Wire<IdentityView> = {
	reference: exampleWireReference({
		provider: "SLACK",
		kind: "identity",
		id: "3",
		nativeLabel: "U0OCTO",
	}),
	id: 3,
	serverId: 14,
	providerType: "SLACK",
	canDisconnect: true,
	use: "LINK_ONLY",
	subject: "U0OCTO",
	displayName: "Octo in Slack",
};

const ALPHA: WorkspaceSlackPreferences = {
	workspaceSlug: "alpha-lab",
	workspaceName: "Alpha Lab",
	slackTeamId: "T0ALPHA",
	slackTeamName: "Alpha Slack",
	channelMessagesAllowed: true,
	activeMonitoredChannelCount: 2,
	personalContext: { granted: false, termsVersion: 1 },
	removed: false,
	slackAccountConnected: true,
	bindingRevision: "revision-1",
};

const BETA: WorkspaceSlackPreferences = {
	workspaceSlug: "beta-lab",
	workspaceName: "Beta Lab",
	slackTeamId: "T0BETA",
	slackTeamName: "Beta Slack",
	channelMessagesAllowed: false,
	activeMonitoredChannelCount: 1,
	personalContext: { granted: false, termsVersion: 1 },
	removed: false,
	slackAccountConnected: true,
	bindingRevision: "revision-2",
};

/** Alpha with message use off. */
const ALPHA_QUIET: WorkspaceSlackPreferences = { ...ALPHA, channelMessagesAllowed: false };

const ALPHA_ON = {
	workspaceSlug: ALPHA.workspaceSlug,
	body: { channelMessagesAllowed: true, bindingRevision: ALPHA.bindingRevision },
};
const ALPHA_OFF = { workspaceSlug: ALPHA.workspaceSlug, body: { channelMessagesAllowed: false } };
const BETA_ON = {
	workspaceSlug: BETA.workspaceSlug,
	body: { channelMessagesAllowed: true, bindingRevision: BETA.bindingRevision },
};

const REFUSAL = "Slack did not accept this change. Try again.";

type Verdict = "accept" | "refuse";

/** One preference write as the server received it, answered when the test gives its verdict. */
interface SlackWrite {
	workspaceSlug: string;
	body: unknown;
	verdict: Deferred<Verdict>;
}

interface SlackServer {
	workspaces: WorkspaceSlackPreferences[];
	writes: SlackWrite[];
	/** While set, every read of the preferences waits for the answer: the stored rows, or a 503. */
	heldRead?: Deferred<"answer" | "fail">;
	/** Set once the test is over: every write still out, and any that arrives later, is accepted. */
	released: boolean;
}

function allowedIn(body: unknown): boolean | undefined {
	return typeof body === "object" &&
		body !== null &&
		"channelMessagesAllowed" in body &&
		typeof body.channelMessagesAllowed === "boolean"
		? body.channelMessagesAllowed
		: undefined;
}

/** The server's answer to one write: it stores an accepted choice, so later reads return it. */
function answer(slack: SlackServer, write: SlackWrite, verdict: Verdict) {
	const allowed = allowedIn(write.body);
	const workspace = slack.workspaces.find(
		({ workspaceSlug }) => workspaceSlug === write.workspaceSlug,
	);
	if (allowed === undefined || workspace === undefined) {
		return HttpResponse.json(
			{ status: 400, title: "Bad Request", detail: "Not a Slack preference." },
			{ status: 400 },
		);
	}
	if (verdict === "refuse") {
		return HttpResponse.json({ status: 409, title: "Conflict", detail: REFUSAL }, { status: 409 });
	}
	workspace.channelMessagesAllowed = allowed;
	return HttpResponse.json(workspace);
}

/**
 * A linked Slack account with two workspaces, Alpha on and Beta off. The server holds every
 * preference write until the test settles it.
 */
function serveSlack(
	workspaces: WorkspaceSlackPreferences[] = [ALPHA, BETA],
	identities: Wire<IdentityView>[] = [...linkedIdentities, slackIdentity],
): SlackServer {
	const slack: SlackServer = {
		workspaces: workspaces.map((workspace) => ({ ...workspace })),
		writes: [],
		released: false,
	};
	server.use(
		http.get("*/identity-providers", () =>
			HttpResponse.json([...identityProviders, slackProvider]),
		),
		http.get("*/user/identities", () => HttpResponse.json(identities)),
		http.get("*/user/slack/preferences", async () => {
			if ((await slack.heldRead?.promise) === "fail") {
				return new HttpResponse(null, { status: 503 });
			}
			return HttpResponse.json({ workspaces: slack.workspaces });
		}),
		http.patch<{ workspaceSlug: string }>(
			"*/workspaces/:workspaceSlug/slack/me/preferences",
			async ({ params, request }) => {
				const write: SlackWrite = {
					workspaceSlug: params.workspaceSlug,
					body: await request.json(),
					verdict: deferred<Verdict>(),
				};
				slack.writes.push(write);
				if (slack.released) {
					write.verdict.resolve("accept");
				}
				return answer(slack, write, await write.verdict.promise);
			},
		),
	);
	return slack;
}

/** Answers every write the server holds for `workspace`. One already answered keeps its answer. */
function settle(slack: SlackServer, workspace: WorkspaceSlackPreferences, verdict: Verdict) {
	for (const write of slack.writes) {
		if (write.workspaceSlug === workspace.workspaceSlug) {
			write.verdict.resolve(verdict);
		}
	}
}

/** Another Slack connection takes the place of the workspace's present one. */
function reconnect(slack: SlackServer, { workspaceSlug }: WorkspaceSlackPreferences) {
	slack.workspaces = slack.workspaces.map((workspace) =>
		workspace.workspaceSlug === workspaceSlug
			? { ...workspace, bindingRevision: "replacement" }
			: workspace,
	);
}

/**
 * Accepts every write still held, and any that arrives late, then waits until the page has seen
 * each answer. Runs when an assertion fails too, so no request or toast outlives the test.
 */
async function releaseEveryWrite(slack: SlackServer, queryClient: QueryClient) {
	slack.released = true;
	slack.heldRead?.resolve("answer");
	slack.heldRead = undefined;
	for (const write of slack.writes) {
		write.verdict.resolve("accept");
	}
	await waitFor(() => expect(queryClient.isMutating()).toBe(0));
}

function sent(slack: SlackServer) {
	return slack.writes.map(({ workspaceSlug, body }) => ({ workspaceSlug, body }));
}

function channelMessagesSwitch(workspace: WorkspaceSlackPreferences) {
	const group = screen.getByRole("group", { name: `${workspace.workspaceName} Slack preferences` });
	return within(group).getByRole("switch", { name: /^Use your channel messages/u });
}

/**
 * The workspace's own write is out: its switch takes no new choice and says it is busy. It is
 * read-only, not disabled, so it keeps the focus of the reader who changed it.
 */
function expectWriting(workspace: WorkspaceSlackPreferences) {
	const control = channelMessagesSwitch(workspace);
	expect(control.getAttribute("aria-readonly")).toBe("true");
	expect(control.getAttribute("aria-busy")).toBe("true");
}

function expectSettled(workspace: WorkspaceSlackPreferences, allowed: boolean) {
	const control = channelMessagesSwitch(workspace);
	expect(control.getAttribute("aria-checked")).toBe(String(allowed));
	expect(control.getAttribute("aria-readonly")).not.toBe("true");
	expect(control.getAttribute("aria-busy")).not.toBe("true");
}

/** The switch that withdraws a grant: absent without one. */
function personalContextSwitch(workspace: WorkspaceSlackPreferences) {
	const group = screen.getByRole("group", { name: `${workspace.workspaceName} Slack preferences` });
	return within(group).queryByRole("switch", { name: /^Use my personal context/u });
}

/** Message use of the workspace cannot be turned on. */
function expectCannotTurnOn(workspace: WorkspaceSlackPreferences) {
	expect(channelMessagesSwitch(workspace).getAttribute("aria-readonly")).toBe("true");
}

async function withdrawPersonalContext(user: UserEvent, workspace: WorkspaceSlackPreferences) {
	const control = personalContextSwitch(workspace);
	assert(control !== null);
	await user.click(control);
}

async function confirmStop(user: UserEvent) {
	const confirmation = await screen.findByRole("alertdialog");
	await user.click(within(confirmation).getByRole("button", { name: "Stop using and delete" }));
	await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
}

/** Turns Alpha off, confirmed, and then Beta on, while the server holds both writes. */
async function startBothWrites(user: UserEvent, slack: SlackServer) {
	await screen.findByRole(
		"group",
		{ name: `${ALPHA.workspaceName} Slack preferences` },
		ROUTE_RENDER_WAIT,
	);
	await user.click(channelMessagesSwitch(ALPHA));
	await confirmStop(user);
	await waitFor(() => expect(sent(slack)).toStrictEqual([ALPHA_OFF]));
	await waitFor(() => expectWriting(ALPHA));

	await user.click(channelMessagesSwitch(BETA));
	await waitFor(() => expect(sent(slack)).toStrictEqual([ALPHA_OFF, BETA_ON]));
	await waitFor(() => expectWriting(BETA));
	// Beta's busy switch is on screen, so this commit also shows Alpha's write, which is still out.
	expectWriting(ALPHA);
}

describe("Slack channel-message choices on the settings page", () => {
	it("refreshes only the rejected choice and waits for a new click on the new revision", async () => {
		const user = userEvent.setup();
		const slack = serveSlack();
		const queryClient = renderRouteAt("/settings/privacy");
		try {
			const group = await screen.findByRole(
				"group",
				{ name: "Beta Lab Slack preferences" },
				ROUTE_RENDER_WAIT,
			);
			await user.click(channelMessagesSwitch(BETA));
			await waitFor(() => expect(sent(slack)).toStrictEqual([BETA_ON]));
			slack.workspaces = [ALPHA, { ...BETA, bindingRevision: "replacement" }];
			settle(slack, BETA, "refuse");

			await within(group).findByText("Your Slack change was not saved");
			await waitFor(() => expectSettled(BETA, false));
			expect(sent(slack)).toStrictEqual([BETA_ON]);
			expectSettled(ALPHA, true);
			await user.click(channelMessagesSwitch(BETA));
			await waitFor(() =>
				expect(sent(slack)).toStrictEqual([
					BETA_ON,
					{
						workspaceSlug: BETA.workspaceSlug,
						body: { channelMessagesAllowed: true, bindingRevision: "replacement" },
					},
				]),
			);
			settle(slack, BETA, "accept");
			await waitFor(() => expectSettled(BETA, true));
		} finally {
			await releaseEveryWrite(slack, queryClient);
		}
	});

	it("still says the change was not saved when overlapping reads remove the workspace", async () => {
		const user = userEvent.setup();
		const slack = serveSlack([ALPHA_QUIET, BETA]);
		const queryClient = renderRouteAt("/settings/privacy");
		try {
			await screen.findByRole("group", { name: "Beta Lab Slack preferences" }, ROUTE_RENDER_WAIT);
			await user.click(channelMessagesSwitch(BETA));
			await waitFor(() => expect(sent(slack)).toStrictEqual([BETA_ON]));
			const reads = deferred<"answer" | "fail">();
			slack.heldRead = reads;
			settle(slack, BETA, "refuse");
			await screen.findByText("Your Slack change was not saved");

			// Each accepted choice of Alpha starts a read that replaces the one before it.
			await user.click(channelMessagesSwitch(ALPHA_QUIET));
			await waitFor(() => expect(sent(slack)).toStrictEqual([BETA_ON, ALPHA_ON]));
			settle(slack, ALPHA, "accept");
			await waitFor(() => expectSettled(ALPHA, true));
			await user.click(channelMessagesSwitch(ALPHA));
			await confirmStop(user);
			await waitFor(() => expect(sent(slack)).toStrictEqual([BETA_ON, ALPHA_ON, ALPHA_OFF]));
			settle(slack, ALPHA, "accept");
			await waitFor(() => expectSettled(ALPHA, false));

			slack.workspaces = [ALPHA_QUIET];
			reads.resolve("answer");

			await screen.findByText("Your change was not saved. Check your Slack connection.");
			expect(screen.queryByRole("group", { name: "Beta Lab Slack preferences" })).toBeNull();
		} finally {
			await releaseEveryWrite(slack, queryClient);
		}
	});

	it("offers no new choice of a rejected workspace until a read succeeds, whatever another workspace saves", async () => {
		const user = userEvent.setup();
		const slack = serveSlack([ALPHA_QUIET, BETA]);
		const queryClient = renderRouteAt("/settings/privacy");
		try {
			await screen.findByRole("group", { name: "Alpha Lab Slack preferences" }, ROUTE_RENDER_WAIT);
			await user.click(channelMessagesSwitch(ALPHA_QUIET));
			await user.click(channelMessagesSwitch(BETA));
			await waitFor(() => expect(sent(slack)).toStrictEqual([ALPHA_ON, BETA_ON]));

			// The read after the rejection is out, and then fails.
			const failingRead = deferred<"answer" | "fail">();
			slack.heldRead = failingRead;
			settle(slack, ALPHA, "refuse");
			await screen.findByText("Your Slack change was not saved");
			expectCannotTurnOn(ALPHA_QUIET);
			failingRead.resolve("fail");
			await screen.findByText("We could not refresh your Slack preferences", {}, ROUTE_RENDER_WAIT);
			expectCannotTurnOn(ALPHA_QUIET);

			// Beta's save clears that failure while its own read is still out.
			const nextRead = deferred<"answer" | "fail">();
			slack.heldRead = nextRead;
			settle(slack, BETA, "accept");
			await screen.findByText("Slack channel-message use is on.");
			await waitFor(() =>
				expect(screen.queryByText("We could not refresh your Slack preferences")).toBeNull(),
			);
			expectCannotTurnOn(ALPHA_QUIET);
			await user.click(channelMessagesSwitch(ALPHA_QUIET));
			expect(sent(slack)).toStrictEqual([ALPHA_ON, BETA_ON]);

			reconnect(slack, ALPHA);
			nextRead.resolve("answer");
			await waitFor(() => expectSettled(ALPHA_QUIET, false));
			expect(sent(slack)).toStrictEqual([ALPHA_ON, BETA_ON]);
		} finally {
			await releaseEveryWrite(slack, queryClient);
		}
	});

	it("withdraws the personal context while the read after a rejected choice is still out", async () => {
		const user = userEvent.setup();
		const slack = serveSlack([
			{
				...ALPHA_QUIET,
				personalContext: { granted: true, grantedAt: new Date(2026, 11, 2), termsVersion: 1 },
			},
		]);
		let withdrawals = 0;
		server.use(
			http.delete("*/workspaces/alpha-lab/slack/me/personal-context", () => {
				withdrawals += 1;
				return new HttpResponse(null, { status: 204 });
			}),
		);
		const queryClient = renderRouteAt("/settings/privacy");
		try {
			await screen.findByRole("group", { name: "Alpha Lab Slack preferences" }, ROUTE_RENDER_WAIT);
			await user.click(channelMessagesSwitch(ALPHA_QUIET));
			await waitFor(() => expect(sent(slack)).toStrictEqual([ALPHA_ON]));
			slack.heldRead = deferred<"answer" | "fail">();
			settle(slack, ALPHA, "refuse");
			await screen.findByText("Your Slack change was not saved");

			await withdrawPersonalContext(user, ALPHA_QUIET);

			// The read is still out, so this is what the withdrawal itself changed.
			await waitFor(() => expect(personalContextSwitch(ALPHA_QUIET)).toBeNull());
			expect(withdrawals).toBe(1);
			expectCannotTurnOn(ALPHA_QUIET);
			slack.workspaces = [ALPHA_QUIET];
		} finally {
			await releaseEveryWrite(slack, queryClient);
		}
	});

	it("takes an accepted choice back while the read after it is still out", async () => {
		const user = userEvent.setup();
		const slack = serveSlack([ALPHA_QUIET]);
		const queryClient = renderRouteAt("/settings/privacy");
		try {
			await screen.findByRole("group", { name: "Alpha Lab Slack preferences" }, ROUTE_RENDER_WAIT);
			await user.click(channelMessagesSwitch(ALPHA_QUIET));
			await waitFor(() => expect(sent(slack)).toStrictEqual([ALPHA_ON]));
			slack.heldRead = deferred<"answer" | "fail">();
			settle(slack, ALPHA, "accept");
			await waitFor(() => expectSettled(ALPHA, true));

			await user.click(channelMessagesSwitch(ALPHA));
			await confirmStop(user);

			await waitFor(() => expect(sent(slack)).toStrictEqual([ALPHA_ON, ALPHA_OFF]));
		} finally {
			await releaseEveryWrite(slack, queryClient);
		}
	});

	it("keeps a withdrawn grant withdrawn when an older message-use answer arrives", async () => {
		const user = userEvent.setup();
		// This server's answer to the message-use write still carries the grant.
		const slack = serveSlack([
			{
				...ALPHA_QUIET,
				personalContext: { granted: true, grantedAt: new Date(2026, 11, 2), termsVersion: 1 },
			},
		]);
		server.use(
			http.delete(
				"*/workspaces/alpha-lab/slack/me/personal-context",
				() => new HttpResponse(null, { status: 204 }),
			),
		);
		const queryClient = renderRouteAt("/settings/privacy");
		try {
			await screen.findByRole("group", { name: "Alpha Lab Slack preferences" }, ROUTE_RENDER_WAIT);
			await user.click(channelMessagesSwitch(ALPHA_QUIET));
			await waitFor(() => expect(sent(slack)).toStrictEqual([ALPHA_ON]));
			slack.heldRead = deferred<"answer" | "fail">();
			await withdrawPersonalContext(user, ALPHA_QUIET);
			await waitFor(() => expect(personalContextSwitch(ALPHA_QUIET)).toBeNull());

			settle(slack, ALPHA, "accept");

			await waitFor(() => expectSettled(ALPHA, true));
			expect(personalContextSwitch(ALPHA)).toBeNull();
		} finally {
			await releaseEveryWrite(slack, queryClient);
		}
	});

	it("leaves message use off until a server supplies the current revision", async () => {
		const slack = serveSlack([{ ...BETA, bindingRevision: undefined }]);
		renderRouteAt("/settings/privacy");
		const reload = await screen.findByRole(
			"button",
			{ name: "Reload preferences" },
			ROUTE_RENDER_WAIT,
		);
		expect(channelMessagesSwitch(BETA).getAttribute("aria-readonly")).toBe("true");

		slack.workspaces = [BETA];
		await userEvent.click(reload);
		await waitFor(() => expectSettled(BETA, false));
		expect(slack.writes).toHaveLength(0);
	});

	it.each(["/settings/privacy", "/settings/privacy?chromeWorkspace=beta#slack"])(
		"keeps the current settings destination when connecting Slack from %s",
		async (returnTo) => {
			server.use(
				http.get("*/identity-providers", () =>
					HttpResponse.json([...identityProviders, slackProvider]),
				),
				http.get("*/user/identities", () => HttpResponse.json(linkedIdentities)),
				http.get("*/user/slack/preferences", () => HttpResponse.json({ workspaces: [] })),
			);
			renderRouteAt(returnTo);
			const region = await screen.findByRole(
				"region",
				{ name: "Slack messages" },
				ROUTE_RENDER_WAIT,
			);
			const connect = await within(region).findByRole("button", { name: "Connect Slack" });
			const assigned = captureNavigation();

			await userEvent.click(connect);

			await waitFor(() => expect(assigned).toHaveLength(1));
			const [target] = assigned;
			assert(target !== undefined);
			const authorization = new URL(target);
			expect(authorization.origin + authorization.pathname).toBe(
				"http://localhost:3000/api/auth/login",
			);
			expect(authorization.searchParams.get("provider")).toBe("slack");
			expect(authorization.searchParams.get("mode")).toBe("link");
			expect(authorization.searchParams.get("returnTo")).toBe(returnTo);
		},
	);

	it("lets a person who disconnected Slack turn message use off, and not on again", async () => {
		const user = userEvent.setup();
		const slack = serveSlack([{ ...ALPHA, slackAccountConnected: false }], linkedIdentities);
		const queryClient = renderRouteAt("/settings/privacy");
		try {
			await screen.findByRole(
				"group",
				{ name: `${ALPHA.workspaceName} Slack preferences` },
				ROUTE_RENDER_WAIT,
			);
			screen.getByText("Slack is not connected");

			await user.click(channelMessagesSwitch(ALPHA));
			await confirmStop(user);
			await waitFor(() => expect(sent(slack)).toStrictEqual([ALPHA_OFF]));
			settle(slack, ALPHA, "accept");
			await screen.findByText("Slack channel-message use is off.");
			await waitFor(() =>
				expect(channelMessagesSwitch(ALPHA).getAttribute("aria-checked")).toBe("false"),
			);
			expect(channelMessagesSwitch(ALPHA).getAttribute("aria-readonly")).toBe("true");
			screen.getByText("Reconnect Slack to turn this setting on.");

			await user.click(channelMessagesSwitch(ALPHA));
			expect(sent(slack)).toStrictEqual([ALPHA_OFF]);
		} finally {
			await releaseEveryWrite(slack, queryClient);
		}
	});

	it("keeps a workspace's write pending after a later write to another workspace finishes first", async () => {
		const user = userEvent.setup();
		const slack = serveSlack();
		const queryClient = renderRouteAt("/settings/privacy");
		try {
			await startBothWrites(user, slack);

			settle(slack, BETA, "accept");
			await screen.findByText("Slack channel-message use is on.");
			await waitFor(() => expectSettled(BETA, true));
			expectWriting(ALPHA);
			expect(channelMessagesSwitch(ALPHA).getAttribute("aria-checked")).toBe("true");

			// Alpha's write is still out, so its switch asks for no second confirmation.
			await user.click(channelMessagesSwitch(ALPHA));
			expect(screen.queryByRole("alertdialog")).toBeNull();
			// Beta takes a new choice: its confirmation opens, and the reader can cancel it.
			await user.click(channelMessagesSwitch(BETA));
			const confirmation = await screen.findByRole("alertdialog");
			await user.click(within(confirmation).getByRole("button", { name: "Cancel" }));
			await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());

			settle(slack, ALPHA, "accept");
			await screen.findByText("Slack channel-message use is off.");
			await waitFor(() => expectSettled(ALPHA, false));
			expectSettled(BETA, true);
			expect(sent(slack)).toStrictEqual([ALPHA_OFF, BETA_ON]);
		} finally {
			await releaseEveryWrite(slack, queryClient);
		}
	});

	it("keeps the old choice and a retry when a held write is refused after another finishes", async () => {
		const user = userEvent.setup();
		const slack = serveSlack();
		const queryClient = renderRouteAt("/settings/privacy");
		try {
			await startBothWrites(user, slack);

			settle(slack, BETA, "accept");
			await waitFor(() => expectSettled(BETA, true));
			expectWriting(ALPHA);

			settle(slack, ALPHA, "refuse");
			await screen.findByText(REFUSAL);
			await waitFor(() => expectSettled(ALPHA, true));
			expectSettled(BETA, true);

			await user.click(channelMessagesSwitch(ALPHA));
			await confirmStop(user);
			await waitFor(() => expect(sent(slack)).toStrictEqual([ALPHA_OFF, BETA_ON, ALPHA_OFF]));
			await waitFor(() => expectWriting(ALPHA));

			settle(slack, ALPHA, "accept");
			await waitFor(() => expectSettled(ALPHA, false));
			expectSettled(BETA, true);
			expect(sent(slack)).toStrictEqual([ALPHA_OFF, BETA_ON, ALPHA_OFF]);
		} finally {
			await releaseEveryWrite(slack, queryClient);
		}
	});

	it("keeps the later write pending when the earlier one finishes first", async () => {
		const user = userEvent.setup();
		const slack = serveSlack();
		const queryClient = renderRouteAt("/settings/privacy");
		try {
			await startBothWrites(user, slack);

			settle(slack, ALPHA, "accept");
			await screen.findByText("Slack channel-message use is off.");
			await waitFor(() => expectSettled(ALPHA, false));
			expectWriting(BETA);
			expect(channelMessagesSwitch(BETA).getAttribute("aria-checked")).toBe("false");

			settle(slack, BETA, "accept");
			await waitFor(() => expectSettled(BETA, true));
			expectSettled(ALPHA, false);
			expect(sent(slack)).toStrictEqual([ALPHA_OFF, BETA_ON]);
		} finally {
			await releaseEveryWrite(slack, queryClient);
		}
	});
});
