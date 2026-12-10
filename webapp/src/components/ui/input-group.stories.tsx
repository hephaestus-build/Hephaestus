import { SearchIcon, XIcon } from "lucide-react";
import { type ComponentProps, useState } from "react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import {
	InputGroup,
	InputGroupAddon,
	InputGroupButton,
	InputGroupInput,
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
	tags: ["autodocs"],
	parameters: { layout: "centered" },
});

export const SearchWithClear = meta.story({
	args: { variant: "soft", "aria-label": "Observation filters" },
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<form>
			<InputGroup {...args}>
				<InputGroupAddon>
					<SearchIcon aria-hidden />
				</InputGroupAddon>
				<InputGroupInput type="search" aria-label="Search observations" />
				<InputGroupAddon align="inline-end">
					<InputGroupButton type="reset" size="icon-xs" aria-label="Clear search">
						<XIcon aria-hidden />
					</InputGroupButton>
				</InputGroupAddon>
			</InputGroup>
		</form>
	),
	play: async ({ canvas, userEvent }) => {
		const group = canvas.getByRole("group", { name: "Observation filters" });
		const search = canvas.getByRole("searchbox", { name: "Search observations" });
		const clear = canvas.getByRole("button", { name: "Clear search" });

		await userEvent.tab();
		await expect(search).toHaveFocus();
		await expect(paintedLayers(getComputedStyle(group).boxShadow).length).toBeGreaterThan(0);
		await userEvent.keyboard("review");
		await expect(search).toHaveValue("review");
		await userEvent.tab();
		await expect(clear).toHaveFocus();
		await userEvent.keyboard("[Space]");
		await expect(search).toHaveValue("");
		await expect(clear).toHaveFocus();
		await userEvent.tab({ shift: true });
		await expect(search).toHaveFocus();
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
					onChange={(event) => setDraft(event.currentTarget.value)}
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
