import type { StoryContext } from "@storybook/react-vite";
import { ariaKeyshortcuts } from "@ui-sdk/core/shortcuts";
import { FileIcon, UserIcon } from "lucide-react";
import type * as React from "react";
import { useState } from "react";
import { expect, fn, screen, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { Spinner } from "@/components/ui/spinner";
import {
	createTokenInputController,
	toLabel,
	TokenInput,
	TokenInputEditor,
	TokenInputSuggestionEmpty,
	TokenInputSuggestionList,
	TokenInputSuggestions,
	TokenInputSuggestionStatus,
	TokenInputToken,
	type TokenInputValue,
	type TokenSuggestion,
} from "@/components/ui/token-input";
import { expectFocusRing } from "@/stories/focus";
import {
	expectNoOverflowingElement,
	expectNoPageOverflow,
	expectTargetSize,
	expectWithinViewport,
} from "@/stories/reflow";
import { themeColor } from "@/stories/theme-color";
import { pending } from "@/test/async";

type TokenInputChange = NonNullable<React.ComponentProps<typeof TokenInput>["onValueChange"]>;

const PEOPLE: TokenSuggestion[] = [
	{ value: "hollis", label: "Hollis Grant" },
	{ value: "ines", label: "Inès Moreau", keywords: ["design"] },
	{ value: "kofi", label: "Kofi Mensah" },
];

const DRAFT: TokenInputValue = [
	"Please check ",
	{ id: "file", type: "file", value: "src/routes.ts", label: "routes.ts" },
	" with ",
	{ id: "person", type: "person", value: "ines", label: "Inès Moreau" },
	" today.",
];

const suggestions = (
	<TokenInputSuggestions triggers={[{ char: "@", type: "person", items: PEOPLE }]}>
		<TokenInputSuggestionList />
		<TokenInputSuggestionEmpty>No people match.</TokenInputSuggestionEmpty>
	</TokenInputSuggestions>
);

function MessageField({
	children = suggestions,
	invalid,
	note,
	...props
}: React.ComponentProps<typeof TokenInput> & { invalid?: boolean; note?: React.ReactNode }) {
	return (
		<Field className="max-w-96" invalid={invalid}>
			<FieldLabel>Message</FieldLabel>
			<TokenInput {...props}>
				<TokenInputEditor placeholder="Type @ to mention a person…" />
				{children}
			</TokenInput>
			{note}
		</Field>
	);
}

/**
 * The editor sits in a `Field`, which gives it its name, hint and error. The value is an array of text and references.
 */
const meta = preview.meta({
	component: TokenInput,
	subcomponents: {
		TokenInputEditor,
		TokenInputToken,
		TokenInputSuggestions,
		TokenInputSuggestionList,
		TokenInputSuggestionEmpty,
		TokenInputSuggestionStatus,
	},
	parameters: {
		layout: "padded",
	},
	args: {
		tokenDeletion: "whole",
		copy: "codec",
		disabled: false,
		readOnly: false,
		onValueChange: fn(),
	},
	argTypes: {
		tokenDeletion: { control: "inline-radio", options: ["whole", "select", "revert"] },
		copy: { control: "inline-radio", options: ["codec", "label"] },
	},
	render: (args) => <MessageField {...args} />,
});

const messageEditor = (canvas: StoryContext["canvas"]) =>
	canvas.getByRole("textbox", { name: "Message" });

/** `userEvent` cannot place the caret after a token, so the browser does it here. */
const caretAtEnd = (editor: HTMLElement) => {
	editor.focus();
	const selection = document.getSelection();
	selection?.selectAllChildren(editor);
	selection?.collapseToEnd();
};

const tokens = (editor: HTMLElement) => [
	...editor.querySelectorAll<HTMLElement>("[data-slot=token-input-token]"),
];

const tokenOf = (editor: HTMLElement, label: string) => {
	const token = tokens(editor).find((candidate) => candidate.textContent === label);
	if (token === undefined) {
		throw new Error(`The editor has no token "${label}".`);
	}
	return token;
};

/** Typing @ lists the people. The arrow keys and Enter insert one as a token, with a space after it. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const editor = messageEditor(canvas);
		await userEvent.tab();
		await expectFocusRing(editor);
		await userEvent.keyboard("Ask @");
		await expect(await screen.findAllByRole("option")).toHaveLength(3);
		await userEvent.keyboard("in");
		await waitFor(async () => expect(screen.getAllByRole("option")).toHaveLength(1));
		await userEvent.keyboard("{Enter}");
		await waitFor(async () => expect(tokens(editor)).toHaveLength(1));
		await expect(tokenOf(editor, "Inès Moreau")).toBeVisible();
		await expect(screen.queryByRole("listbox")).toBeNull();
		await expect(args.onValueChange).toHaveBeenLastCalledWith(
			["Ask ", expect.objectContaining({ type: "person", value: "ines" }), " "],
			expect.objectContaining({ reason: "item-press" }),
		);
	},
});

export const DarkMode = meta.story({
	args: { defaultValue: DRAFT },
	globals: { theme: "dark" },
	play: async ({ canvas }) => {
		await expect(tokenOf(messageEditor(canvas), "routes.ts")).toBeVisible();
	},
});

/** Backspace after a token removes it in one press, and Undo puts it back. */
export const DeleteAndUndo = meta.story({
	args: { defaultValue: DRAFT.slice(0, 2) },
	play: async ({ args, canvas, userEvent }) => {
		const editor = messageEditor(canvas);
		caretAtEnd(editor);
		await userEvent.keyboard("{Backspace}");
		await waitFor(async () => expect(tokens(editor)).toHaveLength(0));
		await expect(args.onValueChange).toHaveBeenLastCalledWith(
			["Please check "],
			expect.objectContaining({ removed: [expect.objectContaining({ value: "src/routes.ts" })] }),
		);
		// UI SDK picks the undo key by the platform, which can differ from the user agent in a test browser.
		const modifier = ariaKeyshortcuts("mod+z").replace("+Z", "");
		await userEvent.keyboard(`{${modifier}>}z{/${modifier}}`);
		await waitFor(async () => expect(tokens(editor)).toHaveLength(1));
	},
});

/** With `tokenDeletion="select"`, the first Backspace selects the token with a solid line, and the second removes it. */
export const SelectBeforeDelete = meta.story({
	args: { defaultValue: DRAFT.slice(0, 2), tokenDeletion: "select" },
	play: async ({ canvas, userEvent }) => {
		const editor = messageEditor(canvas);
		caretAtEnd(editor);
		await userEvent.keyboard("{Backspace}");
		const token = tokenOf(editor, "routes.ts");
		await waitFor(async () => expect(getComputedStyle(token).outlineStyle).toBe("solid"));
		await userEvent.keyboard("{Backspace}");
		await waitFor(async () => expect(tokens(editor)).toHaveLength(0));
	},
});

/** `removable` gives each token a remove control for a pointer. The caret stays in the editor. */
export const Removable = meta.story({
	args: {
		defaultValue: DRAFT,
		renderToken: (token) => (
			<TokenInputToken
				removable
				icon={token.type === "file" ? <FileIcon aria-hidden /> : <UserIcon aria-hidden />}
			/>
		),
	},
	play: async ({ args, canvas, userEvent }) => {
		const editor = messageEditor(canvas);
		const remove = tokenOf(editor, "routes.ts").querySelector<HTMLElement>(
			"[data-slot=token-input-token-remove]",
		);
		if (remove === null) {
			throw new Error("The token has no remove control.");
		}
		await expectTargetSize(remove);
		await userEvent.click(remove);
		await waitFor(async () => expect(tokens(editor)).toHaveLength(1));
		await expect(tokenOf(editor, "Inès Moreau")).toBeVisible();
		await expect(args.onValueChange).toHaveBeenLastCalledWith(
			expect.anything(),
			expect.objectContaining({ reason: "remove-press" }),
		);
	},
});

/** Each status has its own icon and words as well as its color. The words are for screen readers. */
export const TokenStates = meta.story({
	args: {
		defaultValue: [
			"Compare ",
			{ id: "ready", type: "file", value: "a", label: "routes.ts" },
			", ",
			{ id: "pending", type: "file", value: "b", label: "styles.css", status: "pending" },
			" and ",
			{ id: "missing", type: "file", value: "c", label: "old-routes.ts", status: "unresolved" },
		],
	},
	play: async ({ canvas }) => {
		const editor = messageEditor(canvas);
		await expect(editor).toHaveTextContent("styles.css file, loading");
		await expect(editor).toHaveTextContent("old-routes.ts file, not found");
		await expect(tokenOf(editor, "routes.ts").querySelector("svg")).toBeNull();
		await expect(tokenOf(editor, "styles.css").querySelector("svg")).toBeVisible();
		const missing = tokenOf(editor, "old-routes.ts");
		await expect(missing.querySelector("svg")).toBeVisible();
		await expect(missing).toHaveStyle({ borderTopStyle: "dashed" });
	},
});

/** A query that matches nothing says so, and the text stays as typed. */
export const NoMatches = meta.story({
	play: async ({ canvas, userEvent }) => {
		const editor = messageEditor(canvas);
		await userEvent.type(editor, "Ask @zo");
		await expect(await screen.findByText("No people match.")).toBeVisible();
		await userEvent.keyboard("{Escape}");
		await expect(screen.queryByText("No people match.")).toBeNull();
		await expect(editor).toHaveTextContent("Ask @zo");
	},
});

function RemoteSuggestions({ load }: { load: () => Promise<TokenSuggestion[]> }) {
	return (
		<TokenInputSuggestions triggers={[{ char: "@", type: "person", items: load }]}>
			<TokenInputSuggestionList />
			<TokenInputSuggestionStatus>
				{({ status, count }) => {
					if (status === "loading") {
						return (
							<>
								<Spinner /> Loading people…
							</>
						);
					}
					if (status === "error") {
						return "People could not load. Type the name instead.";
					}
					return count === 0 ? "No people match." : `${count} people`;
				}}
			</TokenInputSuggestionStatus>
		</TokenInputSuggestions>
	);
}

const neverLoads = async () => pending<TokenSuggestion[]>();

const failsToLoad = async (): Promise<TokenSuggestion[]> => {
	throw new Error("The story refuses this request.");
};

/** While the first people load, the popup says so. The person can continue to type. */
export const LoadingSuggestions = meta.story({
	args: { children: <RemoteSuggestions load={neverLoads} /> },
	play: async ({ canvas, userEvent }) => {
		const editor = messageEditor(canvas);
		await userEvent.type(editor, "Ask @in");
		await expect(await screen.findByText("Loading people…")).toBeVisible();
		await userEvent.keyboard("es");
		await expect(editor).toHaveTextContent("Ask @ines");
	},
});

/** A failed request says that the name can be typed instead. */
export const SuggestionsError = meta.story({
	args: { children: <RemoteSuggestions load={failsToLoad} /> },
	play: async ({ canvas, userEvent }) => {
		await userEvent.type(messageEditor(canvas), "Ask @in");
		await expect(
			await screen.findByText("People could not load. Type the name instead."),
		).toBeVisible();
	},
});

function Composer(args: React.ComponentProps<typeof TokenInput>) {
	const [controller] = useState(createTokenInputController);
	const [sent, setSent] = useState("");
	return (
		<div className="flex max-w-96 flex-col items-start gap-3">
			<MessageField
				{...args}
				controller={controller}
				onSubmit={(value, details) => {
					setSent(toLabel(value));
					args.onSubmit?.(value, details);
				}}
			/>
			<Button
				variant="outline"
				disabled={args.disabled === true || args.readOnly === true}
				onClick={() => {
					controller.insert({ type: "file", value: "README.md", label: "README.md" });
				}}
			>
				Add README.md
			</Button>
			<output className="text-sm">{sent && `Sent: ${sent}`}</output>
		</div>
	);
}

/** A button inserts a reference at the caret through the controller. Enter submits, and Shift+Enter starts a line. */
export const InsertAndSubmit = meta.story({
	parameters: {
		controls: { include: ["submitShortcut", "tokenDeletion", "copy", "disabled", "readOnly"] },
	},
	argTypes: { submitShortcut: { control: "inline-radio", options: ["enter", "mod+enter"] } },
	args: { submitShortcut: "enter", onSubmit: fn() },
	render: (args) => <Composer {...args} />,
	play: async ({ args, canvas, userEvent }) => {
		const editor = messageEditor(canvas);
		await userEvent.type(editor, "Read ");
		await userEvent.click(canvas.getByRole("button", { name: "Add README.md" }));
		await waitFor(async () => expect(tokens(editor)).toHaveLength(1));
		await userEvent.click(editor);
		await userEvent.keyboard("{Shift>}{Enter}{/Shift}");
		await expect(args.onSubmit).not.toHaveBeenCalled();
		await userEvent.keyboard("{Enter}");
		await expect(args.onSubmit).toHaveBeenCalledTimes(1);
		await expect(canvas.getByText(/^Sent: Read README\.md/u)).toBeVisible();
	},
});

/** `details.removed` names what a change deletes, so `cancel()` can protect a reference. */
export const RefusesAChange = meta.story({
	args: {
		defaultValue: DRAFT.slice(0, 2),
		onValueChange: fn<TokenInputChange>((_value, details) => {
			if (details.removed.length > 0) {
				details.cancel();
			}
		}),
	},
	play: async ({ args, canvas, userEvent }) => {
		const editor = messageEditor(canvas);
		caretAtEnd(editor);
		await userEvent.keyboard("{Backspace}");
		await expect(args.onValueChange).toHaveBeenCalled();
		await expect(tokenOf(editor, "routes.ts")).toBeVisible();
	},
});

/** The error names the problem, and the editor's edge and description say that it is invalid. */
export const Invalid = meta.story({
	render: (args) => (
		<MessageField
			{...args}
			invalid
			note={<FieldError match>Mention at least one person.</FieldError>}
		/>
	),
	play: async ({ canvas }) => {
		const editor = messageEditor(canvas);
		await expect(editor).toHaveAttribute("aria-invalid", "true");
		await expect(editor).toHaveAccessibleDescription("Mention at least one person.");
		await expect(getComputedStyle(editor).borderTopColor).toBe(
			themeColor(editor, "destructive", "border-top-color"),
		);
	},
});

export const Disabled = meta.story({
	args: { defaultValue: DRAFT, disabled: true },
	play: async ({ canvas, userEvent }) => {
		const editor = messageEditor(canvas);
		await expect(editor).toHaveAttribute("aria-disabled", "true");
		await userEvent.tab();
		await expect(editor).not.toHaveFocus();
	},
});

/** The text can be focused and copied, but not changed. The remove controls go away. */
export const ReadOnly = meta.story({
	args: {
		defaultValue: DRAFT,
		readOnly: true,
		renderToken: () => <TokenInputToken removable />,
	},
	render: (args) => (
		<MessageField
			{...args}
			note={<FieldDescription>Sent messages cannot be changed.</FieldDescription>}
		/>
	),
	play: async ({ args, canvas, userEvent }) => {
		const editor = messageEditor(canvas);
		await userEvent.click(editor);
		await expect(editor).toHaveFocus();
		await userEvent.keyboard("x{Backspace}");
		await expect(tokens(editor)).toHaveLength(2);
		await expect(args.onValueChange).not.toHaveBeenCalled();
		await expect(editor.querySelector("[data-slot=token-input-token-remove]")).not.toBeVisible();
	},
});

/** At 320 px a long reference shortens to the width of the editor, and the suggestions stay in view. */
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		defaultValue: [
			"Check ",
			{
				id: "long",
				type: "file",
				value: "long",
				label: "keep-the-review-summary-in-step-with-the-pull-request.spec.ts",
			},
			" ",
		],
		renderToken: () => <TokenInputToken removable icon={<FileIcon aria-hidden />} />,
	},
	play: async ({ canvas, userEvent }) => {
		const editor = messageEditor(canvas);
		caretAtEnd(editor);
		await userEvent.keyboard("@");
		const listbox = await screen.findByRole("listbox");
		await waitFor(async () => expectWithinViewport(listbox));
		await expect(editor.scrollWidth).toBeLessThanOrEqual(editor.clientWidth);
		await expectNoOverflowingElement();
		await expectNoPageOverflow();
	},
});

/** The text starts at the right, and each label keeps its own direction. */
export const RightToLeft = meta.story({
	args: {
		defaultValue: [
			"راجع ",
			{ id: "file", type: "file", value: "src/routes.ts", label: "src/routes.ts" },
			" مع ",
			{ id: "person", type: "person", value: "layla", label: "ليلى" },
		],
	},
	render: (args) => (
		<div dir="rtl" lang="ar">
			<MessageField {...args} />
		</div>
	),
	play: async ({ canvas }) => {
		const editor = messageEditor(canvas);
		await expect(getComputedStyle(editor).direction).toBe("rtl");
		await expect(tokenOf(editor, "src/routes.ts").getBoundingClientRect().left).toBeGreaterThan(
			tokenOf(editor, "ليلى").getBoundingClientRect().left,
		);
	},
});
