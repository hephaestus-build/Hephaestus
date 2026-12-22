import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it } from "vitest";

import type {
	IdentityProviderView,
	IdentityView,
	SlackUserWorkspacePreferences,
} from "@/api/types.gen";
import { SLACK_PERSONAL_CONTEXT_TERMS_VERSION } from "@/areas/accounts/settings/SlackPersonalContextField";
import type { Wire } from "@/lib/dates";
import { identityProviders, linkedIdentities } from "@/mocks/fixtures/auth";
import { server } from "@/mocks/server";
import { type Deferred, deferred } from "@/test/async";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/settings"), ROUTE_RENDER_WAIT.timeout);

const slackProvider: IdentityProviderView = {
	registrationId: "slack",
	displayName: "Slack",
	providerType: "SLACK",
};

const slackIdentity: Wire<IdentityView> = {
	id: 3,
	providerType: "SLACK",
	subject: "U0OCTO",
	displayName: "Octo in Slack",
};

const ALPHA: Wire<SlackUserWorkspacePreferences> = {
	workspaceSlug: "alpha-lab",
	workspaceName: "Alpha Lab",
	slackTeamId: "T0ALPHA",
	slackTeamName: "Alpha Slack",
	channelMessagesAllowed: true,
	activeMonitoredChannelCount: 2,
	removed: false,
	slackAccountConnected: true,
	bindingRevision: "revision-1",
	personalContext: { granted: false, termsVersion: SLACK_PERSONAL_CONTEXT_TERMS_VERSION },
};

/** How the server answers a grant. */
type GrantAnswer =
	| "accept"
	| "notConnected"
	| "disconnected"
	| "uninstalled"
	| "termsChanged"
	| "reconnected";

/** One Slack workspace, its grant as the server stores it, and every grant and revocation it got. */
function serveSlack(grantAnswer: GrantAnswer = "accept", granted = false) {
	const slack = {
		workspace: structuredClone(ALPHA),
		grants: [] as unknown[],
		revocations: 0,
		reads: 0,
		failRead: false,
		/** While set, every read of the preferences waits for it. */
		heldRead: undefined as Deferred<void> | undefined,
		installed: true,
	};
	slack.workspace.personalContext = granted
		? {
				granted: true,
				grantedAt: "2026-12-02T09:00:00Z",
				termsVersion: SLACK_PERSONAL_CONTEXT_TERMS_VERSION,
			}
		: slack.workspace.personalContext;
	const path = "*/workspaces/alpha-lab/slack/me/personal-context";
	server.use(
		// The settings page lists the reader's workspaces; this reader has none beyond Slack's.
		http.get("*/workspaces", () => HttpResponse.json([])),
		http.get("*/identity-providers", () =>
			HttpResponse.json([...identityProviders, slackProvider]),
		),
		http.get("*/user/identities", () => HttpResponse.json([...linkedIdentities, slackIdentity])),
		http.get("*/user/slack/preferences", async () => {
			slack.reads += 1;
			await slack.heldRead?.promise;
			if (slack.failRead) {
				return new HttpResponse(null, { status: 503 });
			}
			return HttpResponse.json({ workspaces: slack.installed ? [slack.workspace] : [] });
		}),
		http.put(path, async ({ request }) => {
			slack.grants.push(await request.json());
			if (
				grantAnswer === "notConnected" ||
				grantAnswer === "disconnected" ||
				grantAnswer === "uninstalled"
			) {
				slack.workspace.slackAccountConnected = grantAnswer !== "disconnected";
				slack.installed = grantAnswer !== "uninstalled";
				return HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 });
			}
			if (grantAnswer === "reconnected" && slack.grants.length === 1) {
				slack.workspace.bindingRevision = "new-revision";
				return HttpResponse.json({ status: 409, title: "Conflict" }, { status: 409 });
			}
			if (grantAnswer === "termsChanged") {
				slack.workspace.personalContext.termsVersion = SLACK_PERSONAL_CONTEXT_TERMS_VERSION + 1;
				return HttpResponse.json({ status: 409, title: "Conflict" }, { status: 409 });
			}
			slack.workspace.personalContext = {
				granted: true,
				grantedAt: "2026-12-06T10:00:00Z",
				termsVersion: SLACK_PERSONAL_CONTEXT_TERMS_VERSION,
			};
			return HttpResponse.json(slack.workspace);
		}),
		http.delete(path, () => {
			slack.revocations += 1;
			slack.workspace.personalContext = {
				granted: false,
				termsVersion: slack.workspace.personalContext.termsVersion,
			};
			return new HttpResponse(null, { status: 204 });
		}),
	);
	return slack;
}

const SWITCH_NAME = "Use my personal context in Slack DMs with Alpha Slack";

/** The switch once the page shows the workspace. */
async function personalContextSwitch() {
	const group = await screen.findByRole(
		"group",
		{ name: "Alpha Lab Slack preferences" },
		ROUTE_RENDER_WAIT,
	);
	return within(group).getByRole("switch", { name: SWITCH_NAME });
}

/** The switch as the page shows it now. */
function switchNow() {
	const group = screen.getByRole("group", { name: "Alpha Lab Slack preferences" });
	return within(group).getByRole("switch", { name: SWITCH_NAME });
}

describe("the personal context in Slack DMs on the settings page", () => {
	it("turns it on for the terms the page shows, and shows since when it is on", async () => {
		const slack = serveSlack();
		renderRouteAt("/settings");

		await userEvent.click(await personalContextSwitch());

		await waitFor(() => expect(switchNow().getAttribute("aria-checked")).toBe("true"));
		expect(slack.grants).toStrictEqual([
			{
				termsVersion: SLACK_PERSONAL_CONTEXT_TERMS_VERSION,
				bindingRevision: ALPHA.bindingRevision,
			},
		]);
		screen.getByText(/^On since /u);
	});

	it("withdraws a new grant while the read after it is still out", async () => {
		const slack = serveSlack();
		renderRouteAt("/settings");
		const control = await personalContextSwitch();
		const heldRead = deferred();
		slack.heldRead = heldRead;
		try {
			await userEvent.click(control);
			await waitFor(() => expect(switchNow().getAttribute("aria-checked")).toBe("true"));
			await waitFor(() => expect(switchNow().getAttribute("aria-busy")).not.toBe("true"));

			await userEvent.click(switchNow());

			await waitFor(() => expect(slack.revocations).toBe(1));
			await waitFor(() => expect(switchNow().getAttribute("aria-checked")).toBe("false"));
		} finally {
			slack.heldRead = undefined;
			heldRead.resolve();
		}
	});

	it("requires a fresh choice on the replacement connection and never retries the old grant", async () => {
		const slack = serveSlack("reconnected");
		renderRouteAt("/settings");
		await userEvent.click(await personalContextSwitch());

		await screen.findByText("Your Slack change was not saved");
		expect(screen.queryByText("The terms changed")).toBeNull();
		const termsVersion = SLACK_PERSONAL_CONTEXT_TERMS_VERSION;
		expect(slack.grants).toStrictEqual([{ termsVersion, bindingRevision: "revision-1" }]);
		await waitFor(() => expect(switchNow().getAttribute("aria-busy")).not.toBe("true"));
		await userEvent.click(switchNow());

		await waitFor(() => expect(switchNow().getAttribute("aria-checked")).toBe("true"));
		expect(slack.grants).toStrictEqual([
			{ termsVersion, bindingRevision: "revision-1" },
			{ termsVersion, bindingRevision: "new-revision" },
		]);
		expect(screen.queryByText("Your Slack change was not saved")).toBeNull();
	});

	it("keeps an old grant revocable when the server does not supply a revision", async () => {
		const slack = serveSlack("accept", true);
		slack.workspace.bindingRevision = undefined;
		renderRouteAt("/settings");
		await userEvent.click(await personalContextSwitch());

		await waitFor(() => expect(switchNow().getAttribute("aria-checked")).toBe("false"));
		expect(switchNow().getAttribute("aria-disabled")).toBe("true");
		expect(slack.revocations).toBe(1);
		expect(slack.grants).toHaveLength(0);
	});

	it("blocks a stale grant after a failed reload and retries only the read", async () => {
		const slack = serveSlack("reconnected");
		renderRouteAt("/settings");
		const control = await personalContextSwitch();
		slack.failRead = true;
		await userEvent.click(control);

		await screen.findByText("We could not refresh your Slack preferences", {}, ROUTE_RENDER_WAIT);
		expect(switchNow().getAttribute("aria-disabled")).toBe("true");
		slack.failRead = false;
		await userEvent.click(screen.getByRole("button", { name: "Retry" }));
		await waitFor(() => expect(switchNow().getAttribute("aria-disabled")).not.toBe("true"));
		expect(slack.grants).toHaveLength(1);
		expect(switchNow().getAttribute("aria-checked")).toBe("false");
	});

	it("turns it off with one action, and reads the preferences again for the result", async () => {
		const slack = serveSlack("accept", true);
		renderRouteAt("/settings");
		const control = await personalContextSwitch();
		expect(control.getAttribute("aria-checked")).toBe("true");
		const readsBefore = slack.reads;

		await userEvent.click(control);

		await waitFor(() => expect(switchNow().getAttribute("aria-checked")).toBe("false"));
		expect(slack.revocations).toBe(1);
		expect(slack.reads).toBeGreaterThan(readsBefore);
		expect(screen.queryByRole("alertdialog")).toBeNull();
	});

	it("says Slack is not connected here when the server finds no Slack link", async () => {
		serveSlack("notConnected");
		renderRouteAt("/settings");

		await userEvent.click(await personalContextSwitch());

		await screen.findByText("Slack is not connected here");
		expect(screen.queryByText("Your change was not saved")).toBeNull();
		expect(switchNow().getAttribute("aria-checked")).toBe("false");
	});

	it.each(["disconnected", "uninstalled"] as const)(
		"still says the change was not saved when the server finds Slack %s and the field goes",
		async (answer) => {
			serveSlack(answer);
			renderRouteAt("/settings");

			await userEvent.click(await personalContextSwitch());

			await screen.findByText("Your change was not saved. Check your Slack connection.");
			expect(screen.queryByRole("switch", { name: SWITCH_NAME })).toBeNull();
		},
	);

	it("shows a withdrawn grant as off, and offers no new one, when the read after it fails", async () => {
		const slack = serveSlack("accept", true);
		renderRouteAt("/settings");
		const control = await personalContextSwitch();
		slack.failRead = true;

		await userEvent.click(control);

		await screen.findByText("We could not refresh your Slack preferences", {}, ROUTE_RENDER_WAIT);
		expect(switchNow().getAttribute("aria-checked")).toBe("false");
		expect(switchNow().getAttribute("aria-disabled")).toBe("true");
		expect(screen.queryByText(/^On since /u)).toBeNull();
		expect(slack.revocations).toBe(1);

		slack.failRead = false;
		await userEvent.click(screen.getByRole("button", { name: "Retry" }));
		await waitFor(() => expect(switchNow().getAttribute("aria-disabled")).not.toBe("true"));
		expect(slack.grants).toHaveLength(0);
	});

	it("asks for a reload, and offers no turning on, when the terms changed", async () => {
		const slack = serveSlack("termsChanged");
		renderRouteAt("/settings");
		const readsBefore = slack.reads;

		await userEvent.click(await personalContextSwitch());

		await screen.findByText("The terms changed");
		await waitFor(() => expect(slack.reads).toBeGreaterThan(readsBefore));
		expect(switchNow().getAttribute("aria-disabled")).toBe("true");
	});
});
