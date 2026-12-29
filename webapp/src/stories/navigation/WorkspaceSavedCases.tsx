import { useState } from "react";
import type { SavedCase, StartTrialRequest } from "@/api/types.gen";
import { useCalibrationClock } from "@/areas/practices/admin/practices/use-calibration-clock";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { Section } from "@/components/patterns/page/Section";
import { Button } from "@/components/ui/button";
import { Field, FieldLabel, FieldGroup, FieldError, FieldDescription } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { formatDateTime, formatShortDay } from "@/lib/dates";
import { caseLimitation, type Versions } from "./calibration";

interface Selection {
	title: string;
	practiceSlug: string;
	versionId: string;
	name: string;
}
export interface WorkspaceSavedCasesProps {
	versions: Versions<Selection>;
	cases: SavedCase[];
	expected: (caseRef: string) => string;
	/** A selection, a URL when omitted, or no new capture while the work is unavailable. */
	work?: { itemId: string; versionId?: string; label: string } | null;
	onMore?: () => void;
	onSave: (
		request: { trial: StartTrialRequest; note?: string },
		onSaved: (caseRef: string) => void,
	) => void;
	onEditNote: (caseRef: string, note: string, onSaved: () => void) => void;
	onDelete: (caseRef: string) => void;
	onPlan: (caseRef: string) => void;
	pending?: "save" | "note" | "plan" | "more" | { deleting: string };
}

function invalidNote(value: string) {
	return value.length > 4000 || value.includes("\0");
}

function CaseNote({
	value,
	onChange,
	disabled,
}: {
	value: string;
	onChange: (text: string) => void;
	disabled: boolean;
}) {
	const invalid = invalidNote(value);
	return (
		<Field invalid={invalid}>
			<FieldLabel>Note</FieldLabel>
			<FieldDescription>Only you can see your note. The workflow can’t read it.</FieldDescription>
			<Textarea
				value={value}
				disabled={disabled}
				onChange={(event) => onChange(event.target.value)}
			/>
			{invalid && (
				<FieldError match>Use up to 4,000 characters and remove null characters.</FieldError>
			)}
		</Field>
	);
}

export function WorkspaceSavedCases({
	versions,
	cases,
	expected,
	work,
	onMore,
	onSave,
	onEditNote,
	onDelete,
	onPlan,
	pending: action,
}: WorkspaceSavedCasesProps) {
	const pending = action !== undefined;
	const now = useCalibrationClock(cases.map((row) => row.expiresAt));
	const [address, setAddress] = useState("");
	const [note, setNote] = useState("");
	const [selected, setSelected] = useState<string>();
	const [deleting, setDeleting] = useState<string>();
	const visible = cases.filter((row) => row.expiresAt.getTime() > now);
	const chosen = visible.find((row) => row.caseRef === selected);
	const source = versions[1] ?? versions[0];
	return (
		<div className="space-y-5 text-sm wrap-anywhere" data-agent-hidden="">
			{versions.map((version) => (
				<Section
					key={version.title}
					level={3}
					size="sm"
					title={version.title}
					description={version.name}
				/>
			))}
			{work !== null && (
				<Section
					level={3}
					size="sm"
					title="Save work for a test"
					description="Save up to 16 MiB privately. Saving doesn’t start a test. You’ll still need access to the work to test it."
				>
					<p>
						The sources saved depend on {source.name} · {source.title}.
					</p>
					{work ? (
						<p>{work.label}</p>
					) : (
						<FieldGroup>
							<Field orientation="responsive">
								<FieldLabel>Work URL</FieldLabel>
								<FieldDescription>Use a pull request, merge request or issue URL.</FieldDescription>
								<Input
									className="w-full @md/field-group:w-56"
									type="url"
									disabled={pending}
									value={address}
									maxLength={2048}
									onChange={(event) => setAddress(event.target.value)}
								/>
							</Field>
						</FieldGroup>
					)}
					<CaseNote value={note} disabled={pending} onChange={setNote} />
					<Button
						disabled={
							(pending && action !== "save") || (!work && !address.trim()) || invalidNote(note)
						}
						pending={action === "save"}
						onClick={() => {
							onSave(
								{
									trial: {
										practiceSlug: source.practiceSlug,
										practiceVersionId: source.versionId,
										...(work
											? { itemId: work.itemId, versionId: work.versionId }
											: { itemUrl: address.trim() }),
									},
									note: note || undefined,
								},
								(ref) => {
									setAddress("");
									setNote("");
									setSelected(ref);
								},
							);
						}}
					>
						{action === "save" ? "Saving…" : "Save work"}
					</Button>
				</Section>
			)}
			<Section level={3} size="sm" title="Your saved work" className="space-y-4">
				{visible.length === 0 && (
					<p>
						{onMore && "No saved work is available on this page."}
						{!onMore &&
							cases.length > 0 &&
							"This saved work is unavailable. Choose work you can open."}
						{!onMore &&
							cases.length === 0 &&
							(work === null
								? "No saved work yet."
								: "No saved work yet. Save work above to plan a test.")}
					</p>
				)}
				{visible.map((row, index) => (
					<div key={row.caseRef} className="space-y-2">
						<h4 className="font-medium">
							Work {row.itemId} · {row.itemVersion}
						</h4>
						<p>Expected · {expected(row.caseRef)}</p>
						<p>
							Captured {formatDateTime(row.capturedAt)} · kept until {formatShortDay(row.expiresAt)}
						</p>
						{row.limitations.map((limit) => (
							<p key={limit}>{caseLimitation(limit)}</p>
						))}
						{chosen !== row && row.note !== undefined && (
							<p className="whitespace-pre-wrap">{row.note}</p>
						)}
						{row.noteEditedAt && <p>Note last edited {formatDateTime(row.noteEditedAt)}</p>}
						<div className="flex flex-wrap gap-2">
							<Button
								size="sm"
								variant="outline"
								disabled={pending}
								onClick={() => setSelected(chosen === row ? undefined : row.caseRef)}
							>
								{chosen === row ? "Close" : "Choose"}{" "}
								<span className="sr-only">
									work {row.itemId} · {row.itemVersion}, row {index + 1}
								</span>
							</Button>
							<Button
								size="sm"
								variant="outline"
								pending={typeof action === "object" && action.deleting === row.caseRef}
								disabled={
									pending && (typeof action !== "object" || action.deleting !== row.caseRef)
								}
								onClick={() => setDeleting(row.caseRef)}
							>
								{typeof action === "object" && action.deleting === row.caseRef
									? "Deleting…"
									: "Delete"}{" "}
								<span className="sr-only">
									saved work {row.itemId} · {row.itemVersion}, row {index + 1}
								</span>
							</Button>
						</div>
						{chosen === row && (
							<CaseOptions saved={row} pending={action} onEditNote={onEditNote}>
								<Button
									disabled={pending && action !== "plan"}
									pending={action === "plan"}
									onClick={() => onPlan(row.caseRef)}
								>
									{action === "plan" ? "Preparing plan…" : "Review plan"}
								</Button>
							</CaseOptions>
						)}
					</div>
				))}
				{onMore && (
					<Button
						variant="outline"
						pending={action === "more"}
						disabled={pending && action !== "more"}
						onClick={onMore}
					>
						{action === "more" ? "Loading…" : "Show more saved work"}
					</Button>
				)}
			</Section>
			<ConfirmDialog
				agentHidden
				subject={visible.find((row) => row.caseRef === deleting) ?? null}
				title={(row) => `Delete saved work ${row.itemId}?`}
				description="This deletes the saved work and your note. You can no longer open its tests here. You can’t undo this."
				confirmLabel="Delete saved work"
				onClose={() => setDeleting(undefined)}
				onConfirm={(row) => onDelete(row.caseRef)}
			/>
		</div>
	);
}

function CaseOptions({
	saved,
	pending: action,
	onEditNote,
	children,
}: Pick<WorkspaceSavedCasesProps, "onEditNote" | "pending"> & {
	saved: SavedCase;
	children: React.ReactNode;
}) {
	const pending = action !== undefined;
	const [draft, setDraft] = useState<string>();
	const original = saved.note ?? "";
	const note = draft ?? original;
	return (
		<div className="space-y-3">
			<CaseNote value={note} disabled={pending} onChange={setDraft} />
			{note === original ? (
				children
			) : (
				<div className="flex flex-wrap gap-2">
					<Button
						pending={action === "note"}
						disabled={(pending && action !== "note") || invalidNote(note)}
						onClick={() => onEditNote(saved.caseRef, note, () => setDraft(undefined))}
					>
						{action === "note" ? "Saving…" : "Save note"}
					</Button>
					<Button disabled={pending} variant="outline" onClick={() => setDraft(undefined)}>
						Discard edits
					</Button>
				</div>
			)}
		</div>
	);
}
