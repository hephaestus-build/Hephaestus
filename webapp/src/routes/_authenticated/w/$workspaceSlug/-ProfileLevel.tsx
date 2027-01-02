import type { ReactElement } from "react";

import type { LearningEntry, LearningOutcome, ReviewQuestions } from "@/api/types.gen";
import type { DetailStackEntry } from "@/components/patterns/details/drawer/detail-stack";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { WorkLink } from "@/domain/items/WorkLink";
import { CompetencyMark } from "@/domain/learning/CompetencyList";
import { entryEvidenceParts } from "@/domain/learning/EntryEvidence";
import { LearningEntryLevel } from "@/domain/learning/LearningEntryLevel";
import { OtherQuestionsLevel } from "@/domain/learning/OtherQuestionsLevel";
import type { OwnQuestion, Reader } from "@/domain/learning/question-status";
import { combinePanelStates, type LoadState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";
import { EntryPageMarkdown } from "@/modules/learning/entry/EntryPageMarkdown";
import { useLearningEntry } from "@/modules/learning/entry/use-learning-entry";
import { ResourceSource } from "@/modules/learning/resources/LearningResourcePage";
import { placeHash } from "@/modules/learning/resources/work-place";
import {
	type developmentAreas,
	entryQuestions,
	thingsToTry,
} from "@/modules/profile/insights/development-areas";
import { OpenFindingsContainer } from "@/modules/reviews/checks/OpenFindingsContainer";
import { QuestionAnswersContainer } from "@/modules/reviews/checks/QuestionAnswersContainer";

import type { ProfileLevelKind } from "@/modules/mentoring/sessions/profile-address";

interface ProfileLevelProps {
	workspaceSlug: string;
	entry: DetailStackEntry<ProfileLevelKind>;
	nested: boolean;
	path: LevelPath;
	reader: Reader;
	/** How many days back the answers and the Findings go. */
	days: number;
	learning: readonly LearningOutcome[];
	/** Absent while the questions load, or after that read failed. */
	reviewed: ReviewQuestions | undefined;
	areas: ReturnType<typeof developmentAreas>;
	entryLink: (key: string) => ReactElement;
	/** The reads of the page. A level shows nothing without them. */
	state: LoadState;
}

/** One level over the Profile: an entry of Learning, or the questions that count for no competency. */
export function ProfileLevel(props: ProfileLevelProps) {
	return props.entry.kind === "questions" ? (
		<OtherLevel {...props} />
	) : (
		<EntryLevel key={props.entry.id} {...props} />
	);
}

/** The Checks of a question and the Findings, which both read when they mount. */
function recorded(
	{ workspaceSlug, days }: ProfileLevelProps,
	questions: readonly OwnQuestion[],
	{ count, entry, about }: { count: number; entry: string | null; about: string },
) {
	return {
		questions,
		renderChecks: (key: string) => (
			<QuestionAnswersContainer
				workspaceSlug={workspaceSlug}
				questionId={Number(key)}
				question={questions.find((question) => question.key === key)?.question ?? ""}
				work="MINE"
				days={days}
			/>
		),
		findings: {
			count,
			list: (
				<OpenFindingsContainer
					workspaceSlug={workspaceSlug}
					entry={entry}
					about={about}
					work="MINE"
					days={days}
				/>
			),
		},
	};
}

function OtherLevel(props: ProfileLevelProps) {
	const { nested, path, reader, reviewed, areas, state } = props;
	return (
		<OtherQuestionsLevel
			nested={nested}
			path={path}
			state={state}
			scope="me"
			reader={reader}
			{...recorded(props, areas.other, {
				count: reviewed?.otherFindings ?? 0,
				entry: null,
				about: "without a competency",
			})}
		/>
	);
}

function EntryLevel(props: ProfileLevelProps) {
	const { workspaceSlug, nested, path, reader, learning, reviewed, areas, entryLink } = props;
	const key = props.entry.id;
	const read = useLearningEntry(workspaceSlug, key);
	const entry = read.status === "ready" ? read.entry : undefined;
	const competency = areas.competencies.find((each) => each.key === key);
	const questions =
		competency?.questions ?? entryQuestions(key, learning, reviewed?.questions ?? []);
	return (
		<LearningEntryLevel
			nested={nested}
			path={path}
			state={combinePanelStates([read, props.state])}
			entry={
				entry && {
					...entry,
					archived: entry.state === "ARCHIVED",
					helpedBy: entry.kind === "OUTCOME" ? thingsToTry(entry, learning) : entry.helpedBy,
				}
			}
			page={entry && entryPage(workspaceSlug, entry)}
			mark={
				competency && (
					<CompetencyMark
						icon={competency.icon}
						color={competency.color}
						className="size-6 shrink-0"
					/>
				)
			}
			entryLink={entryLink}
			{...entryEvidenceParts(
				{
					scope: "me",
					reader,
					outcomes: competency?.outcomes,
					...recorded(props, questions, {
						count: reviewed?.entries.find((each) => each.key === key)?.findings ?? 0,
						entry: key,
						about: entry?.name ?? "",
					}),
				},
				entryLink,
			)}
		/>
	);
}

/** The words of the entry, or the way to where they are. Undefined when it has neither. */
function entryPage(workspaceSlug: string, entry: LearningEntry) {
	if (hasText(entry.page)) {
		return <EntryPageMarkdown page={entry.page} pictures={entry.pictures} />;
	}
	return entry.source === "WEB" || entry.source === "ITEM" ? (
		<ResourceSource
			entry={entry}
			placeLink={(place) => (
				<WorkLink workspaceSlug={workspaceSlug} itemId={place.itemId} hash={placeHash(place)} />
			)}
		/>
	) : undefined;
}
