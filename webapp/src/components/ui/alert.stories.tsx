import { CircleAlertIcon, CircleCheckIcon, InfoIcon, TriangleAlertIcon } from "lucide-react";
import { type ComponentProps, type ReactNode, useState } from "react";
import { expect, within, fn } from "storybook/test";
import preview from "#.storybook/preview";

import {
	AlertAction,
	Alert,
	AlertDescription,
	AlertRegion,
	AlertTitle,
} from "@/components/ui/alert";
import { Button } from "@/components/ui/button";

const retryReviews = fn();

const messages = {
	default: (
		<>
			<InfoIcon aria-hidden />
			<AlertTitle>Only you can see this draft</AlertTitle>
			<AlertDescription>You can edit it before you share it.</AlertDescription>
		</>
	),
	warning: (
		<>
			<TriangleAlertIcon aria-hidden />
			<AlertTitle>Reviews are paused</AlertTitle>
			<AlertDescription>The workspace has used its monthly budget.</AlertDescription>
		</>
	),
	success: (
		<>
			<CircleCheckIcon aria-hidden />
			<AlertTitle>Reviews resumed</AlertTitle>
			<AlertDescription>The workspace has a new monthly budget.</AlertDescription>
		</>
	),
	destructive: (
		<>
			<CircleAlertIcon aria-hidden />
			<AlertTitle>We could not save your draft</AlertTitle>
			<AlertDescription>Check your connection and try again.</AlertDescription>
		</>
	),
} satisfies Record<NonNullable<ComponentProps<typeof Alert>["variant"]>, ReactNode>;

const meta = preview.meta({
	component: Alert,
	subcomponents: { AlertAction, AlertDescription, AlertRegion, AlertTitle },
	parameters: { controls: { include: ["variant", "urgent"] }, layout: "padded" },
	decorators: [
		(Story) => (
			<div className="mx-auto max-w-xl">
				<Story />
			</div>
		),
	],
	argTypes: {
		variant: { control: "inline-radio", options: Object.keys(messages) },
		urgent: {
			control: "boolean",
			description:
				"Interrupt the reader immediately. By default only a destructive alert interrupts.",
		},
	},
	render: (args) => <Alert {...args}>{messages[args.variant ?? "default"]}</Alert>,
	args: {
		variant: "default",
	},
});

/** Part of the page: no role, so a screen reader reads it in order and is not interrupted. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("alert")).toBeNull();
		await expect(canvas.queryByRole("status")).toBeNull();
	},
});

export const Warning = meta.story({
	args: {
		variant: "warning",
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("alert")).toBeNull();
	},
});

export const Success = meta.story({
	args: {
		variant: "success",
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("alert")).toBeNull();
	},
});

/** A destructive alert interrupts. */
export const Destructive = meta.story({
	args: {
		variant: "destructive",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not save your draft");
	},
});

function ReminderAlert({ variant }: Pick<ComponentProps<typeof Alert>, "variant">) {
	const [paused, setPaused] = useState(true);
	return (
		<Alert variant={paused ? variant : "success"}>
			{paused ? <TriangleAlertIcon aria-hidden /> : <CircleCheckIcon aria-hidden />}
			<AlertTitle role="status">{paused ? "Reminders paused" : "Reminders resumed"}</AlertTitle>
			<AlertDescription>
				{paused
					? "Your weekly schedule is still saved."
					: "Your next reminder is on Monday at 9 am."}
			</AlertDescription>
			<AlertAction>
				<Button size="sm" variant="outline" onClick={() => setPaused(!paused)}>
					{paused ? "Resume" : "Pause"}
				</Button>
			</AlertAction>
		</Alert>
	);
}

/** Pause and resume reminders. Focus stays on the action while the outcome changes. */
export const WithAction = meta.story({
	args: { variant: "warning" },
	parameters: { controls: { include: ["variant"] } },
	render: ({ variant }) => <ReminderAlert variant={variant} />,
	play: async ({ canvas, userEvent }) => {
		const action = canvas.getByRole("button", { name: "Resume" });
		const outcome = canvas.getByRole("status");
		await expect(action.getBoundingClientRect().left).toBeGreaterThan(
			outcome.getBoundingClientRect().right,
		);
		await userEvent.tab();
		await userEvent.keyboard("{Enter}");
		await expect(outcome).toHaveTextContent("Reminders resumed");
		await expect(action).toHaveFocus();
		await expect(action).toHaveAccessibleName("Pause");
		await userEvent.keyboard(" ");
		await expect(outcome).toHaveTextContent("Reminders paused");
		await expect(action).toHaveFocus();
	},
});

function RegionWithToggle({
	priority,
	variant,
}: {
	priority?: "polite" | "assertive";
	variant: ComponentProps<typeof Alert>["variant"];
}) {
	const [shown, setShown] = useState(false);
	return (
		<div className="flex flex-col gap-4">
			<AlertRegion priority={priority}>
				{shown && (
					<Alert variant={variant}>
						<AlertTitle>This removes your current workspace</AlertTitle>
					</Alert>
				)}
			</AlertRegion>
			<Button className="self-start" onClick={() => setShown((value) => !value)}>
				{shown ? "Hide" : "Show"} the warning
			</Button>
		</div>
	);
}

/**
 * The region is in the page before its message, so a screen reader announces the text that arrives
 * in it. Empty, it takes no space. The alert inside has no role of its own.
 */
export const InARegion = meta.story({
	parameters: { controls: { include: ["variant"] } },
	args: { variant: "destructive" },
	render: ({ variant }) => <RegionWithToggle variant={variant} />,
	play: async ({ canvas, canvasElement, userEvent }) => {
		const region = canvas.getByRole("status");
		await expect(region).toBeEmptyDOMElement();
		await expect(region.getBoundingClientRect().height).toBeLessThanOrEqual(1);
		const button = canvas.getByRole("button", { name: "Show the warning" });
		const { top } = button.getBoundingClientRect();
		await expect(top - canvasElement.getBoundingClientRect().top).toBeLessThan(40);

		await userEvent.click(button);
		await expect(canvas.getByRole("status")).toBe(region);
		await expect(region).toHaveTextContent("This removes your current workspace");
		await expect(within(region).queryByRole("alert")).toBeNull();
		await expect(region.getBoundingClientRect().height).toBeGreaterThan(1);

		await userEvent.click(canvas.getByRole("button", { name: "Hide the warning" }));
		await expect(canvas.getByRole("status")).toBe(region);
		await expect(region).toBeEmptyDOMElement();
	},
});

/** An assertive region interrupts the screen reader when its message arrives. */
export const AssertiveRegion = meta.story({
	parameters: { controls: { include: ["variant"] } },
	args: { variant: "destructive" },
	render: ({ variant }) => <RegionWithToggle variant={variant} priority="assertive" />,
	play: async ({ canvas, userEvent }) => {
		const region = canvas.getByRole("alert");
		await expect(region).toBeEmptyDOMElement();
		await userEvent.click(canvas.getByRole("button", { name: "Show the warning" }));
		await expect(canvas.getAllByRole("alert")).toEqual([region]);
		await expect(region).toHaveTextContent("This removes your current workspace");
	},
});

export const DarkMode = meta.story({
	...Destructive.input,
	globals: { theme: "dark", viewport: { value: "reflow" } },
});

/** A long action fits below the text in a narrow panel, even on a wide page. */
export const Retry = meta.story({
	args: { variant: "warning", urgent: true, dir: "rtl", lang: "ar" },
	render: (args) => (
		<div className="max-w-64">
			<Alert {...args}>
				<CircleAlertIcon aria-hidden />
				<AlertTitle>تعذر تحميل المراجعات</AlertTitle>
				<AlertDescription>تحقق من اتصالك بالإنترنت.</AlertDescription>
				<AlertAction>
					<Button variant="outline" size="sm" onClick={retryReviews}>
						إعادة تحميل المراجعات
					</Button>
				</AlertAction>
			</Alert>
		</div>
	),
	play: async ({ canvas, userEvent }) => {
		const alert = canvas.getByRole("alert");
		const retry = within(alert).getByRole("button");
		const description = within(alert).getByText("تحقق من اتصالك بالإنترنت.");
		await expect(retry.getBoundingClientRect().top).toBeGreaterThanOrEqual(
			description.getBoundingClientRect().bottom,
		);
		await expect(alert.scrollWidth).toBeLessThanOrEqual(alert.clientWidth + 1);
		await userEvent.tab();
		await expect(retry).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(retryReviews).toHaveBeenCalledOnce();
	},
});
