import { type ComponentProps, Fragment, useRef, useState } from "react";
import type { WorkflowSetting } from "@/api/types.gen";

import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { SettingField, SettingSwitch } from "@/components/patterns/forms/SettingField";
import {
	SettingGroup,
	SettingRow,
	SettingSkeleton,
} from "@/components/patterns/forms/SettingGroup";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import {
	requireSelection,
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { itemKindLabel } from "@/domain/items/item-kinds";
import { count } from "@/domain/items/work-nouns";
import { useWorkOptions, type WorkOption } from "@/domain/items/work-options";
import { WorkTypeLabel } from "@/domain/items/WorkTypeLabel";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { PanelState } from "@/lib/panel-state";

/** The kinds of work that a workflow can review, with the word that the work options use for each. */
export const WORK_KINDS = [
	{ itemKind: "pull_request", practiceKind: "change" },
	{ itemKind: "issue", practiceKind: "issue" },
	{ itemKind: "thread", practiceKind: "conversation" },
	{ itemKind: "document", practiceKind: "document" },
	{ itemKind: "design", practiceKind: "design" },
] as const;

export interface PracticeReviewsSectionProps {
	practiceKey: string;
	/** The workflows that ask about the practice, and the one that was made from it. */
	state: PanelState<{ workflows: readonly WorkflowSetting[] }>;
	/** Reviews are off for all of this, so no workflow runs. Each switch keeps its value. */
	offFor?: "organization" | "workspace";
	/** A change is on its way. */
	pending: boolean;
	/** Reviews this kind of work with the practice. Also after a change by hand, and instead of another kind. */
	onCheck: (itemKind: string) => void;
	onTurn: (workflow: WorkflowSetting, on: boolean) => void;
}

/** Whether the page of the practice shows this workflow. */
export function asksAbout({ madeFrom, practices }: WorkflowSetting, practiceKey: string) {
	return madeFrom === practiceKey || practices.some(({ key }) => key === practiceKey);
}

/** Says whether Hephaestus checks work against a practice, and lets an admin turn that on and off. */
export function PracticeReviewsSection({
	practiceKey,
	state,
	offFor,
	pending,
	onCheck,
	onTurn,
}: PracticeReviewsSectionProps) {
	const heading = useRef<HTMLHeadingElement>(null);
	const keepFocusAfterStart = useFocusOnLeave(heading);
	const keepFocusAfterReset = useFocusOnLeave(heading);
	const [kind, setKind] = useState<string | null>(null);
	const [resetting, setResetting] = useState<WorkflowSetting | null>(null);

	if (state.status !== "ready") {
		return (
			<SettingGroup
				title="Reviews"
				aria-busy={state.status === "loading"}
				notice={
					state.status === "error" && (
						<QueryErrorAlert title="We could not load the reviews" {...state} />
					)
				}
			>
				{state.status === "loading" && <SettingSkeleton />}
			</SettingGroup>
		);
	}
	const { workflows } = state;
	const switchOf = (workflow: WorkflowSetting) => ({
		checked: workflow.on,
		pending,
		onChange: (on: boolean) => onTurn(workflow, on),
		offAbove: offFor && `Off for the ${offFor}`,
		"data-agent-confirm": "Starts or stops the reviews of new work with this practice.",
	});
	return (
		<SettingGroup title="Reviews" headingRef={heading} description={summary(workflows, offFor)}>
			{workflows.length === 0 && (
				<SettingField
					label="Check work against this practice"
					description={`Choose the kind of work that the practice applies to. Hephaestus reviews new activity on it, and not older work. ${FOR_WHOM}`}
				>
					<WorkKindSelect
						label="Check work against this practice"
						value={kind}
						placeholder="Kind of work"
						onChange={setKind}
					/>
					<Button
						ref={keepFocusAfterStart}
						variant="outline"
						pending={pending}
						disabled={kind === null}
						onClick={() => {
							if (kind !== null) {
								onCheck(kind);
							}
						}}
					>
						Turn on
					</Button>
				</SettingField>
			)}
			{workflows.map((workflow) =>
				workflow.madeFrom === practiceKey ? (
					<Fragment key={workflow.key}>
						<SettingSwitch
							label="Check work against this practice"
							description={
								workflow.on || workflow.turnedOffAt == null ? undefined : (
									<>
										Turned off <RelativeTime value={workflow.turnedOffAt} />.
									</>
								)
							}
							{...switchOf(workflow)}
						/>
						{workflow.on && !workflow.editedByHand && (
							<SettingField
								label="Kind of work"
								description={`Each new version of the practice applies to the next review. ${FOR_WHOM}`}
							>
								<WorkKindSelect
									label="Kind of work"
									value={workflow.itemKind}
									disabled={pending}
									onChange={onCheck}
								/>
							</SettingField>
						)}
						{workflow.on && workflow.editedByHand && (
							<SettingRow
								label="Questions changed by hand"
								description="These reviews no longer follow the text of the practice."
							>
								<Button
									ref={keepFocusAfterReset}
									variant="outline"
									pending={pending}
									onClick={() => setResetting(workflow)}
								>
									Follow the practice
								</Button>
							</SettingRow>
						)}
					</Fragment>
				) : (
					<ShippedWorkflowSwitch key={workflow.key} workflow={workflow} {...switchOf(workflow)} />
				),
			)}
			<ConfirmDialog
				subject={resetting}
				title={() => "Follow the text of the practice again?"}
				description="New reviews ask only about the practice. They no longer use the questions that were changed by hand."
				confirmLabel="Follow the practice"
				onConfirm={({ itemKind }) => onCheck(itemKind)}
				onClose={() => setResetting(null)}
			/>
		</SettingGroup>
	);
}

/** A workflow that Hephaestus brought. It can ask about other practices too. */
function ShippedWorkflowSwitch({
	workflow: { name, itemKind, practices },
	...control
}: { workflow: WorkflowSetting } & Omit<
	ComponentProps<typeof SettingSwitch>,
	"label" | "description"
>) {
	const options = useWorkOptions();
	const others = practices.length - 1;
	return (
		<SettingSwitch
			label={name}
			description={`This workflow reviews ${workKindName(itemKind, options).toLowerCase()}.${
				others > 0 ? ` It also checks ${count(others, OTHER_PRACTICES)}.` : ""
			}`}
			{...control}
		/>
	);
}

function WorkKindSelect({
	label,
	value,
	placeholder,
	disabled,
	onChange,
}: {
	label: string;
	value: string | null;
	placeholder?: string;
	disabled?: boolean;
	onChange: (itemKind: string) => void;
}) {
	const options = useWorkOptions();
	const items = WORK_KINDS.map(({ itemKind }) => ({
		value: itemKind,
		label: workKindName(itemKind, options),
	}));
	return (
		<Select
			items={items}
			value={value}
			disabled={disabled}
			onValueChange={requireSelection((itemKind) => onChange(itemKind))}
		>
			<SelectTrigger>
				<SelectValue placeholder={placeholder} />
			</SelectTrigger>
			<SelectContent aria-label={label}>
				{WORK_KINDS.map(({ itemKind, practiceKind }) => (
					<SelectItem key={itemKind} value={itemKind} label={workKindName(itemKind, options)}>
						<WorkTypeLabel itemKind={practiceKind} label={workKindName(itemKind, options)} />
					</SelectItem>
				))}
			</SelectContent>
		</Select>
	);
}

const FOR_WHOM =
	"The findings are for the author. If the tool names no author, they are for whoever asked for the review.";

const OTHER_PRACTICES = { one: "other practice", many: "other practices" };

/** "Pull requests" where that is what the tools of the workspace call it. */
function workKindName(itemKind: string, options: readonly WorkOption[]) {
	const known = WORK_KINDS.find((kind) => kind.itemKind === itemKind);
	return itemKindLabel(known?.practiceKind ?? itemKind, 2, options);
}

function summary(
	workflows: readonly WorkflowSetting[],
	offFor: PracticeReviewsSectionProps["offFor"],
) {
	if (workflows.length === 0) {
		return "Members read this practice. Hephaestus does not check work against it.";
	}
	if (offFor !== undefined) {
		return `Reviews are off for the ${offFor}, so Hephaestus does not check work against this practice. Each switch keeps its value.`;
	}
	return workflows.some(({ on }) => on)
		? "Hephaestus checks work against this practice. Everyone who can open the work reads the answers."
		: "Hephaestus does not check new work against this practice. Earlier answers stay.";
}
