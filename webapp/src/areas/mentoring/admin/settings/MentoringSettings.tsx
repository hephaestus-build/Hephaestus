import { Link } from "@tanstack/react-router";
import type { ReactNode } from "react";

import { SettingGroup, SettingSkeleton } from "@/components/patterns/forms/SettingGroup";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { ConversationSwitch } from "@/components/practice-vocabulary/ConversationSwitch";
import { InlineLink } from "@/components/ui/inline-link";
import type { PanelState } from "@/lib/panel-state";

type Audience = "shared" | "private";

export interface MentoringSettingsProps {
	workspaceSlug: string;
	/** The values of this workspace. They stay as they are while the organization has Mentoring off. */
	conversations: PanelState<Record<Audience, boolean>>;
	/** The switch whose change is on its way. Both switches wait for it. */
	saving?: Audience;
	/** The organization turned Mentoring off. */
	offForOrganization?: boolean;
	onChange: (audience: Audience, enabled: boolean) => void;
}

/**
 * Where Hephaestus takes part in a workspace: in shared conversations, which everybody who can read
 * the work or the channel can read, and in private ones, which only one person can read. The page of
 * a connection has the same two switches for that connection (`ConversationSwitch`).
 */
export function MentoringSettings({
	workspaceSlug,
	conversations,
	saving,
	offForOrganization = false,
	onChange,
}: MentoringSettingsProps) {
	const offAbove = offForOrganization ? "organization" : undefined;
	let rows: ReactNode;
	if (conversations.status === "loading") {
		rows = (
			<>
				<SettingSkeleton />
				<SettingSkeleton />
			</>
		);
	} else if (conversations.status === "ready") {
		rows = (
			<>
				<ConversationSwitch
					label="Shared conversations"
					enabled={conversations.shared}
					offAbove={offAbove}
					pending={saving !== undefined}
					onChange={(enabled) => onChange("shared", enabled)}
					on="Hephaestus comments on work, such as a pull request, and answers in the threads of a channel. Everybody who can read the work or the channel can read that."
					off="When this is off, Hephaestus writes nothing there. Reviews still run, and their Checks and Findings are in Hephaestus."
					silent="Hephaestus writes nothing in this workspace"
				/>
				<ConversationSwitch
					label="Private conversations"
					enabled={conversations.private}
					offAbove={offAbove}
					pending={saving !== undefined}
					onChange={(enabled) => onChange("private", enabled)}
					on="People write with Hephaestus in the app and, where they allow it, in direct messages. Only that person can read it."
					off="When this is off, nobody can write with Hephaestus in private. Each person can still read, export and erase earlier messages."
					silent="nobody can write with Hephaestus in private"
				/>
			</>
		);
	}
	return (
		<SettingGroup
			title="Conversations"
			aria-busy={conversations.status === "loading"}
			description={
				<>
					Hephaestus takes part only where the switch here and the switch of the connection, under{" "}
					<InlineLink
						tone="prose"
						render={<Link to="/w/$workspaceSlug/admin/integrations" params={{ workspaceSlug }} />}
					>
						Integrations
					</InlineLink>
					, are both on. When you turn a switch on again, Hephaestus does not send what it held
					back.
				</>
			}
			notice={
				conversations.status === "error" && (
					<QueryErrorAlert
						title="We could not load the conversation settings"
						retrySubject="conversation settings"
						{...conversations}
					/>
				)
			}
		>
			{rows}
		</SettingGroup>
	);
}
