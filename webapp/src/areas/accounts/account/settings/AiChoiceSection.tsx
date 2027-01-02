import type { PanelState } from "@/lib/panel-state";

import {
	PersonalUseControl,
	type PersonalUseControlProps,
} from "@/areas/accounts/account/settings/PersonalUseControl";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { AiChoiceField } from "@/domain/ai/AiChoiceField";
import type { MemberAiChoice } from "@/domain/learning/data-handling-defs";
import { SETTINGS } from "@/domain/navigation/settings-pages";

import { SettingsGroup } from "@/modules/platform/navigation/shared/SettingsGroup";

export interface AiChoiceSectionProps {
	/** A ready choice can be unanswered. */
	state: PanelState<{ choice: MemberAiChoice | undefined }>;
	onChoose: (choice: MemberAiChoice) => void;
	/** The answer is on its way. The saved one stays checked until then. */
	pending?: boolean;
	/** Whether the choice also covers questions outside a workspace; absent until it is read. */
	personalUse?: PersonalUseControlProps;
}

export function AiChoiceSection({
	state,
	onChoose,
	pending = false,
	personalUse,
}: AiChoiceSectionProps) {
	return (
		<SettingsGroup
			id="ai-choice"
			title={SETTINGS["ai-choice"].label}
			titleHidden
			notice={
				state.status === "error" && (
					<QueryErrorAlert title="We could not load your AI choice" {...state} />
				)
			}
		>
			{state.status !== "error" && (
				<AiChoiceField
					appliesAtOnce
					saved={state.status === "ready" ? state.choice : undefined}
					onChoice={onChoose}
					loading={state.status === "loading"}
					pending={pending}
				/>
			)}
			{state.status === "ready" && personalUse !== undefined && (
				<PersonalUseControl {...personalUse} />
			)}
		</SettingsGroup>
	);
}
