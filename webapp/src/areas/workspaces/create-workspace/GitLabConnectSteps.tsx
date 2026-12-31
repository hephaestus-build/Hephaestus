import { OctagonXIcon } from "lucide-react";
import type { Dispatch } from "react";

import type { GitLabGroup, GitLabProject, GitLabTokenValidationRequest } from "@/api/types.gen";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { problemDetailOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";

import { ConnectGitLabStep, type ConnectGitLabStepProps } from "./ConnectGitLabStep";
import type { PagedChoices } from "./PagedChoiceList";
import { ProjectScopeField } from "./ProjectScopeField";
import { ProjectsStep } from "./ProjectsStep";
import { NoGroupsFound, SelectGroupStep } from "./SelectGroupStep";
import { StepIndicator } from "./StepIndicator";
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
	checking: ConnectGitLabStepProps["validating"];
	checkError: ConnectGitLabStepProps["checkError"];
	onValidate: (body: GitLabTokenValidationRequest) => void;
	groups: PagedList<GitLabGroup>;
	/** The first page of groups is on its way, before the group step opens. */
	loadingGroups: boolean;
	projects: PagedList<GitLabProject>;
	onScopeChange: (scope: WizardState["projectScope"]) => void;
	connecting: boolean;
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
	onValidate,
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
	const readsNoGroups =
		groups.choices.status === "ready" &&
		groups.choices.items.length === 0 &&
		groups.choices.page === 1 &&
		!groups.choices.hasNextPage &&
		!hasText(groups.choices.search);
	const canAdvance =
		state.step === 1 ? state.tokenValidationResult !== null : state.selectedGroup !== null;

	return (
		<>
			<div aria-live="polite" className="sr-only">
				Step {state.step} of 3
			</div>
			<StepIndicator steps={STEPS} current={state.step} />
			<h3 id={headingId} tabIndex={-1} className="text-base font-semibold outline-hidden">
				{STEPS[state.step - 1]}
			</h3>

			<section data-agent-hidden aria-labelledby={headingId}>
				<WizardContext value={{ state, dispatch }}>
					{/* Mounted before step 2, so a token that reads no groups is announced after its heading. */}
					<AlertRegion>{state.step === 2 && readsNoGroups && <NoGroupsFound />}</AlertRegion>
					{state.step === 1 && (
						<ConnectGitLabStep
							validating={checking}
							checkError={checkError}
							onValidate={onValidate}
						/>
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

			{state.step === 1 && groups.choices.status === "error" && (
				<Alert variant="destructive">
					<OctagonXIcon aria-hidden="true" />
					<AlertTitle>Couldn’t load your groups</AlertTitle>
					<AlertDescription>
						{problemDetailOf(groups.choices.error, "Try again in a moment.")}
					</AlertDescription>
				</Alert>
			)}

			<div key={state.step} ref={focusStep} className="flex flex-wrap justify-end gap-2">
				{state.step > 1 && (
					<Button variant="outline" onClick={onBack} disabled={connecting}>
						Previous step
					</Button>
				)}
				{state.step < 3 && (
					<Button pending={loadingGroups} onClick={onNext} disabled={!canAdvance}>
						{loadingGroups ? "Loading groups…" : "Next"}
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
		</>
	);
}
