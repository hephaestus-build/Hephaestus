import { CopyIcon } from "lucide-react";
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
	SearchInput,
} from "@/components/ui/input-group";
import { paintedLayers } from "@/stories/focus";
import { expectNoPageOverflow } from "@/stories/reflow";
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
		SearchInput,
	},
	parameters: { layout: "centered" },
	argTypes: { variant: { control: "inline-radio", options: ["default", "soft"] } },
	args: { variant: "default" },
});

/** SearchInput adds the magnifier and the clear button. The clear button returns focus to the search field. Escape also clears it. */
export const SearchWithClear = meta.story({
	args: { variant: "soft" },
	globals: { viewport: { value: "reflow" } },
	render: ({ variant }) => (
		<SearchInput
			variant={variant}
			aria-label="Search observations"
			placeholder="Search observations"
		/>
	),
	play: async ({ canvas, userEvent }) => {
		const group = canvas.getByRole("group");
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

/** The action stays inside the frame, also when the field fills a narrow page. */
export const ActionAtTheEnd = meta.story({
	parameters: { layout: "fullscreen" },
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<div className="grid gap-3">
			<InputGroup {...args} aria-label="Left to right">
				<InputGroupInput aria-label="Repository" defaultValue="octocat/hello-world" />
				<InputGroupAddon align="inline-end">
					<InputGroupButton variant="default">Add repository</InputGroupButton>
				</InputGroupAddon>
			</InputGroup>
			<InputGroup {...args} aria-label="Nothing to add">
				<InputGroupInput aria-label="Project" />
				<InputGroupAddon align="inline-end">
					<InputGroupButton variant="outline" disabled>
						Add project
					</InputGroupButton>
				</InputGroupAddon>
			</InputGroup>
			<div dir="rtl">
				<InputGroup {...args} aria-label="Right to left">
					<InputGroupInput aria-label="Branch" defaultValue="main" />
					<InputGroupAddon align="inline-end">
						<InputGroupButton size="icon-xs" aria-label="Copy branch">
							<CopyIcon aria-hidden />
						</InputGroupButton>
					</InputGroupAddon>
				</InputGroup>
			</div>
		</div>
	),
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		for (const button of canvas.getAllByRole("button")) {
			const frame = button.closest("[role=group]")?.getBoundingClientRect() ?? new DOMRect();
			const addon = button.parentElement?.getBoundingClientRect() ?? new DOMRect();
			const { left, right } = button.getBoundingClientRect();
			const rtl = getComputedStyle(button).direction === "rtl";
			await expect(addon.left).toBeGreaterThanOrEqual(frame.left);
			await expect(addon.right).toBeLessThanOrEqual(frame.right);
			await expect(rtl ? left - frame.left : frame.right - right).toBeCloseTo(4, 0);
		}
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
	globals: { theme: "dark" },
});
