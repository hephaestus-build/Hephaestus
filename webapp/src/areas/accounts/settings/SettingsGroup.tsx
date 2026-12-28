import { createContext, type ReactNode, type Ref, use, useEffect, useId, useRef } from "react";

import { mergeProps } from "@ui-sdk/react/primitive";
import { cn } from "cn";
import { sectionTitleVariants } from "@/components/patterns/page/Section";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { FOCUS_RING } from "@/components/ui/focus";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import type { SettingId } from "@/lib/commands/settings-pages";
import { rendersContent } from "@/lib/react-node";

/** The setting that the address names. `visit` differs for each request, also for the same setting. */
export const SettingsTargetContext = createContext<{ id: SettingId; visit: string } | undefined>(
	undefined,
);

/** Brings the setting into view when the address names it, in the pane that scrolls. */
export function useSettingInView(id: SettingId | undefined) {
	const target = use(SettingsTargetContext);
	const element = useRef<HTMLDivElement>(null);
	const visit = id !== undefined && target?.id === id ? target.visit : undefined;
	useEffect(() => {
		if (visit !== undefined) {
			element.current?.scrollIntoView({ block: "start" });
		}
	}, [visit]);
	return element;
}

export interface SettingsGroupProps {
	/** Ends the address of the group, such as `/settings/security#sessions`. */
	id?: SettingId;
	title: string;
	/** The group is the only one of its section, so the section's own title says it for sighted readers. */
	titleHidden?: boolean;
	/** Only where the rows leave a question open. */
	description?: ReactNode;
	/** One control for the whole group, at the end of its heading. */
	actions?: ReactNode;
	/** Receives focus when an action removes the control that had it. */
	headingRef?: Ref<HTMLHeadingElement>;
	busy?: boolean;
	/** What the reader must know before the rows, such as a failed read. */
	notice?: ReactNode;
	/** The rows are items of a list. A string names it, such as while it loads. */
	list?: boolean | string;
	/** `page` for a section of an admin page, where it is one of the page's own regions. */
	look?: "dialog" | "page";
	/** The rows. A line separates one from the next. */
	children?: ReactNode;
}

/** A heading and its rows, without a box around them. */
export function SettingsGroup({
	id,
	title,
	titleHidden = false,
	description,
	actions,
	headingRef,
	busy = false,
	notice,
	list = false,
	look = "dialog",
	children,
}: SettingsGroupProps) {
	const titleId = useId();
	const element = useSettingInView(id);
	const Heading = look === "page" ? "h2" : "h4";
	return (
		<section
			ref={element}
			id={id}
			aria-labelledby={titleId}
			aria-busy={busy}
			className="scroll-mt-4"
		>
			<div
				className={cn(
					"flex flex-wrap items-center justify-between gap-x-4 gap-y-1",
					!titleHidden && "min-h-8",
				)}
			>
				<Heading
					ref={headingRef}
					id={titleId}
					tabIndex={headingRef ? -1 : undefined}
					className={cn(
						"rounded-sm",
						titleHidden && "sr-only",
						look === "page" ? sectionTitleVariants({ size: "lg" }) : "text-base font-medium",
						FOCUS_RING,
					)}
				>
					{title}
				</Heading>
				{actions}
			</div>
			{rendersContent(description) && (
				<div className="max-w-prose text-sm text-pretty text-muted-foreground">{description}</div>
			)}
			{rendersContent(notice) && <div className="space-y-3 pt-2">{notice}</div>}
			{rendersContent(children) && (
				<div
					role={list === false ? undefined : "list"}
					aria-label={typeof list === "string" ? list : undefined}
					className="divide-y *:py-3"
				>
					{children}
				</div>
			)}
		</section>
	);
}

/** Rows that need no heading, because the name of the section already says what they are. */
export function SettingsRows({ children }: { children: ReactNode }) {
	return <div className="divide-y *:py-3 *:first:pt-0">{children}</div>;
}

export interface SettingsRowProps {
	/** Ends the address of the row, such as `/settings/general#theme`. */
	id?: SettingId;
	icon?: ReactNode;
	/** A heading element inside when the row names a region of its own. */
	label: ReactNode;
	/** Beside the label, such as "This device". */
	badge?: ReactNode;
	/** Only where the label is not enough. */
	description?: ReactNode;
	/** The control at the end of the row. */
	children?: ReactNode;
}

/** A row that is not one form control: something on the left, and at the end what you can do with it. */
export function SettingsRow({
	id,
	icon,
	label,
	badge,
	description,
	children,
	...props
}: SettingsRowProps & { role?: "listitem"; "aria-label"?: string; ref?: Ref<HTMLDivElement> }) {
	const element = useSettingInView(id);
	return (
		<div
			{...mergeProps({ ref: element }, props)}
			id={id}
			className="flex min-w-0 scroll-mt-4 flex-wrap items-center gap-x-4 gap-y-2 text-sm"
		>
			{rendersContent(icon) && (
				<span className="flex shrink-0 text-muted-foreground [&_svg]:size-4">{icon}</span>
			)}
			<div className="min-w-0 flex-1 basis-40 space-y-0.5">
				<div className="flex flex-wrap items-center gap-x-2 gap-y-1 font-medium wrap-anywhere">
					{label}
					{badge}
				</div>
				{rendersContent(description) && (
					<div className="max-w-prose text-pretty wrap-anywhere text-muted-foreground">
						{description}
					</div>
				)}
			</div>
			{rendersContent(children) && (
				<div className="ms-auto flex max-w-full flex-wrap items-center justify-end gap-2">
					{children}
				</div>
			)}
		</div>
	);
}

export interface SettingSwitchProps {
	id?: SettingId;
	label: string;
	/** What changes, only where the label is not enough. */
	description?: ReactNode;
	/** The saved value. */
	checked: boolean;
	/** Asks for the change. The switch moves when the saved value does. */
	onChange: (next: boolean) => void;
	/** The change is on its way. The switch keeps its focus. */
	pending?: boolean;
	disabled?: boolean;
	loading?: boolean;
	/** Text outside the row that also describes the switch. */
	"aria-describedby"?: string;
	/** Tells an assistant in the browser what the switch does, before it asks the person. */
	"data-agent-confirm"?: string;
	/** A choice that only the person makes (ADR 0170 decision 4). */
	"data-agent-hidden"?: boolean;
}

/** A setting that is on or off. */
export function SettingSwitch({
	id,
	label,
	description,
	checked,
	onChange,
	pending = false,
	disabled = false,
	loading = false,
	...props
}: SettingSwitchProps) {
	const element = useSettingInView(id);
	return (
		<div ref={element} id={id} className="scroll-mt-4">
			<Field orientation="horizontal" disabled={disabled}>
				<FieldContent>
					<FieldLabel>{label}</FieldLabel>
					{rendersContent(description) && (
						<FieldDescription className="max-w-prose">{description}</FieldDescription>
					)}
				</FieldContent>
				<Switch
					{...props}
					checked={checked}
					onCheckedChange={(next, details) => {
						details.cancel();
						onChange(next);
					}}
					disabled={disabled || loading}
					pending={pending}
					aria-busy={loading || pending}
				/>
			</Field>
		</div>
	);
}

/** Holds the place of a setting while its value loads. */
export function SettingSkeleton({ id }: { id?: SettingId }) {
	return (
		<SettingsRow
			id={id}
			label={<Skeleton className="h-4 w-40 max-w-full" />}
			description={<Skeleton className="h-4 w-72 max-w-full" />}
		>
			<Skeleton className="h-5 w-8" />
		</SettingsRow>
	);
}
