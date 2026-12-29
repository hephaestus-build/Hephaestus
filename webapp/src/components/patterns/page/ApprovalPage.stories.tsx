import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import { ApprovalPage } from "./ApprovalPage";

const meta = preview.meta({
	component: ApprovalPage,
	parameters: { layout: "fullscreen" },
	args: {
		title: "Practice Lab",
		loading: false,
		children: (
			<Stateful initial={false}>
				{(connected, setConnected) =>
					connected ? (
						<p role="status">The editor is connected.</p>
					) : (
						<>
							<p>Connect this editor to the Practice Lab workspace?</p>
							<Button onClick={() => setConnected(true)}>Connect</Button>
						</>
					)
				}
			</Stateful>
		),
	},
});

export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Connect" }));
		await expect(canvas.getByRole("status")).toHaveTextContent("The editor is connected.");
	},
});

export const Loading = meta.story({
	args: { loading: true, children: <Skeleton className="h-64 w-full" /> },
	play: async ({ canvas, args }) => {
		await expect(canvas.getByRole("region", { name: args.title })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

export const Narrow = meta.story({
	args: { title: "Software Engineering Lab" },
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	play: async ({ canvas, args }) => {
		const heading = canvas.getByRole("heading", { level: 1, name: args.title });
		const region = canvas.getByRole("region", { name: args.title });
		await expect(heading.getBoundingClientRect().left).toBe(region.getBoundingClientRect().left);
		await expectNoPageOverflow();
	},
});
