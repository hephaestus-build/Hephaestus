import { CircleCheckIcon, ClockIcon } from "lucide-react";

import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";

import { minutesText } from "@/modules/learning/entry/entry-words";
import {
	EntryPageFrame,
	type EntryPageProps,
	EntryText,
	HelpsWith,
	WhatHelps,
} from "@/modules/learning/entry/EntryPage";

export type LearningActivityPageProps = EntryPageProps;

/** One activity: how long it takes, what to do, how the reader notices that it worked, and what helps. */
export function LearningActivityPage({
	back,
	state,
	entryLink,
	evidence,
}: LearningActivityPageProps) {
	return (
		<EntryPageFrame
			back={back}
			state={state}
			status={({ minutes }) =>
				minutes !== null && (
					<span className="inline-flex items-center gap-1 text-sm text-muted-foreground">
						<ClockIcon aria-hidden className="size-3.5" />
						{minutesText(minutes)}
					</span>
				)
			}
		>
			{(entry) => (
				<>
					<EntryText entry={entry} />
					{entry.doneWhen !== null && entry.doneWhen !== "" && (
						<Alert>
							<CircleCheckIcon aria-hidden />
							<AlertTitle>Done when</AlertTitle>
							<AlertDescription>{entry.doneWhen}</AlertDescription>
						</Alert>
					)}
					<WhatHelps entry={entry} entryLink={entryLink} />
					{evidence}
					<HelpsWith entry={entry} entryLink={entryLink} />
				</>
			)}
		</EntryPageFrame>
	);
}
