import { useState } from "react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Button } from "./Button";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

function CounterDemo() {
	const [count, setCount] = useState(0);
	return (
		<div className={css.row}>
			<Button variant="confirm" onClick={() => setCount(count + 1)}>
				Add example
			</Button>
			<Button onClick={() => setCount(0)}>Reset</Button>
			<output>{count}</output>
		</div>
	);
}

const buttonExample = () => <CounterDemo />;

// Run a local action in this guide.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => buttonExample() });
export const AddExamples = meta.story({
	render: () => buttonExample(),
	play: async ({ canvas, userEvent }) => {
		const add = canvas.getByRole("button", { name: "Add example" });
		await userEvent.click(add);
		await expect(canvas.getByText("1")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Reset" }));
		await expect(canvas.getByText("0")).toBeVisible();
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => buttonExample(),
});

export const Loading = meta.story({
	render: () => (
		<Button disabled loading>
			Saving
		</Button>
	),
});
export const Disabled = meta.story({ render: () => <Button disabled>Save</Button> });
export const Danger = meta.story({
	render: () => (
		<Button small variant="danger" disabled>
			Remove
		</Button>
	),
});
