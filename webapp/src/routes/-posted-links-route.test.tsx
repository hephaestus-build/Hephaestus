import { screen, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import { beforeAll, expect, it } from "vitest";
import { refText } from "@/integrations/items/ladder";

import { server } from "@/mocks/server";
import {
	WORK_ITEM_DETAIL,
	accountHandlers,
	instanceHandlers,
	workspaceHandlers,
} from "@/test/confirm-sweep-fixtures";
import { loadRouteCode, renderRouteAtWithRouter, ROUTE_RENDER_WAIT } from "@/test/router-harness";

interface PostedLink {
	url: string;
	/** The heading of the page that the link opens. */
	heading: string;
	/** Its level, where the link opens a dialog. */
	level?: number;
	/** What the page keeps of the link's parameters. */
	search: Record<string, unknown>;
	destination?: { href: string };
}

/**
 * Each address below stands in a comment, an email, a Slack message or the browser extension that
 * people have already. No release can change those, so the address keeps its page and its parameters:
 * docs/admin/compatibility-policy.mdx § Posted links.
 */
const POSTED_LINKS: readonly PostedLink[] = [
	{ url: "/", heading: "Practices", search: {} },
	{ url: "/w/acme", heading: "Practices", search: {} },
	{
		url: "/w/acme/feedback/101",
		heading: refText(WORK_ITEM_DETAIL.item.reference, "named"),
		search: {},
	},
	{ url: "/w/acme/conversation", heading: "Ask Hephaestus", search: {} },
	{
		url: "/w/acme/conversation?entry=e0000000-0000-4000-8000-000000000001",
		heading: "Ask Hephaestus",
		search: { entry: "e0000000-0000-4000-8000-000000000001" },
	},
	{ url: "/w/acme/admin/settings", heading: "Settings", search: {} },
	{ url: "/w/acme/admin/audit", heading: "Settings", search: {} },
	{
		url: "/w/acme/admin/integrations/scm",
		heading: "Integrations",
		search: { detail: "connection:1" },
		destination: { href: "/w/acme/admin/integrations?detail=connection:1" },
	},
	{
		url: "/w/acme/admin/integrations?detail=connection%3A1",
		heading: "Integrations",
		search: { detail: "connection:1" },
	},
	{
		url: "/w/acme/admin/integrations/slack",
		heading: "Integrations",
		search: { detail: "connection:2" },
		destination: { href: "/w/acme/admin/integrations?detail=connection:2" },
	},
	{
		url: "/w/acme/admin/integrations?detail=connection%3A2",
		heading: "Integrations",
		search: { detail: "connection:2" },
	},
	{
		url: "/w/acme/admin/integrations/outline",
		heading: "Integrations",
		search: { detail: "connection:3" },
		destination: { href: "/w/acme/admin/integrations?detail=connection:3" },
	},
	{
		url: "/w/acme/admin/integrations?detail=connection%3A3",
		heading: "Integrations",
		search: { detail: "connection:3" },
	},
	{
		url: "/w/acme/admin/practices/reviews/?itemId=101&detail=item%3A101",
		heading: "Work",
		search: {},
		destination: { href: "/w/acme/work/items/101#reviews" },
	},
	{ url: "/admin/feedback", heading: "Product feedback", search: {} },
	{ url: "/admin/audit", heading: "Settings", search: {} },
	{ url: "/product-feedback", heading: "Feedback you sent", search: {} },
	{ url: "/settings", heading: "Settings", level: 2, search: {} },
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
	async ({ url, heading, level = 1, search, destination }) => {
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
		await screen.findByRole("heading", { level, name: heading }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(router.state.status).toBe("idle"), ROUTE_RENDER_WAIT);
		expect(router.state.location).toMatchObject({ search, ...destination });
	},
);

it("opens the setting that the footer of a comment names", async () => {
	server.use(...accountHandlers, ...workspaceHandlers());
	const { router } = renderRouteAtWithRouter("/settings#practice-feedback");
	await screen.findByRole("switch", { name: "Comments on your work" }, ROUTE_RENDER_WAIT);
	expect(router.state.location.href).toBe("/settings/ai#practice-feedback");
});
