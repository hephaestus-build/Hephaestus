import { act, screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, expect, it } from "vitest";
import { rows, usage } from "@/areas/reviews/admin/mentoring/mentoring-fixtures";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

const route = "/w/acme/admin/mentoring-conversations";
const usagePage = () => HttpResponse.json(usage);
const runsPage = () =>
	HttpResponse.json({
		content: rows.filter((row) => row.status === "DEADLINE"),
		page: 0,
		size: 25,
		totalPages: 1,
		totalElements: 1,
	});

beforeAll(async () => loadRouteCode(route), ROUTE_RENDER_WAIT.timeout);

it.each(["listMentoringRuns", "getMentoringUsage"] as const)(
	"uses the requested run filters and drops both tables after %s refuses a refresh, even if a retry fails",
	async (refused) => {
		const requests: URL[] = [];
		const usageRequests: URL[] = [];
		const replies: Record<typeof refused, () => Response> = {
			listMentoringRuns: runsPage,
			getMentoringUsage: usagePage,
		};
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
			http.get("*/workspaces/acme", () => HttpResponse.json(workspaceListItem("acme"))),
			http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("ADMIN"))),
			http.get("*/workspaces/acme/model-assignments", () => HttpResponse.json([])),
			http.get("*/workspaces/acme/connections/catalog", () => HttpResponse.json([])),
			http.get("*/workspaces/acme/llm/usage", () =>
				HttpResponse.json({ byJobType: [], byDay: [] }),
			),
			http.get("*/workspaces/acme/llm/usage/mentoring", ({ request }) => {
				usageRequests.push(new URL(request.url));
				return replies.getMentoringUsage();
			}),
			http.get("*/workspaces/acme/overview/mentoring/runs", ({ request }) => {
				requests.push(new URL(request.url));
				return replies.listMentoringRuns();
			}),
		);
		const { queryClient } = renderRouteAtWithRouter(
			`${route}?range=all&source=MESSAGE&status=DEADLINE`,
		);
		const table = await screen.findByRole("table", { name: "Mentoring runs" }, ROUTE_RENDER_WAIT);
		within(table).getByText("Alex Rivera");
		const usageTable = await screen.findByRole("table", { name: "Mentoring usage" });
		within(usageTable).getByText("Alex Rivera");
		expect(usageRequests[0]?.searchParams.toString()).toBe("allTime=true");
		expect(requests[0]?.searchParams.get("allTime")).toBe("true");
		expect(requests[0]?.searchParams.get("status")).toBe("DEADLINE");
		expect(requests[0]?.searchParams.get("source")).toBe("MESSAGE");
		for (const error of [403, 503]) {
			replies[refused] = () => HttpResponse.json({ status: error }, { status: error });
			await act(async () => {
				await queryClient.refetchQueries({
					predicate: (q) => JSON.stringify(q.queryKey).includes(refused),
				});
			});
			await waitFor(() => expect(screen.queryAllByText("Alex Rivera")).toHaveLength(0));
			expect(screen.queryByRole("table", { name: "Mentoring usage" })).toBeNull();
		}
		expect(requests.length + usageRequests.length).toBe(4);
		replies.listMentoringRuns = runsPage;
		replies.getMentoringUsage = usagePage;
		await act(async () => {
			await queryClient.refetchQueries({
				predicate: (q) => JSON.stringify(q.queryKey).includes(refused),
			});
		});
		await screen.findByRole("table", { name: "Mentoring usage" });
		screen.getByRole("table", { name: "Mentoring runs" });
	},
);
