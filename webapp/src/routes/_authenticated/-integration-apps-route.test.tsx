import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";
import { currentUser } from "@/mocks/fixtures/auth";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { dismissConfirmAccess } from "@/test/confirm-access";
import { loadRouteCode, renderRouteAt, ROUTE_RENDER_WAIT } from "@/test/router-harness";
import { failed, ok, serve, signInAgain } from "@/test/serve";

const workspace = "/w/acme/admin/integrations";
const organization = "/admin/integration-apps";
const instance = "/admin/settings";
beforeAll(async () => loadRouteCode(workspace, organization, instance), ROUTE_RENDER_WAIT.timeout);

beforeEach(() => {
	serve("get", "*/workspaces", ok([]));
	serve("get", "*/admin/settings/reviews", ok({ enabled: true }));
	serve("get", "*/admin/settings/mentoring", ok({ enabled: true }));
	serve("get", "*/admin/settings/silent-mode", ok({ engaged: false, etag: '"1"' }));
});
function serveWorkspace() {
	const listed = workspaceListItem("acme");
	serve("get", "*/workspaces", ok([listed]));
	serve(
		"get",
		"*/workspaces/acme",
		ok({
			...listed,
			hasRoster: true,
			hasScmIdentity: true,
			ownActivitySources: [],
			practiceReviewEventEnabled: false,
			practiceReviewRequestEnabled: false,
			boardReviewsEnabled: false,
			updatedAt: listed.createdAt,
		}),
	);
	serve("get", "*/workspaces/acme/members/me", ok(ownMembership("ADMIN")));
	serve("get", "*/workspaces/acme/connections/catalog", ok([]));
	serve("get", "*/workspaces/acme/connections", ok([]));
}
const id = "c07c38f8-382e-4110-ac85-040b5f712ef4";
function serveScope(page: string) {
	if (page === workspace) {
		serveWorkspace();
	}
	if (page === organization) {
		serve("get", "*/user", ok({ ...currentUser, appRole: "USER", roles: ["organization_admin"] }));
	}
}
function signature(required: boolean) {
	return required ? { nativeAppId: "A001", signingSecret: "test-signature" } : {};
}
async function enterSigningSecret(user: ReturnType<typeof userEvent.setup>, required: boolean) {
	if (required) {
		await user.type(screen.getByLabelText("App ID"), "A001");
		await user.type(screen.getByLabelText("Signing secret"), "test-signature");
	}
}
const cases = [
	{
		page: instance,
		path: "*/admin/instance/integration-apps",
		title: "Slack",
		kind: "SLACK",
		serverUrl: "https://slack.com",
	},
	{
		page: organization,
		path: "*/admin/integration-apps",
		title: "Figma",
		kind: "FIGMA",
		serverUrl: "https://www.figma.com",
	},
	{
		page: workspace,
		path: "*/workspaces/acme/integration-apps",
		title: "Outline",
		kind: "OUTLINE",
		serverUrl: "https://docs.example.org",
	},
];
describe("Integration app settings", () => {
	it.each(cases)(
		"allows and withdraws the exact $title app in this organization",
		async ({ kind, serverUrl }) => {
			const user = userEvent.setup();
			serve(
				"get",
				"*/user",
				ok({ ...currentUser, appRole: "USER", roles: ["organization_admin"] }),
			);
			const app = { id, kind, serverUrl, enabled: true, allowed: false, clientId: "test-client" };
			const path = "*/admin/installation-apps";
			const list = serve("get", path, ok([app]));
			const allow = serve("put", `${path}/${id}`, signInAgain);
			const withdraw = serve(
				"delete",
				`${path}/${id}`,
				failed(409, { detail: "The app changed." }),
			);
			renderRouteAt(organization);
			await user.click(await screen.findByRole("button", { name: "Allow app" }, ROUTE_RENDER_WAIT));
			await dismissConfirmAccess();
			allow.answer = () => new Response(null, { status: 204 });
			list.answer = ok([{ ...app, allowed: true }]);
			await user.click(screen.getByRole("button", { name: "Allow app" }));
			await screen.findByText("Allowed");
			expect(allow.requests).toHaveLength(2);
			async function remove() {
				await user.click(screen.getByRole("button", { name: "Withdraw access" }));
				await user.click(
					within(await screen.findByRole("alertdialog")).getByRole("button", {
						name: "Withdraw access",
					}),
				);
			}
			await remove();
			await screen.findByText("The app changed.");
			withdraw.answer = () => new Response(null, { status: 204 });
			list.answer = ok([app]);
			await remove();
			await screen.findByRole("button", { name: "Allow app" });
			expect(withdraw.requests).toHaveLength(2);
		},
	);
	it.each(cases)(
		"registers and withdraws $title at the selected scope",
		async ({ page, path, title, kind, serverUrl }) => {
			const user = userEvent.setup();
			serveScope(page);
			const signingSecret = kind === "SLACK";
			const providers = [
				{ kind, serverUrls: [serverUrl], signingSecret, scopes: ["read"], optionalScopes: [] },
			];
			const app = {
				kind,
				serverUrl,
				id,
				version: 1,
				enabled: true,
				clientId: "example-client",
				clientSecretSetAt: "2026-07-07T10:00:00Z",
				connectionCount: 0,
				signInCount: 0,
				linkedAccountCount: 0,
				connections: [],
				scopes: ["read"],
			};
			const list = serve("get", path, ok({ providers, apps: [] }));
			const create = serve("post", path, signInAgain);
			const update = serve("patch", `${path}/${id}`, failed(409, { detail: "The app changed." }));
			const client = renderRouteAt(page);
			await user.click(
				await screen.findByRole("button", { name: `Register ${title} app` }, ROUTE_RENDER_WAIT),
			);
			await user.type(screen.getByLabelText("Client ID"), "example-client");
			await user.type(screen.getByLabelText("Client secret"), "test-credential");
			await enterSigningSecret(user, signingSecret);
			const submit = screen.getByRole("button", { name: "Register app" });
			await user.click(submit);
			await dismissConfirmAccess();
			expect(create.requests).toHaveLength(1);
			create.answer = ok(app);
			list.answer = ok({ providers, apps: [app] });
			await user.click(submit);
			await screen.findByText("Client ID example-client");
			expect(create.requests[1]?.body).toStrictEqual({
				kind,
				serverUrl,
				clientId: "example-client",
				clientSecret: "test-credential",
				optionalScopes: [],
				...signature(signingSecret),
			});
			expect(
				JSON.stringify(
					client
						.getMutationCache()
						.getAll()
						.map((m) => m.state.variables),
				),
			).not.toContain("test-credential");
			async function disable() {
				await user.click(screen.getByRole("button", { name: "Disable" }));
				await user.click(
					within(await screen.findByRole("alertdialog")).getByRole("button", {
						name: "Disable app",
					}),
				);
			}
			await disable();
			await screen.findByText("The app changed.");
			const disabled = { ...app, enabled: false, version: 2 };
			list.answer = ok({ providers, apps: [disabled] });
			update.answer = ok(disabled);
			await disable();
			await screen.findByRole("button", { name: "Enable" });
			expect(update.requests[1]?.body).toStrictEqual({ version: 1, enabled: false });
			list.answer = ok({ providers, apps: [{ ...app, version: 3 }] });
			update.answer = ok({ ...app, version: 3 });
			await user.click(screen.getByRole("button", { name: "Enable" }));
			await waitFor(() =>
				expect(update.requests[2]?.body).toStrictEqual({ version: 2, enabled: true }),
			);
			await screen.findByRole("button", { name: "Disable" });
		},
	);
});
