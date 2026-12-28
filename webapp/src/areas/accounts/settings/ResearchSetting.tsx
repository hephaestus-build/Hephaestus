import { ChevronDownIcon } from "lucide-react";

import { ResearchDetailList, ResearchSummary } from "@/areas/accounts/auth/consent-wording";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import { SETTINGS } from "@/lib/commands/settings-pages";
import type { LoadState } from "@/lib/panel-state";

import { SettingsGroup, SettingSwitch } from "./SettingsGroup";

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
			description="This is optional. Hephaestus works the same whichever you choose."
			notice={
				state.status === "error" ? (
					<QueryErrorAlert title="We could not load your research choice" {...state} />
				) : (
					<>
						<p id="research-summary" className="text-sm break-words">
							If you allow it, {organization} uses your work, your feedback and your conversations
							with Hephaestus to study how developers work and how AI can support them. The research
							team replaces your name with a code, and you can withdraw at any time.
						</p>
						<Collapsible>
							<CollapsibleTrigger
								render={<Button variant="link" size="inline" className="group w-fit text-sm" />}
							>
								Read the full text
								<ChevronDownIcon
									aria-hidden
									className="size-3.5 transition-transform group-aria-expanded:rotate-180"
								/>
							</CollapsibleTrigger>
							<CollapsibleContent hiddenUntilFound className="mt-3 space-y-4">
								<ResearchSummary organization={organization} id="research-full-text" />
								<ResearchDetailList organization={organization} />
							</CollapsibleContent>
						</Collapsible>
					</>
				)
			}
		>
			{state.status !== "error" && (
				<SettingSwitch
					label="Allow research use of my data"
					description="Turn this off to withdraw. Hephaestus records your answer with the date and the version of the text you saw."
					checked={participateInResearch}
					onChange={onToggleResearch}
					loading={state.status === "loading"}
					pending={pending}
					aria-describedby="research-summary"
					data-agent-hidden
					data-agent-confirm="Gives or withdraws your consent to research use of your data."
				/>
			)}
		</SettingsGroup>
	);
}
