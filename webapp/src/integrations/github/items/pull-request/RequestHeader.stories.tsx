import { expect, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import { pull } from "@/integrations/github/foundations/fixtures";
import { Sample } from "@/integrations/github/foundations/Samples";
import { expectNoPageOverflow } from "@/stories/reflow";
import { GitHubPullHeader } from "./Work";
import w from "./Work.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Show who opened or merged a pull request and which branches changed. */
export const Default = meta.story({ render: () => <Sample ids={[311]} /> });
export const Draft = meta.story({ render: () => <Sample ids={[315]} /> });
export const Heading = meta.story({ render: () => <Sample ids={[10]} /> });
export const LongTitle = meta.story({ render: () => <Sample ids={[267]} /> });
export const RightToLeft = meta.story({ render: () => <Sample ids={[268]} /> });
export const NarrowHeader = meta.story({
	render: () => (
		<div className={s.base}>
			<div className={w.phone}>
				<GitHubPullHeader work={{ ...pull, checkCount: undefined }} tab="Files changed" />
			</div>
		</div>
	),
	play: async ({ canvas, userEvent }) => {
		const views = canvas.getByRole("group", { name: "Pull request views" });
		await waitFor(async () => expect(views).toHaveAttribute("data-overflow-x"));
		const items = within(views).getAllByRole("listitem");
		await expect(items).toHaveLength(4);
		await expect(new Set(items.map((item) => item.getBoundingClientRect().top)).size).toBe(1);
		await expect(within(views).getByText("Checks")).toHaveTextContent(/^Checks$/u);
		await expect(within(views).getByRole("listitem", { current: "page" })).toHaveTextContent(
			"Files changed",
		);
		await userEvent.tab();
		await expect(views.querySelector("[data-slot=scroll-area-viewport]")).toHaveFocus();
		await expectNoPageOverflow();
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[311]} register="compact" />,
	play: async ({ canvas, userEvent }) => {
		const views = canvas.getByRole("group", { name: "Pull request views" });
		const viewport = views.querySelector("[data-slot=scroll-area-viewport]");
		await waitFor(async () => expect(viewport).toHaveAttribute("tabindex", "0"));
		await userEvent.tab();
		await expect(viewport).toHaveFocus();
		await expectNoPageOverflow();
	},
});
