import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { apiPull, mirror, openPull } from "@/integrations/items/token-fixtures";
import { withStandardPage } from "@/stories/decorators";
import { merge } from "@/stories/integrations/examples";
import { minutesBefore } from "@/stories/story-clock";

import { itemOfLatest } from "./work-rows";
import { WorkAttention } from "./WorkAttention";

const [review, failed, changed, approved] = [openPull, apiPull, merge, mirror].map(
	(reference, index) =>
		itemOfLatest({
			id: reference.id,
			type: "",
			reference,
			at: minutesBefore(5 + index * 30),
		}),
);
if (!review || !failed || !changed || !approved) {
	throw new Error("Missing work");
}
const items = [
	{ ...review, reason: "requests" as const, reviewRequestedAt: minutesBefore(90) },
	{ ...failed, reason: "failed" as const },
	{ ...changed, reason: "changes" as const },
	{ ...approved, reason: "approved" as const },
];
const onRetry = fn();

const meta = preview.meta({
	component: WorkAttention,
	decorators: [withStandardPage],
	args: {
		state: { status: "ready", attention: { items, more: [] } },
		itemLink: (id) => <a href={`#work-${id}`} />,
		partLink: (part) => <a href={`#${part}`} />,
	},
});

/** The rows are those of each tool, and each says why it waits. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const list = within(canvas.getByRole("region", { name: "Needs your attention" }));
		await expect(list.getAllByRole("listitem")).toHaveLength(4);
		// The view of each tool loads with the first row that needs it.
		await expect(
			await list.findByText("Review requested", undefined, { timeout: 3000 }),
		).toBeVisible();
		// The list is in the order of what waits, not of time.
		await expect(list.queryByText("Last change")).toBeNull();
		await expect(list.queryByRole("link", { name: /^Show all/u })).toBeNull();
	},
});

/** Work that asks a team of the reader names that team. */
export const RequestedFromYourTeam = meta.story({
	args: {
		state: {
			status: "ready",
			attention: {
				items: [
					{ ...review, reason: "requests", requestedTeams: ["Platform", "Design"] },
					{ ...failed, reason: "failed" },
				],
				more: ["teamReviews"],
			},
		},
	},
	play: async ({ canvas }) => {
		const list = within(canvas.getByRole("region", { name: "Needs your attention" }));
		await expect(list.getAllByText(/^Requested from/u)).toHaveLength(1);
		await expect(list.getByText("Requested from Platform and Design")).toBeVisible();
		await expect(
			canvas.getByRole("link", { name: "Show all review requests to your teams" }),
		).toHaveAttribute("href", "#teamReviews");
	},
});

/** The list holds the first work of each part. A part with more has a link to all of it. */
export const More = meta.story({
	args: {
		state: { status: "ready", attention: { items, more: ["reviews", "returned", "approved"] } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Show all review requests" })).toHaveAttribute(
			"href",
			"#reviews",
		);
		await expect(
			canvas.getByRole("link", { name: "Show all work with requested changes or failed checks" }),
		).toHaveAttribute("href", "#returned");
		await expect(canvas.getByRole("link", { name: "Show all approved work" })).toHaveAttribute(
			"href",
			"#approved",
		);
	},
});

export const Nothing = meta.story({
	args: { state: { status: "ready", attention: { items: [], more: [] } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Nothing needs your attention")).toBeVisible();
		await expect(canvas.queryByRole("region", { name: "Needs your attention" })).toBeNull();
	},
});

/** While a tool runs its first import, nothing here claims that no work waits. */
export const NothingWhileImporting = meta.story({
	args: { state: { status: "ready", attention: { items: [], more: [] } }, importing: true },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Nothing needs your attention")).toBeNull();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const ErrorState = meta.story({
	name: "Error",
	args: { state: { status: "error", error: new Error("Unavailable"), onRetry, pending: false } },
	play: async ({ canvas, userEvent }) => {
		// A failed read is no claim that nothing waits.
		await expect(canvas.queryByText("Nothing needs your attention")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});
