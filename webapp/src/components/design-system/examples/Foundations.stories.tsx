import { CheckIcon, CircleAlertIcon, CircleCheckIcon, TriangleAlertIcon } from "lucide-react";
import { useState } from "react";
import { expect, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import * as concepts from "@/components/icons/concept-icons";
import { sectionTitleVariants } from "@/components/patterns/page/Section";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Field, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import {
	Popover,
	PopoverTrigger,
	PopoverContent,
	PopoverTitle,
	PopoverDescription,
} from "@/components/ui/popover";
import { Switch } from "@/components/ui/switch";
import { Tabs, TabsList, TabsTrigger, TabsContent } from "@/components/ui/tabs";
import { FormStates } from "@/stories/FormStates";
import { GuideHeader } from "@/stories/GuideHeader";
import { expectNoPageOverflow } from "@/stories/reflow";
import { themeColor } from "@/stories/theme-color";

const colors = [
	["brand", "Flame and artwork", "bg-brand text-brand-foreground", "Hephaestus"],
	["primary", "Primary action", "bg-primary text-primary-foreground", "Save"],
	["secondary", "Secondary action", "bg-secondary text-secondary-foreground", "Preview"],
	[
		"destructive-fill",
		"Destructive action",
		"bg-destructive-fill text-destructive-foreground",
		"Delete",
	],
	["ring", "Keyboard focus", "ring-2 ring-inset ring-ring", "Tab"],
	["highlight", "Links and icons", "bg-highlight"],
	["foreground", "Body text", "bg-foreground"],
	["muted-foreground", "Supporting text", "bg-muted-foreground"],
	[
		"control-edge",
		"Field border",
		"border border-control-edge shadow-xs text-muted-foreground",
		"Search",
	],
	["border", "Divider", "after:h-px after:w-full after:bg-border"],
] as const;

const chartColors = ["bg-chart-1", "bg-chart-2", "bg-chart-3", "bg-chart-4", "bg-chart-5"] as const;

const spacing = [
	[1, "Icon and label", "w-1"],
	[2, "Adjacent controls", "w-2"],
	[3, "Small groups", "w-3"],
	[4, "Panel padding and phone margins", "w-4"],
	[6, "Compact page regions and tablet margins", "w-6"],
	[8, "Wide page regions and desktop margins", "w-8"],
] as const;

const corners = [
	["xs", "rounded-xs"],
	["sm", "rounded-sm"],
	["md", "rounded-md"],
	["lg", "rounded-lg"],
	["xl", "rounded-xl"],
] as const;

const typeSamples = [
	["Page title", "type-display text-2xl"],
	["Narrow page", "type-display text-xl"],
	["Narrow drawer", "type-display text-lg"],
	["Large section", sectionTitleVariants({ size: "lg" })],
	["Section", sectionTitleVariants()],
	["Prose", "text-base"],
	["Guidance", "text-sm text-muted-foreground"],
	["Control", "text-sm font-medium"],
	["Metadata", "text-xs text-muted-foreground"],
	["Code", "font-mono text-sm"],
] as const;

function Typography() {
	const [sample, setSample] = useState("A smaller change");
	const text = sample.trim() || "A smaller change";
	return (
		<section className="space-y-5">
			<h2 className="text-xl type-display">Typography</h2>
			<Field>
				<FieldLabel>Try your own text</FieldLabel>
				<Input value={sample} onValueChange={setSample} maxLength={100} />
			</Field>
			<dl className="divide-y border-y">
				{typeSamples.map(([label, style]) => (
					<div key={label} className="grid items-baseline gap-1 py-3 sm:grid-cols-[8rem_1fr]">
						<dt className="text-sm text-muted-foreground">{label}</dt>
						<dd className="min-w-0 wrap-anywhere">
							<span className={style}>{text}</span>
						</dd>
					</div>
				))}
			</dl>
		</section>
	);
}

function DesignGuide() {
	const [saved, setSaved] = useState(false);
	return (
		<main className="mx-auto max-w-5xl space-y-10 px-4 py-6 text-sm sm:px-8 sm:py-10">
			<GuideHeader page="foundations" />
			<section className="space-y-4">
				<div className="space-y-1">
					<h2 className="text-xl type-display">Where Ember belongs</h2>
					<p className="max-w-2xl text-pretty text-muted-foreground">
						Use ember for the main action, a selection or keyboard focus. Keep nearby actions
						neutral. Pair each status with an icon and words.
					</p>
				</div>
				<div className="grid items-center gap-6 rounded-xl border bg-card p-5 sm:grid-cols-2 sm:p-8">
					<div className="space-y-2">
						<p className="text-xs font-medium text-highlight">Personal practice</p>
						<h3 className="text-lg font-semibold">Explain a design decision</h3>
						<p className="max-w-sm text-pretty text-muted-foreground">
							Describe the trade-off in your next pull request. Give the reader one example.
						</p>
					</div>
					<div className="space-y-4">
						<Field orientation="horizontal">
							<Switch defaultChecked />
							<FieldLabel>Remind me next week</FieldLabel>
						</Field>
						<div className="flex flex-wrap gap-2">
							<Button onClick={() => setSaved(!saved)}>
								{saved ? (
									<>
										<CheckIcon aria-hidden />
										Undo save
									</>
								) : (
									"Save practice"
								)}
							</Button>
							<Popover>
								<PopoverTrigger render={<Button variant="outline" />}>Why this?</PopoverTrigger>
								<PopoverContent>
									<PopoverTitle>Make the reasoning visible</PopoverTitle>
									<PopoverDescription>
										Readers can judge a trade-off when they know which alternatives you considered.
									</PopoverDescription>
								</PopoverContent>
							</Popover>
						</div>
					</div>
				</div>
				<dl className="grid grid-cols-2 gap-4 md:grid-cols-5">
					{colors.map(([name, meaning, fill, sample]) => (
						<div key={name}>
							<dt>
								<span
									aria-hidden
									className={`mb-2 flex h-10 items-center justify-center rounded-md font-medium ${fill}`}
								>
									{sample}
								</span>
								<code className="font-mono text-xs wrap-anywhere">{name}</code>
							</dt>
							<dd className="text-xs text-muted-foreground">{meaning}</dd>
						</div>
					))}
				</dl>
				<div className="flex flex-wrap items-center gap-2 border-t pt-4">
					<h3 className="basis-full font-medium">Outcomes</h3>
					<Badge variant="success">
						<CircleCheckIcon aria-hidden />
						Passed
					</Badge>
					<Badge variant="warning">
						<TriangleAlertIcon aria-hidden />
						Warning
					</Badge>
					<Badge variant="destructive">
						<CircleAlertIcon aria-hidden />
						Failed
					</Badge>
				</div>
				<div className="space-y-2 border-t pt-4">
					<h3 className="font-medium">Chart series</h3>
					<p className="text-muted-foreground">
						Label each series. Use a status color only when the data describes an outcome.
					</p>
					<ul className="grid grid-cols-5 gap-2 md:gap-4">
						{chartColors.map((fill, index) => (
							<li key={fill}>
								<span aria-hidden className={`mb-1 block h-3 rounded-sm ${fill}`} />
								<code className="font-mono text-xs">chart-{index + 1}</code>
							</li>
						))}
					</ul>
				</div>
			</section>
			<div className="grid gap-10 md:grid-cols-2">
				<Typography />
				<section className="min-w-0 space-y-5">
					<h2 className="text-xl type-display">Spacing and corners</h2>
					<p className="text-muted-foreground">
						One step is 0.25 rem. Keep a label close to its control. Add space between groups before
						you add a divider.
					</p>
					<dl className="divide-y border-y">
						{spacing.map(([step, usage, width]) => (
							<div key={step} className="flex items-center gap-4 py-2">
								<dt className="flex w-20 shrink-0 items-center gap-3 font-mono text-xs tabular-nums">
									<span className="w-3">{step}</span>
									<span className={`h-3 rounded-xs bg-highlight ${width}`} />
								</dt>
								<dd>{usage}</dd>
							</div>
						))}
					</dl>
					<div className="flex flex-wrap justify-between gap-2">
						{corners.map(([name, radius]) => (
							<div key={name} className="text-center font-mono text-xs">
								<span
									className={`mb-2 block size-10 border border-input bg-muted sm:size-12 ${radius}`}
								/>
								{name}
							</div>
						))}
					</div>
				</section>
			</div>
			<FormStates />
			<section className="space-y-3">
				<h2 className="text-xl type-display">Concept icons</h2>
				<p className="text-muted-foreground">
					Import these names from{" "}
					<code className="wrap-anywhere">@/components/icons/concept-icons</code>. Use the same icon
					for a concept in navigation, tables and settings.
				</p>
				<ul className="grid gap-x-6 gap-y-3 sm:grid-cols-2 lg:grid-cols-3">
					{Object.entries(concepts).map(([name, Icon]) => (
						<li key={name} className="flex items-center gap-3">
							<Icon aria-hidden className="size-4 shrink-0" />
							<code className="text-sm">{name}</code>
						</li>
					))}
				</ul>
			</section>
			<section className="space-y-3">
				<h2 className="text-xl type-display">Motion and focus</h2>
				<Tabs>
					<TabsList aria-label="Interaction">
						<TabsTrigger value="press">Press</TabsTrigger>
						<TabsTrigger value="open">Open</TabsTrigger>
						<TabsTrigger value="keys">Keyboard</TabsTrigger>
					</TabsList>
					<TabsContent value="press">
						A checkbox mark enters in 120 ms. The tab marker moves to the next label in 150 ms.
					</TabsContent>
					<TabsContent value="open">
						Open “Why this?” above. The popover enters from its trigger in 150 ms and leaves in 100
						ms.
					</TabsContent>
					<TabsContent value="keys">
						Use Tab to find a control. Open the popover with Enter or close it with Escape. Both are
						immediate.
					</TabsContent>
				</Tabs>
				<p className="text-muted-foreground">
					With reduced motion, the marker moves immediately and the popover only fades.
				</p>
			</section>
		</main>
	);
}

// This gallery shows the relationship between the theme and multiple controls.
const meta = preview.meta({
	tags: ["!autodocs", "!dev"],
	parameters: { layout: "fullscreen" },
	render: () => <DesignGuide />,
});

export const Foundations = meta.story();
export const Narrow = meta.story({
	globals: { theme: "dark", viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		const save = canvas.getByRole("button", { name: "Save practice" });
		await expect(getComputedStyle(save).backgroundColor).toBe(themeColor(save, "primary"));
		await userEvent.click(save);
		await userEvent.click(canvas.getByRole("button", { name: "Undo save" }));
		const input = canvas.getByRole("textbox", { name: "Try your own text" });
		await userEvent.clear(input);
		await userEvent.paste("LongRepositoryNameWithoutSpacesForReview");
		await waitFor(async () =>
			expect(canvas.getAllByText("LongRepositoryNameWithoutSpacesForReview")).toHaveLength(
				typeSamples.length,
			),
		);
		const workspace = canvas.getByRole("textbox", { name: "Workspace name" });
		await userEvent.type(workspace, " team");
		await userEvent.click(canvas.getByRole("radio", { name: "Error" }));
		await expect(workspace).toHaveAccessibleDescription("This name is already in use.");
		await userEvent.click(canvas.getByRole("radio", { name: "Saving" }));
		await expect(canvas.getByRole("switch", { name: "Weekly summary" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		await userEvent.click(canvas.getByRole("radio", { name: "Disabled" }));
		await expect(workspace).toBeDisabled();
		await userEvent.click(canvas.getByRole("radio", { name: "Ready" }));
		await expect(workspace).toBeEnabled();
		await expect(workspace).toHaveValue("Studio team");
		await userEvent.clear(workspace);
		await userEvent.type(workspace, "Studio");
		await expectNoPageOverflow();
	},
});
