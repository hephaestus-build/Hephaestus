import type { ReactNode } from "react";

import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { Section } from "@/components/patterns/page/Section";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { DrawerBody } from "@/components/ui/drawer";

import { ExpectedAnswerForm, type ExpectedAnswerFormProps } from "./ExpectedAnswerForm";
import { TEST_READING_DEFS, type TestReading } from "./test-reading-defs";
import { TestOutcome } from "./TestOutcome";
import type { TestSide } from "./workflow-tests";

export interface TestCaseLevelProps {
	nested: boolean;
	path: LevelPath;
	/** The saved work, as its title or reference. */
	testCase: string;
	practice: string;
	/** Where the saved work came from and when it was saved. */
	description?: ReactNode;
	/** What the saved copy does not hold, such as a file that was too large. */
	limitations?: readonly string[];
	form: ExpectedAnswerFormProps;
	/** Remounts the form: see `ExpectedAnswerFormProps.answer`. */
	formKey: string;
	/** The tested version, as "Version 4". */
	version: string;
	comparing: boolean;
	/** One entry for each target of the result: the work, or each person it is about. */
	results: readonly {
		id: string;
		about?: string;
		inUse?: TestSide;
		tested?: TestSide;
		reading: TestReading;
	}[];
	/** The control that deletes the test case. */
	remove?: ReactNode;
}

function Side({ title, side }: { title: string; side?: TestSide }) {
	return (
		<div className="min-w-0 space-y-2 wrap-anywhere">
			<h4 className="text-xs font-medium text-muted-foreground">{title}</h4>
			<TestOutcome side={side} />
			{side?.summary !== undefined && side.summary !== "" && <p>{side.summary}</p>}
			{side?.open}
		</div>
	);
}

const NONE: readonly string[] = [];

/** One test case for one practice: the expected answer with its reason, and what each version found. */
export function TestCaseLevel({
	nested,
	path,
	testCase,
	practice,
	description,
	limitations = NONE,
	form,
	formKey,
	version,
	comparing,
	results,
	remove,
}: TestCaseLevelProps) {
	return (
		<>
			<LevelHeader
				nested={nested}
				path={path}
				current="Test case"
				title={testCase}
				description={
					<span>
						{practice}
						{description !== undefined && <> · {description}</>}
					</span>
				}
			/>
			<DrawerBody className="flex flex-col gap-8 pt-2">
				<Section level={3} size="lg" title="Expected answer">
					<ExpectedAnswerForm key={formKey} {...form} />
				</Section>
				<Section level={3} size="lg" title="Actual outcome">
					{results.length === 0 ? (
						<p className="text-muted-foreground">No test of this case has run for {version}.</p>
					) : (
						<ul className="space-y-6">
							{results.map((result) => (
								<li key={result.id} className="space-y-3">
									<div className="flex flex-wrap items-center gap-2">
										{result.about !== undefined && (
											<span className="font-medium">{result.about}</span>
										)}
										<StatusBadge def={definitionFor(TEST_READING_DEFS, result.reading)} />
									</div>
									<div className={comparing ? "grid gap-4 sm:grid-cols-2" : undefined}>
										{comparing && <Side title="Version in use" side={result.inUse} />}
										<Side title={version} side={result.tested} />
									</div>
								</li>
							))}
						</ul>
					)}
				</Section>
				{limitations.length > 0 && (
					<Section level={3} size="lg" title="Not in the saved copy">
						<ul className="list-disc ps-5 text-muted-foreground">
							{limitations.map((limitation) => (
								<li key={limitation}>{limitation}</li>
							))}
						</ul>
					</Section>
				)}
				{remove}
			</DrawerBody>
		</>
	);
}
