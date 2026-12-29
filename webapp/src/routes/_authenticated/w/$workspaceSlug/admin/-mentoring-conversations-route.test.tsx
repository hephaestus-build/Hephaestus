import { act, screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, expect, it } from "vitest";
import { rows } from "@/areas/reviews/admin/mentoring/mentoring-fixtures";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

const route = "/w/acme/admin/mentoring-conversations";
const runsPage = () =>
	HttpResponse.json({
		content: rows.filter((row) => row.status === "DEADLINE"),
		page: 0,
		size: 25,
		totalPages: 1,
		totalElements: 1,
	});

beforeAll(async () => loadRouteCode(route), ROUTE_RENDER_WAIT.timeout);

it("uses the requested run filters and drops names after a refused refresh, even if a retry fails", async () => {
	const requests: URL[] = [];
	let response: () => Response = runsPage;
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme", () => HttpResponse.json(workspaceListItem("acme"))),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("ADMIN"))),
		http.get("*/workspaces/acme/model-assignments", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/connections/catalog", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/llm/usage", () => HttpResponse.json({ byJobType: [], byDay: [] })),
		http.get("*/workspaces/acme/overview/mentoring/runs", ({ request }) => {
			requests.push(new URL(request.url));
			return response();
		}),
	);
	const { queryClient } = renderRouteAtWithRouter(
		`${route}?range=all&source=MESSAGE&status=DEADLINE`,
	);
	const table = await screen.findByRole("table", { name: "Mentoring runs" }, ROUTE_RENDER_WAIT);
	within(table).getByText("Alex Rivera");
	expect(requests[0]?.searchParams.get("allTime")).toBe("true");
	expect(requests[0]?.searchParams.get("status")).toBe("DEADLINE");
	expect(requests[0]?.searchParams.get("source")).toBe("MESSAGE");
	for (const error of [403, 503]) {
		response = () => HttpResponse.json({ status: error }, { status: error });
		await act(async () => {
			await queryClient.refetchQueries({
				predicate: (q) => JSON.stringify(q.queryKey).includes("listMentoringRuns"),
			});
		});
		await waitFor(() => expect(screen.queryByText("Alex Rivera")).toBeNull());
	}
	expect(requests).toHaveLength(3);
});
