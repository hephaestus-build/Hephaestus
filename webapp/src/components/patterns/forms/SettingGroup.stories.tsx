import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { GitHubIcon, SlackIcon } from "@/components/icons/brand";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Stateful } from "@/stories/stateful";

import {
	SettingField,
	SettingGroup,
	SettingRow,
	SettingSkeleton,
	SettingSwitch,
} from "./SettingGroup";

const onChange = fn();

const DAYS = [
	{ value: "monday", label: "Monday" },
	{ value: "friday", label: "Friday" },
];

const meta = preview.meta({
	component: SettingGroup,
	subcomponents: { SettingRow, SettingField, SettingSwitch, SettingSkeleton },
	parameters: { layout: "padded" },
	args: {
		title: "Reminders",
		children: (
			<>
				<Stateful<boolean> initial>
					{(checked, setChecked) => (
						<SettingSwitch
							label="Weekly email"
							description="A short list of what is open."
							checked={checked}
							onChange={(next) => {
								onChange(next);
								setChecked(next);
							}}
						/>
					)}
				</Stateful>
				<SettingField label="Day">
					<Select items={DAYS} defaultValue="monday">
						<SelectTrigger>
							<SelectValue />
						</SelectTrigger>
						<SelectContent aria-label="Day" />
					</Select>
				</SettingField>
				<SettingField label="Reply address" description="People see it when they answer an email.">
					<Input type="email" defaultValue="team@example.org" />
					<Button variant="outline">Save</Button>
				</SettingField>
				<SettingRow
					label="Test email"
					description={
						<>
							Last sent 2 hours ago.{" "}
							<InlineLink tone="prose" href="#log">
								See the log
							</InlineLink>
						</>
					}
				>
					<Button variant="outline">Send</Button>
				</SettingRow>
			</>
		),
	},
});

/** Every control ends at the same edge. The switch moves when the saved value does. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const control = canvas.getByRole("switch", { name: "Weekly email" });
		await expect(control).toHaveAccessibleDescription("A short list of what is open.");
		await userEvent.click(canvas.getByText("Weekly email"));
		await expect(onChange).toHaveBeenCalledWith(false);
		await expect(control).not.toBeChecked();

		const edges = [
			control,
			canvas.getByRole("combobox", { name: "Day" }),
			canvas.getByRole("button", { name: "Save" }),
			canvas.getByRole("button", { name: "Send" }),
		].map((element) => Math.round(element.getBoundingClientRect().right));
		await expect(new Set(edges).size).toBe(1);
	},
});

/** Records of one kind. A mark names the source, and a state stands before the action. */
export const Records = meta.story({
	args: {
		title: "Connections",
		description: "Hephaestus reads work from these places.",
		actions: <Button variant="outline">Connect</Button>,
		list: true,
		children: (
			<>
				<SettingRow
					role="listitem"
					media={<GitHubIcon />}
					label="GitHub"
					badge={<Badge variant="secondary">12 repositories</Badge>}
					description="Last read 4 minutes ago."
				>
					<span className="text-muted-foreground">Connected</span>
					<Button variant="outline">Manage</Button>
				</SettingRow>
				<SettingRow
					role="listitem"
					media={<SlackIcon />}
					label="Slack"
					error="Slack refused the last request. Connect it again."
				>
					<Button variant="outline">Connect again</Button>
				</SettingRow>
			</>
		),
	},
	play: async ({ canvas }) => {
		const list = canvas.getByRole("list");
		await expect(within(list).getAllByRole("listitem")).toHaveLength(2);
		await expect(within(list).getByRole("alert")).toHaveTextContent("Slack refused");
	},
});

/** On the narrowest phone, an action that does not fit starts at the edge of the text, not of the mark. */
export const RecordsOnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: Records.input.args,
	play: async ({ canvas }) => {
		const text = canvas.getByText("Last read 4 minutes ago.").getBoundingClientRect();
		const state = canvas.getByText("Connected").getBoundingClientRect();
		await expect(state.top).toBeGreaterThan(text.bottom);
		await expect(state.left).toBe(text.left);
	},
});

/** The tab already names the group, so its rows start at once. */
export const TitleHidden = meta.story({
	args: { titleHidden: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Reminders" })).toBeVisible();
	},
});

export const Loading = meta.story({
	render: ({ title }) => (
		<SettingGroup title={title} aria-busy>
			<SettingSkeleton />
			<SettingSwitch
				label="Weekly email"
				description="A short list of what is open."
				checked={false}
				loading
				onChange={onChange}
			/>
		</SettingGroup>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Weekly email" })).toBeDisabled();
	},
});

/** The control stays usable. The reason stands under the setting that failed. */
export const SaveFailed = meta.story({
	render: ({ title }) => (
		<SettingGroup title={title}>
			<SettingField label="Reply address" error="We could not save the address. Try again.">
				<Input type="email" defaultValue="team@example.org" />
				<Button variant="outline">Save</Button>
			</SettingField>
		</SettingGroup>
	),
	play: async ({ canvas }) => {
		const field = canvas.getByRole("textbox", { name: "Reply address" });
		await expect(field).toBeInvalid();
		await expect(field).toHaveAccessibleDescription("We could not save the address. Try again.");
	},
});

export const DarkMode = meta.story({ globals: { theme: "dark" } });

/** A switch keeps its place. A field moves below its text and fills the row. */
export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas }) => {
		const toggle = canvas.getByRole("switch", { name: "Weekly email" });
		const label = canvas.getByText("Weekly email");
		await expect(toggle.getBoundingClientRect().left).toBeGreaterThan(
			label.getBoundingClientRect().right,
		);
		const dayLabel = canvas.getByText("Day").getBoundingClientRect();
		const day = canvas.getByRole("combobox", { name: "Day" }).getBoundingClientRect();
		await expect(day.top).toBeGreaterThan(dayLabel.bottom);
		await expect(Math.round(day.left)).toBe(Math.round(dayLabel.left));
	},
});

/** Words as long as the ones a translation brings. Nothing is cut and nothing leaves the row. */
export const LongWords = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		title: "Benachrichtigungseinstellungen",
		children: (
			<>
				<SettingSwitch
					label="Zusammenfassungsbenachrichtigungen"
					description="Arbeitsbereichsadministratorinnen erhalten eine wöchentliche Übersicht."
					checked
					onChange={onChange}
				/>
				<SettingRow label="Verbindungsberechtigungen">
					<Button variant="outline">Berechtigungen zurücksetzen</Button>
				</SettingRow>
			</>
		),
	},
	play: async ({ canvasElement }) => {
		await expect(canvasElement.scrollWidth).toBeLessThanOrEqual(canvasElement.clientWidth);
	},
});
