import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { formatCalendarDate } from "@/lib/dates";
import { expectNoPageOverflow } from "@/stories/reflow";
import { hoursBefore } from "@/stories/story-clock";
import { noUsage, usage } from "./mentoring-fixtures";
import { MentoringUsageTable } from "./MentoringUsageTable";

const meta = preview.meta({
	component: MentoringUsageTable,
	parameters: { layout: "padded" },
	args: { state: usage },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const table = canvas.getByRole("table", { name: "Mentoring usage" });
		await expect(table).toHaveTextContent("Unavailable");
		const review = usage.rows.find((row) => row.afterReview);
		if (!review) {
			throw new Error("Missing review usage");
		}
		await expect(canvas.getByText(formatCalendarDate(review.lastRun))).toHaveAttribute(
			"datetime",
			review.lastRun.toISOString().slice(0, 10),
		);
		await expect(table).toHaveTextContent("$0.03 measured");
		await expect(canvas.getByRole("rowheader", { name: "Total" })).toBeVisible();
		await expectNoPageOverflow();
	},
});
export const Empty = meta.story({ args: { state: noUsage } });
export const Loading = meta.story({ args: { state: { status: "loading" } } });
const retry = fn();
export const ErrorState = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry: retry } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry (mentoring usage)" }));
		await expect(retry).toHaveBeenCalledOnce();
	},
});
export const PartialHistory = meta.story({
	args: {
		state: {
			...usage,
			partialHistory: true,
			rows: [
				{
					person: "Avery Lee",
					afterReview: false,
					runs: 1,
					tokens: 1290,
					confirmedUsd: 0,
					unmeasured: 0,
					lastRun: hoursBefore(1),
				},
				{
					afterReview: false,
					runs: 1,
					tokens: 0,
					confirmedUsd: 0,
					unmeasured: 1,
					lastRun: hoursBefore(2),
				},
			],
			total: { runs: 2, tokens: 1290, confirmedUsd: 0, unmeasured: 1 },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Unknown account")).toBeVisible();
		await expect(canvas.getByText("$0.00")).toBeVisible();
		await expect(canvas.getByText(/Totals exclude earlier activity/u)).toBeVisible();
	},
});
export const ManyPeople = meta.story({
	args: {
		state: {
			...usage,
			rows: Array.from({ length: 300 }, (_, i) => ({
				person: `Alex Rivera ${String(i + 1).padStart(3, "0")}`,
				runs: 1,
				afterReview: false,
				tokens: 1260,
				confirmedUsd: 0.02,
				unmeasured: 0,
				lastRun: hoursBefore(i + 1),
			})),
			total: { runs: 300, tokens: 378_000, confirmedUsd: 6, unmeasured: 0 },
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.queryByText("Alex Rivera 011")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Show more people" }));
		await expect(canvas.getByText("Alex Rivera 011")).toBeVisible();
		await expect(canvas.getByText("$6.00")).toBeVisible();
	},
});
export const Narrow = meta.story({ ...Default.input, globals: { viewport: { value: "reflow" } } });
