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
	paused: false,
	slackAccountConnected: true,
	personalContext: { granted: false, termsVersion: SLACK_PERSONAL_CONTEXT_TERMS_VERSION },
};

/** How the server answers a grant. */
type GrantAnswer = "accept" | "notConnected" | "termsChanged";

/**
 * One Slack workspace, its grant as the server stores it, and every grant and revocation it got. A
 * paused workspace is listed only while the person holds a grant there, as on the server.
 */
function serveSlack(grantAnswer: GrantAnswer = "accept", granted = false, paused = false) {
	const slack = {
		workspace: structuredClone(ALPHA),
		grants: [] as unknown[],
		revocations: 0,
		reads: 0,
	};
	slack.workspace.personalContext = granted
		? {
				granted: true,
				grantedAt: "2026-12-02T09:00:00Z",
				termsVersion: SLACK_PERSONAL_CONTEXT_TERMS_VERSION,
			}
		: slack.workspace.personalContext;
	slack.workspace.paused = paused;
	const path = "*/workspaces/alpha-lab/slack/me/personal-context";
	server.use(
		// The settings page lists the reader's workspaces; this reader has none beyond Slack's.
		http.get("*/workspaces", () => HttpResponse.json([])),
		http.get("*/identity-providers", () =>
			HttpResponse.json([...identityProviders, slackProvider]),
		),
		http.get("*/user/identities", () => HttpResponse.json([...linkedIdentities, slackIdentity])),
		http.get("*/user/slack/preferences", () => {
			slack.reads += 1;
			const listed = !slack.workspace.paused || slack.workspace.personalContext.granted;
			return HttpResponse.json({ workspaces: listed ? [slack.workspace] : [] });
		}),
		http.put(path, async ({ request }) => {
			slack.grants.push(await request.json());
			if (grantAnswer === "notConnected") {
				return HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 });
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
		expect(slack.grants).toStrictEqual([{ termsVersion: SLACK_PERSONAL_CONTEXT_TERMS_VERSION }]);
		screen.getByText(/^On since /u);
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

	it("asks for a reload, and offers no turning on, when the terms changed", async () => {
		const slack = serveSlack("termsChanged");
		renderRouteAt("/settings");
		const readsBefore = slack.reads;

		await userEvent.click(await personalContextSwitch());

		await screen.findByText("The terms changed");
		await waitFor(() => expect(slack.reads).toBeGreaterThan(readsBefore));
		expect(switchNow().getAttribute("aria-disabled")).toBe("true");
	});

	it("lists a paused workspace while the grant holds, turns the grant off, and the row is gone", async () => {
		const slack = serveSlack("accept", true, true);
		renderRouteAt("/settings");
		const control = await personalContextSwitch();
		screen.getByText("Slack is paused");
		expect(screen.queryByRole("switch", { name: "Use your channel messages" })).toBeNull();

		await userEvent.click(control);

		await waitFor(() =>
			expect(screen.queryByRole("group", { name: "Alpha Lab Slack preferences" })).toBeNull(),
		);
		expect(slack.revocations).toBe(1);
	});
});
