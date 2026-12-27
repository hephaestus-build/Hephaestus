import { expect, spyOn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import {
	CodeBlock,
	CodeBlockActions,
	CodeBlockContent,
	CodeBlockFooter,
	CodeBlockHeader,
	CodeBlockLine,
	CodeBlockTitle,
} from "@/components/ui/code-block";
import { CopyButton } from "@/components/ui/copy-button";
import { expectSettledVisible } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";

const source = [
	"export function pageSize(requested: number | undefined): number {",
	"  // Never more than one screen of rows.",
	"  return Math.min(requested ?? 20, 50);",
	"}",
].join("\n");

const failure = [
	"HttpClientErrorException$Forbidden: 403 Forbidden on POST request for",
	'"https://api.github.com/repos/acme/web/pulls/42/reviews": "Resource not accessible by integration"',
	"\tat org.springframework.web.client.HttpClientErrorException.create(HttpClientErrorException.java:109)",
].join("\n");

const meta = preview.meta({
	component: CodeBlock,
	subcomponents: {
		CodeBlockHeader,
		CodeBlockTitle,
		CodeBlockActions,
		CodeBlockContent,
		CodeBlockLine,
		CodeBlockFooter,
	},
	parameters: { controls: { include: ["size", "variant"] }, layout: "padded" },
	args: { size: "default", variant: "default" },
	argTypes: {
		size: { control: "inline-radio", options: ["default", "sm"] },
		variant: { control: "inline-radio", options: ["default", "destructive"] },
	},
	render: ({ children, ...args }) => {
		const code = typeof children === "string" ? children : source;
		return (
			<CodeBlock {...args}>
				<CodeBlockHeader>
					<CodeBlockTitle>src/page-size.ts</CodeBlockTitle>
					<CodeBlockActions>
						<CopyButton value={code} />
					</CodeBlockActions>
				</CodeBlockHeader>
				<CodeBlockContent lineNumbers>{code}</CodeBlockContent>
			</CodeBlock>
		);
	},
});

/** The copy button names its action, and says when the copy has landed. */
export const Default = meta.story({
	parameters: { controls: { include: ["children", "size", "variant"] } },
	args: { children: source },
	argTypes: {
		children: {
			control: "text",
			description: "The snippet shown in the block and copied without line numbers.",
		},
	},
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText("src/page-size.ts")).toBeVisible();
		const writeText = spyOn(navigator.clipboard, "writeText").mockResolvedValue(undefined);
		try {
			await userEvent.click(canvas.getByRole("button", { name: "Copy" }));
			await expect(writeText).toHaveBeenLastCalledWith(args.children);
			await expect(
				await canvas.findByText("Copied", { selector: "[aria-live=polite]" }),
			).toHaveTextContent("Copied");
		} finally {
			writeText.mockRestore();
		}
	},
});

/** A passage from the middle of a file is numbered from the line it starts on. */
export const StartLine = meta.story({
	render: (args) => (
		<CodeBlock {...args}>
			<CodeBlockContent lineNumbers startLine={60}>
				{source}
			</CodeBlockContent>
		</CodeBlock>
	),
	play: async () => {
		// The code is a tab stop of its own, so a keyboard can scroll it.
		await userEvent.tab();
		await expect(document.activeElement).toHaveTextContent("return Math.min(requested ?? 20, 50);");
	},
});

const change = [
	{ variant: "default", text: "export function pageSize(requested: number | undefined): number {" },
	{ variant: "removed", text: "  return requested ?? 25;" },
	{ variant: "added", text: "  return Math.min(requested ?? 20, 50);" },
	{ variant: "default", text: "}" },
] as const;

/** A removed line and an added one carry a sign as well as a wash. */
export const Diff = meta.story({
	render: (args) => (
		<CodeBlock {...args}>
			<CodeBlockHeader>
				<CodeBlockTitle>src/page-size.ts</CodeBlockTitle>
			</CodeBlockHeader>
			<CodeBlockContent>
				{change.map(({ variant, text }) => (
					<CodeBlockLine key={text} variant={variant}>
						{text}
					</CodeBlockLine>
				))}
			</CodeBlockContent>
		</CodeBlock>
	),
	play: async ({ canvasElement }) => {
		const lines = [...canvasElement.querySelectorAll<HTMLElement>("[data-slot=code-block-line]")];
		await expect(lines.map((line) => line.dataset.variant)).toEqual([
			"default",
			"removed",
			"added",
			"default",
		]);
	},
});

/** The red bar and edge mark an error. The output itself stays in ink, so a long trace is readable. */
export const ErrorOutput = meta.story({
	args: { size: "sm", variant: "destructive" },
	render: (args) => (
		<CodeBlock {...args}>
			<CodeBlockHeader>
				<CodeBlockTitle>Last error</CodeBlockTitle>
				<CodeBlockActions>
					<CopyButton value={failure} aria-label="Copy last error" />
				</CodeBlockActions>
			</CodeBlockHeader>
			<CodeBlockContent wrap>{failure}</CodeBlockContent>
		</CodeBlock>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Last error")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Copy last error" })).toBeEnabled();
	},
});

/** The line that feedback points at has a tint and an edge. Its number continues from the file. */
export const HighlightedLine = meta.story({
	render: (args) => (
		<CodeBlock {...args}>
			<CodeBlockHeader>
				<CodeBlockTitle>src/page-size.ts</CodeBlockTitle>
				<span className="font-mono text-xs">60–63</span>
				<CodeBlockActions>
					<CopyButton value={source} aria-label="Copy passage from page-size.ts" />
				</CodeBlockActions>
			</CodeBlockHeader>
			<CodeBlockContent lineNumbers startLine={60}>
				{source.split("\n").map((line, index) => (
					<CodeBlockLine key={line} variant={index === 2 ? "highlighted" : "default"}>
						{line}
					</CodeBlockLine>
				))}
			</CodeBlockContent>
			<CodeBlockFooter>
				<span>
					Commit <code>8f2c0d1e</code>
				</span>
			</CodeBlockFooter>
		</CodeBlock>
	),
	play: async ({ canvas }) => {
		const line = canvas
			.getByText(/return Math\.min/u)
			.closest<HTMLElement>("[data-slot=code-block-line]");
		await expect(line).toHaveAttribute("data-variant", "highlighted");
	},
});

/** Without a header, the action floats over the code. Focus reveals it as hover does. */
export const FloatingAction = meta.story({
	args: { size: "sm" },
	render: (args) => (
		<CodeBlock {...args}>
			<CodeBlockActions>
				<CopyButton value={source} aria-label="Copy practice script" />
			</CodeBlockActions>
			<CodeBlockContent lineNumbers>{source}</CodeBlockContent>
		</CodeBlock>
	),
	play: async ({ canvas, userEvent: user }) => {
		await user.tab();
		const copy = canvas.getByRole("button", { name: "Copy practice script" });
		await expect(copy).toHaveFocus();
		await expectSettledVisible(copy);
	},
});

/** At 320px a wrapped block breaks its long lines, and a scrolling one scrolls inside itself. */
export const LongLinesAtReflow = meta.story({
	args: { size: "sm" },
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<div className="flex flex-col gap-3">
			<CodeBlock {...args}>
				<CodeBlockContent wrap>{failure}</CodeBlockContent>
			</CodeBlock>
			<CodeBlock {...args}>
				<CodeBlockContent>{failure}</CodeBlockContent>
			</CodeBlock>
		</div>
	),
	play: async ({ canvasElement }) => {
		const [wrapped, scrolling] = canvasElement.querySelectorAll("pre");
		await expect(wrapped?.scrollWidth).toBe(wrapped?.clientWidth);
		await expect(scrolling?.scrollWidth).toBeGreaterThan(scrolling?.clientWidth ?? Infinity);
		await expectNoPageOverflow();
	},
});

/**
 * A block that names a place and quotes nothing is a header alone, or a header and a footer. Each
 * pads its open edge.
 */
export const HeaderAndFooterOnly = meta.story({
	args: { size: "sm" },
	render: (args) => (
		<div className="flex flex-col gap-3">
			<CodeBlock {...args}>
				<CodeBlockHeader>
					<CodeBlockTitle>docs/contributor/practice-catalogue.md</CodeBlockTitle>
					<span>lines 31 to 44</span>
				</CodeBlockHeader>
			</CodeBlock>
			<CodeBlock {...args}>
				<CodeBlockHeader>
					<CodeBlockTitle>src/service.ts</CodeBlockTitle>
				</CodeBlockHeader>
				<CodeBlockFooter>Not quoted. The passage was withheld.</CodeBlockFooter>
			</CodeBlock>
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("lines 31 to 44")).toBeVisible();
		await expect(canvas.getByText("Not quoted. The passage was withheld.")).toBeVisible();
	},
});

/** What a tool printed when it printed nothing. */
const nothing = "";

/** An empty block keeps the height of one line. */
export const Empty = meta.story({
	render: (args) => (
		<CodeBlock {...args}>
			<CodeBlockContent>{nothing}</CodeBlockContent>
		</CodeBlock>
	),
	play: async ({ canvasElement }) => {
		await expect(canvasElement.textContent).toBe("");
	},
});

export const DarkMode = meta.story({
	...Diff.input,
	globals: { theme: "dark", viewport: { value: "reflow" } },
});
