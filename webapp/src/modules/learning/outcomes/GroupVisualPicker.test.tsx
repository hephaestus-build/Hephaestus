import { render } from "@testing-library/react";
import { userEvent } from "@testing-library/user-event";
import type { ChangeDetails } from "@ui-sdk/core";
import { useState } from "react";
import { afterAll, beforeAll, describe, expect, it, vi } from "vitest";

import { pageBridge } from "@/lib/page-tools/bridge";

import { GroupVisualPicker, type GroupVisualPickerProps } from "./GroupVisualPicker";
import { VisualGrid } from "./visual-grid";

const COLORS = [
	{ value: "red", label: "Red" },
	{ value: "amber", label: "Amber" },
];

function StatefulPicker({ onChange, ...props }: GroupVisualPickerProps) {
	const [visual, setVisual] = useState<Parameters<typeof onChange>[0]>({});
	return (
		<GroupVisualPicker
			{...props}
			{...visual}
			onChange={(patch) => {
				setVisual((previous) => ({ ...previous, ...patch }));
				onChange(patch);
			}}
		/>
	);
}

async function openPicker(props: Pick<GroupVisualPickerProps, "savesOnChange">) {
	const onChange = vi.fn<GroupVisualPickerProps["onChange"]>();
	const view = render(<StatefulPicker name="Code quality" onChange={onChange} {...props} />);
	await userEvent.click(view.getByRole("button", { name: /^Edit the icon and color/u }));
	await view.findByRole("group", { name: "Color" });
	const { agent } = await pageBridge();
	return { agent, onChange };
}

describe("GroupVisualPicker for an agent", () => {
	// The bridge waits for React to render an agent's change, which `act` would hold back until it returns.
	let actEnvironment: unknown;
	beforeAll(() => {
		actEnvironment = Reflect.get(globalThis, "IS_REACT_ACT_ENVIRONMENT");
		Reflect.set(globalThis, "IS_REACT_ACT_ENVIRONMENT", false);
	});
	afterAll(() => {
		Reflect.set(globalThis, "IS_REACT_ACT_ENVIRONMENT", actEnvironment);
	});

	it("sets a grid by its label, and reports the agent as the source", async () => {
		const onValueChange = vi.fn<(value: string, details: ChangeDetails) => void>();
		render(
			<VisualGrid.Root
				aria-label="Color"
				items={COLORS}
				value="red"
				onValueChange={(value, details) => {
					details.cancel();
					onValueChange(value, details);
				}}
			>
				<VisualGrid.Items>
					{COLORS.map(({ value, label }) => (
						<VisualGrid.Item key={value} value={value} aria-label={label} />
					))}
				</VisualGrid.Items>
			</VisualGrid.Root>,
		);
		const { agent } = await pageBridge();
		await agent.act({ steps: [{ ref: "Color", action: "setValue", args: ["amber"] }] });
		expect(onValueChange).toHaveBeenCalledExactlyOnceWith(
			"amber",
			expect.objectContaining({ source: "agent" }),
		);

		const unknown = await agent.act({
			steps: [{ ref: "Color", action: "setValue", args: ["chartreuse"] }],
		});
		expect(unknown.ok).toBe(false);
		expect(onValueChange).toHaveBeenCalledOnce();
	});

	it("fills in a picker whose form saves later", async () => {
		const { agent, onChange } = await openPicker({});
		await agent.act({ steps: [{ ref: "Icon", action: "setValue", args: ["Rocket"] }] });
		expect(onChange).toHaveBeenCalledExactlyOnceWith({ icon: "Rocket" });
	});

	it.each([
		{ ref: "Color", choice: "amber" },
		{ ref: "Icon", choice: "Rocket" },
	])("leaves the $ref grid that saves on change to the person", async ({ ref, choice }) => {
		const { agent, onChange } = await openPicker({ savesOnChange: true });
		const refused = await agent.act({ steps: [{ ref, action: "setValue", args: [choice] }] });
		expect(refused.ok).toBe(false);
		expect(onChange).not.toHaveBeenCalled();
	});
});
