import { fireEvent, screen } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, expect, it, onTestFinished, vi } from "vitest";
import { server } from "@/mocks/server";
import {
	JOIN_TOKEN_LIFETIME_MS,
	storeJoinToken,
} from "@/modules/organizations/workspaces/join/join-token";
import { loadRouteCode, renderRouteAtWithRouter, ROUTE_RENDER_WAIT } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/join/acme/confirm"), ROUTE_RENDER_WAIT.timeout);

it("previews a workspace before joining and keeps its invitation out of request URLs", async () => {
	const token = "x".repeat(43);
	const requests: string[] = [];
	const record = ({ request }: { request: Request }) => {
		requests.push(request.url);
	};
	server.events.on("request:start", record);
	onTestFinished(() => {
		server.events.removeListener("request:start", record);
		sessionStorage.clear();
	});
	const previews: unknown[] = [];
	const joins: unknown[] = [];
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([])),
		http.post("*/workspace-joins/acme/preview", async ({ request }) => {
			previews.push(await request.json());
			return HttpResponse.json({ displayName: "Design studio", workspaceSlug: "acme" });
		}),
		http.post("*/workspace-joins/acme", async ({ request }) => {
			joins.push(await request.json());
			return HttpResponse.json({ status: 404 }, { status: 404 });
		}),
	);
	const { router } = renderRouteAtWithRouter(`/join/acme#${token}`);
	await screen.findByText("Design studio", {}, ROUTE_RENDER_WAIT);
	expect(router.state.location.href).not.toContain(token);
	expect(previews).toStrictEqual([{ token }]);
	expect(joins).toStrictEqual([]);
	fireEvent.click(screen.getByRole("button", { name: "Join workspace" }));
	await screen.findByText(/This invitation is unavailable/u);
	expect(joins).toStrictEqual([{ token }]);
	expect(JSON.stringify(sessionStorage)).not.toContain(token);
	expect(requests.join(" ")).not.toContain(token);
	expect(screen.queryByRole("button", { name: "Join workspace" })).toBeNull();
});

it("removes an idle invitation without clearing a newer link early", () => {
	vi.useFakeTimers();
	onTestFinished(() => {
		vi.useRealTimers();
		sessionStorage.clear();
	});
	storeJoinToken("acme", "a".repeat(43));
	vi.advanceTimersByTime(1000);
	const fresh = "b".repeat(43);
	storeJoinToken("acme", fresh);
	vi.advanceTimersByTime(JOIN_TOKEN_LIFETIME_MS - 1000);
	expect(JSON.stringify(sessionStorage)).toContain(fresh);
	vi.advanceTimersByTime(1000);
	expect(JSON.stringify(sessionStorage)).not.toContain(fresh);
});
