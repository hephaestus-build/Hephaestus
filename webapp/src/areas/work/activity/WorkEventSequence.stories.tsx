import { delay, http, HttpResponse } from "msw";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkspaceWorkHandoffs } from "./WorkEventSequence";

const meta = preview.meta({
	component: WorkspaceWorkHandoffs,
	args: {
		scope: { workspaceSlug: "orbit", period: { kind: "preset", preset: "90d" } },
		providerType: "GITHUB",
		personLink: (person) => <a href={`#${person.login}`} />,
		items: [
			{
				id: "work:214",
				lastOccurredAt: new Date("2026-10-19T13:00:00Z"),
				actions: [],
				work: {
					id: 214,
					number: 214,
					type: "PULL_REQUEST",
					title: "Retry the ingest client with backoff",
					state: "OPEN",
					isDraft: false,
				},
			},
		],
	},
});

const path = "*/workspaces/orbit/activity/work/214/events";

export const RecordedEvents = meta.story({
	parameters: {
		msw: {
			handlers: [
				http.get(path, () =>
					HttpResponse.json({
						events: [
							{
								id: "70000000-0000-4000-8000-000000000001",
								kind: "PULL_REQUEST_OPENED",
								occurredAt: "2026-10-19T08:00:00Z",
								person: { id: 1, login: "alex", name: "Alex Rivera" },
							},
							{
								id: "70000000-0000-4000-8000-000000000002",
								kind: "REVIEW_APPROVED",
								occurredAt: "2026-10-19T13:00:00Z",
								person: { id: 2, login: "mina", name: "Mina Sato" },
							},
						],
					}),
				),
			],
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(await canvas.findByTitle("Approved · Mina Sato")).toBeVisible();
		await expect(canvas.getByText("5 h")).toBeVisible();
		await userEvent.click(canvas.getByText("Events for #214"));
		const list = canvas.getByRole("list", { name: "Events for #214" });
		await expect(list).toHaveTextContent(/Alex Rivera.*Mina Sato/u);
	},
});

export const Empty = meta.story({
	parameters: { msw: { handlers: [http.get(path, () => HttpResponse.json({ events: [] }))] } },
});

export const Loading = meta.story({
	parameters: {
		msw: {
			handlers: [
				http.get(path, async () => {
					await delay("infinite");
					return HttpResponse.json({ events: [] });
				}),
			],
		},
	},
});

export const ReadFailed = meta.story({
	parameters: {
		msw: {
			handlers: [
				http.get(path, () => HttpResponse.json({ title: "Unavailable" }, { status: 500 })),
			],
		},
	},
});
