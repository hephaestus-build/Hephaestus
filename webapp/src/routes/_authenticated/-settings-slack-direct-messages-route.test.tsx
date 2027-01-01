import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it } from "vitest";
import { exampleWireReference } from "@/stories/integrations/test-data";

import type {
	IdentityProviderView,
	IdentityView,
	WorkspaceSlackPreferences,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { identityProviders, linkedIdentities } from "@/mocks/fixtures/auth";
import { server } from "@/mocks/server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/settings/privacy"), ROUTE_RENDER_WAIT.timeout);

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

const ALPHA: Wire<WorkspaceSlackPreferences> = {
	workspaceSlug: "alpha-lab",
	workspaceName: "Alpha Lab",
	slackTeamId: "T0ALPHA",
	slackTeamName: "Alpha Slack",
	channelMessagesAllowed: true,
	activeMonitoredChannelCount: 2,
	removed: false,
	slackAccountConnected: true,
	bindingRevision: "revision-1",
	directMessagesAllowed: true,
};

/** One Slack workspace, its grant as the server stores it, and every revocation it got. */
function serveSlack({ granted = true }: { granted?: boolean } = {}) {
	const slack = {
		workspace: structuredClone(ALPHA),
		revocations: 0,
		reads: 0,
		failRead: false,
		failRevocation: false,
	};
	if (!granted) {
		slack.workspace.directMessagesAllowed = false;
	}
	server.use(
		// The settings page lists the reader's workspaces; this reader has none beyond Slack's.
		http.get("*/workspaces", () => HttpResponse.json([])),
		http.get("*/identity-providers", () =>
			HttpResponse.json([...identityProviders, slackProvider]),
		),
		http.get("*/user/identities", () => HttpResponse.json([...linkedIdentities, slackIdentity])),
		http.get("*/user/slack/preferences", () => {
			slack.reads += 1;
			return slack.failRead
				? new HttpResponse(null, { status: 503 })
				: HttpResponse.json({ workspaces: [slack.workspace] });
		}),
		http.put("*/workspaces/alpha-lab/slack/me/direct-messages", async ({ request }) => {
			await expect(request.json()).resolves.toStrictEqual({
				bindingRevision: ALPHA.bindingRevision,
			});
			slack.workspace.directMessagesAllowed = true;
			return HttpResponse.json(slack.workspace);
		}),
		http.delete("*/workspaces/alpha-lab/slack/me/direct-messages", () => {
			slack.revocations += 1;
			if (slack.failRevocation) {
				return new HttpResponse(null, { status: 503 });
			}
			slack.workspace.directMessagesAllowed = false;
			return new HttpResponse(null, { status: 204 });
		}),
	);
	return slack;
}

const SWITCH = { name: "Hephaestus can message me first in Alpha Slack" };

/** The page once it shows the workspace. */
async function openSettings() {
	renderRouteAt("/settings/privacy");
	await screen.findByRole("group", { name: "Alpha Lab Slack preferences" }, ROUTE_RENDER_WAIT);
}

describe("permission to message first in Slack DMs on the settings page", () => {
	it("starts off and saves permission for the displayed connection", async () => {
		serveSlack({ granted: false });
		await openSettings();

		expect(screen.getByRole("switch", SWITCH).getAttribute("aria-checked")).toBe("false");
		await userEvent.click(screen.getByRole("switch", SWITCH));
		await waitFor(() =>
			expect(screen.getByRole("switch", SWITCH).getAttribute("aria-checked")).toBe("true"),
		);
	});

	it("turns it off with one action, says so, and reads the preferences again", async () => {
		const slack = serveSlack();
		await openSettings();
		const readsBefore = slack.reads;

		await userEvent.click(screen.getByRole("switch", SWITCH));

		await waitFor(() =>
			expect(screen.getByRole("switch", SWITCH).getAttribute("aria-checked")).toBe("false"),
		);
		await waitFor(() => expect(slack.reads).toBeGreaterThan(readsBefore));
		expect(slack.revocations).toBe(1);
		expect(screen.queryByRole("alertdialog")).toBeNull();
	});

	it("keeps a grant revocable when the server does not supply a revision", async () => {
		const slack = serveSlack();
		slack.workspace.bindingRevision = undefined;
		await openSettings();

		await userEvent.click(screen.getByRole("switch", SWITCH));

		await waitFor(() =>
			expect(screen.getByRole("switch", SWITCH).getAttribute("aria-checked")).toBe("false"),
		);
		expect(slack.revocations).toBe(1);
	});

	it("does not show a withdrawn grant again when the read after it fails", async () => {
		const slack = serveSlack();
		await openSettings();
		slack.failRead = true;

		await userEvent.click(screen.getByRole("switch", SWITCH));

		await screen.findByText("We could not refresh your Slack preferences", {}, ROUTE_RENDER_WAIT);
		expect(screen.getByRole("switch", SWITCH).getAttribute("aria-checked")).toBe("false");
	});

	it("keeps the switch on and says so when the withdrawal fails, and a second try works", async () => {
		const slack = serveSlack();
		slack.failRevocation = true;
		await openSettings();

		await userEvent.click(screen.getByRole("switch", SWITCH));
		await screen.findByText("Your change was not saved");
		expect(screen.getByRole("switch", SWITCH).getAttribute("aria-checked")).toBe("true");

		slack.failRevocation = false;
		await userEvent.click(screen.getByRole("switch", SWITCH));
		await waitFor(() =>
			expect(screen.getByRole("switch", SWITCH).getAttribute("aria-checked")).toBe("false"),
		);
	});
});
