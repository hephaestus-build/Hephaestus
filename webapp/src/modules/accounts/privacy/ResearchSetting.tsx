import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { SETTINGS } from "@/domain/navigation/settings-pages";
import type { LoadState } from "@/lib/panel-state";
import { ResearchDetailList, ResearchSummary } from "@/modules/accounts/privacy/consent-wording";

import { SettingsGroup, SettingSwitch } from "@/modules/platform/navigation/shared/SettingsGroup";
import { LongText } from "./LongText";

export interface ResearchSettingProps {
	/** The organization running the research, named beside the control so the reader knows whom the answer is for. */
	organization: string;
	participateInResearch: boolean;
	onToggleResearch: (checked: boolean) => void;
	state: LoadState;
	pending?: boolean;
}

export function ResearchSetting({
	organization,
	participateInResearch,
	onToggleResearch,
	state,
	pending = false,
}: ResearchSettingProps) {
	return (
		<SettingsGroup
			id="research"
			title={SETTINGS.research.label}
			notice={
				state.status === "error" && (
					<QueryErrorAlert title="We could not load your research choice" {...state} />
				)
			}
		>
			{state.status !== "error" && (
				<SettingSwitch
					label="Allow research use of my data"
					description={
						<>
							Lets {organization} use your work, feedback and conversations to study how developers
							work. You can withdraw at any time.{" "}
							<LongText
								label="Read the full text"
								title="Research use of your data"
								description="Hephaestus works the same whichever you choose. It records your answer with the date and the version of this text."
							>
								<ResearchSummary organization={organization} id="research-full-text" />
								<ResearchDetailList organization={organization} />
							</LongText>
						</>
					}
					checked={participateInResearch}
					onChange={onToggleResearch}
					loading={state.status === "loading"}
					pending={pending}
					data-agent-hidden
					data-agent-confirm="Gives or withdraws your consent to research use of your data."
				/>
			)}
		</SettingsGroup>
	);
}
