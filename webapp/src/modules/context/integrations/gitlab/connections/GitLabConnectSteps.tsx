import type { Dispatch } from "react";

import type { GitLabGroup, GitLabProject, GitLabTokenValidationRequest } from "@/api/types.gen";
import { StepIndicator } from "@/components/patterns/forms/StepIndicator";
import { AlertRegion } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import { hasText } from "@/lib/text";

import { ConnectGitLabStep, type ConnectGitLabStepProps } from "./ConnectGitLabStep";
import type { PagedChoices } from "./PagedChoiceList";
import { ProjectScopeField } from "./ProjectScopeField";
import { ProjectsStep } from "./ProjectsStep";
import { NoGroupsFound, SelectGroupStep } from "./SelectGroupStep";
import {
	hasProjectChoice,
	type WizardAction,
	WizardContext,
	type WizardState,
} from "./wizard-context";

const STEPS = ["Token", "Group", "Projects"] as const;

/** One list that GitLab searches and pages, with the steps through it. */
interface PagedList<Item> {
	choices: PagedChoices<Item>;
	onSearch: (search: string) => void;
	onPreviousPage: () => void;
	onNextPage: () => void;
}

export interface GitLabConnectStepsProps {
	state: WizardState;
	dispatch: Dispatch<WizardAction>;
	/** Takes focus when a step takes the control that had it. */
	headingId: string;
	checking: boolean;
	checkError: ConnectGitLabStepProps["checkError"];
	/** Checks the token. The route then reads its groups and opens the group step. */
	onCheck: (body: GitLabTokenValidationRequest) => void;
	groups: PagedList<GitLabGroup>;
	/** The first page of groups is on its way, before the group step opens. */
	loadingGroups: boolean;
	projects: PagedList<GitLabProject>;
	onScopeChange: (scope: WizardState["projectScope"]) => void;
	connecting: boolean;
	/** Leaves the group step. The token step goes on through `onCheck`. */
	onNext: () => void;
	onBack: () => void;
	onConnect: () => void;
}

/** The token, group and project steps of a new GitLab connection. */
export function GitLabConnectSteps({
	state,
	dispatch,
	headingId,
	checking,
	checkError,
	onCheck,
	groups,
	loadingGroups,
	projects,
	onScopeChange,
	connecting,
	onNext,
	onBack,
	onConnect,
}: GitLabConnectStepsProps) {
	const focusStep = useFocusOnLeave(headingId);
	// The token step holds its own button, and Enter in its field can end the step.
	const focusTokenStep = useFocusOnLeave(headingId);
	const readsNoGroups =
		groups.choices.status === "ready" &&
		groups.choices.items.length === 0 &&
		groups.choices.page === 1 &&
		!groups.choices.hasNextPage &&
		!hasText(groups.choices.search);

	return (
		<>
			<div aria-live="polite" className="sr-only">
				Step {state.step} of 3
			</div>
			<StepIndicator steps={STEPS} current={state.step} />
			{/* The step indicator shows the name. The heading names the section and takes the focus. */}
			<h3 id={headingId} tabIndex={-1} className="sr-only">
				{STEPS[state.step - 1]}
			</h3>

			<section data-agent-hidden aria-labelledby={headingId}>
				<WizardContext value={{ state, dispatch }}>
					{/* Mounted before step 2, so a token that reads no groups is announced after its heading. */}
					<AlertRegion>{state.step === 2 && readsNoGroups && <NoGroupsFound />}</AlertRegion>
					{state.step === 1 && (
						<div ref={focusTokenStep}>
							<ConnectGitLabStep
								checking={checking}
								loadingGroups={loadingGroups}
								checkError={checkError}
								groupsError={groups.choices.status === "error" ? groups.choices.error : undefined}
								onCheck={onCheck}
							/>
						</div>
					)}
					{state.step === 2 && !readsNoGroups && (
						<SelectGroupStep
							choices={groups.choices}
							onSearch={groups.onSearch}
							onPreviousPage={groups.onPreviousPage}
							onNextPage={groups.onNextPage}
						/>
					)}
					{state.step === 3 && (
						<ProjectsStep
							projects={
								<ProjectScopeField
									scope={state.projectScope}
									onScopeChange={onScopeChange}
									selectedIds={state.selectedProjectIds}
									unlistedCount={state.unlistedProjectIds.length}
									onSelectedChange={(projectId, selected) =>
										dispatch({ type: "SET_PROJECT_SELECTED", projectId, selected })
									}
									choices={projects.choices}
									onSearch={projects.onSearch}
									onPreviousPage={projects.onPreviousPage}
									onNextPage={projects.onNextPage}
								/>
							}
						/>
					)}
				</WizardContext>
			</section>

			{state.step > 1 && (
				<div key={state.step} ref={focusStep} className="flex flex-wrap justify-end gap-2">
					<Button variant="outline" onClick={onBack} disabled={connecting}>
						Previous step
					</Button>
					{state.step === 2 && (
						<Button onClick={onNext} disabled={state.selectedGroup === null}>
							Next
						</Button>
					)}
					{state.step === 3 && (
						<form
							className="contents"
							onSubmit={(event) => {
								event.preventDefault();
								onConnect();
							}}
						>
							<Button pending={connecting} type="submit" disabled={!hasProjectChoice(state)}>
								{connecting ? "Connecting…" : "Connect"}
							</Button>
						</form>
					)}
				</div>
			)}
		</>
	);
}
