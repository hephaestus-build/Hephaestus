import { type ReactNode, useId } from "react";

import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldGroup,
	FieldLabel,
} from "@/components/ui/field";
import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { Spinner } from "@/components/ui/spinner";
import { Switch } from "@/components/ui/switch";
import { usePendingSpinner } from "@/lib/use-pending-spinner";

import type { ContactSetting, ContactSettingName, ContactSettings } from "./contact-settings";

/** Why the last save did not apply. `stale`: the settings changed elsewhere first, and these are the current ones. */
export type ContactSettingsSaveProblem = { kind: "stale" } | { kind: "failed"; error: unknown };

export type ContactSettingsSectionState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| {
			status: "ready";
			settings: ContactSettings;
			pending: boolean;
			saveProblem?: ContactSettingsSaveProblem;
			onChange: (name: ContactSettingName, value: string | boolean) => void;
			/** The setting follows the Hephaestus default again. */
			onReset: (name: ContactSettingName) => void;
	  };

export interface ContactSettingsSectionProps {
	state: ContactSettingsSectionState;
}

interface Option {
	value: string;
	label: string;
}

const INITIATIVES: readonly Option[] = [
	{ value: "ONLY_WHEN_AGREED", label: "Only when agreed" },
	{ value: "SOMETIMES", label: "Sometimes" },
	{ value: "OFTEN", label: "Often" },
];

const INITIATIVE_DETAIL: Record<string, string> = {
	ONLY_WHEN_AGREED: "None. Check-ins you agreed and results you asked for still notify you.",
	SOMETIMES: "At most one a day.",
	OFTEN: "At most three a day, at least three hours apart.",
};

const ROUTES: readonly Option[] = [
	{ value: "APP", label: "In Hephaestus" },
	{ value: "SLACK_DM", label: "Slack direct message" },
];

/** A value this release does not know still shows, with a name that claims nothing about it. */
function withValue(options: readonly Option[], value: string): readonly Option[] {
	return options.some((option) => option.value === value)
		? options
		: [...options, { value, label: "Another choice" }];
}

/**
 * When Hephaestus may start a message or notify the person, and where it reaches them. Each setting
 * shows whether it follows the Hephaestus default, and a chosen one can go back to the default.
 */
export function ContactSettingsSection({ state }: ContactSettingsSectionProps) {
	const id = useId();
	const showSpinner = usePendingSpinner(state.status === "ready" && state.pending);
	return (
		<section className="space-y-4" aria-labelledby={`${id}-heading`}>
			<div className="space-y-1">
				<div className="flex flex-wrap items-center gap-x-3 gap-y-1">
					<h2 id={`${id}-heading`} className="text-xl font-semibold">
						How Hephaestus contacts you
					</h2>
					<p role="status" className="flex items-center gap-2 text-sm text-muted-foreground">
						{showSpinner && (
							<>
								<Spinner />
								Saving…
							</>
						)}
					</p>
				</div>
				<p className="text-sm text-muted-foreground">
					These settings decide when Hephaestus may start a message or notify you. Answers to your
					own questions always come.
				</p>
			</div>
			{state.status === "loading" && <ContactSettingsSkeleton />}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load your contact settings"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && <ContactSettingsFields id={id} state={state} />}
		</section>
	);
}

function ContactSettingsFields({
	id,
	state,
}: {
	id: string;
	state: Extract<ContactSettingsSectionState, { status: "ready" }>;
}) {
	const { settings, pending, saveProblem, onChange, onReset } = state;
	const initiative = settings.initiative.value;
	return (
		<FieldGroup>
			<AlertRegion>
				{saveProblem?.kind === "stale" && (
					<Alert>
						<AlertTitle>Your contact settings changed somewhere else</AlertTitle>
						<AlertDescription>
							These are the current settings. Make your change again.
						</AlertDescription>
					</Alert>
				)}
			</AlertRegion>
			{saveProblem?.kind === "failed" && (
				<QueryErrorAlert title="Your change was not saved" error={saveProblem.error} />
			)}
			<SettingField
				id={`${id}-initiative`}
				label="Notifications about what Hephaestus noticed"
				description={`Hephaestus can tell you about something it noticed, such as a new problem. Its messages always wait for you in Hephaestus. ${INITIATIVE_DETAIL[initiative] ?? ""}`}
				setting={settings.initiative}
				disabled={pending}
				onReset={() => onReset("initiative")}
			>
				<SettingSelect
					id={`${id}-initiative`}
					options={withValue(INITIATIVES, initiative)}
					value={initiative}
					disabled={pending}
					onChange={(value) => onChange("initiative", value)}
				/>
			</SettingField>
			<SettingField
				id={`${id}-route`}
				label="Where Hephaestus reaches you"
				description="When Slack cannot take a message, it comes in Hephaestus."
				setting={settings.preferredRoute}
				disabled={pending}
				onReset={() => onReset("preferredRoute")}
			>
				<SettingSelect
					id={`${id}-route`}
					options={withValue(ROUTES, settings.preferredRoute.value)}
					value={settings.preferredRoute.value}
					disabled={pending}
					onChange={(value) => onChange("preferredRoute", value)}
				/>
			</SettingField>
			<SettingField
				id={`${id}-paused`}
				label="Pause Hephaestus"
				description="Hephaestus starts no message and skips your check-ins until you turn this off. A result you asked for still shows in Hephaestus, without a notification."
				setting={settings.paused}
				disabled={pending}
				onReset={() => onReset("paused")}
			>
				<SettingSwitch
					id={`${id}-paused`}
					checked={settings.paused.value}
					disabled={pending}
					onChange={(checked) => onChange("paused", checked)}
				/>
			</SettingField>
		</FieldGroup>
	);
}

interface SettingFieldProps {
	id: string;
	label: string;
	description: string;
	setting: ContactSetting<unknown>;
	disabled: boolean;
	onReset: () => void;
	children: ReactNode;
}

/** One setting: its name, whether it follows the default, and Use default once the person chose it. */
function SettingField({
	id,
	label,
	description,
	setting,
	disabled,
	onReset,
	children,
}: SettingFieldProps) {
	const chosen = !setting.isDefault;
	return (
		<Field orientation="responsive">
			<FieldContent>
				<div className="flex flex-wrap items-center gap-2">
					<FieldLabel htmlFor={id} id={`${id}-label`}>
						{label}
					</FieldLabel>
					{setting.isDefault && <Badge variant="muted">Default</Badge>}
				</div>
				<FieldDescription id={`${id}-description`}>{description}</FieldDescription>
				{chosen && (
					<div>
						<Button
							variant="quiet"
							size="xs"
							disabled={disabled}
							aria-label={`Use default for ${label}`}
							onClick={onReset}
						>
							Use default
						</Button>
					</div>
				)}
			</FieldContent>
			{children}
		</Field>
	);
}

function SettingSelect({
	id,
	options,
	value,
	disabled,
	onChange,
}: {
	id: string;
	options: readonly Option[];
	value: string;
	disabled: boolean;
	onChange: (value: string) => void;
}) {
	return (
		<Select
			items={options}
			value={value}
			disabled={disabled}
			onValueChange={(next) => {
				if (next !== value) {
					onChange(next);
				}
			}}
		>
			<SelectTrigger
				id={id}
				aria-describedby={`${id}-description`}
				className="w-full @md/field-group:w-56"
			>
				<SelectValue />
			</SelectTrigger>
			<SelectContent aria-labelledby={`${id}-label`}>
				{options.map((option) => (
					<SelectItem key={option.value} value={option.value}>
						{option.label}
					</SelectItem>
				))}
			</SelectContent>
		</Select>
	);
}

function SettingSwitch({
	id,
	checked,
	disabled,
	onChange,
}: {
	id: string;
	checked: boolean;
	disabled: boolean;
	onChange: (checked: boolean) => void;
}) {
	return (
		<Switch
			id={id}
			aria-describedby={`${id}-description`}
			checked={checked}
			disabled={disabled}
			aria-busy={disabled}
			onCheckedChange={(next, details) => {
				// The switch shows the saved value: it moves when the server has the change.
				details.cancel();
				onChange(next);
			}}
		/>
	);
}

/** Three settings in the shape they load into; it claims no value. */
function ContactSettingsSkeleton() {
	return (
		<div className="space-y-6" aria-hidden>
			{["initiative", "route", "paused"].map((key) => (
				<div key={key} className="flex items-center gap-4">
					<div className="flex-1 space-y-2">
						<Skeleton className="h-4 w-48" />
						<Skeleton className="h-8 w-full" />
					</div>
					<Skeleton className="h-8 w-24" />
				</div>
			))}
		</div>
	);
}
