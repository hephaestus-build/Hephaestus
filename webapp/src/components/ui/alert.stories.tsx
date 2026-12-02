import type { Meta, StoryObj } from "@storybook/react-vite";
import { CircleAlertIcon } from "lucide-react";
import { useState } from "react";
import { expect, within } from "storybook/test";

import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";

const meta = {
	component: Alert,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		children: (
			<>
				<CircleAlertIcon aria-hidden />
				<AlertTitle>Reviews are paused</AlertTitle>
				<AlertDescription>The workspace has used its monthly budget.</AlertDescription>
			</>
		),
	},
} satisfies Meta<typeof Alert>;

export default meta;
type Story = StoryObj<typeof meta>;

/** Part of the page: no role, so a screen reader reads it in order and is not interrupted. */
export const Default: Story = {
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("alert")).toBeNull();
		await expect(canvas.queryByRole("status")).toBeNull();
	},
};

export const Warning: Story = {
	args: { variant: "warning" },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("alert")).toBeNull();
	},
};

export const Success: Story = {
	args: { variant: "success" },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("alert")).toBeNull();
	},
};

/** A destructive alert interrupts. */
export const Destructive: Story = {
	args: { variant: "destructive" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("Reviews are paused");
	},
};

function RegionWithToggle({ priority }: { priority?: "polite" | "assertive" }) {
	const [shown, setShown] = useState(false);
	return (
		<div className="flex flex-col gap-4">
			<AlertRegion priority={priority}>
				{shown && (
					<Alert variant="destructive">
						<AlertTitle>This removes your current workspace</AlertTitle>
					</Alert>
				)}
			</AlertRegion>
			<Button className="self-start" onClick={() => setShown((value) => !value)}>
				{shown ? "Hide" : "Show"} the warning
			</Button>
		</div>
	);
}

/**
 * The region is in the page before its message, so a screen reader announces the text that arrives
 * in it. Empty, it takes no space. The alert inside has no role of its own.
 */
export const InARegion: Story = {
	render: () => <RegionWithToggle />,
	play: async ({ canvas, canvasElement, userEvent }) => {
		const region = canvas.getByRole("status");
		await expect(region).toBeEmptyDOMElement();
		await expect(region.getBoundingClientRect().height).toBeLessThanOrEqual(1);
		const button = canvas.getByRole("button", { name: "Show the warning" });
		const { top } = button.getBoundingClientRect();
		await expect(top - canvasElement.getBoundingClientRect().top).toBeLessThan(40);

		await userEvent.click(button);
		await expect(canvas.getByRole("status")).toBe(region);
		await expect(region).toHaveTextContent("This removes your current workspace");
		await expect(within(region).queryByRole("alert")).toBeNull();
		await expect(region.getBoundingClientRect().height).toBeGreaterThan(1);

		await userEvent.click(canvas.getByRole("button", { name: "Hide the warning" }));
		await expect(canvas.getByRole("status")).toBe(region);
		await expect(region).toBeEmptyDOMElement();
	},
};

/** An assertive region interrupts the screen reader when its message arrives. */
export const AssertiveRegion: Story = {
	render: () => <RegionWithToggle priority="assertive" />,
	play: async ({ canvas, userEvent }) => {
		const region = canvas.getByRole("alert");
		await expect(region).toBeEmptyDOMElement();
		await userEvent.click(canvas.getByRole("button", { name: "Show the warning" }));
		await expect(canvas.getAllByRole("alert")).toEqual([region]);
		await expect(region).toHaveTextContent("This removes your current workspace");
	},
};
