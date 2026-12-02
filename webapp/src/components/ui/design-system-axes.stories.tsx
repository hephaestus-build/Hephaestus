import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Empty, EmptyDescription, EmptyHeader, EmptyTitle } from "@/components/ui/empty";
import { Progress, ProgressIndicator, ProgressTrack } from "@/components/ui/progress";
import {
	SidebarMenu,
	SidebarMenuButton,
	SidebarMenuItem,
	SidebarProvider,
} from "@/components/ui/sidebar";
import { Table, TableBody, TableCell, TableRow } from "@/components/ui/table";
import { Textarea } from "@/components/ui/textarea";
import { paintedLayers } from "@/stories/focus";

/**
 * The `⚠️ Diverges` axes under `ui/` whose loss no page would surface — a dropped variant still
 * type-checks once the registry restores the prop, and the page renders the upstream look without a
 * failing test. Each story pins the rendered result so a re-vendor fails here instead. An axis a
 * page already asserts on, or whose loss is a type error, is not repeated here.
 */
const meta = preview.meta({
	parameters: { layout: "padded", controls: { disable: true } },
});

const style = (element: Element) => getComputedStyle(element);
const px = (value: string) => Number.parseFloat(value);

export const NumericCellsAlign = meta.story({
	render: () => (
		<Table>
			<TableBody>
				<TableRow>
					<TableCell numeric>1,204,118</TableCell>
				</TableRow>
				<TableRow>
					<TableCell>Ad hoc</TableCell>
				</TableRow>
			</TableBody>
		</Table>
	),
	play: async ({ canvas }) => {
		// Asserted on the resolved property: whether `tabular-nums` changes a digit's advance depends
		// on which face the runner falls back to, so a width comparison would pass or fail on the font.
		await expect(style(canvas.getByText("1,204,118")).fontVariantNumeric).toBe("tabular-nums");
		await expect(style(canvas.getByText("Ad hoc")).fontVariantNumeric).toBe("normal");
	},
});

export const OutlinedEmptyDrawsItsEdge = meta.story({
	render: () => (
		<div className="flex flex-col gap-4">
			<Empty variant="outlined">
				<EmptyHeader>
					<EmptyTitle>No practices yet</EmptyTitle>
					<EmptyDescription>Connect a repository to start reviewing work.</EmptyDescription>
				</EmptyHeader>
			</Empty>
			<Empty>
				<EmptyHeader>
					<EmptyTitle>Nothing here yet</EmptyTitle>
				</EmptyHeader>
			</Empty>
		</div>
	),
	play: async ({ canvas }) => {
		const panelOf = (title: string) => {
			const panel = canvas.getByText(title).closest('[data-slot="empty"]');
			if (!panel) {
				throw new Error(`No empty panel around ${title}`);
			}
			return style(panel);
		};
		const outlined = panelOf("Connect a repository to start reviewing work.");
		await expect(outlined.borderStyle).toBe("dashed");
		await expect(px(outlined.borderTopWidth)).toBeGreaterThan(0);
		await expect(px(panelOf("Nothing here yet").borderTopWidth)).toBe(0);
	},
});

export const PillOverridesTheSizeRadius = meta.story({
	render: () => (
		<Button size="sm" shape="pill">
			Pill
		</Button>
	),
	play: async ({ canvas }) => {
		const pill = canvas.getByRole("button", { name: "Pill" });
		await expect(px(style(pill).borderTopLeftRadius)).toBeGreaterThanOrEqual(
			pill.getBoundingClientRect().height / 2,
		);
	},
});

export const PressedTogglesLookSelected = meta.story({
	render: () => (
		<div className="flex items-center gap-2">
			<Button variant="outline" aria-pressed={false}>
				Off
			</Button>
			<Button variant="outline" aria-pressed>
				On
			</Button>
		</div>
	),
	play: async ({ canvas }) => {
		const off = style(canvas.getByRole("button", { name: "Off" })).backgroundColor;
		const on = style(canvas.getByRole("button", { name: "On" })).backgroundColor;
		await expect(on).not.toBe(off);
	},
});

/** `dark:bg-input/30` outranks a plain `aria-pressed:bg-muted`, so the dark theme needs its own. */
export const PressedTogglesLookSelectedInDarkMode = meta.story({
	...PressedTogglesLookSelected.input,
	globals: { theme: "dark" },
});

/** The ring colour under the story's theme, read from a probe that draws it. */
function ringColour(): string {
	const probe = document.createElement("div");
	probe.className = "border border-ring";
	document.body.append(probe);
	const colour = getComputedStyle(probe).borderTopColor;
	probe.remove();
	return colour;
}

/** A keyboard-focused outline button draws its edge in the ring colour, the focus line other controls match. */
export const OutlineFocusEdgeIsTheRing = meta.story({
	render: () => (
		<Button variant="outline" className="transition-none">
			Save
		</Button>
	),
	play: async ({ canvas, userEvent }) => {
		const button = canvas.getByRole("button", { name: "Save" });
		await userEvent.tab();
		await expect(button).toHaveFocus();
		await expect(style(button).borderTopColor).toBe(ringColour());
	},
});

/** `dark:border-input` outranks a plain `focus-visible:border-ring`, so the dark theme needs its own. */
export const OutlineFocusEdgeIsTheRingInDarkMode = meta.story({
	...OutlineFocusEdgeIsTheRing.input,
	globals: { theme: "dark" },
});

export const QuietRestsBelowFullContrast = meta.story({
	render: () => (
		<div className="flex items-center gap-2 text-foreground">
			<Button variant="ghost">Ghost</Button>
			<Button variant="quiet">Quiet</Button>
		</div>
	),
	play: async ({ canvas }) => {
		const ghost = canvas.getByRole("button", { name: "Ghost" });
		const quiet = canvas.getByRole("button", { name: "Quiet" });
		await expect(style(quiet).color).not.toBe(style(ghost).color);
	},
});

export const InlineButtonInheritsSizeNotColour = meta.story({
	render: () => (
		<p className="text-lg text-muted-foreground">
			No review activity yet.{" "}
			<Button size="inline" variant="link">
				View repositories
			</Button>
		</p>
	),
	play: async ({ canvas }) => {
		const button = canvas.getByRole("button", { name: "View repositories" });
		const prose = style(canvas.getByText("No review activity yet."));
		await expect(style(button).fontSize).toBe(prose.fontSize);
		await expect(style(button).color).not.toBe(prose.color);
	},
});

export const OutlinedTonesShareOneSurface = meta.story({
	render: () => (
		<div className="flex items-center gap-2">
			<Button variant="warning-outline">Enable writes</Button>
			<Button variant="destructive-outline">Revoke access</Button>
		</div>
	),
	play: async ({ canvas }) => {
		const warning = style(canvas.getByRole("button", { name: "Enable writes" }));
		const destructive = style(canvas.getByRole("button", { name: "Revoke access" }));
		await expect(warning.backgroundColor).toBe(destructive.backgroundColor);
		await expect(warning.borderTopWidth).toBe(destructive.borderTopWidth);
	},
});

export const BadgeSizesStep = meta.story({
	render: () => (
		<div className="flex items-center gap-2">
			<Badge size="xs">12</Badge>
			<Badge>Open</Badge>
			<Badge size="lg">Works with GitHub and GitLab</Badge>
		</div>
	),
	play: async ({ canvas }) => {
		const height = (text: string) => canvas.getByText(text).getBoundingClientRect().height;
		await expect(height("12")).toBeLessThan(height("Open"));
		await expect(height("Open")).toBeLessThan(height("Works with GitHub and GitLab"));
	},
});

export const DashedCardDrawsItsEdge = meta.story({
	render: () => (
		<Card variant="dashed">
			<CardContent>Drop a repository here</CardContent>
		</Card>
	),
	play: async ({ canvas }) => {
		const card = canvas.getByText("Drop a repository here").closest('[data-slot="card"]');
		if (!card) {
			throw new Error("No card");
		}
		await expect(style(card).borderStyle).toBe("dashed");
		await expect(px(style(card).borderTopWidth)).toBeGreaterThan(0);
	},
});

export const FlushCardDropsItsPadding = meta.story({
	render: () => (
		<Card flush>
			<CardContent>Rows</CardContent>
		</Card>
	),
	play: async ({ canvas }) => {
		const card = canvas.getByText("Rows").closest('[data-slot="card"]');
		if (!card) {
			throw new Error("No card");
		}
		await expect(style(card).paddingTop).toBe("0px");
	},
});

export const BandedHeaderIsFlush = meta.story({
	render: () => (
		<Card>
			<CardHeader band>
				<CardTitle>Reviewing</CardTitle>
			</CardHeader>
			<CardContent>Body</CardContent>
		</Card>
	),
	play: async ({ canvas }) => {
		const header = canvas.getByText("Reviewing").closest('[data-slot="card-header"]');
		const card = header?.closest('[data-slot="card"]');
		if (!header || !card) {
			throw new Error("No card");
		}
		await expect(header.getBoundingClientRect().top).toBeCloseTo(
			card.getBoundingClientRect().top,
			0,
		);
	},
});

export const ComposedProgressHasOneTrack = meta.story({
	render: () => (
		<Progress value={40} aria-label="Budget used">
			<ProgressTrack>
				<ProgressIndicator className="bg-warning" />
			</ProgressTrack>
		</Progress>
	),
	play: async ({ canvas }) => {
		const meter = canvas.getByRole("progressbar", { name: "Budget used" });
		await expect(meter.querySelectorAll('[data-slot="progress-track"]')).toHaveLength(1);
	},
});

export const BorderedTableWithOwnRow = meta.story({
	render: () => (
		<Table bordered aria-label="Spend">
			<TableBody>
				<TableRow variant="highlighted">
					<TableCell>You</TableCell>
					<TableCell numeric>1,204</TableCell>
				</TableRow>
				<TableRow>
					<TableCell>Team</TableCell>
					<TableCell numeric>980</TableCell>
				</TableRow>
			</TableBody>
		</Table>
	),
	play: async ({ canvas }) => {
		// The edge is on the scroll container, not the <table>.
		const container = canvas.getByRole("table", { name: "Spend" }).parentElement;
		if (!container) {
			throw new Error("No container");
		}
		await expect(px(style(container).borderTopWidth)).toBeGreaterThan(0);
		const own = canvas.getByText("You").closest("tr");
		const other = canvas.getByText("Team").closest("tr");
		if (!own || !other) {
			throw new Error("No rows");
		}
		await expect(style(own).backgroundColor).not.toBe(style(other).backgroundColor);
	},
});

export const BareTextareaHasNoEdgeOrRing = meta.story({
	render: () => (
		<div className="rounded-xl border p-3">
			<Textarea variant="bare" aria-label="Message" defaultValue="Hello" />
		</div>
	),
	play: async ({ canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: "Message" });
		await expect(px(style(field).borderTopWidth)).toBe(0);
		await userEvent.tab();
		await expect(field).toHaveFocus();
		// A zero-width ring still serialises as a shadow layer; what matters is that no layer has extent.
		const extents = style(field).boxShadow.match(/-?\d*\.?\d+px/gu) ?? [];
		await expect(extents.every((length) => px(length) === 0)).toBe(true);
	},
});

export const OutlineMenuButtonRingsOnFocus = meta.story({
	render: () => (
		<SidebarProvider className="min-h-0 w-64">
			<SidebarMenu>
				<SidebarMenuItem>
					<SidebarMenuButton variant="outline">Workspace overview</SidebarMenuButton>
				</SidebarMenuItem>
			</SidebarMenu>
		</SidebarProvider>
	),
	play: async ({ canvas, userEvent }) => {
		const button = canvas.getByRole("button", { name: "Workspace overview" });
		const rest = style(button).boxShadow;
		await expect(paintedLayers(rest)).toHaveLength(1);
		await userEvent.tab();
		await expect(button).toHaveFocus();
		const focused = style(button).boxShadow;
		await expect(focused).not.toBe(rest);
		await expect(paintedLayers(focused)).toHaveLength(1);
	},
});

const BUTTON_VARIANTS = [
	"default",
	"outline",
	"secondary",
	"ghost",
	"quiet",
	"destructive",
	"destructive-outline",
	"warning-outline",
	"link",
	"highlight",
] as const;

/**
 * Only colour, shadow and the press scale animate: a transition on `all` would also delay
 * `visibility` and `opacity`.
 */
export const ButtonTransitionsOnlyColourShadowAndPress = meta.story({
	render: () => (
		<div className="flex flex-wrap items-center gap-2">
			{BUTTON_VARIANTS.map((variant) => (
				<Button key={variant} variant={variant}>
					{variant}
				</Button>
			))}
		</div>
	),
	play: async ({ canvas }) => {
		for (const variant of BUTTON_VARIANTS) {
			const properties = style(canvas.getByRole("button", { name: variant }))
				.transitionProperty.split(",")
				.map((property) => property.trim());
			await expect(properties).toStrictEqual([
				"color",
				"background-color",
				"border-color",
				"text-decoration-color",
				"box-shadow",
				"scale",
			]);
		}
	},
});
