import type { StoryContext } from "@storybook/react-vite";
import { checkPattern } from "@ui-sdk/core/testing";
import type * as React from "react";
import { expect, fn, screen, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import {
	Combobox,
	ComboboxChip,
	ComboboxChips,
	ComboboxChipsInput,
	ComboboxClear,
	ComboboxContent,
	ComboboxControl,
	ComboboxEmpty,
	ComboboxGroup,
	ComboboxGroupLabel,
	ComboboxInput,
	ComboboxItem,
	ComboboxItemText,
	ComboboxList,
	ComboboxStatus,
	ComboboxTrigger,
	ComboboxValue,
} from "@/components/ui/combobox";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { Spinner } from "@/components/ui/spinner";
import { expectFocusRing, expectSolidFocusLine } from "@/stories/focus";
import {
	expectNoOverflowingElement,
	expectNoPageOverflow,
	expectTargetSize,
	expectWithinViewport,
} from "@/stories/reflow";
import { expectGenuinelyDisabled } from "@/test/controls";

type SingleProps = React.ComponentProps<typeof Combobox<string>>;
type MultipleProps = React.ComponentProps<typeof Combobox<string, true>>;

const PRACTICES = [
	{ value: "small-changes", label: "Keep each change small", keywords: ["size"] },
	{ value: "explain-why", label: "Explain why in the description" },
	{ value: "test-behavior", label: "Test the changed behavior" },
	{ value: "review-early", label: "Ask for a review early" },
];

const options = PRACTICES.map(({ value, label }) => (
	<ComboboxItem key={value} value={value} label={label} />
));

const popup = (
	<>
		<ComboboxList>{options}</ComboboxList>
		<ComboboxEmpty>No practices match.</ComboboxEmpty>
	</>
);

function PracticeField({
	children = popup,
	invalid,
	note,
	...props
}: SingleProps & { invalid?: boolean; note?: React.ReactNode }) {
	return (
		<Field className="max-w-80" invalid={invalid}>
			<FieldLabel>Practice</FieldLabel>
			<Combobox items={PRACTICES} {...props}>
				<ComboboxControl>
					<ComboboxInput placeholder="Search practices…" />
					<ComboboxClear aria-label="Clear practice" />
					<ComboboxTrigger aria-label="Show practices" />
				</ComboboxControl>
				<ComboboxContent>{children}</ComboboxContent>
			</Combobox>
			{note}
		</Field>
	);
}

function PracticesField({
	children = popup,
	invalid,
	note,
	...props
}: Omit<MultipleProps, "multiple"> & { invalid?: boolean; note?: React.ReactNode }) {
	return (
		<Field className="max-w-96" invalid={invalid}>
			<FieldLabel>Practices</FieldLabel>
			<Combobox items={PRACTICES} {...props} multiple>
				<ComboboxControl>
					<ComboboxChips>
						<ComboboxValue>
							{({ value, labels }) =>
								Array.isArray(value) &&
								value.map((practice: string, index) => (
									<ComboboxChip key={practice} value={practice} label={labels[index] ?? practice} />
								))
							}
						</ComboboxValue>
						<ComboboxChipsInput placeholder="Add practices…" />
					</ComboboxChips>
					<ComboboxClear aria-label="Clear practices" />
				</ComboboxControl>
				<ComboboxContent>{children}</ComboboxContent>
			</Combobox>
			{note}
		</Field>
	);
}

const remoteStatus = (
	<ComboboxStatus>
		{({ status, count }) => {
			if (status === "loading") {
				return (
					<>
						<Spinner /> Loading practices…
					</>
				);
			}
			return status === "error"
				? "Practices could not load. Close the list and try again."
				: `${count} practices`;
		}}
	</ComboboxStatus>
);

/**
 * The field sits in a `Field`, which gives it its name, hint and error. Each story starts with the list closed, and its play opens it.
 */
const meta = preview.meta({
	component: Combobox<string>,
	subcomponents: {
		ComboboxControl,
		ComboboxInput,
		ComboboxTrigger,
		ComboboxClear,
		ComboboxChips,
		ComboboxChipsInput,
		ComboboxChip,
		ComboboxValue,
		ComboboxContent,
		ComboboxList,
		ComboboxItem,
		ComboboxItemText,
		ComboboxGroup,
		ComboboxGroupLabel,
		ComboboxEmpty,
		ComboboxStatus,
	},
	parameters: {
		layout: "padded",
		controls: { include: ["autoHighlight", "loop", "disabled", "readOnly"] },
	},
	args: { autoHighlight: false, loop: true, disabled: false, readOnly: false, onValueChange: fn() },
	argTypes: { autoHighlight: { control: "boolean" } },
	render: (args) => <PracticeField {...args} />,
});

const practiceInput = (canvas: StoryContext["canvas"]) =>
	canvas.getByRole("combobox", { name: "Practice" });

const practicesInput = (canvas: StoryContext["canvas"]) =>
	canvas.getByRole("combobox", { name: "Practices" });

const optionNames = () => screen.queryAllByRole("option").map((option) => option.textContent);

/** Typing filters, the arrow keys highlight, and Enter chooses. The field then shows the option's name. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const input = practiceInput(canvas);
		await userEvent.tab();
		await expectFocusRing(input);
		await userEvent.keyboard("the");
		await waitFor(async () =>
			expect(optionNames()).toEqual([
				"Explain why in the description",
				"Test the changed behavior",
			]),
		);
		await userEvent.keyboard("{ArrowDown}{ArrowDown}");
		const option = screen.getByRole("option", { name: "Test the changed behavior" });
		await expect(input).toHaveAttribute("aria-activedescendant", option.id);
		await expect(getComputedStyle(option).outlineStyle).toBe("solid");
		await userEvent.keyboard("{Enter}");
		await expect(input).toHaveValue("Test the changed behavior");
		await expect(input).toHaveFocus();
		await expect(screen.queryByRole("listbox")).toBeNull();
		await expect(args.onValueChange).toHaveBeenLastCalledWith(
			"test-behavior",
			expect.objectContaining({ reason: "item-press" }),
		);
	},
});

/** The roles, the names and every key of the APG combobox pattern. */
export const Pattern = meta.story({
	play: async ({ canvas }) => {
		const input = practiceInput(canvas);
		await checkPattern(input, "combobox");
		await expect(input).toHaveAttribute("aria-expanded", "false");
	},
});

export const DarkMode = meta.story({
	...Default.input,
	globals: { theme: "dark" },
});

/** The button opens the whole list with the choice checked. Its popup is as wide as the field. */
export const OpenWithThePointer = meta.story({
	args: { defaultValue: "review-early" },
	play: async ({ args, canvas, userEvent }) => {
		const input = practiceInput(canvas);
		await expect(input).toHaveValue("Ask for a review early");
		const trigger = canvas.getByRole("button", { name: "Show practices" });
		await expectTargetSize(trigger);
		await userEvent.click(trigger);
		const listbox = await screen.findByRole("listbox");
		await expect(optionNames()).toHaveLength(4);
		await expect(screen.getByRole("option", { name: "Ask for a review early" })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		await expect(listbox.getBoundingClientRect().width).toBeCloseTo(
			input.getBoundingClientRect().width,
			0,
		);
		await userEvent.click(screen.getByRole("option", { name: "Keep each change small" }));
		await expect(input).toHaveValue("Keep each change small");
		await expect(args.onValueChange).toHaveBeenLastCalledWith(
			"small-changes",
			expect.objectContaining({ reason: "item-press" }),
		);
	},
});

/** Text is only a search. Escape puts the chosen name back and changes no value. */
export const EscapeRestoresTheChoice = meta.story({
	args: { defaultValue: "review-early" },
	play: async ({ args, canvas, userEvent }) => {
		const input = practiceInput(canvas);
		await userEvent.tripleClick(input);
		await userEvent.keyboard("test");
		await waitFor(async () => expect(optionNames()).toEqual(["Test the changed behavior"]));
		await userEvent.keyboard("{Escape}");
		await expect(input).toHaveValue("Ask for a review early");
		await expect(args.onValueChange).not.toHaveBeenCalled();
	},
});

/** A search that matches nothing says so, and Tab leaves no value behind. */
export const NoMatches = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const input = practiceInput(canvas);
		await userEvent.type(input, "deploy");
		await expect(await screen.findByText("No practices match.")).toBeVisible();
		await expect(optionNames()).toEqual([]);
		await userEvent.tab();
		await waitFor(async () => expect(input).toHaveValue(""));
		await expect(args.onValueChange).not.toHaveBeenCalled();
	},
});

/** Clear follows the field in the tab order. It sets the value to `null` and returns focus to the field. */
export const ClearFromTheKeyboard = meta.story({
	args: { defaultValue: "review-early" },
	play: async ({ args, canvas, userEvent }) => {
		const clear = canvas.getByRole("button", { name: "Clear practice" });
		await expectTargetSize(clear);
		await userEvent.tab();
		await userEvent.tab();
		await expect(clear).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(practiceInput(canvas)).toHaveValue("");
		await expect(practiceInput(canvas)).toHaveFocus();
		await expect(args.onValueChange).toHaveBeenLastCalledWith(
			null,
			expect.objectContaining({ reason: "clear-press" }),
		);
	},
});

/** Each group has a name, and hides when none of its options match. */
export const Groups = meta.story({
	args: {
		children: (
			<ComboboxList>
				<ComboboxGroup>
					<ComboboxGroupLabel>Before the review</ComboboxGroupLabel>
					{options.slice(0, 2)}
				</ComboboxGroup>
				<ComboboxGroup>
					<ComboboxGroupLabel>During the review</ComboboxGroupLabel>
					{options.slice(2)}
				</ComboboxGroup>
			</ComboboxList>
		),
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show practices" }));
		await expect(await screen.findByRole("group", { name: "Before the review" })).toBeVisible();
		await userEvent.type(practiceInput(canvas), "early");
		await waitFor(async () =>
			expect(screen.queryByRole("group", { name: "Before the review" })).toBeNull(),
		);
		await expect(screen.getByRole("group", { name: "During the review" })).toBeVisible();
	},
});

function multipleOptions({ autoHighlight, loop, disabled, readOnly }: SingleProps) {
	return { autoHighlight, loop, disabled, readOnly };
}

/** A choice becomes a chip and the list stays open. Backspace in the empty field removes the last chip. */
export const Multiple = meta.story({
	render: (args) => (
		<PracticesField
			{...multipleOptions(args)}
			defaultValue={["small-changes"]}
			note={<FieldDescription>Choose the practices that this review checks.</FieldDescription>}
		/>
	),
	play: async ({ canvas, userEvent }) => {
		const input = practicesInput(canvas);
		await userEvent.type(input, "test");
		await screen.findByRole("option", { name: "Test the changed behavior" });
		await userEvent.keyboard("{ArrowDown}{Enter}");
		await expect(
			await canvas.findByRole("button", { name: "Remove Test the changed behavior" }),
		).toBeVisible();
		await expect(screen.getByRole("listbox")).toBeVisible();
		await userEvent.keyboard("{Escape}");
		await userEvent.keyboard("{Backspace}");
		await expect(
			canvas.queryByRole("button", { name: "Remove Test the changed behavior" }),
		).toBeNull();
		await expect(
			canvas.getByRole("button", { name: "Remove Keep each change small" }),
		).toBeVisible();
	},
});

/** From the start of the field, the arrow keys reach a chip with a solid focus line, and Delete removes it. */
export const ChipsFromTheKeyboard = meta.story({
	render: (args) => (
		<PracticesField {...multipleOptions(args)} defaultValue={["small-changes", "review-early"]} />
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(practicesInput(canvas));
		await userEvent.keyboard("{Escape}{ArrowLeft}{ArrowLeft}");
		const chip = canvas.getByRole("group", { name: "Keep each change small" });
		await expectSolidFocusLine(chip);
		await userEvent.keyboard("{Delete}");
		await expect(canvas.queryByRole("group", { name: "Keep each change small" })).toBeNull();
		await expect(canvas.getByRole("group", { name: "Ask for a review early" })).toHaveFocus();
	},
});

/** A pointer removes one chip with its button, or every chip with Clear. */
export const ChipsWithThePointer = meta.story({
	render: (args) => (
		<PracticesField
			{...multipleOptions(args)}
			defaultValue={["small-changes", "review-early", "test-behavior"]}
		/>
	),
	play: async ({ canvas, userEvent }) => {
		const remove = canvas.getByRole("button", { name: "Remove Ask for a review early" });
		await expectTargetSize(remove);
		await userEvent.click(remove);
		await expect(canvas.queryByRole("group", { name: "Ask for a review early" })).toBeNull();
		await expect(canvas.getByRole("group", { name: "Keep each change small" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Clear practices" }));
		await expect(canvas.queryByRole("group", { name: "Keep each change small" })).toBeNull();
		await expect(practicesInput(canvas)).toHaveFocus();
	},
});

/** Earlier results stay while newer ones load, and the list says that it is busy. */
export const PartialResults = meta.story({
	args: {
		status: "loading",
		filter: false,
		children: (
			<>
				<ComboboxList>{options.slice(0, 2)}</ComboboxList>
				{remoteStatus}
			</>
		),
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.type(practiceInput(canvas), "re");
		await expect(await screen.findByRole("listbox")).toHaveAttribute("aria-busy", "true");
		await expect(optionNames()).toHaveLength(2);
		await expect(await screen.findByText("Loading practices…")).toBeVisible();
	},
});

/** The first request shows progress and never the message for no matches. */
export const Loading = meta.story({
	parameters: { controls: { include: ["disabled", "readOnly"] } },
	args: {
		items: [],
		status: "loading",
		filter: false,
		children: (
			<>
				<ComboboxList>{[]}</ComboboxList>
				<ComboboxEmpty>
					{({ empty, loading }) => empty && !loading && "No practices match."}
				</ComboboxEmpty>
				{remoteStatus}
			</>
		),
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show practices" }));
		await expect(await screen.findByText("Loading practices…")).toBeVisible();
		await expect(screen.queryByText("No practices match.")).toBeNull();
	},
});

/** A failed request keeps the current choice and says how to try again. */
export const ErrorState = meta.story({
	parameters: { controls: { include: ["disabled", "readOnly"] } },
	name: "Error",
	args: {
		defaultValue: "review-early",
		status: "error",
		filter: false,
		children: (
			<>
				<ComboboxList>{[]}</ComboboxList>
				{remoteStatus}
			</>
		),
	},
	play: async ({ canvas, userEvent }) => {
		const input = practiceInput(canvas);
		await userEvent.click(canvas.getByRole("button", { name: "Show practices" }));
		await expect(
			await screen.findByText("Practices could not load. Close the list and try again."),
		).toBeVisible();
		await userEvent.keyboard("{Escape}");
		await expect(input).toHaveValue("Ask for a review early");
	},
});

/** `details.cancel()` refuses a change, here one that removes the last practice. */
export const RefusesAChange = meta.story({
	render: (args) => (
		<PracticesField
			{...multipleOptions(args)}
			defaultValue={["small-changes"]}
			onValueChange={(value, details) => {
				if (value.length === 0) {
					details.cancel();
				}
			}}
			note={<FieldDescription>Keep at least one practice.</FieldDescription>}
		/>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Remove Keep each change small" }));
		await expect(canvas.getByRole("group", { name: "Keep each change small" })).toBeVisible();
	},
});

/** The error names the problem, and both field shapes take the invalid edge. */
export const Invalid = meta.story({
	render: (args) => (
		<div className="grid gap-6">
			<PracticeField {...args} invalid note={<FieldError match>Choose a practice.</FieldError>} />
			<PracticesField
				{...multipleOptions(args)}
				invalid
				note={<FieldError match>Choose at least one practice.</FieldError>}
			/>
		</div>
	),
	play: async ({ canvas }) => {
		await expect(practiceInput(canvas)).toBeInvalid();
		await expect(practiceInput(canvas)).toHaveAccessibleDescription("Choose a practice.");
		await expect(practicesInput(canvas)).toBeInvalid();
		const edge = getComputedStyle(practiceInput(canvas)).borderTopColor;
		await expect(getComputedStyle(canvas.getByRole("toolbar")).borderTopColor).toBe(edge);
	},
});

/** Neither shape takes focus or offers to remove a choice. */
export const Disabled = meta.story({
	args: { defaultValue: "review-early", disabled: true },
	render: (args) => (
		<div className="grid gap-6">
			<PracticeField {...args} />
			<PracticesField {...multipleOptions(args)} defaultValue={["small-changes"]} />
		</div>
	),
	play: async ({ canvas }) => {
		await expectGenuinelyDisabled(practiceInput(canvas));
		await expectGenuinelyDisabled(practicesInput(canvas));
		await expect(
			canvas.queryByRole("button", { name: "Remove Keep each change small" }),
		).toBeNull();
	},
});

/** The choice can be focused and copied, but not changed. */
export const ReadOnly = meta.story({
	args: { defaultValue: "review-early", readOnly: true },
	render: (args) => (
		<div className="grid gap-6">
			<PracticeField {...args} />
			<PracticesField {...multipleOptions(args)} defaultValue={["small-changes"]} />
		</div>
	),
	play: async ({ args, canvas, userEvent }) => {
		const input = practiceInput(canvas);
		await userEvent.click(input);
		await userEvent.keyboard("x{ArrowDown}");
		await expect(input).toHaveFocus();
		await expect(input).toHaveValue("Ask for a review early");
		await expect(screen.queryByRole("listbox")).toBeNull();
		await expect(args.onValueChange).not.toHaveBeenCalled();
	},
});

const LONG_PRACTICES = [
	{
		value: "context",
		label: "Explain the context of a change before the details of the implementation",
	},
	{
		value: "contract",
		label: "Explain the contract of a change before the details of the implementation",
	},
];

/** At 320 px a chip shortens its name inside the field, and the list wraps the same name in full. */
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<PracticesField
			{...multipleOptions(args)}
			items={LONG_PRACTICES}
			defaultValue={["context", "contract"]}
		>
			<ComboboxList>
				{LONG_PRACTICES.map(({ value, label }) => (
					<ComboboxItem key={value} value={value} label={label} />
				))}
			</ComboboxList>
		</PracticesField>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(practicesInput(canvas));
		await userEvent.keyboard("{ArrowDown}");
		const listbox = await screen.findByRole("listbox");
		await waitFor(async () => expectWithinViewport(listbox));
		for (const option of screen.getAllByRole("option")) {
			await expect(option.scrollWidth).toBeLessThanOrEqual(option.clientWidth);
		}
		for (const remove of canvas.getAllByRole("button", { name: /^Remove/u })) {
			await expectWithinViewport(remove);
			await expectTargetSize(remove);
		}
		await expectNoOverflowingElement();
		await expectNoPageOverflow();
	},
});

/** The chips and buttons follow the reading direction, and ArrowRight moves back to a chip. */
export const RightToLeft = meta.story({
	render: (args) => (
		<div dir="rtl">
			<PracticesField {...multipleOptions(args)} defaultValue={["small-changes"]} />
		</div>
	),
	play: async ({ canvas, userEvent }) => {
		const input = practicesInput(canvas);
		const chip = canvas.getByRole("group", { name: "Keep each change small" });
		await expect(chip.getBoundingClientRect().left).toBeGreaterThan(
			input.getBoundingClientRect().left,
		);
		await userEvent.click(input);
		await userEvent.keyboard("{Escape}{ArrowRight}");
		await expect(chip).toHaveFocus();
	},
});
