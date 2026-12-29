import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import * as x from "@/integrations/slack/foundations/Lifecycle/examples";
import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import * as q from "@/integrations/slack/foundations/Lifecycle/showcase";
import { DesktopSplit } from "./DesktopSplit";
import { SplitView } from "./SplitView";
import d from "@/integrations/slack/foundations/Lifecycle/guide.module.css";

const meta = preview.meta({
	component: DesktopSplit,
	subcomponents: { SplitView },
	args: q.desktop,
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("SplitView") },
});
export const Default = meta.story({
	play: async ({ canvas }) => {
		const history = canvas.getByRole("region", { name: "Channel history" });
		const replies = canvas.getByRole("region", { name: "Thread replies" });
		const channel = within(history);
		const thread = within(replies);
		const frame = history.parentElement;
		if (!frame) {
			throw new Error("Missing Slack desktop layout");
		}
		const rem = Number.parseFloat(getComputedStyle(frame.ownerDocument.documentElement).fontSize);
		const wide = frame.clientWidth >= 36 * rem;
		const first = history.getBoundingClientRect();
		const second = replies.getBoundingClientRect();
		await expect(first.top === second.top).toBe(wide);
		await expect(second.width).toBeCloseTo(
			wide ? Math.min(frame.clientWidth / 2, 25.625 * rem) : first.width,
			0,
		);
		await expect(channel.getByText("Selected thread").parentElement).toHaveTextContent(x.corrected);
		await expect(channel.getByText("Pinned by Iza Mora")).toBeVisible();
		await expect(thread.getByText("Jun 9th at 9:00 AM")).toBeVisible();
		await expect(thread.getByText("Also sent to")).toHaveTextContent("#maps");
	},
});
export const History = meta.story({
	args: { entries: x.timeline.map((entry) => (entry.id === "opening" ? q.selectedReport : entry)) },
});
export const Compact = meta.story({ args: { register: "compact" } });
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<div className={d.narrow}>
			<div className={d.preview}>
				<DesktopSplit {...args} />
			</div>
		</div>
	),
	play: async ({ canvas }) => {
		const history = canvas.getByRole("region", { name: "Channel history" }).getBoundingClientRect();
		const replies = canvas.getByRole("region", { name: "Thread replies" }).getBoundingClientRect();
		await expect(replies.top).toBeGreaterThanOrEqual(history.bottom);
		await expect(replies.width).toBeCloseTo(history.width, 0);
	},
});

export const SharedHeader = meta.story({
	render: ({ register }) => <SplitView conversation={q.conversation} register={register} />,

	play: async ({ canvas }) => {
		await expect(canvas.getByText("Jun 9th at 9:00 AM")).toBeVisible();
		await expect(canvas.getByText("Jun 9th at 9:02 AM")).toBeVisible();
		await expect(canvas.getByText("Also sent to")).toHaveTextContent("#maps");
	},
});
export const SharedHeaderCompact = meta.story({
	...SharedHeader.input,
	args: { register: "compact" },
});
export const SharedHeaderReflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: ({ register }) => (
		<div className={d.narrow}>
			<div className={d.preview}>
				<SplitView conversation={q.conversation} register={register} />
			</div>
		</div>
	),
	play: async ({ canvas }) => {
		const channel = canvas
			.getByRole("region", { name: "Channel messages" })
			.getBoundingClientRect();
		const thread = canvas.getByText("Thread").getBoundingClientRect();
		await expect(channel.width).toBeGreaterThanOrEqual(200);
		await expect(channel.width).toBeLessThanOrEqual(210);
		await expect(thread.top).toBeGreaterThanOrEqual(channel.bottom);
	},
});
