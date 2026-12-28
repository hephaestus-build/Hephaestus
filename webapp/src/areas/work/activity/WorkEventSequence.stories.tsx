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
					id: "70000000-0000-4000-8000-000000000003",
					kind: "CODE_COMMENTED",
					occurredAt: new Date(2026, 9, 19, 7, 59),
					person: {
						id: 1,
						login: "alex",
						name: "Alex Rivera",
						avatarUrl: "",
						htmlUrl: "https://github.com/alex",
					},
				},
				{
					id: "70000000-0000-4000-8000-000000000001",
					kind: "PULL_REQUEST_OPENED",
					occurredAt: new Date(2026, 9, 19, 8),
					person: {
						id: 1,
						login: "alex",
						name: "Alex Rivera",
						avatarUrl: "",
						htmlUrl: "https://github.com/alex",
					},
				},
				{
					id: "70000000-0000-4000-8000-000000000004",
					kind: "CODE_COMMENTED",
					occurredAt: new Date(2026, 9, 19, 8, 2),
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
					occurredAt: new Date(2026, 9, 20, 13),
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

		personLink: (person) => <a href={`#${person.login}`}>{person.name}</a>,
	},
});

export const RecordedEvents = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Approved")).toBeVisible();
		await expect(canvas.getByText("2 comments on code")).toBeVisible();
		await expect(canvas.getByText("19 October 2026")).toBeVisible();
		await expect(canvas.getByText("20 October 2026")).toBeVisible();
		const list = canvas.getByRole("list", { name: "Events for #214" });
		await expect(list).toHaveTextContent("7:59 am to 8:02 am");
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
