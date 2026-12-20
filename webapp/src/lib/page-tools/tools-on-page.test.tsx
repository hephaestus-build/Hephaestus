import { render, waitFor } from "@testing-library/react";
import { Input } from "@ui-sdk/react/input";
import { expect, it } from "vitest";

import { pageBridge } from "./bridge";
import { toolsOnPage } from "./tools-on-page";

// `toolsOnPage` knows a field that left the page by these two signs alone. An update of UI SDK that
// changes them must fail here.
it("relies on UI SDK to list a field that left the page with no action and not as disabled", async () => {
	const { agent } = await pageBridge();
	const { rerender } = render(
		<>
			<Input aria-label="Open" defaultValue="Was open" />
			<Input aria-label="Locked" defaultValue="Was locked" disabled />
		</>,
	);
	expect(agent.snapshot()).toMatchObject([
		{ label: "Open", value: "Was open" },
		{ label: "Locked", value: "Was locked", disabled: true },
	]);

	rerender(<p>Another page</p>);
	// UI SDK records a field that left only after the component has unmounted for good.
	await waitFor(() =>
		expect(agent.snapshot()).toMatchObject([
			{ label: "Open", value: "Was open", offPage: true, actions: [] },
			{ label: "Locked", value: "Was locked", offPage: true, actions: [] },
		]),
	);
	const left = agent.snapshot();
	expect(left.filter((entry) => "disabled" in entry)).toStrictEqual([]);
	expect(toolsOnPage(agent).snapshot()).toStrictEqual([]);
});
