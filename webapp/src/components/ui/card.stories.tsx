import { ArrowUpRightIcon, CalendarDaysIcon, MailIcon } from "lucide-react";
import { useId, useState, type ComponentProps } from "react";
import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { primitiveDocs } from "@/stories/story-groups";

import { Button } from "@/components/ui/button";
import {
	Card,
	CardAction,
	CardContent,
	CardDescription,
	CardFooter,
	CardHeader,
	CardTitle,
} from "@/components/ui/card";
import { Switch } from "@/components/ui/switch";
import { paintedLayers, expectFocusRing } from "@/stories/focus";
import { expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: Card,
	subcomponents: { CardAction, CardContent, CardDescription, CardFooter, CardHeader, CardTitle },
	args: { size: "default", variant: "default" },
	argTypes: {
		size: { control: "inline-radio", options: ["sm", "default"] },
		variant: { control: "inline-radio", options: ["default", "muted"] },
	},
	parameters: { controls: { include: ["size", "variant"] }, layout: "padded" },
	decorators: [
		(Story) => (
			<div className="mx-auto w-full max-w-md">
				<Story />
			</div>
		),
	],
});

function PracticeReminder(props: ComponentProps<typeof Card>) {
	const [enabled, setEnabled] = useState(true);
	const [day, setDay] = useState("Monday");
	const id = useId();
	return (
		<Card {...props} render={<section />} aria-labelledby={id}>
			<CardHeader>
				<CardTitle id={id} render={<h2>Practice reminder</h2>} />
				<CardDescription>Set aside time each week to review your recent work.</CardDescription>
				<CardAction>
					<Switch checked={enabled} onCheckedChange={setEnabled} aria-labelledby={id} />
				</CardAction>
			</CardHeader>
			<CardContent>
				<div className="flex items-center gap-2">
					<CalendarDaysIcon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
					<span aria-live="polite">{enabled ? `Every ${day} at 9 am` : "Reminders are off"}</span>
				</div>
			</CardContent>
			<CardFooter>
				<Button
					size="sm"
					variant="outline"
					disabled={!enabled}
					onClick={() => setDay(day === "Monday" ? "Friday" : "Monday")}
				>
					Move to {day === "Monday" ? "Friday" : "Monday"}
				</Button>
			</CardFooter>
		</Card>
	);
}

/** A single setting owns its schedule and action. Switch it off and on to check that the day stays selected. */
export const Summary = meta.story({
	render: (args) => <PracticeReminder {...args} />,
	play: async ({ canvas, userEvent }) => {
		const card = canvas.getByRole("region", { name: "Practice reminder" });
		await expect(paintedLayers(getComputedStyle(card).boxShadow)).toEqual([]);
		await expect(getComputedStyle(card).borderTopWidth).toBe("1px");
		const heading = within(card).getByRole("heading", { level: 2 });
		const toggle = within(card).getByRole("switch", { name: "Practice reminder" });
		const action = within(card).getByRole("button", { name: "Move to Friday" });
		const description = within(card).getByText(
			"Set aside time each week to review your recent work.",
		);
		await expect(description.getBoundingClientRect().left).toBe(
			heading.getBoundingClientRect().left,
		);
		await expect(toggle.getBoundingClientRect().top).toBeLessThan(
			heading.getBoundingClientRect().bottom,
		);
		await expect(heading.getBoundingClientRect().left).toBeCloseTo(
			action.getBoundingClientRect().left,
		);
		await userEvent.click(action);
		await expect(canvas.getByText("Every Friday at 9 am")).toBeVisible();
		await userEvent.click(toggle);
		await expect(action).toBeDisabled();
		await expect(canvas.getByText("Reminders are off")).toBeVisible();
		await userEvent.keyboard(" ");
		await expect(toggle).toBeChecked();
		await expect(canvas.getByText("Every Friday at 9 am")).toBeVisible();
		await expect(action).toBeEnabled();
	},
});

/** One destination, one tab stop. The whole card links to the timeline examples. */
export const Linked = meta.story({
	parameters: { controls: { include: ["size"] } },
	args: { variant: "interactive" },
	render: (args) => (
		<Card {...args} render={<a href={primitiveDocs("timeline")} target="_top" />}>
			<CardHeader>
				<CardTitle render={<h2>Timeline</h2>} />
				<CardDescription>Explore dated events, milestones and activity feeds.</CardDescription>
				<CardAction>
					<ArrowUpRightIcon aria-hidden className="size-5 text-muted-foreground" />
				</CardAction>
			</CardHeader>
		</Card>
	),
	play: async ({ canvas, userEvent }) => {
		const link = canvas.getByRole("link", { name: /Timeline/u });
		await userEvent.tab();
		await expectFocusRing(link);
		await expect(link).toHaveAttribute("href", primitiveDocs("timeline"));
		await expect(within(link).queryByRole("button")).toBeNull();
	},
});

/** A compact summary keeps the control at the inline end in a right-to-left layout. */
export const CompactWithAction = meta.story({
	args: { size: "sm", variant: "muted", dir: "rtl", lang: "ar" },
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<Card {...args}>
			<CardHeader band>
				<CardTitle render={<h3>التذكير الأسبوعي</h3>} />
				<CardAction>
					<Switch size="sm" aria-label="التذكير الأسبوعي" defaultChecked />
				</CardAction>
			</CardHeader>
			<CardContent>كل يوم اثنين الساعة التاسعة صباحًا</CardContent>
		</Card>
	),
	play: async ({ canvas, userEvent }) => {
		const heading = canvas.getByRole("heading", { level: 3 });
		const action = canvas.getByRole("switch", { name: "التذكير الأسبوعي" });
		await expect(action.getBoundingClientRect().right).toBeLessThanOrEqual(
			heading.getBoundingClientRect().left,
		);
		await userEvent.tab();
		await expect(action).toHaveFocus();
		await expectNoPageOverflow();
	},
});

/** A dashed outline marks a space to fill. The destructive outline accompanies an explicit warning. */
export const Outlines = meta.story({
	parameters: { controls: { include: ["size"] } },
	render: ({ size }) => (
		<div className="space-y-5">
			<Card size={size} variant="dashed">
				<CardHeader>
					<CardTitle render={<h2>Add a contact address</h2>} />
					<CardDescription>Choose where to receive workspace invitations.</CardDescription>
					<CardAction>
						<MailIcon aria-hidden className="size-5 text-muted-foreground" />
					</CardAction>
				</CardHeader>
			</Card>
			<Card size={size} variant="destructive">
				<CardHeader>
					<CardTitle render={<h2>Delete workspace</h2>} />
					<CardDescription>
						Everyone in this workspace will lose access. You cannot undo this action.
					</CardDescription>
				</CardHeader>
			</Card>
		</div>
	),
});

/** A long repository name wraps before it reaches the control. */
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<Card {...args}>
			<CardHeader>
				<CardTitle render={<h2>workspace/platform-integration-tests</h2>} />
				<CardDescription>Receive notifications for new pull requests.</CardDescription>
				<CardAction>
					<Switch aria-label="Pull request notifications" />
				</CardAction>
			</CardHeader>
		</Card>
	),
	play: async ({ canvas }) => {
		const title = canvas.getByRole("heading");
		const control = canvas.getByRole("switch");
		await expect(title.getBoundingClientRect().right).toBeLessThanOrEqual(
			control.getBoundingClientRect().left,
		);
		await expect(title.scrollWidth).toBeLessThanOrEqual(title.clientWidth + 1);
		await expectNoPageOverflow();
	},
});

export const DarkMode = meta.story({
	...Summary.input,
	globals: { theme: "dark", viewport: { value: "reflow" } },
});
