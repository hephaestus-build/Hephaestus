import { useState } from "react";
import { Section } from "@/components/patterns/page/Section";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import { Field, FieldLabel } from "@/components/ui/field";
import { ItemGroup, Item } from "@/components/ui/item";
import { Select, SelectTrigger, SelectValue, SelectContent } from "@/components/ui/select";
import { formatDateMinute, formatShortDay } from "@/lib/dates";
import type { VersionTest } from "./calibration";
import { SideBySide } from "./CalibrationWork";
import { VersionResult } from "./PracticeTestMatrix";
import { useCalibrationClock } from "./use-calibration-clock";

interface Target {
	practiceId: string;
	versionId: string;
	workflowId: string;
}
interface Practice {
	practiceId: string;
	name: string;
	options: { label: string; versionId: string; workflowId: string }[];
}
interface ResultPair {
	id: string;
	practice: string;
	person: string | null;
	original?: VersionTest;
	test: VersionTest;
}
export interface PracticeRerunProps {
	source:
		| { state: "unavailable"; reason: string }
		| { state: "expired"; onReadCurrent?: () => void }
		| {
				state: "available";
				work: string;
				capturedAt: Date;
				expiresAt: Date;
				onReadCurrent?: () => void;
				practices: Practice[];
				onStart: (targets: Target[]) => void;
				pending: boolean;
				refusal?: string;
				results?: ResultPair[];
		  };
}

function keyOf({ versionId, workflowId }: Practice["options"][number]) {
	return JSON.stringify([versionId, workflowId]);
}

export function PracticeRerun({ source }: PracticeRerunProps) {
	const now = useCalibrationClock([source.state === "available" ? source.expiresAt : undefined]);
	const [choices, choose] = useState<Map<string, string>>(() => new Map());
	if (source.state === "unavailable") {
		return <p>{source.reason}</p>;
	}
	if (source.state === "expired" || source.expiresAt.getTime() <= now) {
		return (
			<Section title="The saved copy has expired">
				{source.onReadCurrent && (
					<>
						<p>The work may have changed since the review.</p>
						<Button variant="outline" onClick={source.onReadCurrent}>
							Read the current work
						</Button>
					</>
				)}
			</Section>
		);
	}
	const targets = source.practices.flatMap(({ practiceId, options }) => {
		const option = options.find((entry) => keyOf(entry) === choices.get(practiceId));
		return option
			? [{ practiceId, versionId: option.versionId, workflowId: option.workflowId }]
			: [];
	});
	return (
		<div className="space-y-6 text-sm" data-agent-hidden="">
			<Section title={source.work} description={`Captured ${formatDateMinute(source.capturedAt)}`}>
				<p>Kept until {formatShortDay(source.expiresAt)}</p>
			</Section>
			<Section
				title="Run again with…"
				description="Use the same copy of the work. Tests use the workspace’s AI budget and send no feedback."
			>
				{source.practices.length === 0 ? (
					<p>No practice can check this copy.</p>
				) : (
					<>
						<ItemGroup variant="outline">
							{source.practices.map(({ practiceId, name, options }) => {
								const selected = options.find((entry) => keyOf(entry) === choices.get(practiceId));
								const [first] = options;
								return (
									<Item key={practiceId} role="listitem" variant="row">
										<div className="grid w-full items-center gap-2 sm:grid-cols-2">
											<Field orientation="horizontal">
												<Checkbox
													checked={selected !== undefined}
													disabled={source.pending || !first}
													onCheckedChange={(checked) =>
														choose((previous) => {
															const next = new Map(previous);
															if (checked && first) {
																next.set(practiceId, keyOf(first));
															} else {
																next.delete(practiceId);
															}
															return next;
														})
													}
												/>
												<FieldLabel>{name}</FieldLabel>
											</Field>
											{first ? (
												<Select
													items={options.map((option) => ({
														value: keyOf(option),
														label: option.label,
													}))}
													value={keyOf(selected ?? first)}
													disabled={source.pending || selected === undefined}
													onValueChange={(value) => {
														if (value !== null) {
															choose((previous) => new Map(previous).set(practiceId, value));
														}
													}}
												>
													<SelectTrigger
														aria-label={`Version and workflow for ${name}`}
														className="w-full"
													>
														<SelectValue />
													</SelectTrigger>
													<SelectContent aria-label={`Checks for ${name}`} />
												</Select>
											) : (
												<p>No compatible workflow</p>
											)}
										</div>
									</Item>
								);
							})}
						</ItemGroup>
						{source.refusal !== undefined && <p role="alert">{source.refusal}</p>}
						<Button
							disabled={targets.length === 0}
							pending={source.pending}
							onClick={() => source.onStart(targets)}
						>
							Run again
						</Button>
					</>
				)}
			</Section>
			{source.results?.map(({ id, practice, person, original, test }) => (
				<Section key={id} title={practice} description={person ?? "Whole work"}>
					<SideBySide>
						{original ? (
							<VersionResult test={original} shared={[]} />
						) : (
							<p>The original review had no result for this practice.</p>
						)}
						<VersionResult test={test} shared={[]} />
					</SideBySide>
				</Section>
			))}
		</div>
	);
}
