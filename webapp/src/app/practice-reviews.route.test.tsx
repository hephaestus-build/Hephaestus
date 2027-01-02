import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it } from "vitest";

import type { ChangeWorkflowSetting, CheckAgainstPractice, WorkflowSetting } from "@/api/types.gen";
import { server } from "@/mocks/server";
import {
	byRole,
	MANAGE,
	PUBLISHED,
	serveManage,
} from "@/modules/learning/entry/learning-server-fixture";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

const WORKFLOWS = "*/workspaces/acme/workflows";

beforeAll(async () => loadRouteCode(`${MANAGE}/resources/${PUBLISHED}`), ROUTE_RENDER_WAIT.timeout);

const workflow = (key: string, rest: Partial<WorkflowSetting> = {}): WorkflowSetting => ({
	key,
	name: key,
	itemKind: "issue",
	on: true,
	events: [],
	practices: [{ key, name: key, archived: false }],
	editedByHand: false,
	...rest,
});

/** The workflows as the server holds them, next to one that asks about another practice. */
function serveWorkflows() {
	const held = { workflows: [workflow("another-practice")], writes: [] as unknown[] };
	serveManage();
	server.use(
		http.get(WORKFLOWS, () => HttpResponse.json(held.workflows)),
		http.put<{ practice: string }, CheckAgainstPractice>(
			`${WORKFLOWS}/from-practices/:practice`,
			async ({ params: { practice }, request }) => {
				const { itemKind } = await request.json();
				held.writes.push([practice, itemKind]);
				const made = workflow(practice, { itemKind, madeFrom: practice });
				held.workflows.push(made);
				return HttpResponse.json(made);
			},
		),
		http.patch<{ key: string }, ChangeWorkflowSetting>(
			`${WORKFLOWS}/:key`,
			async ({ params: { key }, request }) => {
				const { on } = await request.json();
				held.writes.push([key, on]);
				if (held.writes.length > 2) {
					return HttpResponse.json(
						{ status: 404, title: "Not Found", detail: "This workflow is gone." },
						{ status: 404 },
					);
				}
				held.workflows = held.workflows.map((one) =>
					one.key === key ? { ...one, on: on === true } : one,
				);
				return HttpResponse.json(held.workflows.find((one) => one.key === key));
			},
		),
	);
	return held;
}

/** The switch of the practice, once it stands as `checked` says. */
const check = async (checked: boolean) =>
	byRole("switch", { name: "Check work against this practice", checked });

describe("an admin lets Hephaestus check work against a practice", () => {
	it("turns it on for one kind of work and off again, and says when the server refuses", async () => {
		const held = serveWorkflows();
		const user = userEvent.setup();
		renderRouteAtWithRouter(`${MANAGE}/resources/${PUBLISHED}`);

		await user.click(await byRole("combobox", { name: "Check work against this practice" }));
		await user.click(await screen.findByRole("option", { name: "Issues" }));
		await user.click(screen.getByRole("button", { name: "Turn on" }));

		await user.click(await check(true));
		await check(false);
		expect(held.writes).toStrictEqual([
			[PUBLISHED, "issue"],
			[PUBLISHED, false],
		]);

		await user.click(await check(false));
		await screen.findByText("This workflow is gone.");
		await check(false);
	});
});
