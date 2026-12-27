import { expect, it } from "vitest";

import { editableArgs } from "./docs-controls";

it("keeps live scalar controls and excludes JSX, functions and uncontrolled defaults", () => {
	expect(
		editableArgs({
			initialArgs: {
				children: { type: "span" },
				disabled: false,
				delay: 0,
				label: "",
				onClick: () => true,
				defaultValue: "example",
				controller: {},
			},
			argTypes: { variant: { options: ["primary", "secondary"] } },
			parameters: {},
		}),
	).toStrictEqual(["disabled", "delay", "label", "variant"]);
});

it("respects story controls even when a native prop has no generated type", () => {
	expect(
		editableArgs({
			initialArgs: { children: "Edit", size: "sm", className: "p-2", pending: false },
			argTypes: { size: { control: false } },
			parameters: {
				controls: { include: ["children", "size", "disabled", "pending"], exclude: /^pending$/u },
			},
		}),
	).toStrictEqual(["children", "disabled"]);
});

it("offers no controls for a fixed render, even when it inherits the component args", () => {
	expect(
		editableArgs({
			initialArgs: { label: "Save" },
			argTypes: {},
			parameters: { controls: { include: ["label"] } },
			originalStoryFn: () => null,
		}),
	).toStrictEqual([]);
});

it("respects the normalized form of control: false that Storybook passes to Docs", () => {
	expect(
		editableArgs({
			initialArgs: { fixture: "demo", pending: false },
			argTypes: { fixture: { control: { disable: true } } },
			parameters: {},
		}),
	).toStrictEqual(["pending"]);
});
