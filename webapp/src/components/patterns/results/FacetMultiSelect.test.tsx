import { render, screen } from "@testing-library/react";
import type { ChangeDetails } from "@ui-sdk/core";
import { useState } from "react";
import { afterAll, beforeAll, describe, expect, it, vi } from "vitest";

import { pageBridge } from "@/lib/page-tools/bridge";

import { FacetMultiSelect } from "./FacetMultiSelect";

const workspaces = [
	{ value: 10, label: "Teaching team", description: "teaching" },
	{ value: 11, label: "Research team", description: "research" },
];

function WorkspaceFacet({
	onChange,
}: {
	onChange: (values: number[], details: ChangeDetails) => void;
}) {
	const [selected, setSelected] = useState<number[]>([]);
	return (
		<FacetMultiSelect
			variant="field"
			title="Workspaces"
			options={workspaces}
			selected={selected}
			onChange={(values, details) => {
				setSelected(values);
				onChange(values, details);
			}}
		/>
	);
}

describe("FacetMultiSelect", () => {
	// The bridge waits for React to render an agent's change, which `act` would hold back until it returns.
	let actEnvironment: unknown;
	beforeAll(() => {
		actEnvironment = Reflect.get(globalThis, "IS_REACT_ACT_ENVIRONMENT");
		Reflect.set(globalThis, "IS_REACT_ACT_ENVIRONMENT", false);
	});
	afterAll(() => {
		Reflect.set(globalThis, "IS_REACT_ACT_ENVIRONMENT", actEnvironment);
	});

	it("lets an agent find the facet by its title, choose options and clear them", async () => {
		const onChange = vi.fn<(values: number[], details: ChangeDetails) => void>();
		render(<WorkspaceFacet onChange={onChange} />);
		const { agent } = await pageBridge();

		const components = agent.snapshot().filter((entry) => entry.offPage !== true);
		expect(components.map((entry) => entry.label)).toStrictEqual(["Workspaces"]);

		const chosen = await agent.act({
			steps: [{ ref: "Workspaces", action: "setValue", args: [["Research team"]] }],
		});
		expect(chosen.ok, chosen.error?.message).toBe(true);
		expect(onChange).toHaveBeenLastCalledWith([11], expect.objectContaining({ source: "agent" }));
		expect(screen.getByRole("combobox", { name: "Workspaces" }).textContent).toBe(
			"Workspaces: Research team",
		);

		const cleared = await agent.act({ steps: [{ ref: "Workspaces", action: "clear" }] });
		expect(cleared.ok, cleared.error?.message).toBe(true);
		expect(onChange).toHaveBeenLastCalledWith([], expect.objectContaining({ source: "agent" }));
	});
});
