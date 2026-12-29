import { useState } from "react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Button } from "./button";
import { CurrentList, CurrentListItem } from "./current-list";

const meta = preview.meta({
	component: CurrentList,
	subcomponents: { CurrentListItem },
});

function Setup() {
	const [index, setIndex] = useState(0);
	const steps = ["connect", "choose"];
	const actions = ["Continue", "Finish", "Start again"];
	return (
		<div className="space-y-4">
			<CurrentList
				currentId={steps[index]}
				kind="step"
				render={<ol />}
				aria-label="Setup"
				className="list-decimal space-y-1 ps-5 text-sm"
			>
				<CurrentListItem
					itemId="connect"
					className="data-current:font-medium data-current:text-highlight"
				>
					Connect an account
				</CurrentListItem>
				<CurrentListItem
					itemId="choose"
					className="data-current:font-medium data-current:text-highlight"
				>
					Choose a group
				</CurrentListItem>
			</CurrentList>
			<Button onClick={() => setIndex((index + 1) % actions.length)}>{actions[index]}</Button>
		</div>
	);
}

/** Focus stays on the action as the current step advances and clears. */
export const SetupProgress = meta.story({
	render: () => <Setup />,
	play: async ({ canvas, userEvent }) => {
		const [connect, choose] = canvas.getAllByRole("listitem");
		await expect(canvas.getByRole("listitem", { current: "step" })).toBe(connect);
		await userEvent.tab();
		const action = canvas.getByRole("button", { name: "Continue" });
		await expect(action).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(canvas.getByRole("listitem", { current: "step" })).toBe(choose);
		await expect(connect).not.toHaveAttribute("data-current");
		await expect(choose).toHaveAttribute("data-current");
		await userEvent.keyboard("{Enter}");
		await expect(canvas.queryByRole("listitem", { current: "step" })).toBeNull();
		await expect(choose).not.toHaveAttribute("data-current");
		await expect(action).toHaveFocus();
	},
});

export const DarkMode = meta.story({
	render: () => <Setup />,
	globals: { theme: "dark", viewport: { value: "reflow" } },
});
