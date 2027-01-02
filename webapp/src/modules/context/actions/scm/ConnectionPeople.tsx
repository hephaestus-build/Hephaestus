import { useState } from "react";

import type { ConnectionMembers } from "@/api/types.gen";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { SettingSwitch } from "@/components/patterns/forms/SettingField";
import { SettingGroup, SettingSkeleton } from "@/components/patterns/forms/SettingGroup";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import type { ScmSettings } from "@/domain/integrations/setup";
import type { PanelState } from "@/lib/panel-state";
import { countOf } from "@/lib/text";

type Tool = Pick<ScmSettings, "name" | "admins">;

export interface ConnectionPeopleProps {
	tool: Tool;
	people: PanelState<ConnectionMembers>;
	/** The change is on its way. */
	pending?: boolean;
	/** Why the last change was not saved. The switch keeps the saved value. */
	saveError?: string;
	onChange: (enabled: boolean) => void;
}

/** How many people the tool lists, and how many of them are not members yet. */
function reach({ name }: Tool, { enabled, listed, joining }: ConnectionMembers) {
	if (listed === undefined || joining === undefined) {
		return `We do not know yet how many people ${name} lists.`;
	}
	let effect = joining === 0 ? "nobody new would join" : `${joining} would join`;
	if (enabled) {
		effect =
			joining === 0
				? "nobody new joins at the next sync"
				: `${joining} ${joining === 1 ? "joins" : "join"} at the next sync`;
	}
	return `${name} lists ${countOf(listed, "person", "people")}, and ${effect}.`;
}

/** What turning the switch off costs the members of now. */
function leaving({ onlyThroughThis }: ConnectionMembers) {
	return onlyThroughThis === 0
		? "no member loses access"
		: `${countOf(onlyThroughThis, "member loses", "members lose")} access`;
}

function startConsequences({ name, admins }: Tool, { joining, setsRoles }: ConnectionMembers) {
	return [
		joining === undefined
			? "We do not know yet how many people join. They become members after the next sync."
			: `${joining === 0 ? "Nobody new becomes a member" : countOf(joining, "person becomes a member", "people become members")} after the next sync. People who come to ${name} later join too.`,
		setsRoles
			? `${admins} become admins of this workspace, unless someone set their role here.`
			: "They join as members, not as admins.",
		"The people who are members now stay.",
	].join(" ");
}

function stopConsequences({ name }: Tool, people: ConnectionMembers) {
	return [
		`Right away, ${leaving(people)}.`,
		...(people.onlyThroughThis === 0 ? [] : ["Their history stays recorded."]),
		"Owners stay, and so does everyone who is also a member another way.",
		...(people.setsRoles
			? [`Of those who stay, admins who got that role from ${name} become members.`]
			: []),
	].join(" ");
}

/** Whether the people of one GitHub or GitLab connection become members of the workspace. */
export function ConnectionPeople({
	tool,
	people,
	pending = false,
	saveError,
	onChange,
}: ConnectionPeopleProps) {
	// The question holds the numbers that it showed, also while the dialog closes.
	const [asked, setAsked] = useState<ConnectionMembers | null>(null);
	return (
		<SettingGroup
			level={3}
			title="Members"
			aria-busy={people.status === "loading" || undefined}
			notice={
				people.status === "error" && (
					<QueryErrorAlert title={`We could not load who can join from ${tool.name}`} {...people} />
				)
			}
		>
			{people.status === "loading" && <SettingSkeleton />}
			{people.status === "ready" && (
				<SettingSwitch
					label={`People from ${tool.name} can join`}
					description={`${reach(tool, people)} ${
						people.enabled
							? `If you turn this off, ${leaving(people)}.`
							: "The people who are members now stay if you turn this on."
					}`}
					checked={people.enabled}
					pending={pending}
					error={saveError}
					data-agent-confirm={`Lets the people of this ${tool.name} connection become members of the workspace, or ends the memberships that only this connection gives.`}
					onChange={() => setAsked(people)}
				/>
			)}
			<ConfirmDialog
				subject={asked}
				title={({ enabled }) =>
					enabled ? `Stop people from ${tool.name} joining?` : `Let people from ${tool.name} join?`
				}
				description={(shown) =>
					shown.enabled ? stopConsequences(tool, shown) : startConsequences(tool, shown)
				}
				confirmLabel={({ enabled }) => (enabled ? "Stop joining" : "Let people join")}
				confirmVariant={({ enabled }) => (enabled ? "destructive" : "default")}
				onConfirm={({ enabled }) => onChange(!enabled)}
				onClose={() => setAsked(null)}
			/>
		</SettingGroup>
	);
}
