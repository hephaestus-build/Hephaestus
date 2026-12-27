import { SearchIcon } from "lucide-react";
import { type ComponentProps, useState } from "react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import {
	InputGroup,
	InputGroupAddon,
	InputGroupButton,
	InputGroupClear,
	InputGroupInput,
	InputGroupText,
	InputGroupTextarea,
} from "@/components/ui/input-group";
import { paintedLayers } from "@/stories/focus";
import { expectGenuinelyDisabled } from "@/test/controls";

/**
 * The field and its actions have their own tab stops. Actions follow the
 * [APG button pattern](https://www.w3.org/WAI/ARIA/apg/patterns/button/).
 */
const meta = preview.meta({
	component: InputGroup,
	subcomponents: {
		InputGroupAddon,
		InputGroupButton,
		InputGroupClear,
		InputGroupInput,
		InputGroupText,
		InputGroupTextarea,
	},
	tags: ["autodocs"],
	parameters: { layout: "centered" },
});

/** The clear button returns focus to the search field. Escape also clears it. */
export const SearchWithClear = meta.story({
	args: { variant: "soft", "aria-label": "Observation filters" },
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<InputGroup {...args}>
			<InputGroupAddon>
				<SearchIcon aria-hidden />
			</InputGroupAddon>
			<InputGroupInput
				type="search"
				aria-label="Search observations"
				placeholder="Search observations"
			/>
			<InputGroupClear aria-label="Clear search" />
		</InputGroup>
	),
	play: async ({ canvas, userEvent }) => {
		const group = canvas.getByRole("group", { name: "Observation filters" });
		const search = canvas.getByRole("searchbox", { name: "Search observations" });
		await expect(canvas.queryByRole("button")).toBeNull();
		await userEvent.tab();
		await expect(search).toHaveFocus();
		await expect(paintedLayers(getComputedStyle(group).boxShadow).length).toBeGreaterThan(0);
		await userEvent.keyboard("review");
		await expect(search).toHaveValue("review");
		const clear = await canvas.findByRole("button", { name: "Clear search" });
		await userEvent.tab();
		await expect(clear).toHaveFocus();
		await userEvent.keyboard("[Space]");
		await expect(search).toHaveValue("");
		await expect(search).toHaveFocus();
		await userEvent.keyboard("draft{Escape}");
		await expect(search).toHaveValue("");
		await expect(search).toHaveFocus();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

/** A unit focuses its own field, and Clear leaves the other fields in the form alone. */
export const ClearOneField = meta.story({
	render: (args) => (
		<form className="grid gap-3">
			<InputGroup {...args}>
				<InputGroupInput defaultValue="7" aria-label="Window in days" />
				<InputGroupAddon align="inline-end">
					<InputGroupText>days</InputGroupText>
				</InputGroupAddon>
				<InputGroupClear aria-label="Clear window" className="order-last" />
			</InputGroup>
			<InputGroup>
				<InputGroupInput defaultValue="Draft" aria-label="Title" readOnly />
				<InputGroupClear aria-label="Clear title" />
			</InputGroup>
		</form>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByText("days"));
		const days = canvas.getByRole("textbox", { name: "Window in days" });
		await expect(days).toHaveFocus();
		await userEvent.click(await canvas.findByRole("button", { name: "Clear window" }));
		await expect(days).toHaveValue("");
		await expect(days).toHaveFocus();
		await expect(canvas.getByRole("textbox", { name: "Title" })).toHaveValue("Draft");
		await expect(canvas.queryByRole("button", { name: "Clear title" })).toBeNull();
	},
});

function MessageForm(args: ComponentProps<typeof InputGroup>) {
	const [draft, setDraft] = useState("");
	const [sent, setSent] = useState("");

	return (
		<form
			onSubmit={(event) => {
				event.preventDefault();
				setSent(draft);
			}}
		>
			<InputGroup {...args}>
				<InputGroupTextarea
					aria-label="Message Hephaestus"
					value={draft}
					onValueChange={setDraft}
				/>
				<InputGroupAddon align="block-end">
					<InputGroupButton type="submit" disabled={!draft.trim()}>
						Send message
					</InputGroupButton>
				</InputGroupAddon>
			</InputGroup>
			<p role="status">{sent}</p>
			<button type="button">Continue</button>
		</form>
	);
}

export const MessageWithSend = meta.story({
	args: { "aria-label": "New message" },
	render: (args) => <MessageForm {...args} />,
	play: async ({ canvas, userEvent }) => {
		const message = canvas.getByRole("textbox", { name: "Message Hephaestus" });
		const send = canvas.getByRole("button", { name: "Send message" });
		const next = canvas.getByRole("button", { name: "Continue" });

		await expect(send.getBoundingClientRect().height).toBe(24);
		await userEvent.tab();
		await expect(message).toHaveFocus();
		await expectGenuinelyDisabled(send);
		await userEvent.tab();
		await expect(next).toHaveFocus();
		await userEvent.tab({ shift: true });
		await expect(message).toHaveFocus();
		await userEvent.keyboard("What changed?");
		await userEvent.tab();
		await expect(send).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(canvas.getByRole("status")).toHaveTextContent("What changed?");
	},
});

export const DarkMode = meta.story({
	...SearchWithClear.input,
	tags: ["!dev", "!autodocs"],
	globals: { theme: "dark" },
});
