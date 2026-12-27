import { useState } from "react";

import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import {
	DropdownMenu,
	DropdownMenuTrigger,
	DropdownMenuContent,
	DropdownMenuItem,
} from "@/components/ui/dropdown-menu";
import { Field, FieldLabel, FieldError, FieldDescription } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { NumberInput, NumberInputControl } from "@/components/ui/number-input";
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import {
	Select,
	SelectContent,
	SelectTrigger,
	SelectValue,
	SelectItem,
} from "@/components/ui/select";
import { Switch } from "@/components/ui/switch";
import { Textarea } from "@/components/ui/textarea";

const modes = [
	{ value: "private", label: "Only me" },
	{ value: "team", label: "Project members" },
	{ value: "all", label: "All members of the software engineering workspace" },
];

export function FormStates() {
	const [state, setState] = useState<string | null>("ready");
	const disabled = state === "disabled";
	const pending = state === "saving";
	const invalid = state === "error";
	return (
		<section className="space-y-6">
			<header className="flex flex-wrap items-center justify-between gap-4 border-b pb-5">
				<div className="space-y-1">
					<h2 className="type-display text-xl">Form states</h2>
					<p className="text-sm text-muted-foreground">
						Edit the name, then switch states. Your draft stays in place.
					</p>
				</div>
				<SegmentedControl aria-label="Preview state" value={state} onValueChange={setState}>
					<SegmentedControlItem value="ready">Ready</SegmentedControlItem>
					<SegmentedControlItem value="saving">Saving</SegmentedControlItem>
					<SegmentedControlItem value="error">Error</SegmentedControlItem>
					<SegmentedControlItem value="disabled">Disabled</SegmentedControlItem>
				</SegmentedControl>
			</header>
			<div className="grid gap-8 md:grid-cols-2 md:gap-12">
				<section className="min-w-0 space-y-5">
					<h3 className="text-base font-semibold">Text and numbers</h3>
					<Field invalid={invalid} disabled={disabled}>
						<FieldLabel>Workspace name</FieldLabel>
						<Input defaultValue="Studio" readOnly={pending} />
						{invalid ? (
							<FieldError match>This name is already in use.</FieldError>
						) : (
							<FieldDescription>Members see this name in the sidebar.</FieldDescription>
						)}
					</Field>
					<Field disabled={disabled}>
						<FieldLabel>Daily review limit</FieldLabel>
						<NumberInput defaultValue={5} min={1} readOnly={pending}>
							<NumberInputControl />
						</NumberInput>
					</Field>
					<Field disabled={disabled}>
						<FieldLabel>Review instructions</FieldLabel>
						<Textarea defaultValue="Explain what changed and why." readOnly={pending} />
					</Field>
				</section>
				<section className="min-w-0 space-y-5">
					<h3 className="text-base font-semibold">Choices and actions</h3>
					<Field>
						<FieldLabel>Who can see the plan?</FieldLabel>
						<Select items={modes} defaultValue="team" disabled={disabled}>
							<SelectTrigger pending={pending}>
								<SelectValue />
							</SelectTrigger>
							<SelectContent aria-label="Plan visibility">
								{modes.map(({ label, value }) => (
									<SelectItem key={value} value={value}>
										{label}
									</SelectItem>
								))}
							</SelectContent>
						</Select>
					</Field>
					<Field orientation="horizontal">
						<FieldLabel>Weekly summary</FieldLabel>
						<Switch defaultChecked disabled={disabled} pending={pending} />
					</Field>
					<Field orientation="horizontal">
						<Checkbox disabled={disabled} readOnly={pending} />
						<FieldLabel>Include archived repositories</FieldLabel>
					</Field>
					<div className="flex flex-wrap gap-2 border-t pt-5">
						<Button disabled={disabled} pending={pending} onClick={() => setState("saving")}>
							{pending ? "Saving…" : "Save changes"}
						</Button>
						<DropdownMenu>
							<DropdownMenuTrigger
								disabled={disabled || pending}
								render={<Button variant="outline" />}
							>
								More actions
							</DropdownMenuTrigger>
							<DropdownMenuContent>
								<DropdownMenuItem onSelect={() => setState("error")}>
									Show a validation error
								</DropdownMenuItem>
								<DropdownMenuItem onSelect={() => setState("disabled")}>
									Disable controls
								</DropdownMenuItem>
							</DropdownMenuContent>
						</DropdownMenu>
					</div>
				</section>
			</div>
		</section>
	);
}
