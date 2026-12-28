import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkEvents } from "./WorkEventSequence";

const meta = preview.meta({
	component: WorkEvents,
	args: {
		providerType: "GITHUB",
		state: {
			status: "ready",
			rows: [
				{
					id: "70000000-0000-4000-8000-000000000001",
					kind: "PULL_REQUEST_OPENED",
					occurredAt: new Date("2026-10-19T08:00:00Z"),
					person: {
						id: 1,
						login: "alex",
						name: "Alex Rivera",
						avatarUrl: "",
						htmlUrl: "https://github.com/alex",
					},
				},
				{
					id: "70000000-0000-4000-8000-000000000002",
					kind: "REVIEW_APPROVED",
					occurredAt: new Date("2026-10-19T13:00:00Z"),
					person: {
						id: 2,
						login: "mina",
						name: "Mina Sato",
						avatarUrl: "",
						htmlUrl: "https://github.com/mina",
					},
				},
			],
			hasMore: false,
			isLoadingMore: false,
			onLoadMore: fn(),
		},
		reference: "#214",
		lastOccurredAt: new Date("2026-10-19T13:00:00Z"),
		personLink: (person) => <a href={`#${person.login}`}>{person.name}</a>,
	},
});

export const RecordedEvents = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByTitle("Approved · Mina Sato")).toBeVisible();
		await expect(canvas.getByText("19 Oct").parentElement).toHaveTextContent("19 Oct · 5 h");
		await userEvent.click(canvas.getByText("Events for #214"));
		const list = canvas.getByRole("list", { name: "Events for #214" });
		await expect(list).toHaveTextContent(/Alex Rivera.*Mina Sato/u);
	},
});

export const Empty = meta.story({
	args: {
		state: { status: "ready", rows: [], hasMore: false, isLoadingMore: false, onLoadMore: fn() },
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const ReadFailed = meta.story({
	args: { state: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() } },
});
