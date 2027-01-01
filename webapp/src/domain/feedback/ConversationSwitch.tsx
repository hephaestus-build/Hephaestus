import { SettingSwitch } from "@/components/patterns/forms/SettingField";

/** The level above this one that turned the conversations off. */
export type ConversationLevelAbove = "organization" | "workspace";

export interface ConversationSwitchProps {
	label: "Shared conversations" | "Private conversations";
	/** The value of this level. It stays as it is while a higher level is off. */
	enabled: boolean;
	offAbove?: ConversationLevelAbove;
	/** A change is on its way. */
	pending?: boolean;
	onChange: (enabled: boolean) => void;
	/** What Hephaestus does while the switch is on. */
	on: string;
	/** What changes when the admin turns the switch off. */
	off: string;
	/** What a higher level that is off means here, as the end of a sentence. */
	silent: string;
}

const OFF_ABOVE = {
	organization: {
		badge: "Off for the organization",
		reason: () => "An organization admin turned Mentoring off",
	},
	workspace: {
		badge: "Off for the workspace",
		reason: (label: string) => `${label} are off in the Mentoring settings of this workspace`,
	},
};

/**
 * One switch for shared or private conversations, at the level of a workspace or of a connection.
 * Each level keeps its own value: while a higher level is off, the switch says which one and still
 * shows and changes the value of its own level.
 */
export function ConversationSwitch({
	label,
	enabled,
	offAbove,
	pending,
	onChange,
	on,
	off,
	silent,
}: ConversationSwitchProps) {
	return (
		<SettingSwitch
			label={label}
			description={
				offAbove === undefined
					? `${on} ${off}`
					: `${OFF_ABOVE[offAbove].reason(label)}, so ${silent}. This switch keeps its value. ${on}`
			}
			offAbove={offAbove && OFF_ABOVE[offAbove].badge}
			checked={enabled}
			pending={pending}
			onChange={onChange}
			data-agent-confirm={`Turns ${enabled ? "off" : "on"} ${label.toLowerCase()} here.`}
		/>
	);
}
