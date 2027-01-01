import { createContext, type ReactElement, type ReactNode, use, useEffect, useRef } from "react";

import { ArrivalHighlight } from "@/components/patterns/details/ArrivalHighlight";
import {
	SettingField as SettingFieldPattern,
	type SettingFieldProps as SettingFieldPatternProps,
	SettingSwitch as SettingSwitchPattern,
	type SettingSwitchProps as SettingSwitchPatternProps,
} from "@/components/patterns/forms/SettingField";
import {
	SettingGroup,
	type SettingGroupProps,
	SettingRow,
	type SettingRowProps,
	SettingSkeleton as SettingSkeletonPattern,
} from "@/components/patterns/forms/SettingGroup";
import type { SettingId } from "@/domain/navigation/settings-pages";

/** The setting that the address names. `visit` differs for each request, also for the same setting. */
export const SettingsTargetContext = createContext<{ id: SettingId; visit: string } | undefined>(
	undefined,
);

/** Brings the setting into view when the address names it, in the pane that scrolls. */
function SettingTarget({ id, children }: { id?: SettingId; children: ReactElement }) {
	const target = use(SettingsTargetContext);
	const element = useRef<HTMLDivElement>(null);
	const visit = id !== undefined && target?.id === id ? target.visit : undefined;
	useEffect(() => {
		if (visit !== undefined) {
			element.current?.scrollIntoView({ block: "start" });
		}
	}, [visit]);
	if (id === undefined) {
		return children;
	}
	return (
		<div ref={element} id={id} className="relative min-w-0 scroll-mt-4">
			{visit !== undefined && (
				<span aria-hidden className="pointer-events-none absolute -inset-x-3 -inset-y-1 rounded-lg">
					<ArrivalHighlight key={visit} />
				</span>
			)}
			{children}
		</div>
	);
}

/** The end of the setting's address, such as `sessions` in `/settings/security#sessions`. */
type Addressed<P> = Omit<P, "id"> & { id?: SettingId };

export type SettingsGroupProps = Addressed<SettingGroupProps>;
export type SettingsRowProps = Addressed<SettingRowProps>;
export type SettingFieldProps = Addressed<SettingFieldPatternProps>;
export type SettingSwitchProps = Addressed<SettingSwitchPatternProps>;

/** The shared `SettingGroup` at a place that the address can name. */
export function SettingsGroup({ id, level = 4, ...props }: SettingsGroupProps) {
	return (
		<SettingTarget id={id}>
			<SettingGroup level={level} {...props} />
		</SettingTarget>
	);
}

/** Rows that need no heading, because the name of the section already says what they are. */
export function SettingsRows({ children }: { children: ReactNode }) {
	return <div className="divide-y *:py-3 *:first:pt-0">{children}</div>;
}

export function SettingsRow({ id, ...props }: SettingsRowProps) {
	return (
		<SettingTarget id={id}>
			<SettingRow {...props} />
		</SettingTarget>
	);
}

export function SettingField({ id, ...props }: SettingFieldProps) {
	return (
		<SettingTarget id={id}>
			<SettingFieldPattern {...props} />
		</SettingTarget>
	);
}

export function SettingSwitch({ id, ...props }: SettingSwitchProps) {
	return (
		<SettingTarget id={id}>
			<SettingSwitchPattern {...props} />
		</SettingTarget>
	);
}

/** Stands in for the rows of a group that has none. */
export function SettingsEmpty({ children }: { children: ReactNode }) {
	return <p className="text-sm text-muted-foreground">{children}</p>;
}

/** Holds the place of a setting while its value loads. */
export function SettingSkeleton({ id }: { id?: SettingId }) {
	return (
		<SettingTarget id={id}>
			<SettingSkeletonPattern />
		</SettingTarget>
	);
}
