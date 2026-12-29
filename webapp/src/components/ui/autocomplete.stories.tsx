import type { StoryContext } from "@storybook/react-vite";
import { checkPattern } from "@ui-sdk/core/testing";
import { SearchIcon } from "lucide-react";
import type * as React from "react";
import { useState } from "react";
import { expect, fn, screen, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import {
	Autocomplete,
	AutocompleteClear,
	AutocompleteContent,
	AutocompleteControl,
	AutocompleteEmpty,
	AutocompleteGroup,
	AutocompleteGroupLabel,
	AutocompleteInput,
	AutocompleteItem,
	AutocompleteItemText,
	AutocompleteList,
	AutocompleteStatus,
} from "@/components/ui/autocomplete";
import { Button } from "@/components/ui/button";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { InputGroup, InputGroupAddon } from "@/components/ui/input-group";
import { Spinner } from "@/components/ui/spinner";
import { expectFocusRing } from "@/stories/focus";
import {
	expectNoOverflowingElement,
	expectNoPageOverflow,
	expectTargetSize,
	expectWithinViewport,
} from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { expectGenuinelyDisabled } from "@/test/controls";

type AutocompleteProps = React.ComponentProps<typeof Autocomplete>;

const BRANCHES = ["main", "release/2026.1", "release/2026.2", "feature/search-preview"];

const suggestions = BRANCHES.map((branch) => <AutocompleteItem key={branch} value={branch} />);

const popup = <AutocompleteList>{suggestions}</AutocompleteList>;
const hint = <FieldDescription>Choose a branch or enter another name.</FieldDescription>;

function BranchField({
	children = popup,
	note = hint,
	invalid,
	...props
}: AutocompleteProps & { note?: React.ReactNode; invalid?: boolean }) {
	return (
		<Field className="max-w-80" invalid={invalid}>
			<FieldLabel>Target branch</FieldLabel>
			<Autocomplete {...props}>
				<AutocompleteControl>
					<AutocompleteInput placeholder="For example, main" />
					<AutocompleteClear aria-label="Clear target branch" />
				</AutocompleteControl>
				<AutocompleteContent>
					{children}
					{props.status === undefined && (
						<AutocompleteEmpty>No matching branch. You can use this name.</AutocompleteEmpty>
					)}
				</AutocompleteContent>
			</Autocomplete>
			{note}
		</Field>
	);
}

const branchStatus = (
	<AutocompleteStatus>
		{({ status, count }) => {
			if (status === "loading") {
				return (
					<>
						<Spinner /> Loading branches…
					</>
				);
			}
			return status === "error"
				? "Branches could not load. You can still enter a name."
				: `${count} branches`;
		}}
	</AutocompleteStatus>
);

/**
 * The field sits in a `Field`, which gives it its name, hint and error. Each story starts with the list closed, and its play opens it.
 */
const meta = preview.meta({
	component: Autocomplete,
	subcomponents: {
		AutocompleteControl,
		AutocompleteInput,
		AutocompleteClear,
		AutocompleteContent,
		AutocompleteList,
		AutocompleteItem,
		AutocompleteItemText,
		AutocompleteGroup,
		AutocompleteGroupLabel,
		AutocompleteEmpty,
		AutocompleteStatus,
	},
	parameters: {
		layout: "padded",
		controls: { include: ["openOnFocus", "inlineComplete", "loop", "disabled", "readOnly"] },
	},
	args: {
		openOnFocus: false,
		inlineComplete: false,
		loop: true,
		disabled: false,
		readOnly: false,
		onValueChange: fn(),
	},
	render: (args) => <BranchField {...args} />,
});

const branchInput = (canvas: StoryContext["canvas"]) =>
	canvas.getByRole("combobox", { name: "Target branch" });

const optionNames = () => screen.queryAllByRole("option").map((option) => option.textContent);

/** Typing filters the suggestions and highlights none. The arrow keys reach one, and Enter fills it in. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const input = branchInput(canvas);
		await userEvent.tab();
		await expectFocusRing(input);
		await userEvent.keyboard("rel");
		await waitFor(async () => expect(optionNames()).toEqual(["release/2026.1", "release/2026.2"]));
		await expect(input).not.toHaveAttribute("aria-activedescendant");
		await userEvent.keyboard("{ArrowDown}{ArrowDown}");
		const option = screen.getByRole("option", { name: "release/2026.2" });
		await expect(input).toHaveAttribute("aria-activedescendant", option.id);
		await expect(getComputedStyle(option).outlineStyle).toBe("solid");
		const other = screen.getByRole("option", { name: "release/2026.1" });
		await expect(getComputedStyle(option).backgroundColor).not.toBe(
			getComputedStyle(other).backgroundColor,
		);
		await userEvent.keyboard("{Enter}");
		await expect(input).toHaveValue("release/2026.2");
		await expect(input).toHaveFocus();
		await expect(screen.queryByRole("listbox")).toBeNull();
		await expect(args.onValueChange).toHaveBeenLastCalledWith(
			"release/2026.2",
			expect.objectContaining({ reason: "item-press" }),
		);
	},
});

/** The roles, the names and every key of the APG combobox pattern. */
export const Pattern = meta.story({
	play: async ({ canvas }) => {
		const input = branchInput(canvas);
		await checkPattern(input, "combobox");
		await expect(input).toHaveAttribute("aria-expanded", "false");
	},
});

export const DarkMode = meta.story({
	...Default.input,
	globals: { theme: "dark" },
});

/** The typed part is regular and the rest is bold, so the difference between suggestions stands out. */
export const EmphasizesTheRest = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.type(branchInput(canvas), "release");
		const typed = await screen.findAllByText("release", { selector: "mark" });
		await expect(typed).toHaveLength(2);
		for (const mark of typed) {
			await expect(mark).toHaveStyle({ fontWeight: "400" });
			await expect(mark.parentElement).toHaveStyle({ fontWeight: "600" });
		}
	},
});

/** Type a new branch name and press Enter. The form accepts the name even when the list has no matches. */
export const NoMatches = meta.story({
	args: { name: "branch" },
	render: (args) => (
		<Stateful initial="">
			{(sent, setSent) => (
				<form
					className="flex flex-col items-start gap-3"
					onSubmit={(event) => {
						event.preventDefault();
						const branch = new FormData(event.currentTarget).get("branch");
						setSent(typeof branch === "string" ? branch : "");
					}}
				>
					<BranchField {...args} />
					<Button type="submit">Save</Button>
					<output className="text-sm">{sent && `Saved: ${sent}`}</output>
				</form>
			)}
		</Stateful>
	),
	play: async ({ canvas, userEvent }) => {
		const input = branchInput(canvas);
		await userEvent.type(input, "hotfix/login");
		await expect(
			await screen.findByText("No matching branch. You can use this name."),
		).toBeVisible();
		await expect(input).toHaveAttribute("aria-expanded", "true");
		await expect(input).toHaveAttribute("aria-controls", screen.getByRole("listbox").id);
		await expect(optionNames()).toEqual([]);
		await userEvent.clear(input);
		await userEvent.keyboard("main");
		const listbox = await screen.findByRole("listbox");
		await waitFor(async () =>
			expect(listbox.getBoundingClientRect().top).toBeGreaterThan(
				input.getBoundingClientRect().bottom,
			),
		);
		await userEvent.clear(input);
		await userEvent.keyboard("hotfix/login{Enter}");
		await expect(await canvas.findByText("Saved: hotfix/login")).toBeVisible();
		await userEvent.tab();
		await expect(input).toHaveValue("hotfix/login");
	},
});

/** Escape closes the list and keeps the typed text. */
export const EscapeKeepsText = meta.story({
	play: async ({ canvas, userEvent }) => {
		const input = branchInput(canvas);
		await userEvent.type(input, "rel");
		await screen.findByRole("listbox");
		await userEvent.keyboard("{Escape}");
		await expect(screen.queryByRole("listbox")).toBeNull();
		await expect(input).toHaveValue("rel");
		await expect(input).toHaveFocus();
	},
});

/** Clear empties the field for a pointer, returns focus to it and goes away. Tab skips it, because the keyboard deletes text in place. */
export const ClearWithThePointer = meta.story({
	args: { defaultValue: "main" },
	play: async ({ args, canvas, userEvent }) => {
		const input = branchInput(canvas);
		const clear = canvas.getByRole("button", { name: "Clear target branch" });
		await expectTargetSize(clear);
		await userEvent.tab();
		await expect(input).toHaveFocus();
		await userEvent.tab();
		await expect(clear).not.toHaveFocus();
		await userEvent.click(clear);
		await expect(input).toHaveValue("");
		await expect(input).toHaveFocus();
		await expect(canvas.queryByRole("button", { name: "Clear target branch" })).toBeNull();
		await expect(args.onValueChange).toHaveBeenLastCalledWith(
			"",
			expect.objectContaining({ reason: "clear-press" }),
		);
	},
});

/** With `openOnFocus`, a short list of groups opens before the person types. A group without a match hides. */
export const Groups = meta.story({
	args: {
		openOnFocus: true,
		children: (
			<AutocompleteList>
				<AutocompleteGroup>
					<AutocompleteGroupLabel>Recent</AutocompleteGroupLabel>
					<AutocompleteItem value="main" />
				</AutocompleteGroup>
				<AutocompleteGroup>
					<AutocompleteGroupLabel>Releases</AutocompleteGroupLabel>
					<AutocompleteItem value="release/2026.1" />
					<AutocompleteItem value="release/2026.2" />
				</AutocompleteGroup>
			</AutocompleteList>
		),
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(branchInput(canvas));
		await expect(await screen.findByRole("group", { name: "Recent" })).toBeVisible();
		await userEvent.keyboard("rel");
		await waitFor(async () => expect(screen.queryByRole("group", { name: "Recent" })).toBeNull());
		await expect(screen.getByRole("group", { name: "Releases" })).toBeVisible();
	},
});

/** Earlier suggestions stay while newer ones load, and the list says that it is busy. */
export const PartialResults = meta.story({
	args: {
		status: "loading",
		filter: false,
		children: (
			<>
				<AutocompleteList>{suggestions.slice(0, 2)}</AutocompleteList>
				{branchStatus}
			</>
		),
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.type(branchInput(canvas), "re");
		await expect(await screen.findByRole("listbox")).toHaveAttribute("aria-busy", "true");
		await expect(optionNames()).toEqual(["main", "release/2026.1"]);
		await expect(await screen.findByText("Loading branches…")).toBeVisible();
	},
});

/** With nothing to show yet, the popup only says that suggestions load. */
export const Loading = meta.story({
	parameters: { controls: { include: ["openOnFocus", "disabled", "readOnly"] } },
	args: {
		status: "loading",
		filter: false,
		children: (
			<>
				<AutocompleteList>{[]}</AutocompleteList>
				{branchStatus}
			</>
		),
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.type(branchInput(canvas), "re");
		await expect(await screen.findByText("Loading branches…")).toBeVisible();
		await expect(optionNames()).toEqual([]);
	},
});

/** A failed request does not stop the person from typing and keeping a name. */
export const ErrorState = meta.story({
	parameters: { controls: { include: ["openOnFocus", "disabled", "readOnly"] } },
	name: "Error",
	args: {
		status: "error",
		filter: false,
		children: (
			<>
				<AutocompleteList>{[]}</AutocompleteList>
				{branchStatus}
			</>
		),
	},
	play: async ({ canvas, userEvent }) => {
		const input = branchInput(canvas);
		await userEvent.type(input, "main");
		await expect(
			await screen.findByText("Branches could not load. You can still enter a name."),
		).toBeVisible();
		await userEvent.tab();
		await expect(input).toHaveValue("main");
	},
});

/** `details.cancel()` refuses a change, so a rule such as "no spaces" holds while the person types. */
export const RefusesAChange = meta.story({
	args: {
		onValueChange: fn((value: string, details: { cancel: () => void }) => {
			if (value.includes(" ")) {
				details.cancel();
			}
		}),
	},
	play: async ({ args, canvas, userEvent }) => {
		const input = branchInput(canvas);
		await userEvent.type(input, "my branch");
		await expect(input).toHaveValue("mybranch");
		await expect(args.onValueChange).toHaveBeenCalledWith("my ", expect.anything());
	},
});

/** The error names the problem, and the field's edge and description say that it is invalid. */
export const Invalid = meta.story({
	args: { defaultValue: "release 2026" },
	render: (args) => (
		<BranchField
			{...args}
			invalid
			note={<FieldError match>Remove the space from the branch name.</FieldError>}
		/>
	),
	play: async ({ canvas }) => {
		await expect(branchInput(canvas)).toBeInvalid();
		await expect(branchInput(canvas)).toHaveAccessibleDescription(
			"Remove the space from the branch name.",
		);
	},
});

export const Disabled = meta.story({
	args: { defaultValue: "main", disabled: true },
	play: async ({ canvas }) => {
		await expectGenuinelyDisabled(branchInput(canvas));
	},
});

/** The text can be focused and copied, but not changed. */
export const ReadOnly = meta.story({
	args: { defaultValue: "main", readOnly: true },
	play: async ({ args, canvas, userEvent }) => {
		const input = branchInput(canvas);
		await userEvent.click(input);
		await expect(input).toHaveFocus();
		await userEvent.keyboard("x{ArrowDown}");
		await expect(input).toHaveValue("main");
		await expect(screen.queryByRole("listbox")).toBeNull();
		await expect(args.onValueChange).not.toHaveBeenCalled();
	},
});

const LONG_BRANCH = "feature/keep-the-review-summary-in-step-with-the-pull-request-description";

/** At 320 px the popup stays in view, and a long suggestion wraps instead of losing its end. */
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		children: (
			<AutocompleteList>
				<AutocompleteItem value={LONG_BRANCH} />
			</AutocompleteList>
		),
	},
	play: async ({ canvas, userEvent }) => {
		const input = branchInput(canvas);
		await userEvent.type(input, "feature");
		const option = await screen.findByRole("option", { name: LONG_BRANCH });
		await expect(option.scrollWidth).toBeLessThanOrEqual(option.clientWidth);
		await waitFor(async () => expectWithinViewport(screen.getByRole("listbox")));
		await expectNoOverflowingElement();
		await expectNoPageOverflow();
	},
});

/** Clear sits at the end edge, which is the left one here. */
export const RightToLeft = meta.story({
	args: { defaultValue: "main" },
	render: (args) => (
		<div dir="rtl">
			<BranchField {...args} />
		</div>
	),
	play: async ({ canvas }) => {
		const input = branchInput(canvas).getBoundingClientRect();
		const clear = canvas
			.getByRole("button", { name: "Clear target branch" })
			.getBoundingClientRect();
		await expect(clear.left - input.left).toBeLessThan(input.right - clear.right);
	},
});

function GroupedField(props: AutocompleteProps) {
	const [frame, setFrame] = useState<HTMLElement | null>(null);
	return (
		<Autocomplete {...props}>
			<InputGroup ref={setFrame} className="max-w-80">
				<InputGroupAddon>
					<SearchIcon aria-hidden />
				</InputGroupAddon>
				<AutocompleteInput variant="grouped" aria-label="Target branch" placeholder="Search" />
			</InputGroup>
			<AutocompleteContent anchor={frame}>{popup}</AutocompleteContent>
		</Autocomplete>
	);
}

/**
 * An `InputGroup` draws the frame and the focus ring, and the field in it takes `variant="grouped"`.
 * Pass the frame as the `anchor` of the content, so the list is as wide as the frame.
 */
export const Grouped = meta.story({
	render: (args) => <GroupedField {...args} />,
	play: async ({ canvas, userEvent }) => {
		const input = branchInput(canvas);
		await userEvent.type(input, "rel");
		await waitFor(async () => expect(optionNames()).toHaveLength(2));
		await expect(getComputedStyle(input).borderTopWidth).toBe("0px");
	},
});
