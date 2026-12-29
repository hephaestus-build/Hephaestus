import { screen, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import { beforeAll, expect, it } from "vitest";

import { server } from "@/mocks/server";
import {
	accountHandlers,
	instanceHandlers,
	workspaceHandlers,
} from "@/test/confirm-sweep-fixtures";
import { loadRouteCode, renderRouteAtWithRouter, ROUTE_RENDER_WAIT } from "@/test/router-harness";

interface PostedLink {
	url: string;
	pathname?: string;
	hash?: string;
	/** The heading of the page that the link opens. */
	heading: string;
	/** What the page keeps of the link's parameters. */
	search: Record<string, unknown>;
}

/**
 * Each address below stands in a comment, an email, a Slack message or the browser extension that
 * people have already. No release can change those, so the address keeps its page and its parameters:
 * docs/admin/compatibility-policy.mdx § Posted links.
 */
const POSTED_LINKS: readonly PostedLink[] = [
	{ url: "/", heading: "Practices", search: {} },
	{ url: "/w/acme", heading: "Practices", search: {} },
	{ url: "/w/acme/feedback/101", heading: "Your feedback on this work", search: {} },
	{ url: "/w/acme/conversation", heading: "Ask Hephaestus", search: {} },
	{
		url: "/w/acme/conversation?entry=e0000000-0000-4000-8000-000000000001",
		heading: "Ask Hephaestus",
		search: { entry: "e0000000-0000-4000-8000-000000000001" },
	},
	{ url: "/w/acme/admin/settings", heading: "Settings", search: {} },
	{ url: "/w/acme/admin/audit", heading: "Settings", search: {} },
	{ url: "/w/acme/admin/integrations/scm", heading: "Source control", search: {} },
	{ url: "/w/acme/admin/integrations/slack", heading: "Slack", search: {} },
	{ url: "/w/acme/admin/integrations/outline", heading: "Outline", search: {} },
	{
		url: "/w/acme/admin/practices/reviews/?itemId=101&detail=item%3A101",
		heading: "Reviews",
		search: { itemId: "101", detail: "item:101" },
	},
	{
		url: "/admin/models#model-12",
		pathname: "/admin/settings/models",
		hash: "model-12",
		heading: "Settings",
		search: {},
	},
	{
		url: "/admin#silent-mode",
		pathname: "/admin/settings",
		hash: "silent-mode",
		heading: "Settings",
		search: {},
	},
	{ url: "/admin/feedback", heading: "Product feedback", search: {} },
	{
		url: "/admin/audit?tab=settings",
		pathname: "/admin/settings/audit",
		heading: "Settings",
		search: { tab: "settings" },
	},
	{ url: "/product-feedback", heading: "Product feedback you sent", search: {} },
	{ url: "/settings", heading: "Your settings", search: {} },
	{
		url: "/unsubscribe?token=t0",
		heading: "Unsubscribe from these emails?",
		search: { token: "t0" },
	},
];

beforeAll(
	async () => loadRouteCode(...POSTED_LINKS.map(({ url }) => url)),
	ROUTE_RENDER_WAIT.timeout,
);

it.each(POSTED_LINKS)(
	"$url still opens its page",
	async ({ url, heading, search, ...destination }) => {
		server.use(
			// The drawer over the reviews opens before its data, which the fixtures do not hold.
			http.get("*/workspaces/acme/practices/items/:itemId/:part", () =>
				HttpResponse.json({ status: 404 }, { status: 404 }),
			),
			...accountHandlers,
			...instanceHandlers,
			...workspaceHandlers(),
		);
		const { router } = renderRouteAtWithRouter(url);
		await screen.findByRole("heading", { level: 1, name: heading }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(router.state.status).toBe("idle"), ROUTE_RENDER_WAIT);
		expect(router.state.location).toMatchObject({ ...destination, search });
	},
);

it("opens the setting that the footer of a comment names", async () => {
	server.use(...accountHandlers, ...workspaceHandlers());
	renderRouteAtWithRouter("/settings#practice-feedback");
	const section = await screen.findByRole(
		"region",
		{ name: "Practice feedback" },
		ROUTE_RENDER_WAIT,
	);
	expect(section.id).toBe("practice-feedback");
});
