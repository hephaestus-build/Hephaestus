import { type ReactNode, type Ref, useId, useState } from "react";
import { LoadingRegion } from "@/components/ui/loading-region";

import type { OwnProgram } from "@/api/types.gen";
import { MentoringIcon } from "@/components/icons/concept-icons";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { formatDate, formatUtcDayRange } from "@/lib/dates";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";
import { daysText, PROGRAM_WITHOUT_NAME } from "@/modules/plans/programs/program-words";

import {
	dateText,
	stepsOf,
	nextStep,
	OWN_STEP_STATE_DEFS,
	type PersonalStep,
	stateOf,
} from "./own-program";

/** Everything that the person says about one step. It replaces what they said before. */
export interface OwnStepChange extends Pick<
	PersonalStep,
	"step" | "status" | "leftOut" | "daysLater"
> {
	programId: string;
}

interface ProgramActions {
	/** The changes that are on their way. */
	pendingChanges: readonly OwnStepChange[];
	onChange: (change: OwnStepChange) => void;
	/** Opens the choice of how many days later. */
	onMove: (programId: string, step: string) => void;
}

export interface OwnProgramsReady extends ProgramActions {
	programs: readonly OwnProgram[];
	/** The program from which the person takes their name off right now. */
	pendingContactProgram?: string;
	onLeaveContact: (programId: string) => void;
}

export interface OwnProgramsPageProps {
	state: PanelState<OwnProgramsReady>;
}

/** Steps and dates are private to the member. Changes to the contact affect the shared program. */
export function OwnProgramsPage({ state }: OwnProgramsPageProps) {
	const headingId = useId();
	return (
		<PageLayout width="focused">
			<PageHeader
				title="Programs"
				headingId={headingId}
				description="Programs that a workspace admin published for you, for the whole workspace, or with you as the person to ask. What you mark, move or leave out stays private."
			/>
			{state.status === "loading" && (
				<LoadingRegion role="region" label="Loading your programs">
					<div className="space-y-3">
						<Skeleton className="h-8 w-64 max-w-full" />
						<Skeleton className="h-48 w-full" />
					</div>
				</LoadingRegion>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load your programs"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" &&
				(state.programs.length === 0 ? (
					<EmptyState
						icon={<MentoringIcon />}
						title="No programs yet"
						headingLevel={2}
						description="A workspace admin can publish a program for you or the whole workspace."
					/>
				) : (
					<Programs {...state} headingId={headingId} />
				))}
		</PageLayout>
	);
}

function Programs({
	programs,
	pendingContactProgram,
	onLeaveContact,
	headingId,
	...actions
}: OwnProgramsReady & { headingId: string }) {
	const [leaving, setLeaving] = useState<OwnProgram | null>(null);
	return (
		<>
			{programs.map((own) => (
				<ProgramSection
					key={own.id}
					own={own}
					contact={
						<ProgramContact
							own={own}
							headingId={headingId}
							pending={pendingContactProgram === own.id}
							onLeave={() => setLeaving(own)}
						/>
					}
					{...actions}
				/>
			))}
			<ConfirmDialog
				subject={leaving}
				title={({ program }) => `Take your name off “${program.name ?? PROGRAM_WITHOUT_NAME}”?`}
				description="Your name disappears from the program. You lose access unless the program also applies to you. Only a workspace admin can add you back."
				confirmLabel="Take my name off"
				onConfirm={({ id }) => onLeaveContact(id)}
				onClose={() => setLeaving(null)}
			/>
		</>
	);
}

function ProgramSection({
	own,
	contact,
	...actions
}: ProgramActions & { own: OwnProgram; contact: ReactNode }) {
	const { name = PROGRAM_WITHOUT_NAME, purpose, startsOn, endsOn } = own.program;
	const steps = stepsOf(own);
	const next = nextStep(steps);
	return (
		<Section title={name} size="lg">
			<p className="max-w-2xl text-sm wrap-anywhere whitespace-pre-line">{purpose}</p>
			{hasText(startsOn) && hasText(endsOn) && (
				<p className="text-sm text-muted-foreground">
					{formatUtcDayRange(new Date(startsOn), new Date(endsOn))}
				</p>
			)}
			{contact}
			<p className="text-sm wrap-anywhere">
				{next === undefined ? (
					"No open steps."
				) : (
					<>
						Next: <strong className="font-medium">{next.name}</strong>, due {dateText(next.dueOn)}
					</>
				)}
			</p>
			<ol aria-label={`Steps of ${name}`} className="divide-y rounded-lg border">
				{steps.map((step) => (
					<StepRow key={step.step} programId={own.id} step={step} {...actions} />
				))}
			</ol>
		</Section>
	);
}

function ProgramContact({
	own: { contactName, youAreContact },
	headingId,
	pending,
	onLeave,
}: {
	own: OwnProgram;
	headingId: string;
	pending: boolean;
	onLeave: () => void;
}) {
	const leaveRef = useFocusOnLeave(headingId);
	if (youAreContact) {
		return (
			<div className="flex flex-wrap items-center gap-x-4 gap-y-2">
				<p className="max-w-2xl text-sm">
					Everyone who can open this program sees your name as the person to ask.
				</p>
				<Button
					ref={leaveRef}
					variant="outline"
					size="sm"
					pending={pending}
					data-agent-confirm="Takes your name off this program after you confirm."
					onClick={onLeave}
				>
					{pending ? "Taking your name off…" : "Take my name off"}
				</Button>
			</div>
		);
	}
	return (
		hasText(contactName) && (
			<p data-agent-hidden className="text-sm wrap-anywhere">
				Questions about this program? Ask {contactName}.
			</p>
		)
	);
}

function StepRow({
	programId,
	step: own,
	pendingChanges,
	onChange,
	onMove,
}: ProgramActions & { programId: string; step: PersonalStep }) {
	const id = useId();
	const leaveOutRef = useFocusOnLeave(id);
	const moveRef = useFocusOnLeave(id);
	const dueDateRef = useFocusOnLeave(id);
	const { step, name, status, leftOut, dueOn, originallyDueOn, daysLater, doneAt } = own;
	const pending = pendingChanges.find(
		(change) => change.programId === programId && change.step === step,
	);
	const state = stateOf(own);
	const mainChanges = {
		OPEN: {
			label: "Mark as done",
			change: { status: "DONE" },
			effect: `Marks ${name} as done, for you alone.`,
		},
		DONE: {
			label: "Mark as not done",
			change: { status: "OPEN" },
			effect: `Opens ${name} again, for you alone.`,
		},
		LEFT_OUT: {
			label: "Bring back",
			change: { leftOut: false },
			effect: `Brings ${name} back as it was, for you alone.`,
		},
	} as const;
	const main = mainChanges[state];

	/** A button that replaces what the person says about this step. */
	const changeButton = (
		label: string,
		change: Partial<Pick<OwnStepChange, "status" | "leftOut" | "daysLater">>,
		confirm: string,
		props: { variant: "outline" | "ghost"; ref?: Ref<HTMLButtonElement> },
	) => {
		const next = { programId, step, status, leftOut, daysLater, ...change };
		const saving =
			pending?.status === next.status &&
			pending.leftOut === next.leftOut &&
			pending.daysLater === next.daysLater;
		return (
			<Button
				size="sm"
				pending={saving}
				disabled={pending !== undefined}
				focusableWhenDisabled
				data-agent-confirm={confirm}
				onClick={() => onChange(next)}
				{...props}
			>
				{saving ? "Saving…" : label} <span className="sr-only">({name})</span>
			</Button>
		);
	};

	return (
		<li
			id={id}
			tabIndex={-1}
			className="flex flex-wrap items-center justify-between gap-x-6 gap-y-3 px-4 py-3 focus-visible:outline-hidden"
		>
			<div className="min-w-0 flex-1 basis-52 space-y-1">
				<div className="flex flex-wrap items-center gap-2">
					<h3 className="text-sm font-medium wrap-anywhere">{name}</h3>
					{state !== "OPEN" && <StatusBadge def={definitionFor(OWN_STEP_STATE_DEFS, state)} />}
				</div>
				<p className="text-sm tabular-nums">
					Due {dateText(dueOn)}
					{daysLater > 0 && (
						<span className="text-muted-foreground">
							, originally due {dateText(originallyDueOn)}, {daysText(daysLater)} later
						</span>
					)}
				</p>
				{doneAt != null && (
					<p className="text-sm text-muted-foreground tabular-nums">
						Marked as done on {formatDate(doneAt)}.
					</p>
				)}
			</div>
			<div className="flex flex-wrap items-center gap-2">
				{/* One button in one place, so it keeps the focus under its new name. */}
				{changeButton(main.label, main.change, main.effect, {
					variant: "outline",
				})}
				{state === "OPEN" && (
					<>
						<Button
							ref={moveRef}
							variant="ghost"
							size="sm"
							disabled={pending !== undefined}
							focusableWhenDisabled
							onClick={() => onMove(programId, step)}
						>
							Move <span className="sr-only">({name})</span>
						</Button>
						{daysLater > 0 &&
							changeButton(
								"Use the original due date",
								{ daysLater: 0 },
								`Moves ${name} back to its original due date, for you alone.`,
								{ variant: "ghost", ref: dueDateRef },
							)}
						{changeButton("Leave out", { leftOut: true }, `Leaves ${name} out, for you alone.`, {
							variant: "ghost",
							ref: leaveOutRef,
						})}
					</>
				)}
			</div>
		</li>
	);
}
