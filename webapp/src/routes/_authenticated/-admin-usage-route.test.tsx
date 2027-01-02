import { fireEvent, screen, within } from "@testing-library/react";
import { HttpResponse, http, type PathParams } from "msw";
import { beforeAll, describe, expect, it } from "vitest";

import { adminUsageReport } from "@/areas/ai/usage/admin/fixtures";
import { currentMonthUtc } from "@/areas/ai/usage/admin/usage-utils";
import { server } from "@/mocks/server";
import { ROUTE_RENDER_WAIT, renderRouteAt, loadRouteCode } from "@/test/router-harness";

// Mounting the real route pulls in the whole admin layout and its lazy modules.
beforeAll(async () => loadRouteCode("/admin/usage"), ROUTE_RENDER_WAIT.timeout);

const MONTH = currentMonthUtc();

describe("instance AI usage route", () => {
	it("pauses shared models, removes the limit and clears the choice", async () => {
		const report = adminUsageReport(MONTH);
		let amount: number | undefined = 25;
		let choice = "ADMIN";
		const writes: unknown[] = [];
		server.use(
			http.get("*/admin/llm/usage", () =>
				HttpResponse.json({
					...report,
					installation: {
						...report.installation,
						monthlyBudgetUsd: amount,
						choice,
					},
					organizations: [
						{
							organizationId: 7,
							confirmedCostUsd: 12,
							unmeasured: { calls: 0, upperBoundUsd: 0 },
							unknown: false,
						},
					],
				}),
			),
			http.put<PathParams, { monthlyBudgetUsd?: number; unlimited?: boolean }>(
				"*/admin/llm/installation-budget",
				async ({ request }) => {
					const body = await request.json();
					writes.push(body);
					amount = body.monthlyBudgetUsd;
					return new HttpResponse(null, { status: 204 });
				},
			),
			http.delete("*/admin/llm/installation-budget", () => {
				choice = "NOT_CHOSEN";
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAt("/admin/usage");
		fireEvent.click(await screen.findByText("Costs by organization", undefined, ROUTE_RENDER_WAIT));
		screen.getByText("Organization 7");
		fireEvent.click(screen.getByRole("button", { name: "Change installation budget" }));
		const dialog = await screen.findByRole("dialog");
		fireEvent.change(within(dialog).getByLabelText(/Monthly budget/iu), { target: { value: "0" } });
		fireEvent.click(within(dialog).getByRole("button", { name: "Save budget" }));
		await screen.findByText("Shared models paused");
		fireEvent.click(screen.getByRole("button", { name: "Change installation budget" }));
		fireEvent.click(
			within(await screen.findByRole("dialog")).getByRole("button", { name: "No limit" }),
		);
		fireEvent.click(await screen.findByRole("button", { name: "Clear choice" }));
		await screen.findByRole("button", { name: "Set installation budget" });
		expect(writes).toStrictEqual([{ monthlyBudgetUsd: 0 }, { unlimited: true }]);
	});
});
