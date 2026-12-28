import { createContext, type ReactNode, use, useEffect, useRef } from "react";

import {
	SettingField as SettingFieldPattern,
	type SettingFieldProps as SettingFieldPatternProps,
	SettingGroup,
	type SettingGroupProps,
	SettingRow,
	type SettingRowProps,
	SettingSkeleton as SettingSkeletonPattern,
	SettingSwitch as SettingSwitchPattern,
	type SettingSwitchProps as SettingSwitchPatternProps,
} from "@/components/patterns/forms/SettingGroup";
import type { SettingId } from "@/lib/commands/settings-pages";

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

/** The end of the setting's address, such as `sessions` in `/settings/security#sessions`. */
type Addressed<P> = Omit<P, "id"> & { id?: SettingId };

export type SettingsGroupProps = Addressed<SettingGroupProps>;
export type SettingsRowProps = Addressed<SettingRowProps>;
export type SettingFieldProps = Addressed<SettingFieldPatternProps>;
export type SettingSwitchProps = Addressed<SettingSwitchPatternProps>;

/** The shared `SettingGroup` at a place that the address can name. */
export function SettingsGroup({ level = 4, ...props }: SettingsGroupProps) {
	return <SettingGroup ref={useSettingInView(props.id)} level={level} {...props} />;
}

/** Rows that need no heading, because the name of the section already says what they are. */
export function SettingsRows({ children }: { children: ReactNode }) {
	return <div className="divide-y *:py-3 *:first:pt-0">{children}</div>;
}

export function SettingsRow(props: SettingsRowProps) {
	return <SettingRow ref={useSettingInView(props.id)} {...props} />;
}

export function SettingField(props: SettingFieldProps) {
	return <SettingFieldPattern ref={useSettingInView(props.id)} {...props} />;
}

export function SettingSwitch(props: SettingSwitchProps) {
	return <SettingSwitchPattern ref={useSettingInView(props.id)} {...props} />;
}

/** Holds the place of a setting while its value loads. */
export function SettingSkeleton({ id }: { id?: SettingId }) {
	return <SettingSkeletonPattern ref={useSettingInView(id)} id={id} />;
}
