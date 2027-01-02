import { type ComponentProps, type ReactNode, useId } from "react";

import { cn } from "cn";
import { Badge } from "@/components/ui/badge";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { Switch } from "@/components/ui/switch";
import { rendersContent } from "@/lib/react-node";

import { CONTROL, LINE, ROW, SettingMedia, type SettingTextProps, TEXT } from "./setting-parts";

// A field needs more width than a button, also on the narrowest phone.
const BESIDE_FIELD = "flex-[9999_1_12rem]";
const FIELD_CONTROL =
	"[&>:first-child:not([role=switch],[role=checkbox],[role=radiogroup])]:w-56 [&>:first-child:not([role=switch],[role=checkbox],[role=radiogroup])]:min-w-0 [&>:first-child:not([role=switch],[role=checkbox],[role=radiogroup])]:flex-auto";

export interface SettingFieldProps
	extends Omit<ComponentProps<typeof Field>, "children" | "orientation">, SettingTextProps {
	label: string;
	/** One control, such as `Input` or `SelectTrigger`, and the button that saves it. */
	children: ReactNode;
}

/**
 * One setting with one form control: the label names the control, and the description and the error describe it.
 *
 * **Use it** as a row of a `SettingGroup`, for an input or a select that saves on its own.
 * **Not for** a setting that is on or off: use `SettingSwitch`. Not for a row with a button and no control: use `SettingRow`. Not for a form with one Save for several fields: use `Field` in a `FieldGroup`.
 *
 * The control stands beside its text and moves below it on a narrow row. A failed save shows its reason
 * under the setting, and the control stays usable.
 */
export function SettingField({
	media,
	label,
	badge,
	description,
	error,
	className,
	children,
	...props
}: SettingFieldProps) {
	const failed = rendersContent(error);
	return (
		<Field
			orientation="horizontal"
			invalid={failed ? true : undefined}
			invalidTint="error"
			className={cn(ROW, className)}
			{...props}
		>
			<SettingMedia>{media}</SettingMedia>
			<div className={LINE}>
				<div className={cn(TEXT, BESIDE_FIELD)}>
					<div className="flex flex-wrap items-center gap-x-2 gap-y-1">
						<FieldLabel className="leading-5">{label}</FieldLabel>
						{badge}
					</div>
					{rendersContent(description) && (
						<FieldDescription render={<div />} className="mt-0! max-w-prose leading-5 text-pretty">
							{description}
						</FieldDescription>
					)}
					{failed && (
						<FieldError match role="alert">
							{error}
						</FieldError>
					)}
				</div>
				<div className={cn(CONTROL, FIELD_CONTROL)}>{children}</div>
			</div>
		</Field>
	);
}

export interface SettingSwitchProps
	extends
		Omit<SettingFieldProps, "children" | "onChange">,
		Pick<ComponentProps<typeof Switch>, "aria-describedby" | "readOnly"> {
	/** The saved value. */
	checked: boolean;
	/** Asks for the change. The switch moves when the saved value does. */
	onChange: (next: boolean) => void;
	/** The change is on its way. The switch keeps its focus. */
	pending?: boolean;
	/** The saved value is not known yet. */
	loading?: boolean;
	/**
	 * A higher level turned this off, in a few words such as "Off for the organization". They stand
	 * beside the switch and describe it. The switch keeps its own value without the active colour,
	 * and can change it. Say in `description` who can turn the higher level on.
	 */
	offAbove?: string;
	/** Tells an assistant in the browser what the switch does, before it asks the person. */
	"data-agent-confirm"?: string;
	/** A choice that only the person makes (ADR 0170 decision 4). */
	"data-agent-hidden"?: boolean;
}

/** A setting that is on or off. */
export function SettingSwitch({
	checked,
	onChange,
	pending = false,
	loading = false,
	offAbove,
	disabled = false,
	readOnly,
	"aria-label": label,
	"aria-describedby": describedBy,
	"data-agent-confirm": agentConfirm,
	"data-agent-hidden": agentHidden,
	...props
}: SettingSwitchProps) {
	const offAboveId = useId();
	return (
		<SettingField disabled={disabled} {...props}>
			<Switch
				aria-label={label}
				aria-describedby={offAbove === undefined ? describedBy : cn(describedBy, offAboveId)}
				muted={offAbove !== undefined}
				data-agent-confirm={agentConfirm}
				data-agent-hidden={agentHidden}
				checked={checked}
				onCheckedChange={(next, details) => {
					details.cancel();
					onChange(next);
				}}
				disabled={disabled || loading}
				readOnly={readOnly}
				pending={pending}
				aria-busy={loading || pending}
			/>
			{/* After the switch, which stays the first child that the field measures. It stands before it. */}
			{offAbove !== undefined && (
				<Badge id={offAboveId} variant="outline" className="order-first">
					{offAbove}
				</Badge>
			)}
		</SettingField>
	);
}
